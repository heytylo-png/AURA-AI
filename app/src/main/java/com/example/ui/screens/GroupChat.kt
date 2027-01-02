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
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.onFocusChanged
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
internal fun BadgeMark(star: Boolean, size: Int) {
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Bubble(line: RoomLine, faces: Map<String, android.graphics.Bitmap?>,
                   sheet: android.graphics.Bitmap?, beat: StickerBeat?, latest: Boolean, open: () -> Unit) {
    val user = line.speaker == "User"
    val star = line.speaker == "Star"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (user) Arrangement.End else Arrangement.Start) {
        if (!user) {
            MemberFace(line.speaker, 34, faces)
            Spacer(Modifier.width(9.dp))
        }
        Column(Modifier.fillMaxWidth(if (user) .82f else .91f), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
            if (!user) Text(line.speaker, color = groupColor(line.speaker), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Surface(onClick = open, color = when { user -> gold; star -> Color(0xFF302B2A); line.speaker == "Grok" || line.speaker == "Claude" -> Color(0xFF3C2826); else -> Color(0xFF2C263A) },
                shape = RoundedCornerShape(if (user) 18.dp else 4.dp, if (user) 4.dp else 18.dp, 18.dp, 18.dp)) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    if (line.quote.isNotBlank()) Text("↳ " + line.quote, color = if (user) Color(0xFF644417) else mutedInk,
                        fontSize = 13.sp, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    val sticker = beat?.takeIf { sheet != null }
                    if (sticker != null) {
                        StickerTile(requireNotNull(sheet), sticker, "duet_${line.sentAt}", playOnEntry = latest)
                        Spacer(Modifier.height(5.dp))
                        Text("↻  " + sticker.description, fontSize = 12.sp, color = lilac)
                    }
                    val text = sticker?.caption ?: line.words
                    if (text.isNotEmpty()) Text(text, color = if (user) ink else Color(0xFFF8F4FB), fontSize = 16.sp, lineHeight = 23.sp)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 3.dp).clickable(onClickLabel = "React", onClick = open)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 26.dp)) {
                    if (line.sentAt > 0L) Text(GroupTiming.stamp(line.sentAt, "HH:mm"),
                        color = mutedInk, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 4.dp))
                    Icon(Icons.Default.AddReaction, "React to message", Modifier.size(16.dp), tint = mutedInk)
                }
                for ((emoji, names) in GroupReactions.byEmoji(line)) {
                    val mine = "You" in names
                    Text(emoji + " " + names.joinToString(" · "),
                        modifier = Modifier.background(if (mine) Color(0xFF433554) else Color(0xFF312E3C), CircleShape)
                            .border(1.dp, if (mine) lilac else Color(0xFF504759), CircleShape)
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                        color = if (mine) Color.White else groupColor(names.first()),
                        fontSize = 12.sp, lineHeight = 18.sp)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GroupChat(model: AuraViewModel, leave: () -> Unit) {
    val context = LocalContext.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val autoStore = remember { InitiativeStore(context) }
    var initiative by remember { mutableStateOf(autoStore.read()) }
    val interval = initiative.minutes * 60_000L
    val timer = rememberSaveable(initiative.enabled, interval,
        saver = Saver<InitiativeTimer, Long>(save = { it.remaining }, restore = { InitiativeTimer(interval, it) })
    ) { InitiativeTimer(interval) }
    var autoSettings by remember { mutableStateOf(false) }
    var attach by remember { mutableStateOf(false) }
    var inputFocused by remember { mutableStateOf(false) }
    val composing = inputFocused && WindowInsets.isImeVisible
    var autoStatus by remember { mutableStateOf("") }
    val thread = remember { GroupThread(context) }
    val stickerPack = remember { StickerPack(context) }
    var packOpen by rememberSaveable { mutableStateOf(false) }
    var packReady by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var showStickers by remember { mutableStateOf(false) }
    LaunchedEffect(stickerPack) {
        sheet = stickerPack.load()
        showStickers = sheet != null && stickerPack.enabled
        packReady = true
    }
    var lines by remember { mutableStateOf(thread.read()) }
    val stickers = remember(lines,showStickers) {
        if (showStickers) StickerTurns.timeline(lines) else emptyList()
    }
    var members by remember { mutableStateOf(thread.readMembers()) }
    val portraits = remember { Portraits(context) }
    val faces = remember { mutableStateMapOf<String, android.graphics.Bitmap?>().apply {
        GroupMembers.all.forEach { put(it, portraits.read(it)) }
    } }
    var manage by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf<String?>(null) }
    var pinned by remember { mutableStateOf<String?>(null) }
    var shareTiming by remember { mutableStateOf(thread.shareTiming) }
    var away by remember { mutableStateOf<String?>(null) }
    var openFloor by remember { mutableStateOf(thread.openFloor) }
    // Deliberately local to this screen. Never upgrade an existing pacing choice to parallel billing.
    var overlap by remember { mutableStateOf(false) }
    var paced by remember { mutableStateOf(thread.paced) }
    var action by remember { mutableStateOf<RoomLine?>(null) }
    var target by remember { mutableStateOf<RoomLine?>(null) }
    val scene = remember { RecentScene.pending.take(android.os.SystemClock.elapsedRealtime()) }
    var share by remember { mutableStateOf(false) }
    val prefs = remember { ApartmentPrefs(context) }
    val cloud by model.cloudChatEnabled.collectAsState()
    val enabled = members.size >= 2 && cloud && ("Nova" !in members || prefs.novaEnabled)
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
    var roundWarning by remember { mutableStateOf("") }
    var nickname by remember { mutableStateOf(thread.nickname) }
    var memoryScope by remember { mutableStateOf<String?>(null) }
    var memorySeed by remember { mutableStateOf<String?>(null) }
    var editingName by remember { mutableStateOf(false) }
    var nameDraft by remember { mutableStateOf(nickname) }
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
        timer.reset()
        lines = (lines + line.copy(sentAt = System.currentTimeMillis())).takeLast(200)
        thread.save(lines)
        thread.consider(line, members)
        if (line.speaker == "User") autoStore.userSpoke()
    }
    fun memberReaction(who: String, words: String): Boolean {
        val updated = GroupReactions.attach(lines, who, words) ?: return false
        if (updated !== lines) {
            lines = updated
            thread.save(lines)
        }
        return true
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
        val stored = thread.read()
        if (stored != lines) {
            lines = stored
            timer.reset()
        }
        away = thread.returnGap(System.currentTimeMillis())
        active = true
        onPauseOrDispose {
            if (lines.isNotEmpty()) thread.leftAt(System.currentTimeMillis())
            active = false
            stop()
        }
    }
    BackHandler { exit() }
    LaunchedEffect(cloud) { if (!cloud && busy) stop() }
    // Decorating an older bubble should not jump the reader back to the bottom.
    LaunchedEffect(lines.size, lines.lastOrNull()?.sentAt, status) {
        if (lines.isNotEmpty()) scroll.scrollToItem(lines.lastIndex)
    }

    fun send(continueRound: Boolean = false) {
        if (!active || busy || !enabled) return
        val uri = if (continueRound) null else media
        val text = if (continueRound) "" else draft.trim()
        if (text.isBlank() && uri == null && (!continueRound || lines.isEmpty())) return
        val selected = target.takeUnless { continueRound }
        val scheduled = GroupTurns.plan(text, lines.lastOrNull { it.speaker != "User" }?.speaker, replies, uri != null, members, selected?.speaker)
        val participation = GroupParticipation.choose(text, scheduled, openFloor, uri != null || selected != null)
        roundWarning = ""
        val plan = participation.order
        if (plan.isEmpty()) {
            status = "That speaker isn’t in this group. Check Members."
            return
        }
        ideas = false
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val attachment = uri?.let {
                    status = "Preparing attachment…"
                    prepareGroupMedia(context, it, video)
                }
                ensureActive()
                val timing = GroupTiming.context(shareTiming, lines.lastOrNull()?.sentAt ?: 0L, away, System.currentTimeMillis())
                away = null
                if (!continueRound) {
                    val label = when {
                        uri == null -> ""
                        video -> "[Video frames] "
                        else -> "[Photo] "
                    }
                    val quote = selected?.let { ("${it.speaker}: " + it.words).take(84).trimEnd { c -> c.isHighSurrogate() } }.orEmpty()
                    append(RoomLine("User", (label + text).trim(), quote))
                    target = null
                    draft = ""
                    focus.clearFocus()
                    media = null
                }
                var answered = false
                var delivered = 0
                val asked = GroupTurns.addressed(text)
                val eligible = if (openFloor && asked.isEmpty() && uri == null && selected == null) members else plan
                if (OpenRoom.eligible(text, openFloor, overlap, replies,
                        uri != null || selected != null || continueRound || aloud, participation.poll)) {
                    val report = OpenRoom.run(plan, members, nickname,
                        snapshot = { lines },
                        current = { history ->
                            active && model.cloudChatEnabled.value && ("Nova" !in members || prefs.novaEnabled) &&
                                GroupReactions.sameHistory(lines, history) && thread.read() == lines && thread.readMembers() == members
                        },
                        typing = { names ->
                            status = when (names.size) {
                                0 -> ""
                                1 -> names.first() + " is typing…"
                                else -> names.joinToString(" & ") + " are typing…"
                            }
                        },
                        ask = { who, history, mayPass ->
                            speakers.reply(who, history, model, scene.takeIf { share }, groupChat = true,
                                members = members, note = thread.note(who), nickname = nickname,
                                memories = GroupRecall.select(who, history) {
                                    GroupRecall.active(thread.journal(it), history)
                                }, optional = mayPass, timing = timing, stickers = showStickers)
                        },
                        react = ::memberReaction,
                        post = { who, words -> append(RoomLine(who, words)) })
                    ensureActive()
                    if (report.skipped.isNotEmpty()) roundWarning = "Skipped: " + report.skipped.joinToString()
                    status = ""
                    return@launch
                }
                val warning = GroupTurns.runRound(plan, latest = { if (answered && !participation.poll) lines.lastOrNull()?.words else null },
                    eligible = eligible) { index, name ->
                    ensureActive()
                    check(model.cloudChatEnabled.value && ("Nova" !in members || prefs.novaEnabled))
                    val started = android.os.SystemClock.elapsedRealtime()
                    status = if (paced) "$name is typing…" else "$name is typing…  ·  ${index + 1}/${plan.size}"
                    val optional = openFloor && !participation.poll && GroupSocial.optional(name, asked, lines.lastOrNull(), answered)
                    val result = GroupTurns.request {
                        speakers.reply(name, lines, model, scene.takeIf { share }, attachment.takeIf { index == 0 },
                        groupChat = true, members = members, note = thread.note(name), nickname = nickname,
                        memories = GroupRecall.select(name, lines) { GroupRecall.active(thread.journal(it), lines) }, optional = optional, timing = timing, poll = participation.poll,
                        stickers = showStickers && !aloud && uri == null)
                    }
                    ensureActive()
                    check(model.cloudChatEnabled.value && ("Nova" !in members || prefs.novaEnabled))
                    if (!GroupSocial.keep(result, optional, lines.lastOrNull()?.words)) return@runRound false
                    if (paced) {
                        delay(SideConversation.typingLeft(name, result, android.os.SystemClock.elapsedRealtime() - started))
                        ensureActive()
                        if (!active || !model.cloudChatEnabled.value || ("Nova" in members && !prefs.novaEnabled)) return@runRound true
                    }
                    if (!participation.poll && memberReaction(name, result)) {
                        delivered++
                        return@runRound uri == null && asked.isEmpty() && participation.stopAfter(result, nickname, delivered)
                    }
                    append(RoomLine(name, result))
                    answered = true
                    delivered++
                    if (aloud) {
                        status = "$name is speaking…"
                        val played = try {
                            voice.speakGroup(name, result)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) { false }
                        if (!played) {
                            aloud = false
                            roundWarning = "Voice playback failed. Switched to text."
                        }
                    }
                    if (uri == null && asked.isEmpty()) participation.stopAfter(result, nickname, delivered)
                    else GroupTurns.waitForUser(result, nickname)
                }
                ensureActive()
                roundWarning = listOf(roundWarning, warning).filter { it.isNotBlank() }.joinToString(" ")
                status = ""
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                ensureActive()
                voice.stopSpeaking()
                status = if (media != null) "Couldn’t open that file. Try another." else if (!model.cloudChatEnabled.value) "Cloud chat is off." else if ("Nova" in members && !prefs.novaEnabled) "Nova is disabled." else "Round interrupted. Check the last message before continuing."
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
    val visible = initiative.enabled && active && !attach && !packOpen && !settings && !autoSettings && !manage &&
        profile == null && action == null && !confirm && !ideas && memoryScope == null && !editingName
    val blocked = when {
        busy -> "Conversation in progress"
        !enabled -> "Check group and cloud settings"
        composing || draft.isNotEmpty() -> "Paused while composing"
        media != null || target != null -> "Finish or cancel your reply"
        scroll.isScrollInProgress || scroll.canScrollForward -> "Scroll to the latest message"
        status.isNotEmpty() -> "Paused · see chat status"
        else -> null
    }
    LaunchedEffect(visible, blocked, initiative, members, lines) {
        autoStatus = ""
        if (!visible || blocked != null) return@LaunchedEffect
        val first = initiative.opener(members, lines, autoStore.previous)
        while (true) {
            val now = java.util.Calendar.getInstance()
            val reason = initiative.pauseReason(now.get(java.util.Calendar.HOUR_OF_DAY),
                autoStore.used(now), autoStore.waiting, first != null)
            if (reason != null || first == null) {
                autoStatus = reason ?: "Waiting for a new group topic"
                timer.reset()
                delay(5000)
                continue
            }
            if (voice.voiceState.first() != VoiceState.IDLE) {
                autoStatus = "Paused for voice · ${timer.label()} left"
                delay(1000)
                continue
            }
            if (timer.remaining > 0L) {
                autoStatus = initiative.countdown(((timer.remaining + 999L) / 1000L).toInt())
                timer.tick({ android.os.SystemClock.elapsedRealtime() }) { delay(it) }
                continue
            }
            if (!active || packOpen || settings || autoSettings || manage || attach || action != null || target != null ||
                ideas || confirm || scroll.isScrollInProgress || scroll.canScrollForward || job != null ||
                listening || composing || draft.isNotEmpty() || media != null || !model.cloudChatEnabled.value ||
                ("Nova" in members && !prefs.novaEnabled) || !autoStore.reserve(first, false)) {
                autoStatus = "Paused · check group settings"
                timer.reset()
                delay(1000)
                continue
            }
            timer.reset()
            job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val timing = GroupTiming.context(shareTiming, lines.lastOrNull()?.sentAt ?: 0L, away, System.currentTimeMillis())
                    away = null
                    var name: String = first
                    for (turn in 0..1) {
                        ensureActive()
                        if (!active || !model.cloudChatEnabled.value || ("Nova" in members && !prefs.novaEnabled)) break
                        if (turn == 1 && !autoStore.reserve(name, true)) break
                        val started = android.os.SystemClock.elapsedRealtime()
                        status = if (paced) "$name is typing…" else "$name is typing…  ·  Initiative"
                        val answer = speakers.reply(name, lines, model, scene.takeIf { share },
                            groupChat = true, members = members, note = thread.note(name), nickname = nickname,
                            memories = GroupRecall.select(name, lines) { GroupRecall.active(thread.journal(it), lines) }, initiate = turn == 0, timing = timing, stickers = showStickers)
                        ensureActive()
                        if (!active || !model.cloudChatEnabled.value) break
                        if (paced) {
                            delay(SideConversation.typingLeft(name, answer, android.os.SystemClock.elapsedRealtime() - started))
                            ensureActive()
                            if (!active || !model.cloudChatEnabled.value || ("Nova" in members && !prefs.novaEnabled)) break
                        }
                        if (memberReaction(name, answer)) break
                        append(RoomLine(name, answer))
                        if (turn == 1 || GroupTurns.waitForUser(answer, nickname)) break
                        name = initiative.answer(answer, first, members, replies) ?: break
                        delay(900)
                    }
                    status = ""
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: GrokUnavailable) {
                    ensureActive()
                    status = "Grok skipped. " + failure.message.orEmpty()
                } catch (_: Exception) {
                    ensureActive()
                    status = "Automatic chat paused. Send a message to resume."
                } finally {
                    if (job == coroutineContext[Job]) job = null
                }
            }
            job?.start()
            break
        }
    }
    if (autoSettings) {
        fun closeAuto() { autoSettings = false; settings = true }
        InitiativeSettings(initiative, autoStore.used(), { closeAuto() }) {
            autoStore.save(it)
            initiative = it
            closeAuto()
        }
        return
    }
    memoryScope?.let { scopeName ->
        GroupMemoryScreen(thread, scopeName, memorySeed) {
            settings = memorySeed == null
            memoryScope = null
            memorySeed = null
        }
        return
    }
    if (editingName) {
        fun closeName() { editingName = false; settings = true }
        BackHandler { closeName() }
        Column(Modifier.fillMaxSize().background(ink).imePadding()
            .verticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Your group name", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text("Optional. Sent with group messages to each speaker’s provider. Clear it to stop sharing.",
                color = mutedInk, fontSize = 14.sp)
            OutlinedTextField(nameDraft, { value ->
                if (value.length <= 24 && value.all { it.isLetterOrDigit() || it in " '-." }) nameDraft = value
            }, Modifier.fillMaxWidth().testTag("group_nickname"), singleLine = true,
                placeholder = { Text("Preferred name", color = mutedInk) },
                supportingText = { Text("${nameDraft.length}/24", color = mutedInk) },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                    focusedBorderColor = gold, unfocusedBorderColor = mutedInk, cursorColor = gold))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { closeName() }) { Text("Cancel", color = lilac) }
                Button(onClick = {
                    nickname = nameDraft.trim()
                    thread.nickname = nickname
                    closeName()
                }, colors = ButtonDefaults.buttonColors(containerColor = gold, contentColor = ink)) { Text("Save name") }
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF292334), ink, Color(0xFF141419))))
        .imePadding().testTag("group_room")) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { exit() }, modifier = Modifier.testTag("group_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to Star", tint = Color.White)
            }
            Box(Modifier.clickable(enabled = !busy, onClickLabel = "Members") { manage = true }
                .padding(vertical = 10.dp).testTag("group_members")) { GroupFaces(members, 26, faces) }
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(if (members.size == 2) members.joinToString(" & ") else "Apartment", maxLines = 1, fontWeight = FontWeight.Bold, color = Color.White, fontSize = 18.sp)
                Text("Group · up to $replies " + if (replies == 1) "reply" else "replies", color = mutedInk, fontSize = 12.sp)
            }
            IconToggleButton(checked = aloud, enabled = !busy, onCheckedChange = { aloud = it }) {
                Icon(if (aloud) Icons.Default.VolumeUp else Icons.Default.VolumeOff, "Read replies aloud", tint = if (aloud) gold else mutedInk)
            }
            IconButton(onClick = { nameDraft = nickname; settings = true }, enabled = !busy, modifier = Modifier.testTag("group_options")) {
                Icon(Icons.Default.Tune, "Group settings", tint = mutedInk)
            }
        }
        HorizontalDivider(color = Color.White.copy(.09f))
        if (initiative.enabled && !busy) {
            val paused = if (blocked != null && timer.remaining in 1L until interval)
                "$blocked · ${timer.label()} left" else blocked
            Text("Initiative · " + (paused ?: autoStatus.ifBlank { "Checking…" }),
                Modifier.fillMaxWidth().testTag("initiative_status").clickable {
                    autoSettings = true
                }.padding(horizontal = 16.dp, vertical = 10.dp), color = lilac, fontSize = 13.sp)
        }
        if (!enabled) {
            Text(if (members.size < 2) "Tap the avatar above to choose another member." else "Enable cloud chat and, for Nova, live Nova in Apartment settings.", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = gold, fontSize = 13.sp)
        }
        if (lines.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                GroupFaces(members, 64, faces)
                Spacer(Modifier.height(16.dp))
                Text("The apartment", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                Text("You · " + members.joinToString(" · "), color = lilac)
                Spacer(Modifier.height(20.dp))
                Text("Start a conversation or tap a name to ask just one person.", color = mutedInk, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Text("Members receive recent lines via Anthropic, OpenAI or xAI. Replies may cost money. Private chats stay separate.",
                    color = mutedInk, textAlign = TextAlign.Center, fontSize = 13.sp, lineHeight = 18.sp)
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = scroll, contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(lines.size) { index ->
                    val line = lines[index]
                    val date = GroupTiming.stamp(line.sentAt, "EEE, MMM d, yyyy")
                    if (date.isNotEmpty() && (index == 0 || date != GroupTiming.stamp(lines[index - 1].sentAt, "EEE, MMM d, yyyy"))) {
                        Text(date, Modifier.fillMaxWidth().padding(bottom = 8.dp), textAlign = TextAlign.Center,
                            fontSize = 12.sp, color = mutedInk)
                    }
                    Bubble(line, faces, sheet, stickers.getOrNull(index), index == lines.lastIndex) { action = line }
                }
            }
        }
        if (target == null && lines.any { it.revisit }) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                lines.forEachIndexed { index, line ->
                    if (line.revisit) InputChip(selected = false, enabled = !busy, onClick = { target = line },
                        modifier = Modifier.testTag("revisit_$index"),
                        label = { Text("Revisit · " + line.words, Modifier.widthIn(max = 216.dp), color = gold,
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                        trailingIcon = {
                            IconButton(enabled = !busy, onClick = {
                                lines = lines.toMutableList().apply { set(index, line.copy(revisit = false)) }
                                thread.save(lines)
                            }) { Icon(Icons.Default.Close, "Remove reminder", tint = mutedInk) }
                        })
                }
            }
        }
        target?.let { line ->
            Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("↳ ${line.speaker} · ${line.words}", Modifier.weight(1f), color = lilac, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                IconButton(onClick = { target = null }, enabled = !busy) { Icon(Icons.Default.Close, "Cancel reply", tint = mutedInk) }
            }
        }
        if (status.isEmpty() && roundWarning.isNotEmpty()) Text(roundWarning, Modifier.padding(horizontal = 16.dp), color = lilac, fontSize = 13.sp)
        if (status.isNotEmpty()) Text(status, Modifier.padding(horizontal = 16.dp), color = lilac, fontSize = 13.sp)
        if (media != null) {
            Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (video) "Silent frames to Star · others get text" else "Photo to Star · others get text",
                    Modifier.weight(1f), fontSize = 13.sp, color = mutedInk)
                IconButton(onClick = { media = null }, enabled = !busy) { Icon(Icons.Default.Close, "Remove", tint = gold) }
            }
        }
        if (!busy) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showStickers) SuggestionChip(onClick = { packOpen = true },
                    modifier = Modifier.testTag("duet_shortcut"), label = { Text("Stickers", color = lilac) })
                for (name in members) {
                    SuggestionChip(onClick = {
                        val body = draft.replace(Regex("^@(Starai|Star|Nova|Grok)\\b\\s*"), "")
                        if (body.length + name.length + 2 <= 370) draft = "@$name $body" else status = "Shorten the draft to add a mention."
                    }, label = { Text("@$name", color = groupColor(name)) })
                }
                if (draft.isBlank()) SuggestionChip(onClick = { ideas = true }, label = { Text("Ideas", color = Color.White) },
                    icon = { Icon(Icons.Default.AutoAwesome, null, tint = gold, modifier = Modifier.size(16.dp)) })
                if (lines.isNotEmpty() && draft.isBlank() && media == null && target == null) {
                    SuggestionChip(onClick = { send(true) }, enabled = enabled, label = { Text("Continue", color = gold) })
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                IconButton(onClick = { attach = true }, enabled = !busy && "Star" in members) { Icon(Icons.Default.Add, "Attach", tint = mutedInk) }
                DropdownMenu(expanded = attach, onDismissRequest = { attach = false }) {
                    DropdownMenuItem(text = { Text("Photo") }, onClick = { attach = false; picker.launch("image/*") })
                    DropdownMenuItem(text = { Text("Video frames") }, onClick = { attach = false; picker.launch("video/*") })
                }
            }
            OutlinedTextField(draft, {
                if (it.length <= 370) {
                    if (job != null && it != draft) stop()
                    draft = it
                    status = ""
                } else status = "Up to 370 characters per message."
            },
                Modifier.weight(1f).onFocusChanged { inputFocused = it.isFocused }.testTag("group_input"), enabled = !listening && (!busy || (media == null && draft.isEmpty())), shape = RoundedCornerShape(24.dp),
                placeholder = { Text(if (busy && !listening && media == null) "Type to interrupt" else "Message group", color = mutedInk) }, maxLines = 4,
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
    if (packOpen && packReady) StickerSettings(stickerPack, sheet, showStickers, members,
        canDraft = draft.isBlank() && media == null && target == null && !busy,
        updated = { bitmap, enabled -> sheet = bitmap; showStickers = enabled },
        draft = { draft = it; packOpen = false }, close = { packOpen = false })
    if (ideas) AlertDialog(onDismissRequest = { ideas = false }, title = { Text("Reply ideas") }, text = {
        Column {
            Text("Tap to edit before sending.", fontSize = 14.sp)
            GroupTurns.ideas(lines.lastOrNull(), members).forEach { idea ->
                TextButton(onClick = { draft = idea; ideas = false }) { Text(idea) }
            }
        }
    }, confirmButton = { TextButton(onClick = { ideas = false }) { Text("Close") } })
    if (settings) AlertDialog(onDismissRequest = { settings = false }, title = { Text("Group settings") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            TextButton(onClick = { settings = false; autoSettings = true },
                modifier = Modifier.testTag("initiative_options")) {
                Text(if (initiative.enabled) "Initiative · On" else "Initiative · Off")
            }
            TextButton(onClick = { settings = false; packOpen = true },
                modifier = Modifier.testTag("duet_settings")) {
                Text(if (showStickers) "Sticker duets · On" else "Sticker duets")
            }
            TextButton(onClick = { settings = false; memoryScope = GroupRecall.shared },
                modifier = Modifier.testTag("group_memories")) {
                val count = thread.suggestions().size
                Text(if (count == 0) "Group memories" else "Group memories · $count to review")
            }
            TextButton(onClick = { settings = false; manage = true }) { Text("Members, photos & profile notes") }
            TextButton(onClick = { nameDraft = nickname; settings = false; editingName = true },
                modifier = Modifier.testTag("edit_group_name")) {
                Text(if (nickname.isBlank()) "Set your group name" else "Your group name · $nickname")
            }
            Text("Maximum replies per round", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (n in listOf(1, 2, 4)) FilterChip(selected = replies == n, onClick = { replies = n; if (n != 4) overlap = false }, label = { Text("$n") })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Open floor", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Switch(checked = openFloor, modifier = Modifier.testTag("open_floor"), onCheckedChange = {
                    openFloor = it
                    thread.openFloor = it
                    if (!it) overlap = false
                })
            }
            Text("Topic helps choose who starts. Group questions invite one answer each within your limit. Members can pass, which may still cost a request.", fontSize = 13.sp)
            if (openFloor && replies == 4) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Overlapping replies", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    Switch(checked = overlap, modifier = Modifier.testTag("room_overlap"),
                        onCheckedChange = { overlap = it })
                }
                Text("For this session, two members can start typing together. The second can revise or pass. Up to 4 requests per round, including canceled drafts that may still cost money. Plain group texts only.",
                    fontSize = 14.sp)
            } else Text("For overlapping replies, choose 4 and turn on Open floor.", fontSize = 13.sp)
            Text("Rounds can end early. Each reply may cost money. One @mention limits a text round to that speaker. Attachments go to Star first.", fontSize = 14.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Share chat timing", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Switch(checked = shareTiming, modifier = Modifier.testTag("share_timing"), onCheckedChange = {
                    shareTiming = it
                    thread.shareTiming = it
                })
            }
            Text("Include local date, time and gaps between visits and messages with group replies, including Initiative. No location is sent.", fontSize = 13.sp)
            if (scene != null) FilterChip(selected = share, onClick = { share = !share },
                label = { Text("Share past event · ${scene.description}") })
            Spacer(Modifier.height(12.dp))
            Text("The last 200 messages stay on this phone. Recent lines can go to Anthropic, OpenAI or xAI. Files aren’t kept in this thread.", fontSize = 14.sp)
            TextButton(onClick = { settings = false; confirm = true }) { Text("Clear group history", color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton(onClick = { settings = false }) { Text("Done") } })
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Clear group history?") },
        text = { Text("This removes group messages, reactions and profile notes and all saved and suggested group memories from this phone. Initiative turns off. Private chats stay untouched.") },
        confirmButton = { TextButton(onClick = {
            thread.clear()
            overlap = false
            away = null
            initiative = initiative.copy(enabled = false, background = false, notifyReply = false, awayRequests = 1)
            autoStore.save(initiative)
            lines = emptyList()
            target = null
            status = ""
            share = false
            confirm = false
        }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
    action?.let { selected ->
        val i = GroupReactions.locate(lines, selected)
        if (i < 0) {
            LaunchedEffect(selected) { action = null }
            return@let
        }
        val line = lines[i]
        LineActions(line, members, reactionsOnly = busy, react = { emoji ->
            // Always merge onto the current row. A member may have reacted while the picker was open.
            val index = GroupReactions.locate(lines, selected)
            if (index >= 0) {
                lines = lines.toMutableList().apply { set(index, get(index).copy(reaction = emoji)) }
                thread.save(lines)
            }
            action = null
        }, reply = { target = line; action = null }, revisit = {
            lines = lines.toMutableList().apply { set(i, line.copy(revisit = !line.revisit)) }
            thread.save(lines)
            action = null
        }, pin = { name ->
            val author = if (line.speaker == "User") nickname.ifBlank { "Me" } else line.speaker
            memorySeed = "$author: ${line.words}"
            memoryScope = name
            action = null
        }, close = { action = null })
    }
    if (manage) AlertDialog(onDismissRequest = { manage = false }, title = { Text("Members") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Tap a name for photos and memory. Keep at least two speakers.", fontSize = 14.sp)
            GroupMembers.all.forEach { name ->
                val included = name in members
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clickable { pinned = null; profile = name }.padding(vertical = 12.dp)
                        .testTag("profile_$name"), verticalAlignment = Alignment.CenterVertically) {
                        MemberFace(name, 36, faces)
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(name, fontWeight = FontWeight.Bold)
                            Text(when (name) { "Nova" -> "OpenAI"; "Grok" -> "xAI"; else -> "Anthropic" }, fontSize = 12.sp)
                        }
                    }
                    Switch(checked = included, enabled = !included || members.size > 2,
                        modifier = Modifier.testTag("include_$name"), onCheckedChange = { add ->
                            members = GroupMembers.all.filter { if (it == name) add else it in members }
                            thread.members(members)
                            if ("Star" !in members) media = null
                        })
                }
            }
            Text("Enabling Grok shares recent group messages with xAI on its turns. API charges may apply. Only Star views attachments. Tap a bubble to react, reply or save a note.", fontSize = 13.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Character pacing", Modifier.weight(1f))
                Switch(checked = paced, onCheckedChange = { paced = it; thread.paced = it })
            }
            Text("Typing time follows each reply’s length. Time already spent waiting counts.", fontSize = 13.sp)
        }
    }, confirmButton = { TextButton(onClick = { manage = false }) { Text("Done") } })
    profile?.let { who ->
        ProfileDialog(who, thread, portraits, faces, pinned, { faces[who] = it }) {
            pinned = null
            profile = null
        }
    }
}
