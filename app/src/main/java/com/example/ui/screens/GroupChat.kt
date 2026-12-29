package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.apartment.ApartmentPrefs
import com.example.apartment.RecentScene
import com.example.viewmodel.AuraViewModel
import com.example.voice.VoiceState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

private val gold = Color(0xFFFFD187)
private val lilac = Color(0xFFCEB9FF)
private val mutedInk = Color(0xFFBBB6C7)
private val ink = Color(0xFF191820)

@Composable
private fun BadgeMark(star: Boolean, size: Int) {
    val accent = if (star) gold else lilac
    Box(Modifier.size(size.dp).background(if (star) Color(0xFF483322) else Color(0xFF372953), CircleShape)
        .border(1.dp, accent.copy(alpha = .45f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(if (star) Icons.Default.Star else Icons.Default.DarkMode, null, Modifier.size((size * .58f).dp), tint = accent)
    }
}

@Composable
private fun PairMark(size: Int) {
    Box(Modifier.width((size * 1.7f).dp)) {
        BadgeMark(true, size)
        Box(Modifier.align(Alignment.CenterEnd)) { BadgeMark(false, size) }
    }
}

@Composable
internal fun SurfaceGroupEntry(modifier: Modifier, enabled: Boolean, open: () -> Unit) {
    Surface(onClick = open, enabled = enabled, modifier = modifier.testTag("star_group_chat"),
        color = ink.copy(alpha = .94f), shape = CircleShape, border = BorderStroke(1.dp, Color(0xFF504759))) {
        Row(Modifier.padding(horizontal = 12.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            PairMark(21)
            Spacer(Modifier.width(7.dp))
            Text("Group chat", color = Color.White, fontSize = 13.sp)
        }
    }
}

@Composable
private fun Bubble(line: RoomLine) {
    val user = line.speaker == "User"
    val star = line.speaker == "Star"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (user) Arrangement.End else Arrangement.Start) {
        if (!user) {
            BadgeMark(star, 34)
            Spacer(Modifier.width(9.dp))
        }
        Column(Modifier.fillMaxWidth(if (user) .82f else .91f), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
            if (!user) Text(line.speaker, color = if (star) gold else lilac, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Surface(color = when { user -> gold; star -> Color(0xFF302B2A); else -> Color(0xFF2C263A) },
                shape = RoundedCornerShape(if (user) 18.dp else 4.dp, if (user) 4.dp else 18.dp, 18.dp, 18.dp)) {
                Text(line.words, Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    color = if (user) ink else Color(0xFFF8F4FB), fontSize = 16.sp, lineHeight = 23.sp)
            }
        }
    }
}

@Composable
internal fun GroupChat(model: AuraViewModel, leave: () -> Unit) {
    val context = LocalContext.current
    val thread = remember { GroupThread(context) }
    var lines by remember { mutableStateOf(thread.read()) }
    val scene = remember { RecentScene.pending.take(android.os.SystemClock.elapsedRealtime()) }
    var share by remember { mutableStateOf(false) }
    val prefs = remember { ApartmentPrefs(context) }
    val cloud by model.cloudChatEnabled.collectAsState()
    val enabled = cloud && prefs.novaEnabled
    val speakers = remember { RoomSpeakers() }
    val scope = rememberCoroutineScope()
    val voice = model.voiceManager
    var draft by remember { mutableStateOf("") }
    var media by remember { mutableStateOf<Uri?>(null) }
    var video by remember { mutableStateOf(false) }
    var replies by remember { mutableIntStateOf(2) }
    var aloud by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("") }
    var settings by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var ideas by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(false) }
    val busy = job != null || listening
    val scroll = rememberLazyListState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            video = model.isVideo(uri)
            media = uri
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        status = if (granted) "Tap the mic to dictate." else "Mic unavailable. You can still type."
    }
    fun append(line: RoomLine) {
        lines = (lines + line).takeLast(200)
        thread.save(lines)
    }
    fun stop() {
        job?.cancel()
        job = null
        listening = false
        voice.stopAll()
        status = ""
    }
    fun exit() {
        stop()
        leave()
    }
    LifecycleResumeEffect(model) {
        active = true
        onPauseOrDispose { active = false; stop() }
    }
    BackHandler { exit() }
    LaunchedEffect(cloud) { if (!cloud && busy) stop() }
    LaunchedEffect(lines, status) { if (lines.isNotEmpty()) scroll.scrollToItem(lines.lastIndex) }

    fun send(continueRound: Boolean = false) {
        if (!active || busy || !enabled) return
        val uri = if (continueRound) null else media
        val text = if (continueRound) "" else draft.trim()
        if (text.isBlank() && uri == null && (!continueRound || lines.isEmpty())) return
        val plan = GroupTurns.plan(text, lines.lastOrNull { it.speaker != "User" }?.speaker, replies, uri != null)
        ideas = false
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val attachment = uri?.let {
                    status = "Preparing attachment…"
                    prepareGroupMedia(context, it, video)
                }
                ensureActive()
                if (!continueRound) {
                    val label = when {
                        uri == null -> ""
                        video -> "[Video frames] "
                        else -> "[Photo] "
                    }
                    append(RoomLine("User", (label + text).trim()))
                    draft = ""
                    media = null
                }
                for ((index, name) in plan.withIndex()) {
                    ensureActive()
                    check(model.cloudChatEnabled.value && prefs.novaEnabled)
                    status = "$name is typing…  ·  ${index + 1}/${plan.size}"
                    val result = speakers.reply(name, lines, model, scene.takeIf { share }, attachment.takeIf { index == 0 }, groupChat = true)
                    ensureActive()
                    check(model.cloudChatEnabled.value && prefs.novaEnabled)
                    append(RoomLine(name, result))
                    if (aloud) {
                        status = "$name is speaking…"
                        check(voice.speak(result, if (name == "Nova") 1.14f else .94f))
                        withTimeoutOrNull(60000L) { voice.voiceState.first { it == VoiceState.IDLE } }
                            ?: error("Playback timed out")
                    }
                    if (GroupTurns.waitForUser(result)) break
                }
                status = ""
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                ensureActive()
                voice.stopSpeaking()
                status = if (media != null) "Couldn’t open that file. Try another." else "Round stopped. Check voice or cloud settings."
            } finally {
                if (job == coroutineContext[Job]) job = null
            }
        }
        job?.start()
    }
    fun dictate() {
        if (busy) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        listening = true
        status = "Opening mic…"
        voice.startListening(
            onMicReady = { status = "Listening…" },
            silenceMs = model.driveSilenceMs.value,
            onResult = { words ->
                if (listening && active) {
                    val full = (draft.trimEnd() + " " + words).trim()
                    draft = full.take(370).trimEnd { it.isHighSurrogate() }
                    status = if (draft == full) "" else "Draft shortened. Review before sending."
                    listening = false
                }
            },
            onEnded = { if (listening) { listening = false; status = "No words captured." } }
        )
    }
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF292334), ink, Color(0xFF141419))))
        .imePadding().testTag("group_room")) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { exit() }, modifier = Modifier.testTag("group_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to Star", tint = Color.White)
            }
            PairMark(28)
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text("Star & Nova", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 18.sp)
                Text("Group · up to $replies " + if (replies == 1) "reply" else "replies", color = mutedInk, fontSize = 12.sp)
            }
            IconToggleButton(checked = aloud, enabled = !busy, onCheckedChange = { aloud = it }) {
                Icon(if (aloud) Icons.Default.VolumeUp else Icons.Default.VolumeOff, "Read replies aloud", tint = if (aloud) gold else mutedInk)
            }
            IconButton(onClick = { settings = true }, enabled = !busy, modifier = Modifier.testTag("group_options")) {
                Icon(Icons.Default.Tune, "Group settings", tint = mutedInk)
            }
        }
        HorizontalDivider(color = Color.White.copy(.09f))
        if (!enabled) {
            Text("To send, turn on cloud chat and enable live Nova in Apartment settings.", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = gold, fontSize = 13.sp)
        }
        if (lines.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                PairMark(64)
                Spacer(Modifier.height(16.dp))
                Text("The apartment", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                Text("You, Star and Nova", color = lilac)
                Spacer(Modifier.height(20.dp))
                Text("Start a conversation or tap a name to ask just one person.", color = mutedInk, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Text("Recent group messages go to Claude and OpenAI. Replies may cost money. Private chats stay separate.",
                    color = mutedInk, textAlign = TextAlign.Center, fontSize = 13.sp, lineHeight = 18.sp)
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = scroll, contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(lines) { Bubble(it) }
            }
        }
        if (status.isNotEmpty()) Text(status, Modifier.padding(horizontal = 16.dp), color = lilac, fontSize = 13.sp)
        if (media != null) {
            Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (video) "Silent frames to Star · Nova gets her reply" else "Photo to Star · Nova gets her reply",
                    Modifier.weight(1f), fontSize = 13.sp, color = mutedInk)
                IconButton(onClick = { media = null }, enabled = !busy) { Icon(Icons.Default.Close, "Remove", tint = gold) }
            }
        }
        if (!busy) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (name in listOf("Star", "Nova")) {
                    SuggestionChip(onClick = {
                        val body = draft.replace(Regex("^@(Starai|Star|Nova)\\b\\s*"), "")
                        if (body.length <= 364) draft = "@$name $body" else status = "Shorten the draft to add a mention."
                    }, label = { Text("@$name", color = if (name == "Star") gold else lilac) })
                }
                if (draft.isBlank()) SuggestionChip(onClick = { ideas = true }, label = { Text("Ideas", color = Color.White) },
                    icon = { Icon(Icons.Default.AutoAwesome, null, tint = gold, modifier = Modifier.size(16.dp)) })
                if (lines.isNotEmpty() && draft.isBlank() && media == null) {
                    SuggestionChip(onClick = { send(true) }, enabled = enabled, label = { Text("Continue", color = gold) })
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            var attach by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { attach = true }, enabled = !busy) { Icon(Icons.Default.Add, "Attach", tint = mutedInk) }
                DropdownMenu(expanded = attach, onDismissRequest = { attach = false }) {
                    DropdownMenuItem(text = { Text("Photo") }, onClick = { attach = false; picker.launch("image/*") })
                    DropdownMenuItem(text = { Text("Video frames") }, onClick = { attach = false; picker.launch("video/*") })
                }
            }
            OutlinedTextField(draft, { if (it.length <= 370) { draft = it; status = "" } else status = "Up to 370 characters per message." },
                Modifier.weight(1f).testTag("group_input"), enabled = !busy, shape = RoundedCornerShape(24.dp),
                placeholder = { Text("Message group", color = mutedInk) }, maxLines = 4,
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                    focusedBorderColor = gold, unfocusedBorderColor = Color(0xFF514B5A), cursorColor = gold))
            Spacer(Modifier.width(6.dp))
            if (busy) {
                FilledIconButton(onClick = { stop() }) { Icon(Icons.Default.Stop, "Stop") }
            } else if (draft.isNotBlank() || media != null) {
                FilledIconButton(onClick = { send() }, enabled = enabled, colors = IconButtonDefaults.filledIconButtonColors(containerColor = gold, contentColor = ink)) {
                    Icon(Icons.Default.ArrowUpward, "Send")
                }
            } else {
                IconButton(onClick = { dictate() }) { Icon(Icons.Default.Mic, "Dictate", tint = gold) }
            }
        }
    }
    if (ideas) AlertDialog(onDismissRequest = { ideas = false }, title = { Text("Reply ideas") }, text = {
        Column {
            Text("Tap to edit before sending.", fontSize = 14.sp)
            GroupTurns.ideas(lines.lastOrNull()).forEach { idea ->
                TextButton(onClick = { draft = idea; ideas = false }) { Text(idea) }
            }
        }
    }, confirmButton = { TextButton(onClick = { ideas = false }) { Text("Close") } })
    if (settings) AlertDialog(onDismissRequest = { settings = false }, title = { Text("Group settings") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Maximum replies per round", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (n in listOf(1, 2, 4)) FilterChip(selected = replies == n, onClick = { replies = n }, label = { Text("$n") })
            }
            Text("Each reply may cost money. One @mention limits a text round to that speaker. Attachments go to Star first.", fontSize = 14.sp)
            if (scene != null) FilterChip(selected = share, onClick = { share = !share },
                label = { Text("Share past event · ${scene.description}") })
            Spacer(Modifier.height(12.dp))
            Text("The last 200 messages stay on this phone. Recent lines can go to Claude and OpenAI. Files aren’t kept in this thread.", fontSize = 14.sp)
            TextButton(onClick = { settings = false; confirm = true }) { Text("Clear group history", color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton(onClick = { settings = false }) { Text("Done") } })
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Clear group history?") },
        text = { Text("This removes the group messages from this phone. Private chats stay untouched.") },
        confirmButton = { TextButton(onClick = {
            thread.clear()
            lines = emptyList()
            status = ""
            share = false
            confirm = false
        }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
}
