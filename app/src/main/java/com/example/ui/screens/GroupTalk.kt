package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

private data class RoomLine(val speaker: String, val words: String)

private class RoomSpeakers {
    private val nova = NovaRelay()
    private val star = ClaudeRelayProvider.create()

    suspend fun reply(name: String, lines: List<RoomLine>, model: AuraViewModel): String {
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
        val prompt = instruction + recent
        if (name == "Nova") {
            val result = nova.ask(JSONObject().put("prompt", prompt).put("state", JSONObject()))
            if (result.has("error")) error(result.getString("error"))
            return result.getString("text")
        }
        val request = AiProviderRequest(prompt = prompt, identity = model.identity.value, talk = true)
        val event = star.generateStream(request).first {
            it is AiProviderEvent.Completed || it is AiProviderEvent.Error
        }
        if (event is AiProviderEvent.Error) error(event.message)
        return (event as AiProviderEvent.Completed).fullText.trim().ifEmpty { error("Empty Star reply") }
    }
}

@Composable
internal fun GroupTalk(model: AuraViewModel, leave: () -> Unit) {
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
    var next by remember { mutableStateOf("Nova") }
    val enabled = cloud && prefs.novaEnabled

    fun stop() {
        current?.cancel()
        current = null
        listening = false
        voice.stopAll()
        status = ""
    }

    fun start() {
        if (!enabled || current != null || listening) return
        if (draft.isNotBlank()) lines.add(RoomLine("User", draft.trim()))
        draft = ""
        current = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                repeat(3) {
                    if (!model.cloudChatEnabled.value || !prefs.novaEnabled) error("Cloud access disabled")
                    val name = next
                    status = "$name is thinking"
                    val answer = speakers.reply(name, lines.toList(), model)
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
                status = "Your turn"
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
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
            Text(if (enabled) "Each round sends recent group messages to OpenAI and Claude for up to 3 paid replies. Leaving clears this screen."
                else "Enable cloud chat and live Nova in apartment settings to use group talk.",
                style = MaterialTheme.typography.bodySmall)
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
                    Button(enabled = enabled, onClick = { start() }) { Text("Start round") }
                }
                OutlinedButton(enabled = enabled && !listening, onClick = {
                    stop()
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        status = "Allow microphone access or type your turn."
                        return@OutlinedButton
                    }
                    listening = true
                    status = "Listening"
                    voice.startListening(
                        onResult = { words ->
                            listening = false
                            draft = words.take(400)
                            status = "Check your words, then start the round."
                        },
                        onError = { status = it },
                        onEnded = {
                            listening = false
                            if (status == "Listening") status = "No words recognized"
                        }
                    )
                }) { Text(if (current != null) "Jump in" else "Dictate") }
            }
        }
    }
}
