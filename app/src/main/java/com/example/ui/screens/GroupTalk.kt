package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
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

internal data class RoomLine(val speaker: String, val words: String, val quote: String = "", val reaction: String = "")

internal class GrokUnavailable(reason: String) : Exception(reason)

internal class RoomSpeakers {
    private val nova = NovaRelay()
    private val star = ClaudeRelayProvider.create()

    suspend fun reply(name: String, lines: List<RoomLine>, model: AuraViewModel, scene: RoomEvent?, media: GroupMedia? = null, groupChat: Boolean = false, members: List<String> = GroupMembers.original, note: String = ""): String {
        val instruction = "Group call with Star, Nova and the user. Speak as $name in one short sentence. " +
            "Respond to the last speaker or start a conversation. No speaker label.\n"
        // Nova accepts 600 characters. Keep complete speaker labels on recent turns.
        var recent = ""
        for (line in lines.asReversed()) {
            val prefix = line.speaker + ": "
            val space = 600 - instruction.length - recent.length - prefix.length - 1
            if (space <= 0) break
            val words = line.words.take(space).trimEnd { it.isHighSurrogate() }
            recent = prefix + words + "\n" + recent
            if (words.length < line.words.length) break
        }
        val prompt = if (groupChat) GroupMembers.prompt(name, members, lines, note) else instruction + recent
        if (name == "Nova") {
            val state = JSONObject()
            if (scene != null) state.put("activity", "Past event only: ${scene.description}")
            val result = nova.ask(JSONObject().put("prompt", prompt).put("state", state))
            if (result.has("error")) error(result.getString("error"))
            return result.getString("text")
        }
        val context = scene?.let { "Past apartment event (not live status): ${it.description}.\n" }.orEmpty()
        if (name == "Grok") {
            val result = nova.askGrok((context + prompt).take(3200).trimEnd { it.isHighSurrogate() })
            if (result.has("error")) throw GrokUnavailable(result.getString("error"))
            return result.getString("text")
        }
        require(name == "Star")
        val request = AiProviderRequest(prompt = context + prompt, identity = model.identity.value, talk = true,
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

    fun start(resumeRound: Boolean = false) {
        if (!enabled || current != null || listening) return
        if (draft.isNotBlank()) lines.add(RoomLine("User", draft.trim()))
        draft = ""
        if (!resumeRound) requested = 0
        current = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                while (limit == 0 || requested < limit) {
                    if (!model.cloudChatEnabled.value || !prefs.novaEnabled) error("Cloud access disabled")
                    val name = next
                    status = "$name is thinking"
                    requested++
                    val answer = speakers.reply(name, lines.toList(), model, scene.takeIf { shareScene })
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    lines.add(RoomLine(name, answer))
                    next = if (name == "Nova") "Star" else "Nova"
                    status = "$name is speaking"
                    val pitch = if (name == "Nova") 1.14f else 0.94f
                    if (!voice.speak(answer, pitch)) error("Phone speech unavailable")
                    if (withTimeoutOrNull(60000L) { voice.voiceState.first { it == VoiceState.IDLE } } == null) {
                        voice.stopSpeaking()
                        error("Playback timed out")
                    }
                }
                status = "Reply limit reached"
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                status = failure.message?.take(160) ?: "Round stopped"
            } finally {
                if (current == coroutineContext[Job]) current = null
            }
        }
        current?.start()
    }

    LifecycleResumeEffect(model) {
        onPauseOrDispose { stop() }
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
            Column(Modifier.fillMaxWidth().heightIn(max = 208.dp).verticalScroll(rememberScrollState())) {
                Text(if (enabled) "Recent group messages go to OpenAI and Claude. Each reply can cost money. Leaving clears this screen."
                    else "Enable cloud chat and live Nova in apartment settings to use group talk.",
                    style = MaterialTheme.typography.bodySmall)
                if (current == null && !listening) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (count in listOf(3, 12, 0)) {
                            FilterChip(
                                selected = limit == count,
                                onClick = { limit = count },
                                label = { Text(if (count == 0) "Until stopped" else "$count replies") }
                            )
                        }
                    }
                    if (scene != null) {
                        FilterChip(selected = shareScene, onClick = { shareScene = !shareScene },
                            label = { Text("Share with both · ${scene.description}") })
                    }
                    if (limit != 0) {
                        FilterChip(selected = autoResume, onClick = { autoResume = !autoResume },
                            label = { Text("Auto-send Jump in · remaining replies only") })
                    }
                    TextButton(onClick = { stop(); liveAudio = true }) { Text("Live audio test (experimental)") }
                }
                if (limit == 0) {
                    Text("No reply limit. Paid requests continue until you stop, jump in or leave.",
                        color = MaterialTheme.colorScheme.error)
                }
            }
            if (requested > 0) Text("Requests this run · $requested")
            LazyColumn(Modifier.weight(1f), state = scroll) {
                items(lines) { line ->
                    Text(line.speaker, color = MaterialTheme.colorScheme.primary)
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
                OutlinedButton(enabled = enabled && !listening, onClick = {
                    val resume = current != null && autoResume && limit != 0
                    stop()
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        status = "Allow microphone access or type your turn."
                        return@OutlinedButton
                    }
                    listening = true
                    val token = handoff.open()
                    status = "Opening mic…"
                    opening = scope.launch {
                        // Allow the speaker to drain before accepting an interruption.
                        kotlinx.coroutines.delay(300)
                        if (!handoff.owns(token)) return@launch
                        var confidence: Float? = null
                        voice.startListening(
                            silenceMs = model.driveSilenceMs.value,
                            onMicReady = { if (handoff.owns(token)) status = "Listening" },
                            onConfidence = { confidence = it },
                            onResult = { spoken ->
                                if (handoff.finish(token)) {
                                    listening = false
                                    draft = spoken.take(400)
                                    if (resume && model.cloudChatEnabled.value && prefs.novaEnabled &&
                                        handoff.canResume(spoken, confidence, requested, limit)) {
                                        start(resumeRound = true)
                                    } else {
                                        status = "Check your words, then tap Start for a new round."
                                    }
                                }
                            },
                            onError = { if (handoff.owns(token)) status = it },
                            onEnded = {
                                if (handoff.finish(token)) {
                                    listening = false
                                    if (status == "Listening" || status == "Opening mic…") status = "No words recognized"
                                }
                            }
                        )
                    }
                }) { Text(if (current != null) "Jump in" else "Dictate") }
            }
        }
    }
}
