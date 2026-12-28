package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.material3.Icon
import kotlinx.coroutines.flow.first
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.viewmodel.AuraViewModel
import com.example.voice.DriveAudioFocus
import com.example.voice.DriveListening
import com.example.voice.DriveMode
import com.example.voice.VoiceState

/**
 * The drive screen: black, nearly empty. Hands-free, Starai listens, answers aloud, then listens
 * again; short pauses are joined into one message. The big button mutes the mic (it stays muted
 * until unmuted), or in push-to-talk is held to talk. Long-press it to switch modes.
 * "End drive" (or Back) returns to the chat.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun DriveScreen(viewModel: AuraViewModel) {
    val context = LocalContext.current
    val voiceState by viewModel.voiceManager.voiceState.collectAsState()
    val generating by viewModel.isGenerating.collectAsState()
    val busy by viewModel.driveBusy.collectAsState()
    val identity by viewModel.identity.collectAsState()
    val muted by viewModel.driveMuted.collectAsState()
    val pushToTalk by viewModel.drivePushToTalk.collectAsState()
    val silenceMs by viewModel.driveSilenceMs.collectAsState()
    // Talk mode: the same loop at home, with Star on screen in the outfit she chose.
    val talk by viewModel.talkMode.collectAsState()
    var group by remember { mutableStateOf(false) }
    if (talk && group) {
        GroupTalk(viewModel) { group = false }
        return
    }
    val wardrobe by viewModel.wardrobe.collectAsState()
    val keptMood by viewModel.keptMood.collectAsState()
    var retryKey by remember { mutableIntStateOf(0) }
    var misses by remember { mutableIntStateOf(0) }
    var holding by remember { mutableStateOf(false) }
    // A confirmed interruption can start a follow-up while the previous answer is saving.
    var cutIn by remember { mutableStateOf(false) }
    // What's been heard so far, waiting for the pause to end (hands-free only).
    var buffer by remember { mutableStateOf("") }
    var micReady by remember { mutableStateOf(false) }
    var speechStarted by remember { mutableStateOf(false) }
    // Local to this screen. Never persist partial recognition results.
    var feedback by remember { mutableStateOf("") }
    var partial by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<String?>(null) }
    var previousIds by remember { mutableStateOf(emptySet<Long>()) }

    // Local timings only. No transcripts, audio, identifiers, files or analytics.
    var timings by remember { mutableStateOf(false) }
    var lastMark by remember { mutableStateOf(0L) }
    var marks by remember { mutableStateOf(emptyList<String>()) }
    fun mark(event: String) {
        if (!timings || !talk) return
        val now = android.os.SystemClock.elapsedRealtime()
        val delta = if (lastMark == 0L) "" else " +${now - lastMark}ms"
        marks = (marks + (event + delta)).takeLast(4)
        lastMark = now
    }
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(voiceState) {
        if (voiceState == VoiceState.SPEAKING) mark("Playback")
        else if (playing) mark("Ended")
        playing = voiceState == VoiceState.SPEAKING
    }

    fun trackSubmission(words: String) {
        if (!talk) return
        mark("Submit")
        previousIds = viewModel.chatMessages.value.map { it.id.toLong() }.toSet()
        partial = ""
        feedback = "Checking chat · $words"
        pending = words
    }

    LaunchedEffect(pending, previousIds) {
        val words = pending ?: return@LaunchedEffect
        val confirmed = kotlinx.coroutines.withTimeoutOrNull(8000L) {
            viewModel.chatMessages.first { messages ->
                messages.any { message ->
                    message.sender == com.example.data.model.Sender.USER &&
                        message.id.toLong() !in previousIds &&
                        (message.text == words || message.text.startsWith(words + "\n\n"))
                }
            }
        }
        mark(if (confirmed != null) "In chat" else "Unconfirmed")
        feedback = if (confirmed != null) "In chat · $words" else "Chat unconfirmed · $words"
        pending = null
    }

    fun recognitionIssue(reason: String) {
        if (buffer.isNotEmpty() || pending != null) return
        if (partial.isNotEmpty() || feedback.isEmpty() || pushToTalk || speechStarted) {
            feedback = if (partial.isEmpty()) reason else "$reason · $partial"
        }
        partial = ""
    }

    var graceKey by remember { mutableIntStateOf(0) }
    var hasMic by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> hasMic = granted }

    var interruptionValid by remember { mutableStateOf<(() -> Boolean)?>(null) }
    var resumed by remember { mutableStateOf(false) }
    val canCutIn by viewModel.voiceManager.canCutIn.collectAsState()
    androidx.lifecycle.compose.LifecycleResumeEffect(viewModel, talk) {
        resumed = true
        onPauseOrDispose {
            resumed = false
            if (talk) {
                viewModel.voiceManager.stopListening()
                buffer = ""
                partial = ""
                micReady = false
                interruptionValid = null
                speechStarted = false
                cutIn = false
            }
        }
    }
    TalkInterruptions(viewModel, home = false, active = talk && !muted && !pushToTalk && hasMic) { words, valid ->
        interruptionValid = valid
        misses = 0
        cutIn = true
        speechStarted = false
        buffer = DriveListening.join(buffer, words)
    }

    BackHandler { viewModel.endDrive() }

    // The screen stays on for the whole drive.
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    // Music dips while the mic is live or Starai speaks, and comes back shortly after.
    val focus = remember { DriveAudioFocus(context) }
    DisposableEffect(Unit) { onDispose { focus.release() } }
    LaunchedEffect(voiceState) {
        if (voiceState == VoiceState.IDLE) {
            kotlinx.coroutines.delay(800)
            focus.release()
        } else {
            focus.hold()
        }
    }

    LaunchedEffect(Unit) { if (!hasMic) micPermission.launch(Manifest.permission.RECORD_AUDIO) }

    fun send() {
        val text = buffer.trim()
        val valid = interruptionValid
        interruptionValid = null
        buffer = ""
        speechStarted = false
        cutIn = false
        if (text.isNotEmpty()) {
            trackSubmission(text)
            if (talk) viewModel.sendSpokenTurn(text, home = false, stillAllowed = valid)
            else viewModel.sendMessage(text)
        }
    }

    // Muting (or switching to push-to-talk) closes the mic at once and drops anything half-heard.
    LaunchedEffect(muted, pushToTalk) {
        if (muted || pushToTalk) {
            if (buffer.isNotEmpty() || partial.isNotEmpty()) feedback = "Unsent · mic closed"
            partial = ""
            cutIn = false
            viewModel.voiceManager.stopListening()
            buffer = ""
            interruptionValid = null
            speechStarted = false
        }
    }

    // Hands-free: whenever nothing is being heard, thought or said, listen (again).
    LaunchedEffect(voiceState, generating, busy, muted, pushToTalk, hasMic, cutIn, resumed, retryKey) {
        if (talk && !resumed) return@LaunchedEffect
        if (muted || pushToTalk || !hasMic || voiceState != VoiceState.IDLE) return@LaunchedEffect
        if ((generating || busy) && !cutIn) return@LaunchedEffect
        micReady = false
        if (buffer.isEmpty()) kotlinx.coroutines.delay(400)
        if ((talk && !resumed) || viewModel.voiceState.value != VoiceState.IDLE ||
            viewModel.driveMuted.value || viewModel.drivePushToTalk.value ||
            (!cutIn && (viewModel.isGenerating.value || viewModel.driveBusy.value))) return@LaunchedEffect
        viewModel.voiceManager.startListening(
            handsFreeTalk = talk,
            onMicReady = {
                micReady = true
                mark("Mic ready")
            },
            onSpeechEnd = { mark("Speech end") },
            onPartial = {
                // Some recognizers emit words before onBeginningOfSpeech.
                partial = it
                speechStarted = true
                micReady = true
            },
            onRecognitionIssue = { recognitionIssue(it) },
            silenceMs = silenceMs,
            onSpeechStart = {
                speechStarted = true
                micReady = true
            },
            onResult = { spoken ->
                micReady = false
                if (viewModel.driveMuted.value || viewModel.drivePushToTalk.value || (talk && !resumed)) return@startListening
                mark("Final")
                retryKey++
                misses = 0
                partial = ""
                buffer = DriveListening.join(buffer, spoken)
                feedback = "Recognized · $buffer"
                speechStarted = false
            },
            onError = {
                if (buffer.isEmpty()) {
                    feedback = it
                }
                if (buffer.isEmpty()) {
                    misses += 1
                    if (misses >= DriveMode.MAX_MISSES) {
                        misses = 0
                        viewModel.setDriveMuted(true, remember = false)
                    }
                }
            },
            onEnded = {
                micReady = false
                partial = ""
                // Fast results can return to IDLE before Compose observes LISTENING.
                if (talk && buffer.isEmpty()) retryKey++
                // Speech started but nothing came of it: give the pause timer a fresh start.
                if (speechStarted) {
                    speechStarted = false
                    graceKey++
                }
            }
        )
    }

    // After something was heard: if no new speech starts within the grace window, send it all.
    LaunchedEffect(buffer, graceKey, talk, silenceMs) {
        val waitingFor = buffer
        val generation = graceKey
        if (waitingFor.isEmpty()) return@LaunchedEffect
        kotlinx.coroutines.delay(DriveListening.graceMs(waitingFor, silenceMs, talk))
        // A final or a retry can arrive just before Compose cancels this timer.
        if (DriveListening.canSubmit(waitingFor, buffer, generation == graceKey, speechStarted,
                !talk || resumed, viewModel.driveMuted.value, viewModel.drivePushToTalk.value)) {
            viewModel.voiceManager.stopListening()
            send()
        }
    }

    val status = when {
        !hasMic -> "Microphone needed"
        pushToTalk && holding -> "Listening"
        voiceState == VoiceState.SPEAKING -> "Speaking"
        muted && !pushToTalk -> "Muted"
        talk && voiceState == VoiceState.LISTENING && !micReady && !pushToTalk -> "Opening mic…"
        voiceState == VoiceState.LISTENING -> "Listening"
        generating || busy -> "Thinking"
        talk && !pushToTalk && resumed && voiceState == VoiceState.IDLE -> "Getting ready…"
        voiceState == VoiceState.PROCESSING -> "Thinking"
        pushToTalk -> "Hold to talk"
        buffer.isNotEmpty() -> "Listening"
        else -> "\u2026"
    }
    val live = hasMic && voiceState != VoiceState.IDLE
    val pulse = rememberInfiniteTransition(label = "drive")
    val scale by pulse.animateFloat(
        initialValue = 0.92f,
        targetValue = if (live) 1.08f else 0.96f,
        animationSpec = infiniteRepeatable(tween(if (voiceState == VoiceState.SPEAKING) 700 else 1400), RepeatMode.Reverse),
        label = "pulse"
    )
    val ring = when {
        voiceState == VoiceState.SPEAKING -> Color(0xFFB9A4FF)
        muted && !pushToTalk -> Color(0xFFE07A6E)
        voiceState == VoiceState.LISTENING -> Color(0xFF7FD1AE)
        !hasMic -> Color(0xFF3A3A3A)
        else -> Color(0xFF8A8A8A)
    }

    Box(
        Modifier
            .fillMaxSize()
            .then(if (talk) Modifier.background(Color(0xFF1A1A1C)) else Modifier.background(Color.Black))
            .testTag(if (talk) "talk_screen" else "drive_screen")
            .safeDrawingPadding()
    ) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                (if (talk) "Talking with " else "Driving with ") + identity.name,
                color = Color(0xFF9A9A9A), fontSize = 16.sp,
                modifier = Modifier.clickable(enabled = talk, onClickLabel = "Toggle local voice timings") {
                    timings = !timings
                    lastMark = 0L
                    marks = emptyList()
                }.padding(top = 8.dp)
            )
            if (talk && timings) {
                Text(marks.joinToString(" · ").ifEmpty { "Voice timings on · tap title to hide" },
                    color = Color(0xFFB9A4FF), fontSize = 12.sp, maxLines = 2)
            }
            if (talk) {
                // Star herself, in the outfit she picked, as large as the space between the title and the buttons
                // allows and pinned to its top: the status lines sit over her legs, so changing text never moves her.
                Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp)) {
                    val utterance by viewModel.voiceManager.utterance.collectAsState()
                    val session by viewModel.activeSession.collectAsState()
                    val cue by viewModel.replyFace.collectAsState()
                    val step = com.example.rig.activeGesture(cue?.takeIf { it.session == session?.id })
                    com.example.rig.StarRig(
                        outfit = wardrobe.outfit.key,
                        utterance = utterance,
                        attention = com.example.rig.conversationCue(
                            voiceState, step?.takeIf { utterance != null }, generating, false, -1, step
                        ),
                        contentDescription = "${identity.name} in the ${wardrobe.outfit.title.lowercase()}",
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            // Interrupting: tap her while she speaks, she stops and listens to you.
                            .clickable(
                                enabled = voiceState == VoiceState.SPEAKING,
                                onClickLabel = "Interrupt ${identity.name}"
                            ) {
                                if (viewModel.voiceState.value == VoiceState.SPEAKING) {
                                    viewModel.stopVoice()
                                    cutIn = hasMic && !pushToTalk && !muted
                                }
                            }
                            .testTag("talk_star")
                    )
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(120.dp)
                            .background(Brush.verticalGradient(0f to Color.Transparent, 0.5f to Color(0xD91A1A1C), 1f to Color(0xFF1A1A1C)))
                    )
                    // A small ring shows listening/speaking.
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(14.dp).scale(scale).clip(CircleShape).background(ring))
                            Spacer(Modifier.width(10.dp))
                            Text(status, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium, modifier = Modifier.testTag("drive_status"))
                        }
                        val detail = if (partial.isNotEmpty()) "Hearing · $partial" else feedback
                        if (detail.isNotEmpty()) {
                            Text(
                                detail, color = Color.White, fontSize = 14.sp,
                                maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp).testTag("talk_transcript")
                            )
                        }
                        val hint = when {
                            canCutIn -> "Mic on · Speak or tap to interrupt"
                            voiceState == VoiceState.SPEAKING -> "Tap her to interrupt"
                            else -> com.example.ai.MoodPrompt.current(keptMood, System.currentTimeMillis())
                                ?.let { "She's feeling ${it.feeling.key}" }
                        }
                        // the line is always there (blank when there's nothing to say), so the status never jumps
                        Text(hint ?: "", color = Color(0xFF9A9A9A), fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp).testTag("talk_hint"))
                    }
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(180.dp).scale(scale).clip(CircleShape).background(ring.copy(alpha = 0.25f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(Modifier.size(110.dp).clip(CircleShape).background(ring))
                    }
                    Spacer(Modifier.height(32.dp))
                    Text(status, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Medium, modifier = Modifier.testTag("drive_status"))
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                val buttonShape = RoundedCornerShape(20.dp)
                val talkModifier = Modifier.fillMaxWidth().height(if (talk) 72.dp else 96.dp).clip(buttonShape)
                if (!hasMic) {
                    Box(
                        talkModifier.background(Color(0xFF2A2A2A)).combinedClickable(onClick = { micPermission.launch(Manifest.permission.RECORD_AUDIO) }),
                        contentAlignment = Alignment.Center
                    ) { Text("Allow microphone", color = Color.White, fontSize = 22.sp) }
                } else if (pushToTalk) {
                    // Push-to-talk: only what's said while held is heard; releasing sends it.
                    Box(
                        talkModifier
                            .background(if (holding) Color(0xFF1F5C47) else Color(0xFF2A2A2A))
                            .border(2.dp, if (holding) Color(0xFF7FD1AE) else Color(0xFF3A3A3A), buttonShape)
                            .semantics { contentDescription = "Hold to talk. Long-press to switch to hands-free." }
                            .testTag("drive_push_to_talk")
                            .pointerInput(silenceMs) {
                                detectTapGestures(
                                    onLongPress = { if (!holding) viewModel.setDrivePushToTalk(false) },
                                    onPress = {
                                        if (generating || busy) return@detectTapGestures
                                        partial = ""
                                        feedback = ""
                                        holding = true
                                        viewModel.stopVoice()
                                        viewModel.voiceManager.startListening(
                                            silenceMs = DriveListening.HOLD_SILENCE_MS,
                                            onPartial = { partial = it },
                                            onRecognitionIssue = { recognitionIssue(it) },
                                            onError = { if (feedback.isEmpty()) feedback = it },
                                            onResult = { spoken ->
                                                val words = spoken.trim()
                                                trackSubmission(words)
                                                if (!viewModel.sendMessage(words)) {
                                                    pending = null
                                                    feedback = "Chat busy · not sent"
                                                }
                                            }
                                        )
                                        tryAwaitRelease()
                                        holding = false
                                        viewModel.voiceManager.finishListening()
                                    }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Mic, contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(if (holding) "Release to send" else "Hold to talk", color = Color.White, fontSize = 24.sp)
                        }
                    }
                } else {
                    // Mute: closes the mic completely (the system mic indicator goes off) until unmuted.
                    Box(
                        talkModifier
                            .background(if (muted) Color(0xFF5C2620) else Color(0xFF2A2A2A))
                            .border(2.dp, if (muted) Color(0xFFE07A6E) else Color(0xFF3A3A3A), buttonShape)
                            .semantics { contentDescription = if (muted) "Unmute microphone" else "Mute microphone" }
                            .testTag("drive_mute")
                            .combinedClickable(
                                onClick = {
                                    misses = 0
                                    viewModel.setDriveMuted(!muted)
                                },
                                onLongClick = { viewModel.setDrivePushToTalk(true) }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (muted) Icons.Default.MicOff else Icons.Default.Mic, contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(if (muted) "Muted \u00b7 tap to unmute" else "Mute", color = Color.White, fontSize = 24.sp)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (talk) {
                        TextButton(enabled = !generating && !busy && !holding, onClick = {
                            viewModel.stopVoice()
                            group = true
                        }) { Text("Group talk", color = Color(0xFFB9A4FF)) }
                    }
                    TextButton(onClick = { viewModel.setDrivePushToTalk(!pushToTalk) }) {
                    Text(if (pushToTalk) "Switch to hands-free" else "Switch to push-to-talk", color = Color(0xFF9A9A9A), fontSize = 15.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { viewModel.endDrive() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2A), contentColor = Color.White),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth().height(if (talk) 56.dp else 72.dp).testTag("end_drive")
                ) { Text(if (talk) "End talk" else "End drive", fontSize = 22.sp) }
            }
        }
    }
}
