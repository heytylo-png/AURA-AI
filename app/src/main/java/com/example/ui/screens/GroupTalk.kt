package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Alignment
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.ai.AiProviderEvent
import com.example.ai.AiProviderRequest
import com.example.ai.ClaudeRelayProvider
import com.example.apartment.ApartmentPrefs
import com.example.apartment.NovaRelay
import com.example.viewmodel.AuraViewModel
import com.example.voice.VoiceState
import com.example.voice.GroupHandoff
import com.example.apartment.RecentScene
import com.example.apartment.RoomEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

internal data class RoomLine(val speaker: String, val words: String, val quote: String = "", val reaction: String = "", val sentAt: Long = 0L, val revisit: Boolean = false,
    val memberReactions: Map<String, String> = emptyMap())

internal class GrokUnavailable(reason: String) : Exception(reason)

internal class RoomSpeakers {
    private val nova = NovaRelay()
    private val star = ClaudeRelayProvider.create()

    suspend fun reply(name: String, lines: List<RoomLine>, model: AuraViewModel?, scene: RoomEvent?, media: GroupMedia? = null, groupChat: Boolean = false, members: List<String> = GroupMembers.original, note: String = "", nickname: String = "", memories: List<String> = emptyList(), initiate: Boolean = false, optional: Boolean = false, timing: String = "", poll: Boolean = false, backgroundIdentity: com.example.data.model.AiIdentityConfig? = null, sideChat: Boolean = false, stickers: Boolean = false): String {
        val prompt = if (groupChat) GroupMembers.prompt(name, members, lines, note, nickname, memories = memories, initiate = initiate, optional = optional, timing = timing, poll = poll, sideChat = sideChat, stickers = stickers && media == null)
            else GroupMembers.prompt(name, members, lines, "", nickname, voice = true) +
                if (lines.isEmpty()) "Start a casual conversation." else ""
        if (name == "Nova") {
            val state = JSONObject()
            if (scene != null) state.put("activity", "Past event only: ${scene.description}")
            val result = nova.ask(JSONObject().put("prompt", prompt).put("state", state))
            if (result.has("error")) error(result.getString("error"))
            return result.getString("text")
        }
        val context = scene?.let { "Past apartment event (not live status): ${it.description}.\n" }.orEmpty()
        if (name == "Grok") {
            val result = nova.askGrok((context.take(200).trimEnd { it.isHighSurrogate() } + prompt).trimEnd { it.isHighSurrogate() })
            if (result.has("error")) throw GrokUnavailable(result.getString("error"))
            return result.getString("text")
        }
        require(name == "Star")
        val request = AiProviderRequest(prompt = context + prompt, identity = model?.identity?.value ?: requireNotNull(backgroundIdentity), talk = true,
            images = media?.images.orEmpty(), videoFrames = media?.frames ?: 0, attachmentNote = media?.note)
        val event = star.generateStream(request).first {
            it is AiProviderEvent.Completed || it is AiProviderEvent.Error
        }
        if (event is AiProviderEvent.Error) error(event.message)
        return (event as AiProviderEvent.Completed).fullText.trim().ifEmpty { error("Empty Star reply") }
    }
}

@Composable
internal fun GroupTalk(model: AuraViewModel, leave: () -> Unit) {
    var liveAudio by remember { mutableStateOf(false) }
    if (liveAudio) {
        LiveAudioPrototype(model) { liveAudio = false }
        return
    }
    val context = LocalContext.current
    val prefs = remember { ApartmentPrefs(context) }
    val cloud by model.cloudChatEnabled.collectAsState()
    val scope = rememberCoroutineScope()
    val voice = model.voiceManager
    var voices by remember { mutableStateOf(false) }
    var includeGrok by remember { mutableStateOf(false) }
    var handsFree by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(false) }
    val members = if (includeGrok) GroupMembers.all else GroupMembers.original
    val nickname = remember { GroupThread(context).nickname }
    val speakers = remember { RoomSpeakers() }
    val lines = remember { mutableStateListOf<RoomLine>() }
    val scroll = rememberLazyListState()
    var current by remember { mutableStateOf<Job?>(null) }
    var listening by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var limit by remember { mutableIntStateOf(3) }
    var requested by remember { mutableIntStateOf(0) }
    var next by remember { mutableStateOf("Nova") }
    val handoff = remember { GroupHandoff() }
    var opening by remember { mutableStateOf<Job?>(null) }
    var autoResume by remember { mutableStateOf(false) }
    val scene = remember { RecentScene.pending.take(android.os.SystemClock.elapsedRealtime()) }
    var shareScene by remember { mutableStateOf(false) }
    val enabled = cloud && prefs.novaEnabled

    fun stop() {
        handoff.cancel()
        opening?.cancel()
        opening = null
        current?.cancel()
        current = null
        listening = false
        voice.stopAll()
        status = ""
    }

    fun hasMic() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        status = if (granted) "Microphone ready. Tap your control again." else "Microphone unavailable. You can type instead."
    }

    fun listen(resume: Boolean, submit: () -> Unit) {
        if (!resumed || !model.cloudChatEnabled.value || !prefs.novaEnabled || !hasMic()) {
            status = "Check microphone and cloud permissions."
            return
        }
        val token = handoff.open()
        val last = lines.lastOrNull()?.takeUnless { it.speaker == "User" }?.words.orEmpty()
        val before = draft
        listening = true
        status = "Opening mic…"
        opening = scope.launch {
            kotlinx.coroutines.delay(400)
            if (!resumed || !handoff.owns(token)) return@launch
            var confidence: Float? = null
            voice.startListening(
                silenceMs = model.driveSilenceMs.value,
                onMicReady = { if (handoff.owns(token)) status = "Listening · your turn" },
                onPartial = { if (handoff.owns(token)) status = it.takeLast(100) },
                onSpeechEnd = { if (handoff.owns(token)) status = "Finishing your words…" },
                onConfidence = { confidence = it },
                onResult = { spoken ->
                    if (handoff.finish(token)) {
                        listening = false
                        draft = listOf(before.trim(), spoken.trim()).filter { it.isNotEmpty() }.joinToString(" ").take(400).trimEnd { it.isHighSurrogate() }
                        val echo = GroupCallTurns.echo(spoken, last)
                        if (resume && before.isBlank() && !echo && resumed && model.cloudChatEnabled.value && prefs.novaEnabled &&
                            handoff.canResume(spoken, confidence, requested, limit)) {
                            submit()
                        } else {
                            status = when {
                                echo -> "Possible speaker echo. Review before sending."
                                before.length + spoken.length > 400 -> "Transcript shortened. Review before sending."
                                else -> "Review your words, then tap Start."
                            }
                        }
                    }
                },
                onError = { if (handoff.owns(token)) status = it },
                onEnded = {
                    if (handoff.finish(token)) {
                        listening = false
                        if (status.startsWith("Listening") || status.startsWith("Opening") ||
                            status.startsWith("Finishing")) status = "No words recognized"
                    }
                }
            )
            kotlinx.coroutines.delay(45_000)
            if (handoff.finish(token)) {
                listening = false
                voice.stopListening()
                status = "Mic timed out. Tap Dictate to try again."
            }
        }
    }

    fun start(resumeRound: Boolean = false) {
        if (!enabled || !resumed || current != null || listening) return
        val text = draft.trim()
        val named = GroupTurns.addressed(text)
        if (!members.containsAll(named) || (GroupSocial.cue(text) == "Grok" && !includeGrok)) {
            status = "Enable Grok before addressing Grok."
            return
        }
        val direct = named.singleOrNull()
        val lead = direct ?: GroupSocial.cue(text)
        if (lead in members) next = requireNotNull(lead)
        if (next !in members) next = "Nova"
        if (text.isNotBlank()) lines.add(RoomLine("User", text))
        draft = ""
        if (!resumeRound) requested = 0
        current = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var reopen = false
            try {
                while (limit == 0 || requested < limit) {
                    if (!resumed || !model.cloudChatEnabled.value || !prefs.novaEnabled) error("Cloud access disabled")
                    val name = next
                    status = "$name is thinking"
                    requested++
                    val answer = speakers.reply(name, lines.toList(), model, scene.takeIf { shareScene },
                        members = members, nickname = nickname)
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (!resumed || !model.cloudChatEnabled.value || !prefs.novaEnabled) error("Cloud access disabled")
                    lines.add(RoomLine(name, answer))
                    next = GroupCallTurns.next(members, name, answer)
                    status = "$name is speaking"
                    if (!voice.speakGroup(name, answer)) error("Playback stopped. Tap Start when ready.")
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val asked = direct != null || GroupTurns.waitForUser(answer, nickname)
                    reopen = GroupCallTurns.listenAfter(handsFree, limit, requested, asked)
                    if (asked || (limit != 0 && requested >= limit)) {
                        status = if (asked) "Your turn" else "Reply limit reached"
                        break
                    }
                    kotlinx.coroutines.delay(280)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                status = failure.message?.take(160) ?: "Round stopped"
            } finally {
                if (current == coroutineContext[Job]) current = null
            }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (reopen && resumed && handsFree) {
                listen(autoResume && requested < limit) { start(true) }
            }
        }
        current?.start()
    }

    LifecycleResumeEffect(model) {
        resumed = true
        onPauseOrDispose { resumed = false; stop() }
    }
    LaunchedEffect(cloud) { if (!cloud && (current != null || listening)) stop() }
    if (voices) {
        GroupVoicePanel(voice) { voices = false }
        return
    }
    BackHandler { stop(); leave() }
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) scroll.scrollToItem(lines.lastIndex)
    }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Group talk", style = MaterialTheme.typography.headlineSmall)
                TextButton(onClick = { stop(); leave() }) { Text("Back to Talk") }
            }
            if (current == null && !listening) {
                Column(Modifier.fillMaxWidth().heightIn(max = 330.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(if (enabled) "Group text and group name go to Anthropic and OpenAI. Replies may cost money. Leaving clears this call."
                        else "Enable cloud chat and live Nova in apartment settings to use group talk.",
                        style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(members.joinToString(" · "), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { stop(); voices = true }, modifier = Modifier.testTag("call_voices")) { Text("Voices") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (count in listOf(1, 3, 12, 0)) {
                            FilterChip(selected = limit == count, onClick = {
                                limit = count
                                if (count == 0) { handsFree = false; autoResume = false }
                            }, label = { Text(if (count == 0) "Until stopped" else "$count") })
                        }
                    }
                    Text(if (limit == 0) "Unlimited paid replies until stopped. Automatic mic is off."
                        else "Up to $limit paid " + if (limit == 1) "reply" else "replies",
                        style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Include Grok", Modifier.weight(1f))
                        Switch(checked = includeGrok, onCheckedChange = {
                            includeGrok = it
                            if (!it && next == "Grok") next = "Nova"
                        }, modifier = Modifier.testTag("call_grok"))
                    }
                    Text("Grok receives recent call text via xAI on its turns. API charges may apply.",
                        style = MaterialTheme.typography.bodySmall)
                    if (limit != 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Open mic on my turn", Modifier.weight(1f))
                            Switch(checked = handsFree, onCheckedChange = {
                                if (it && !hasMic()) permission.launch(Manifest.permission.RECORD_AUDIO)
                                else handsFree = it
                            })
                        }
                        Text("Listen after a question or the last reply. Auto-send is optional.",
                            style = MaterialTheme.typography.bodySmall)
                        FilterChip(selected = autoResume, onClick = { autoResume = !autoResume },
                            label = { Text("Auto-send · remaining replies only") })
                        if (autoResume) Text("Clear speech can send automatically after Jump in or a handoff. At the limit, review first.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (scene != null) FilterChip(selected = shareScene, onClick = { shareScene = !shareScene },
                        label = { Text("Share with speakers · ${scene.description}") })
                    TextButton(onClick = { stop(); liveAudio = true }) { Text("Live audio test (experimental)") }
                }
            }
            if (requested > 0) Text("Requests this run · $requested")
            LazyColumn(Modifier.weight(1f), state = scroll) {
                items(lines) { line ->
                    Text(if (line.speaker == "User") nickname.ifBlank { "You" } else line.speaker, color = MaterialTheme.colorScheme.primary)
                    Text(line.words, Modifier.padding(bottom = 12.dp))
                }
            }
            if (status.isNotEmpty()) Text(status)
            OutlinedTextField(value = draft, onValueChange = { draft = it.take(400) },
                label = { Text("Optional opening or reply") }, maxLines = 3,
                enabled = current == null && !listening, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (current != null || listening) {
                    Button(onClick = { stop() }) { Text("Stop") }
                } else {
                    Button(enabled = enabled, onClick = { start() }) { Text(if (limit == 0) "Start continuous" else "Start") }
                }
                if (listening) {
                    OutlinedButton(onClick = { voice.finishListening() }) { Text("Finish") }
                } else {
                    OutlinedButton(enabled = enabled, onClick = {
                        if (!hasMic()) {
                            stop()
                            permission.launch(Manifest.permission.RECORD_AUDIO)
                            return@OutlinedButton
                        }
                        val resume = current != null && autoResume && limit != 0
                        stop()
                        listen(resume) { start(true) }
                    }) { Text(if (current != null) "Jump in" else "Dictate") }
                }
            }
        }
    }
}
