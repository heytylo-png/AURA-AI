package com.example.ui.screens

import com.example.ui.theme.StarAmber
import com.example.ui.listeningHalo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.clip
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import com.example.rig.StarAttention
import com.example.rig.conversationCue
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.data.model.Sender
import com.example.ui.components.MarkdownText
import com.example.ui.theme.auraBackground
import com.example.viewmodel.AuraViewModel
import com.example.voice.VoiceState
import com.example.voice.SpokenOpening

/** What the home screen shows under Star for one Talk exchange. Pure, so it's unit-tested. */
object StarHomeTalk {
    // PROCESSING can be the recognizer finishing the user's sentence.
    fun canInterrupt(state: VoiceState) = state == VoiceState.SPEAKING

    /** Both parts of a streamed utterance belong to the same saved expression. */
    internal fun matchesPlayback(line: String, whole: String, current: Boolean): Boolean {
        if (line == whole) return true
        if (!current || line.isBlank()) return false
        val first = SpokenOpening.find(whole) ?: return false
        return line == first || line == SpokenOpening.remainder(first, whole)
    }

    /** Her reply to show: the live text while she writes, else her newest reply since [sentAt]; null if none yet. */
    fun replyToShow(sentAt: Long?, generating: Boolean, streaming: String?, replies: List<Pair<Long, String>>): String? {
        if (sentAt == null) return null
        if (generating) return streaming?.takeIf { it.isNotBlank() }
        return replies.lastOrNull { it.first >= sentAt }?.second?.takeIf { it.isNotBlank() }
    }
}

/**
 * Star's home: the first thing the app shows. Her adult body in the outfit she chose (animated: she breathes,
 * blinks, her hair and accessories move, and she talks as her reply is read aloud), her name, and two ways to reach her.
 * Talk keeps you here: she listens (your words show as you speak), the message sends by itself when
 * you stop, and her reply appears under her and is read aloud. Anything she proposes still waits for
 * approval in Chat. Type opens the same conversation over her lower half.
 *
 * A short facial reaction follows a completed reply in the current conversation.
 */
@Composable
fun StarHomeScreen(viewModel: AuraViewModel, chatOpen: Boolean = false) {
    val context = LocalContext.current
    var groupOpen by rememberSaveable(chatOpen) { mutableStateOf(false) }
    if (groupOpen && !chatOpen) {
        GroupChat(viewModel) { groupOpen = false }
        return
    }
    val identity by viewModel.identity.collectAsState()
    val voiceState by viewModel.voiceManager.voiceState.collectAsState()
    val generating by viewModel.isGenerating.collectAsState()
    val streaming by viewModel.currentStreamingText.collectAsState()
    val messages by viewModel.chatMessages.collectAsState()
    val name = identity.name.ifBlank { "Starai" }
    val wardrobe by viewModel.wardrobe.collectAsState()
    val utterance by viewModel.voiceManager.utterance.collectAsState()

    // One exchange at a time: what you said, and when it was sent (her reply is the first one after it).
    val session by viewModel.activeSession.collectAsState()
    var heard by rememberSaveable(session?.id) { mutableStateOf("") }
    var sentAt by rememberSaveable(session?.id) { mutableStateOf<Long?>(null) }

    val canCutIn by viewModel.voiceManager.canCutIn.collectAsState()
    TalkInterruptions(viewModel, home = true, active = !chatOpen) { spoken, valid ->
        heard = spoken
        sentAt = null
        viewModel.sendSpokenTurn(spoken, home = true, stillAllowed = valid) { sentAt = it }
    }

    fun listen() {
        viewModel.retireReplyFace()
        heard = ""
        viewModel.voiceManager.startListening(
            onResult = { spoken ->
                heard = spoken
                viewModel.sendSpokenTurn(spoken, home = true) { sentAt = it }
            },
            onPartial = { partial -> heard = partial },
            onError = { reason -> viewModel.voiceNotice(reason) }
        )
    }

    fun readyForMic() = !chatOpen && viewModel.voiceManager.voiceState.value == VoiceState.IDLE

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && readyForMic()) listen()
    }

    fun startTurn() {
        if (!readyForMic()) return
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) listen() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    fun onTalk() {
        when (voiceState) {
            VoiceState.LISTENING -> viewModel.voiceManager.stopListening()
            VoiceState.SPEAKING, VoiceState.PROCESSING -> viewModel.stopVoice()
            VoiceState.IDLE -> if (!generating) startTurn()
        }
    }

    fun interruptAndListen() {
        val current = viewModel.voiceManager.voiceState.value
        if (!StarHomeTalk.canInterrupt(current)) return
        viewModel.stopVoice()
        sentAt = null
        startTurn()
    }

    val generatingSession by viewModel.generatingSessionId.collectAsState()
    val cue by viewModel.replyFace.collectAsState()
    val current = cue?.takeIf { it.session == session?.id }
    var column by remember(chatOpen, session?.id) { mutableStateOf(-1) }
    val here = generating && (generatingSession == null || generatingSession == session?.id)
    val step = com.example.rig.activeGesture(current)
    val spokenFace = remember(utterance?.id, session?.id, current, messages, here, step) {
        val line = utterance?.text
        if (line == null) StarAttention.IDLE
        else if (here) com.example.rig.ReplyFace.choose("", line, null)
        else {
            val latest = messages.lastOrNull { it.sender == Sender.AI && it.sessionId == session?.id }
            val replyMessage = latest?.takeIf {
                StarHomeTalk.matchesPlayback(line, com.example.voice.SpeechText.prepare(it.text), current?.reply == it.id)
            }
                ?: messages.lastOrNull { it.sender == Sender.AI && it.sessionId == session?.id && it.text == line }
            when {
                current != null && current.reply == replyMessage?.id -> step ?: current.sequence.last()
                replyMessage != null -> com.example.rig.ReplyFace.choose("", line, replyMessage.expression)
                else -> StarAttention.IDLE
            }
        }
    }
    val face = conversationCue(
        voice = voiceState,
        speakingFace = spokenFace.takeIf { utterance != null },
        generatingHere = here,
        hasTokens = !streaming.isNullOrBlank(),
        readingPosition = column,
        reaction = step,
    )
    val replies = remember(messages, session?.id) {
        messages.filter { it.sender == Sender.AI && it.sessionId == session?.id }.map { it.timestamp to it.text }
    }
    val reply = StarHomeTalk.replyToShow(sentAt, here, streaming.takeIf { here }, replies)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .auraBackground()
            .testTag("star_home")
    ) {
        // Her adult form, in the outfit she chose (Starai's closet): the whole figure as large as the screen
        // allows, pinned to the top. Nothing below changes her size or place, so replies never move her.
        com.example.rig.StarRig(
            outfit = wardrobe.outfit.key,
            utterance = utterance,
            attention = face,
            readingPosition = column,
            contentDescription = "$name in the ${wardrobe.outfit.title.lowercase()}",
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 8.dp)
                .then(if (chatOpen) Modifier.chatPortrait() else Modifier)
                .testTag("star_home_body")
        )
        if (!chatOpen) {
            SurfaceGroupEntry(Modifier.align(Alignment.TopEnd).padding(12.dp), !generating) {
                viewModel.stopVoice()
                groupOpen = true
            }
        }
        if (chatOpen) {
            StarChatPanel(viewModel) { column = it }
            return@Box
        }
        // Her name, what you said, her reply and the buttons sit over her legs, on a fade into the background.
        val bg = MaterialTheme.colorScheme.background
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.42f)
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.35f to bg.copy(alpha = 0.85f), 1f to bg))
        )
        StarHomePanel(
            name = name,
            heard = heard,
            showReply = sentAt != null && (reply != null || here),
            reply = reply,
            modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 12.dp),
        ) {
            if (canCutIn) {
                Text(
                    "Mic on · Speak to interrupt",
                    style = MaterialTheme.typography.labelMedium,
                    color = StarAmber,
                    modifier = Modifier.padding(bottom = 8.dp).testTag("star_interrupt_ready")
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val (label, icon) = when (voiceState) {
                    VoiceState.LISTENING -> "Listening… tap to stop" to Icons.Default.Stop
                    VoiceState.SPEAKING, VoiceState.PROCESSING -> "Stop" to Icons.Default.Stop
                    VoiceState.IDLE -> "Talk" to Icons.Default.Mic
                }
                Button(
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = StarAmber,
                        contentColor = MaterialTheme.colorScheme.background
                    ),
                    onClick = { onTalk() },
                    enabled = voiceState != VoiceState.IDLE || !generating,
                    modifier = Modifier.listeningHalo(voiceState == VoiceState.LISTENING).height(52.dp).testTag("star_home_talk")
                ) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(label)
                }
                OutlinedButton(
                    onClick = { viewModel.setSelectedTab(com.example.ui.AuraTabs.CHAT) },
                    modifier = Modifier.height(52.dp).testTag("star_home_type")
                ) {
                    Icon(Icons.Default.Chat, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Type")
                }
            }
            Row(
                modifier = Modifier.padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Keep a manual path even when voice interruption is enabled.
                if (StarHomeTalk.canInterrupt(voiceState)) {
                    TextButton(
                        onClick = { interruptAndListen() },
                        modifier = Modifier.weight(1f, fill = false).testTag("star_home_talk_now")
                    ) {
                        Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Talk now")
                    }
                }
                TextButton(
                    onClick = {
                        viewModel.voiceManager.stopListening()
                        viewModel.startTalk()
                    },
                    enabled = !generating,
                    modifier = Modifier.weight(1.2f, fill = false).testTag("star_home_hands_free")
                ) { Text("Talk hands-free") }
            }
        }
    }
}

/**
 * The text and buttons over Star's legs. The buttons are measured first and always keep their place at the
 * bottom; her name, what you said and her reply share whatever height is left, and a long reply scrolls in its
 * bubble instead of pushing the buttons off the screen (on short screens or with large text it used to).
 */
@Composable
internal fun StarHomePanel(
    name: String,
    heard: String,
    showReply: Boolean,
    reply: String?,
    modifier: Modifier = Modifier,
    controls: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().then(modifier),
        verticalArrangement = Arrangement.Bottom,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            // weighted, so it's measured after the buttons and gets only the room they leave
            modifier = Modifier.weight(1f, fill = false).testTag("star_home_text"),
            verticalArrangement = Arrangement.Bottom,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = name,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1
            )

            // What you said (live while listening).
            if (heard.isNotBlank()) {
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "“$heard”",
                    style = MaterialTheme.typography.bodyMedium,
                    fontStyle = FontStyle.Italic,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("star_home_heard")
                )
            }

            // Her reply, in a bubble under her: at most 200 dp, less if the screen is short; it scrolls.
            if (showReply) {
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(18.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .testTag("star_home_reply")
                ) {
                    if (reply != null) {
                        MarkdownText(text = reply, color = MaterialTheme.colorScheme.onSurface)
                    } else {
                        Text("…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        controls()
    }
}

/** Keep the conversation in one composition so expanding it preserves drafts and scroll position. */
@Composable
private fun StarChatPanel(viewModel: AuraViewModel, onReadingPosition: (Int) -> Unit) {
    val arrival = remember { Animatable(1f) }
    LaunchedEffect(Unit) { arrival.animateTo(0f, tween(220)) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = expanded) { expanded = false }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("star_chat_panel")) {
        // Reserve room for the header, messages and composer as the keyboard rises.
        val portrait = if (expanded) 0.dp else starPortraitHeight(maxHeight)
        if (!expanded && portrait >= 48.dp) {
            TextButton(
                onClick = { expanded = true },
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 8.dp).testTag("star_chat_expand")
            ) {
                Text("Full chat", color = StarAmber)
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .padding(top = portrait)
                .graphicsLayer { translationY = 32.dp.toPx() * arrival.value }
                .clip(RoundedCornerShape(topStart = if (portrait > 0.dp) 22.dp else 0.dp,
                    topEnd = if (portrait > 0.dp) 22.dp else 0.dp))
        ) {
            ChatScreen(viewModel = viewModel, docked = portrait > 0.dp, onReadingPosition = onReadingPosition)
        }
    }
}

internal fun starPortraitHeight(height: Dp) =
    minOf(height * 0.40f, (height - 248.dp).coerceAtLeast(0.dp))

// Keep the GL surface stable. Android's animated keyboard insets move the panel and
// scale its portrait together, without reallocating the texture on every inset change.
private fun Modifier.chatPortrait() = layout { measurable, constraints ->
    val height = constraints.maxHeight
    val figure = measurable.measure(constraints.copy(
        minHeight = 0, maxHeight = minOf((constraints.maxWidth * 1.8f).toInt(), 960.dp.roundToPx())
    ))
    val top = 8.dp.roundToPx()
    val available = height + top
    val portrait = starPortraitHeight(available.toDp()).toPx()
    // The chin sits about 29% down the figure. Leave room for a little collar.
    val zoom = (portrait - top) / (figure.height.coerceAtLeast(1) * 0.32f)
    val scale = zoom.coerceIn(0.01f, 1f)
    layout(figure.width, height) {
        figure.placeWithLayer(0, 0) {
            transformOrigin = TransformOrigin(0.5f, 0f)
            scaleX = scale
            scaleY = scale
        }
    }
}
