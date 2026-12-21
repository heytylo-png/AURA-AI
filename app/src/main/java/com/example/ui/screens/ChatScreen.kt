package com.example.ui.screens

import com.example.ui.theme.StarAmber
import com.example.ui.theme.auraBackground
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.ui.text.style.TextOverflow
import com.example.ui.components.ChatSessionsDrawerContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import com.example.ui.listeningHalo
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.core.content.ContextCompat
import com.example.ai.HybridRoutingMode
import com.example.data.model.AiModelUsed
import com.example.data.model.ChatMessageEntity
import com.example.data.model.attachmentNames
import com.example.data.model.Sender
import com.example.ui.components.ActionProposalCard
import com.example.ui.components.AiTypingIndicator
import com.example.ui.components.ModelBadge
import com.example.ui.components.MarkdownRenderer
import com.example.ui.components.MarkdownText
import com.example.ui.components.MessageNotice
import com.example.ui.components.NoticeBox
import com.example.ui.components.ThinkingRow
import com.example.ui.components.VoiceOrb
import com.example.viewmodel.AuraViewModel
import com.example.ui.components.HeaderMascot
import com.example.ui.components.TypingPulse
import com.example.ui.components.memoryLabel
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import com.example.voice.VoiceState
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(
    viewModel: AuraViewModel,
    docked: Boolean = false,
    onAttention: (com.example.rig.StarAttention) -> Unit = {},
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val identity by viewModel.identity.collectAsState()
    val messages by viewModel.chatMessages.collectAsState()
    val anyReplyInProgress by viewModel.isGenerating.collectAsState()
    val summaryOffer by viewModel.summaryOffer.collectAsState()
    val generatingSessionId by viewModel.generatingSessionId.collectAsState()
    val currentStreamingText by viewModel.currentStreamingText.collectAsState()
    val streamingActivity by viewModel.streamingActivity.collectAsState()
    val expressionStickers by viewModel.expressionStickerFiles.collectAsState()
    val streamingModelUsed by viewModel.streamingModelUsed.collectAsState()
    val voiceState by viewModel.voiceState.collectAsState()
    val sharedProjectIds by viewModel.sharedProjectIds.collectAsState()
    val activeProject by viewModel.activeProject.collectAsState()
    val routingMode by viewModel.routingMode.collectAsState()
    val taskActions by viewModel.allTaskActions.collectAsState()
    val actionsById = remember(taskActions) { taskActions.associateBy { it.id } }
    val projectsForCards by viewModel.allProjects.collectAsState()
    val actionFailures by viewModel.actionFailures.collectAsState()
    val recentSessions by viewModel.recentSessions.collectAsState()
    val activeSession by viewModel.activeSession.collectAsState()
    val mediaStatus by viewModel.mediaStatus.collectAsState()
    val videoToConfirm by viewModel.videoToConfirm.collectAsState()

    // Claude suggested a video: it's made only if the user confirms, because videos cost much more.
    videoToConfirm?.let { pending ->
        AlertDialog(
            onDismissRequest = { viewModel.declineVideo() },
            title = { Text("Create this video?") },
            text = {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(
                        text = "A ${pending.request.seconds}-second ${pending.request.shape} video, made by OpenAI from Claude's description:\n\n" +
                            "\u201c${pending.request.prompt}\u201d\n\n" +
                            "Videos cost much more than images (roughly 10 cents per second of video) and take a few minutes. " +
                            "The description goes to OpenAI.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmVideo() }, modifier = Modifier.testTag("confirm_video")) { Text("Create video") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.declineVideo() }, modifier = Modifier.testTag("decline_video")) { Text("Not now") }
            },
            modifier = Modifier.testTag("video_confirm_dialog")
        )
    }
    // A reply being written shows only in the chat it belongs to.
    val isGenerating = anyReplyInProgress && (generatingSessionId == null || generatingSessionId == activeSession?.id)
    val replyingElsewhere = anyReplyInProgress && !isGenerating
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    var inputText by remember { mutableStateOf("") }
    val typingScope = rememberCoroutineScope()
    val typing = remember(activeSession?.id) { TypingPulse(typingScope) }
    androidx.compose.runtime.DisposableEffect(typing) {
        onDispose { typing.stop() }
    }
    val attention = com.example.rig.StarAttention.from(
        voiceState != VoiceState.IDLE, isGenerating, !currentStreamingText.isNullOrBlank(), typing.active
    )
    androidx.compose.runtime.LaunchedEffect(attention) { onAttention(attention) }
    val memoryNotice = memoryLabel(viewModel.memoryCues, activeSession?.id)
    var showClearChatDialog by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()

    val totalItemCount = messages.size + (if (isGenerating) 1 else 0) + (if (isGenerating && streamingActivity != null) 1 else 0)
    val lastItemIndex = (totalItemCount - 1).coerceAtLeast(0)

    val isAtBottom by remember { derivedStateOf { !listState.canScrollForward } }
    val dragging by listState.interactionSource.collectIsDraggedAsState()
    var followTail by remember(activeSession?.id, activeProject?.id) { mutableStateOf(true) }

    // Voice fills the box as you speak; the user reviews it and taps send (audit SEC-13).
    fun startVoiceInput() {
        typing.stop()
        viewModel.voiceManager.startListening(
            onResult = { spoken -> inputText = spoken },
            onPartial = { partial -> inputText = partial },
            onError = { reason -> viewModel.voiceNotice(reason) }
        )
    }

    // Images and a video picked to send with the next message (prepared on the phone), in the order picked.
    var pendingImages by remember { mutableStateOf<List<com.example.data.model.ChatImages.Prepared>>(emptyList()) }
    var pendingVideo by remember { mutableStateOf<com.example.data.model.ChatVideos.Prepared?>(null) }
    // "Include sound": the video's sound goes to the OpenAI listener when it's sent. On for each new video.
    var includeVideoSound by remember(pendingVideo) { mutableStateOf(true) }
    var preparingImage by remember { mutableStateOf(false) }
    val roomForImages = com.example.data.model.Attachments.MAX_PICTURES - pendingImages.size
    val roomForVideo = pendingVideo == null
    var attachMenu by remember { mutableStateOf(false) }
    // An audio clip (or Starai's voice sample) already described by the listener, waiting to be sent.
    var pendingAudio by remember { mutableStateOf<com.example.data.model.ChatAudio.Heard?>(null) }
    var listening by remember { mutableStateOf(false) }
    // "clip" or "voice": the off-phone notice being shown before anything is sent.
    var audioConfirm by remember { mutableStateOf<String?>(null) }
    val cloudChatOn by viewModel.cloudChatEnabled.collectAsState()
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            listening = true
            coroutineScope.launch {
                viewModel.listenToAudio(uri)
                    .onSuccess { pendingAudio = it }
                    .onFailure { viewModel.voiceNotice(it.message ?: "The listener couldn't hear that.") }
                listening = false
            }
        }
    }
    audioConfirm?.let { kind ->
        AlertDialog(
            onDismissRequest = { audioConfirm = null },
            title = { Text(if (kind == "voice") "Let ${identity.name} hear her voice?" else "Send a clip to the listener?") },
            text = {
                Text(
                    if (kind == "voice") "${identity.name} can't hear audio. Aura's relay has ElevenLabs read a short line in her voice, " +
                        "then sends that sample to an OpenAI audio model, which describes how it sounds. ${identity.name} gets only that " +
                        "description and the voice's ElevenLabs labels, and gives her view of it."
                    else com.example.data.model.ChatAudio.OFF_PHONE_NOTICE.replace("Starai", identity.name) +
                        " Clips can be up to ${com.example.data.model.ChatAudio.MAX_SECONDS} seconds."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        audioConfirm = null
                        if (kind == "voice") {
                            listening = true
                            coroutineScope.launch {
                                viewModel.listenToOwnVoice()
                                    .onSuccess { pendingAudio = it }
                                    .onFailure { viewModel.voiceNotice(it.message ?: "The listener couldn't hear that.") }
                                listening = false
                            }
                        } else {
                            pickAudio.launch("audio/*")
                        }
                    },
                    modifier = Modifier.testTag("confirm_send_audio")
                ) { Text(if (kind == "voice") "Send to listener" else "Choose a clip") }
            },
            dismissButton = { TextButton(onClick = { audioConfirm = null }) { Text("Cancel") } }
        )
    }
    // The library: opened from the header to browse, or from the attach menu to pick something to send.
    var libraryOpen by remember { mutableStateOf(false) }
    var libraryPicking by remember { mutableStateOf(false) }
    val libraryItems by viewModel.library.collectAsState()
    val libraryFolders by viewModel.libraryFolders.collectAsState()
    if (libraryOpen || libraryPicking) {
        com.example.ui.components.MediaLibraryScreen(
            items = libraryItems,
            onDismiss = { libraryOpen = false; libraryPicking = false },
            onUpdate = viewModel::updateLibraryItem,
            onDelete = viewModel::deleteLibraryItem,
            folders = libraryFolders,
            onCreateFolder = viewModel::createLibraryFolder,
            onRenameFolder = viewModel::renameLibraryFolder,
            onDeleteFolder = viewModel::deleteLibraryFolder,
            onMove = viewModel::moveLibraryItem,
            onPick = if (libraryPicking) { item ->
                libraryPicking = false
                when {
                    item.isVideo && pendingVideo != null -> viewModel.voiceNotice("One message can have one video.")
                    !item.isVideo && pendingImages.size >= com.example.data.model.Attachments.MAX_PICTURES ->
                        viewModel.voiceNotice("One message can have up to ${com.example.data.model.Attachments.MAX_PICTURES} images.")
                    else -> {
                        preparingImage = true
                        coroutineScope.launch {
                            viewModel.prepareFromLibrary(item)
                                .onSuccess { prepared ->
                                    when (prepared) {
                                        is com.example.data.model.ChatImages.Prepared -> pendingImages = pendingImages + prepared
                                        is com.example.data.model.ChatVideos.Prepared -> pendingVideo = prepared
                                    }
                                }
                                .onFailure { viewModel.voiceNotice(it.message ?: "Couldn't use that.") }
                            preparingImage = false
                        }
                    }
                }
            } else null
        )
    }
    // Android's photo picker: shows only what the user picks, so Aura needs no storage permission.
    // It allows picking several at once; the limit is given when it opens.
    val pickMedia = rememberLauncherForActivityResult(PickMediaUpTo()) { uris ->
        if (uris.isNotEmpty()) {
            preparingImage = true
            coroutineScope.launch {
                val notices = mutableListOf<String>()
                var leftOut = 0
                for (uri in uris) {
                    if (viewModel.isVideo(uri)) {
                        if (pendingVideo != null) { leftOut++; continue }
                        viewModel.prepareVideo(uri)
                            .onSuccess { pendingVideo = it }
                            .onFailure { notices += it.message ?: "The video couldn't be read." }
                    } else {
                        if (pendingImages.size >= com.example.data.model.Attachments.MAX_PICTURES) { leftOut++; continue }
                        viewModel.prepareImage(uri)
                            .onSuccess { pendingImages = pendingImages + it }
                            .onFailure { notices += it.message ?: "An image couldn't be read." }
                    }
                }
                when {
                    notices.size == 1 -> viewModel.voiceNotice(notices.first())
                    notices.size > 1 -> viewModel.voiceNotice("${notices.size} of the files couldn't be read.")
                    leftOut > 0 -> viewModel.voiceNotice(
                        "One message can have up to ${com.example.data.model.Attachments.MAX_PICTURES} images and one video; the rest were left out."
                    )
                }
                preparingImage = false
            }
        }
    }

    // Audio recording permission launcher
    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            // Voice fills the box; the user reviews it and taps send (audit SEC-13).
            startVoiceInput()
        }
    }

    // A suggestion from Star's closet: fill the box (the user still decides whether to send it).
    val chatDraft by viewModel.chatDraft.collectAsState()
    LaunchedEffect(chatDraft) {
        chatDraft?.let { draft ->
            typing.stop()
            inputText = draft
            viewModel.consumeChatDraft()
        }
    }

    // A drag pauses following immediately. Returning to the end or sending resumes it.
    LaunchedEffect(dragging, isAtBottom) {
        if (dragging) followTail = false else if (isAtBottom) followTail = true
    }
    LaunchedEffect(messages.lastOrNull()?.id) {
        if (messages.lastOrNull()?.sender == Sender.USER) followTail = true
    }
    LaunchedEffect(listState, followTail, dragging, activeSession?.id, activeProject?.id) {
        if (!followTail || dragging) return@LaunchedEffect
        // Follow layout changes rather than restarting a scroll on every token.
        snapshotFlow {
            val info = listState.layoutInfo
            Triple(info.totalItemsCount, info.viewportEndOffset, info.visibleItemsInfo.lastOrNull()?.let { it.index to it.size })
        }.collectLatest { (count, _, _) ->
            if (count > 0 && listState.canScrollForward) {
                val tail = listState.layoutInfo.visibleItemsInfo.lastOrNull()
                if (tail?.index != count - 1) {
                    listState.scrollToItem(count - 1)
                } else {
                    val layout = listState.layoutInfo
                    val overflow = tail.offset + tail.size + layout.afterContentPadding - layout.viewportEndOffset
                    if (overflow > 0) listState.scrollBy(overflow.toFloat())
                }
            }
        }
    }

    if (showClearChatDialog) {
        AlertDialog(
            onDismissRequest = { showClearChatDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.DeleteSweep,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(28.dp)
                )
            },
            title = {
                Text(
                    text = if (activeProject != null) "Clear Project Chat?" else "Clear Conversation?",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = if (activeProject != null) {
                        "Are you sure you want to permanently delete all messages for project \"${activeProject?.title}\" from the Room database? This cannot be undone."
                    } else {
                        "Are you sure you want to permanently delete all messages in this conversation from the Room database? This cannot be undone."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearCurrentChat()
                        showClearChatDialog = false
                        coroutineScope.launch {
                            val scopeName = activeProject?.title ?: "Conversation"
                            snackbarHostState.showSnackbar("$scopeName messages cleared from Room database")
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier.testTag("confirm_clear_chat_button")
                ) {
                    Text("Clear Chat", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearChatDialog = false },
                    modifier = Modifier.testTag("cancel_clear_chat_button")
                ) {
                    Text("Cancel")
                }
            },
            modifier = Modifier.testTag("clear_chat_dialog")
        )
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier.widthIn(max = 320.dp),
                drawerContainerColor = MaterialTheme.colorScheme.surface
            ) {
                ChatSessionsDrawerContent(
                    recentSessions = recentSessions,
                    activeSessionId = activeSession?.id,
                    onSelectSession = { session ->
                        viewModel.selectSession(session)
                        coroutineScope.launch { drawerState.close() }
                    },
                    onNewChat = {
                        viewModel.startNewChatSession()
                        coroutineScope.launch { drawerState.close() }
                    },
                    onDeleteSession = { session ->
                        viewModel.deleteChatSession(session)
                    },
                    onCloseDrawer = {
                        coroutineScope.launch { drawerState.close() }
                    },
                    onOpenSettings = {
                        viewModel.setShowSettings(true)
                        coroutineScope.launch { drawerState.close() }
                    }
                )
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (docked) Modifier.background(MaterialTheme.colorScheme.background.copy(alpha = 0.93f))
                    else Modifier.auraBackground()
                )
        ) {
            // Top Header
            ChatTopHeader(
                aiName = identity.name,
                archetype = identity.archetype.title,
                routingMode = routingMode,
                onSelectRoutingMode = { viewModel.setRoutingMode(it) },
                activeProjectName = activeProject?.title,
                projectShared = activeProject?.let { it.id in sharedProjectIds } ?: false,
                activeSessionTitle = activeSession?.title,
                hasMessages = messages.isNotEmpty() || currentStreamingText != null,
                onExitProjectContext = { viewModel.setActiveProject(null) },
                onClearChat = { showClearChatDialog = true },
                onSummarizeChat = { viewModel.summarizeChat() },
                onOpenSettings = { viewModel.setShowSettings(true) },
                onOpenLibrary = { libraryOpen = true },
                onStartDrive = { viewModel.startDrive() },
                typing = typing.active && !isGenerating && voiceState == VoiceState.IDLE,
                memoryNotice = memoryNotice,
                mascotMood = viewModel.staraiMood.collectAsState().value.takeIf { viewModel.mascotEnabled.collectAsState().value },
                onOpenDrawer = {
                    coroutineScope.launch { drawerState.open() }
                }
            )

        // Chat Message List
        Box(modifier = Modifier.weight(1f)) {
            if (messages.isEmpty() && currentStreamingText == null) {
                EmptyChatWelcome(
                    aiName = identity.name,
                    archetype = identity.archetype.title,
                    values = identity.coreValues,
                    onSuggestionClick = { suggestion ->
                        viewModel.sendMessage(suggestion)
                    }
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(messages, key = { it.id }) { message ->
                        ChatMessageItem(
                            message = message,
                            modifier = Modifier.animateItem(fadeInSpec = tween(160), placementSpec = null, fadeOutSpec = null),
                            proposedAction = message.proposedActionId?.let { actionsById[it] },
                            onApproveAction = { viewModel.approveFromChat(it, message.sessionId) },
                            onDismissAction = { viewModel.dismissAction(it) },
                            onUndoAction = { viewModel.undoRemoval(it) },
                            onSpeakText = { text ->
                                viewModel.speakReply(text, fromCloud = message.modelUsed == com.example.data.model.AiModelUsed.CLOUD)
                            },
                            aiName = identity.name,
                            projects = projectsForCards,
                            actionFailures = actionFailures,
                            loadSentMemories = { viewModel.memoriesSentWith(it) },
                            onNeverSendMemory = { viewModel.setMemorySharing(it, com.example.data.model.MemorySharing.NEVER) },
                            expressionSticker = com.example.ai.Expression.of(message.expression)?.let { expressionStickers[it] }
                        )
                    }

                    // Live Streaming bubble if actively generating
                    if (isGenerating && !currentStreamingText.isNullOrEmpty()) {
                        item(key = "streaming_bubble") {
                            StreamingAiBubble(
                                text = currentStreamingText ?: "",
                                modelUsed = streamingModelUsed ?: AiModelUsed.CLOUD,
                                aiName = identity.name
                            )
                        }
                    } else if (isGenerating) {
                        item(key = "generating_indicator") {
                            ThinkingRow(aiName = identity.name, modifier = Modifier.padding(vertical = 6.dp))
                        }
                    }
                    // What Claude is doing right now, e.g. which web search it is running.
                    val activity = streamingActivity
                    if (isGenerating && activity != null) {
                        item(key = "streaming_activity") {
                            Text(
                                text = activity,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp, top = 2.dp).testTag("streaming_activity")
                            )
                        }
                    }
                }

                // Quick jump to bottom floating button when user has scrolled up
                androidx.compose.animation.AnimatedVisibility(
                    visible = !isAtBottom && !followTail,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(bottom = 16.dp, end = 16.dp)
                ) {
                    SmallFloatingActionButton(
                        onClick = {
                            coroutineScope.launch {
                                listState.animateScrollToItem(lastItemIndex)
                                followTail = true
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.testTag("scroll_to_bottom_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Scroll to bottom"
                        )
                    }
                }
            }

            // Snackbar Host for action confirmations
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .testTag("chat_snackbar_host")
            )
        }

        // A quiet, long chat: one small offer (never a popup) to save a summary in the Notebook.
        if (summaryOffer && !isGenerating) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("summary_offer")
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(
                        "This chat has gone quiet. Want a short summary drafted for your Notebook, so Starai can pick up where you left off?",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { viewModel.dismissSummaryOffer() }, modifier = Modifier.testTag("summary_offer_dismiss")) { Text("Not now") }
                        TextButton(onClick = { viewModel.summarizeChat() }, modifier = Modifier.testTag("summary_offer_accept")) { Text("Summarize") }
                    }
                }
            }
        }

        // Voice Orb & Input Deck
        Surface(
            color = Color.Transparent, // let the grain show through
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Compact composer: voice input stays on the trailing side of the text field.

                val voiceCaption = when (voiceState) {
                    VoiceState.LISTENING -> "Listening\u2026 your words appear below. Tap the stars to stop."
                    VoiceState.PROCESSING -> "Working on it\u2026 tap to stop."
                    VoiceState.SPEAKING -> "Reading aloud. Tap \u25A0 or start typing to stop."
                    VoiceState.IDLE -> null
                }
                if (replyingElsewhere) {
                    Text(
                        text = "${identity.name} is still replying in another chat. You can send here when it's done.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 4.dp).testTag("replying_elsewhere_caption")
                    )
                }
                mediaStatus?.let { status ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        androidx.compose.material3.CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(
                            text = status,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).testTag("media_status")
                        )
                        TextButton(onClick = { viewModel.cancelMedia() }, modifier = Modifier.testTag("cancel_media")) { Text("Cancel") }
                    }
                }
                if (voiceCaption != null) {
                    Text(
                        text = voiceCaption,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 4.dp).testTag("voice_caption")
                    )
                }

                // A program attached for a change: its code goes to Claude with the next message only.
                val attachedProgram by viewModel.attachedProgram.collectAsState()
                attachedProgram?.let { program ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                            .testTag("attached_program_chip"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Program attached: ${program.title}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Its code goes to Claude with your next message. Say what to change.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { viewModel.detachProgram() }, modifier = Modifier.testTag("detach_program")) {
                            Icon(Icons.Default.Close, contentDescription = "Remove the attached program")
                        }
                    }
                }

                // A described audio clip waiting to be sent: what Starai will get, shown before sending.
                pendingAudio?.let { heard ->
                    PendingAudio(heard, identity.name, onRemove = { pendingAudio = null })
                }
                if (listening) {
                    Text(
                        text = "Sending the audio to the OpenAI listener\u2026",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 6.dp).testTag("audio_listening")
                    )
                }

                // The images and video waiting to be sent, each with a way to take it off.
                if (pendingImages.isNotEmpty() || pendingVideo != null) {
                    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            pendingImages.forEachIndexed { index, img ->
                                PendingImage(
                                    image = img,
                                    number = index + 1,
                                    onRemove = { pendingImages = pendingImages.filterIndexed { i, _ -> i != index } }
                                )
                            }
                            pendingVideo?.let { video ->
                                PendingVideo(video, onRemove = { video.discard(); pendingVideo = null })
                            }
                        }
                        Text(
                            text = pendingCaption(pendingImages.size, pendingVideo, includeVideoSound && cloudChatOn),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, top = 4.dp)
                        )
                        if (pendingVideo?.hasSound == true && cloudChatOn) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 4.dp, top = 2.dp)
                            ) {
                                androidx.compose.material3.Switch(
                                    checked = includeVideoSound,
                                    onCheckedChange = { includeVideoSound = it },
                                    colors = com.example.ui.theme.auraSwitchColors(),
                                    modifier = Modifier.testTag("video_sound_switch")
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Include sound", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        if (listening && pendingVideo != null) {
                            Text(
                                text = "Listening to the video's sound\u2026",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp, top = 2.dp)
                            )
                        }
                    }
                } else if (preparingImage) {
                    Text(
                        text = "Preparing the image on this phone\u2026",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 6.dp)
                    )
                }

                // Input row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        IconButton(
                            onClick = { attachMenu = true },
                            enabled = !preparingImage && !listening && (roomForImages > 0 || roomForVideo || pendingAudio == null),
                            modifier = Modifier.testTag("attach_image_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.AddPhotoAlternate,
                                contentDescription = "Attach images or a video",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        DropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Photos and videos") },
                                onClick = {
                                    attachMenu = false
                                    pickMedia.launch(PickMedia(maxItems = roomForImages + (if (roomForVideo) 1 else 0), videos = roomForVideo, images = roomForImages > 0))
                                },
                                modifier = Modifier.testTag("attach_from_phone")
                            )
                            DropdownMenuItem(
                                text = { Text("From your library") },
                                onClick = { attachMenu = false; libraryPicking = true },
                                modifier = Modifier.testTag("attach_from_library")
                            )
                            for ((kind, label) in listOf("clip" to "Audio clip (described for ${identity.name})", "voice" to "Let ${identity.name} hear her voice")) {
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    leadingIcon = { Icon(Icons.Default.Audiotrack, contentDescription = null) },
                                    onClick = {
                                        attachMenu = false
                                        when {
                                            pendingAudio != null -> viewModel.voiceNotice("One message can have one audio clip.")
                                            !cloudChatOn -> viewModel.voiceNotice(
                                                "Audio needs cloud chat: turn on \"Cloud chat\" in Settings \u2192 Cloud AI."
                                            )
                                            else -> audioConfirm = kind
                                        }
                                    },
                                    modifier = Modifier.testTag("attach_audio_$kind")
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = {
                            // Typing takes over: stop listening (it would overwrite the text) or speaking.
                            if (voiceState != VoiceState.IDLE) viewModel.stopVoice()
                            if (inputText != it) typing.edited(it.isNotBlank())
                            inputText = it
                        },
                        placeholder = { Text("Message ${identity.name}") },
                        modifier = Modifier
                            .weight(1f)
                            .onFocusChanged { if (!it.isFocused) typing.stop() }
                            .testTag("chat_input_field"),
                        shape = RoundedCornerShape(24.dp),
                        minLines = 1,
                        maxLines = 4,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = StarAmber,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                            cursorColor = StarAmber
                        )
                    )

                    Spacer(Modifier.width(8.dp))

                    // While voice is active the button stays a stop control, even once words appear.
                    if ((inputText.isNotBlank() || pendingImages.isNotEmpty() || pendingVideo != null || pendingAudio != null) && voiceState == VoiceState.IDLE) {
                        IconButton(
                            enabled = !listening,
                            onClick = {
                                // Keep the text if it can't be sent yet (a reply is still being written).
                                fun send(videoSound: com.example.data.model.ChatAudio.Heard?) {
                                    if (viewModel.sendMessage(inputText, pendingImages, pendingVideo, pendingAudio, videoSound = videoSound)) {
                                        typing.stop()
                                        inputText = ""
                                        pendingImages = emptyList()
                                        pendingVideo = null
                                        pendingAudio = null
                                    } else {
                                        viewModel.voiceNotice("${identity.name} is still replying. Your message is kept; send it when the reply is done.")
                                    }
                                }
                                val video = pendingVideo
                                if (video != null && video.hasSound && includeVideoSound && cloudChatOn) {
                                    // The listener describes the sound first; if it fails, the frames still go.
                                    listening = true
                                    coroutineScope.launch {
                                        val heard = viewModel.listenToVideo(video)
                                            .onFailure { viewModel.voiceNotice((it.message ?: "The listener couldn't hear the video.") + " Sending the frames without sound.") }
                                            .getOrNull()
                                        listening = false
                                        send(heard)
                                    }
                                } else {
                                    send(null)
                                }
                            },
                            modifier = Modifier
                                .clip(RoundedCornerShape(24.dp))
                                .background(StarAmber)
                                .testTag("send_message_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send",
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    } else {
                        IconButton(
                            onClick = {
                                when (voiceState) {
                                    VoiceState.IDLE -> {
                                        val hasPermission = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.RECORD_AUDIO
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (hasPermission) {
                                            startVoiceInput()
                                        } else {
                                            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    }
                                    VoiceState.LISTENING -> viewModel.voiceManager.stopListening()
                                    VoiceState.SPEAKING, VoiceState.PROCESSING -> viewModel.stopVoice()
                                }
                            },
                            modifier = Modifier
                                .listeningHalo(voiceState == VoiceState.LISTENING)
                                .clip(RoundedCornerShape(24.dp))
                                .background(
                                    if (voiceState == VoiceState.IDLE) MaterialTheme.colorScheme.surfaceVariant
                                    else StarAmber.copy(alpha = 0.16f)
                                )
                                .testTag("mic_input_button")
                        ) {
                            when (voiceState) {
                                VoiceState.IDLE -> Icon(
                                    imageVector = Icons.Default.Mic,
                                    contentDescription = "Voice input",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                VoiceState.LISTENING -> com.example.ui.components.StarListeningIndicator(
                                    modifier = Modifier.semantics { contentDescription = "Listening. Tap to stop." }
                                )
                                VoiceState.PROCESSING -> com.example.ui.components.StarThinkingIndicator(
                                    size = 22.dp,
                                    modifier = Modifier.semantics { contentDescription = "Working. Tap to stop." }
                                )
                                VoiceState.SPEAKING -> Icon(
                                    imageVector = Icons.Default.Stop,
                                    contentDescription = "Stop speaking",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
}

@Composable
fun ChatTopHeader(
    aiName: String,
    archetype: String,
    routingMode: HybridRoutingMode,
    onSelectRoutingMode: (HybridRoutingMode) -> Unit,
    activeProjectName: String?,
    /** Whether Claude can see the active project (the user's per-project switch). */
    projectShared: Boolean = false,
    activeSessionTitle: String? = null,
    hasMessages: Boolean,
    onExitProjectContext: () -> Unit,
    onClearChat: () -> Unit,
    /** "Summarize this chat" in the chat menu. */
    onSummarizeChat: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onOpenLibrary: () -> Unit = {},
    /** Starts hands-free drive mode. */
    onStartDrive: () -> Unit = {},
    /** Starai's current expression, or null when the mascot is turned off. */
    mascotMood: com.example.ui.components.StaraiMood? = null,
    typing: Boolean = false,
    memoryNotice: String? = null,
    onOpenDrawer: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var chatMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 4.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                IconButton(
                    onClick = onOpenDrawer,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("open_chat_drawer_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Menu,
                        contentDescription = "Open Chat History Drawer",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }

                Spacer(Modifier.width(4.dp))

                if (mascotMood != null) {
                    HeaderMascot(mascotMood, typing)
                    Spacer(Modifier.width(6.dp))
                }

                Box(Modifier.weight(1f)) {
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(onClickLabel = "Choose model") { menuExpanded = true }
                            .testTag("model_mode_selector_button"),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = memoryNotice ?: activeSessionTitle?.takeIf { it.isNotBlank() } ?: aiName,
                            modifier = if (memoryNotice == null) Modifier else Modifier
                                .testTag("chat_memory_notice")
                                .semantics { liveRegion = LiveRegionMode.Polite },
                            color = if (memoryNotice != null) StarAmber else MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${routingMode.label} ▾",
                            style = MaterialTheme.typography.labelMedium,
                            color = StarAmber,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        Text(
                            "$aiName · $archetype",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                        HybridRoutingMode.values().forEach { mode ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(mode.label, fontWeight = FontWeight.Bold)
                                        Text(mode.description, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                },
                                onClick = {
                                    onSelectRoutingMode(mode)
                                    menuExpanded = false
                                }
                            )
                        }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(4.dp))

                // Hands-free drive mode.
                IconButton(
                    onClick = onStartDrive,
                    modifier = Modifier.size(48.dp).testTag("start_drive_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.DirectionsCar,
                        contentDescription = "Start drive mode",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(19.dp)
                    )
                }

                // The saved pictures, stickers and videos.
                IconButton(
                    onClick = onOpenLibrary,
                    modifier = Modifier.size(48.dp).testTag("open_library_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.PhotoLibrary,
                        contentDescription = "Your library",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(19.dp)
                    )
                }

                // Keep navigation available in an empty conversation.
                Box {
                    IconButton(
                        onClick = { chatMenuExpanded = true },
                        modifier = Modifier.size(48.dp).testTag("chat_menu_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "Chat menu",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    DropdownMenu(expanded = chatMenuExpanded, onDismissRequest = { chatMenuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("Settings") },
                            leadingIcon = { Icon(Icons.Default.Settings, null) },
                            onClick = { chatMenuExpanded = false; onOpenSettings() },
                            modifier = Modifier.testTag("open_settings_button")
                        )
                        DropdownMenuItem(
                            enabled = hasMessages,
                            text = {
                                Column {
                                    Text("Summarize this chat", fontWeight = FontWeight.Bold)
                                    Text("A draft Notebook entry you can edit first", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            },
                            onClick = {
                                chatMenuExpanded = false
                                onSummarizeChat()
                            },
                            modifier = Modifier.testTag("summarize_chat_item")
                        )
                        DropdownMenuItem(
                            enabled = hasMessages,
                            text = { Text("Clear chat") },
                            leadingIcon = { Icon(Icons.Default.DeleteSweep, null) },
                            onClick = { chatMenuExpanded = false; onClearChat() },
                            modifier = Modifier.testTag("clear_chat_button")
                        )
                    }
                }
            }
        }

        // Active project scope banner
        if (!activeProjectName.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Project: $activeProjectName",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (projectShared) "Shared: Claude can see its notes, milestones and to-dos"
                            else "Not shared: Claude can't see it (turn on in Projects)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                        modifier = Modifier.testTag("project_share_status")
                    )
                }
                IconButton(onClick = onExitProjectContext, modifier = Modifier.size(20.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Exit Project Context",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun ChatMessageItem(
    message: ChatMessageEntity,
    proposedAction: com.example.data.model.TaskActionEntity?,
    onApproveAction: (com.example.data.model.TaskActionEntity) -> Unit,
    onDismissAction: (com.example.data.model.TaskActionEntity) -> Unit,
    onUndoAction: (com.example.data.model.TaskActionEntity) -> Unit = {},
    onSpeakText: (String) -> Unit,
    aiName: String = "Aura",
    projects: List<com.example.data.model.ProjectEntity> = emptyList(),
    actionFailures: Map<Long, String> = emptyMap(),
    loadSentMemories: suspend (ChatMessageEntity) -> List<com.example.data.model.MemoryEntity> = { emptyList() },
    onNeverSendMemory: (com.example.data.model.MemoryEntity) -> Unit = {},
    /** The library sticker for this reply's expression; null = none (or the switch is off). */
    expressionSticker: String? = null,
    modifier: Modifier = Modifier
) {
    val isUser = message.sender == Sender.USER

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        if (isUser) {
            Column(
                modifier = Modifier
                    .widthIn(max = 300.dp)
                    .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 4.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.End
            ) {
                MessageImages(message.attachmentNames)
                if (message.text.isNotBlank()) Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = message.getFormattedTime(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .testTag("message_timestamp_${message.id}")
                )
            }
        } else {
            // AI reply: no bubble, full width, with a tag saying where it came from.
            val presentation = remember(message.text, message.modelUsed) {
                MessageNotice.present(message.text, message.modelUsed)
            }
            AiReplyLabel(aiName = aiName, modelUsed = message.modelUsed, reasoningExplanation = message.reasoningExplanation)
            com.example.ui.components.SentMemoriesLine(message, loadSentMemories, onNeverSendMemory)
            Spacer(Modifier.height(8.dp))
            // An image or video made for the user (see AiModelUsed.MEDIA).
            MessageImages(message.attachmentNames)
            presentation.notice?.let { notice ->
                if (presentation.noticeAfterBody) {
                    // Incomplete answer: the text that arrived first, then the warning.
                    AiReplyText(presentation.body, tagPrefix = "reply_${message.id}")
                    Spacer(Modifier.height(10.dp))
                    NoticeBox(notice)
                } else {
                    NoticeBox(notice)
                    if (presentation.body.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        AiReplyText(presentation.body, tagPrefix = "reply_${message.id}")
                    }
                }
            } ?: AiReplyText(presentation.body, tagPrefix = "reply_${message.id}")

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(modifier = Modifier.offset(x = (-12).dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { onSpeakText(MarkdownRenderer.plainText(presentation.body.ifBlank { message.text })) }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = "Read Aloud",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    // The whole reply, without the notice boxes or labels around it.
                    if (presentation.body.isNotBlank()) {
                        com.example.ui.components.CopyButton(
                            description = "Copy reply",
                            text = { com.example.ui.components.CopyBlocks.copyAll(presentation.body) },
                            labelled = false,
                            modifier = Modifier.testTag("copy_reply_${message.id}")
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    expressionSticker?.let { file ->
                        com.example.ui.components.ExpressionSticker(
                            file,
                            description = com.example.ai.Expression.of(message.expression)?.let { "$aiName, ${it.label.lowercase()}" },
                            modifier = Modifier.padding(end = 6.dp).testTag("expression_sticker_${message.id}")
                        )
                    }
                    Text(
                        text = message.getFormattedTime(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        modifier = Modifier.testTag("message_timestamp_${message.id}")
                    )
                }
            }
        }

        // Proposed Action Card if AI proposed one during this turn
        if (proposedAction != null) {
            Spacer(Modifier.height(8.dp))
            ActionProposalCard(
                action = proposedAction,
                onApprove = onApproveAction,
                onDismiss = onDismissAction,
                proposedByClaude = message.modelUsed == AiModelUsed.CLOUD,
                projects = projects,
                failureReason = actionFailures[proposedAction.id],
                onUndo = onUndoAction
            )
        }
    }
}

/** "STARAI  [Claude]" — the assistant's name and where this reply came from. */
@Composable
private fun AiReplyLabel(aiName: String, modelUsed: AiModelUsed?, reasoningExplanation: String? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = aiName.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = 0.8.sp
        )
        if (modelUsed != null) {
            ModelBadge(modelUsed = modelUsed, reasoningExplanation = reasoningExplanation)
        }
    }
}

@Composable
private fun AiReplyText(text: String, modifier: Modifier = Modifier, tagPrefix: String = "reply") {
    com.example.ui.components.CopyableMarkdown(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.secondary,
        codeBackground = MaterialTheme.colorScheme.surfaceVariant,
        tagPrefix = tagPrefix
    )
}

@Composable
fun StreamingAiBubble(text: String, modelUsed: AiModelUsed, aiName: String = "Aura") {
    val infiniteTransition = rememberInfiniteTransition(label = "cursor_blink")
    val cursorAlpha by infiniteTransition.animateFloat(
        initialValue = 0.2f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 450),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cursor_alpha"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("streaming_ai_bubble"),
        horizontalAlignment = Alignment.Start
    ) {
        AiReplyLabel(aiName = aiName, modelUsed = modelUsed)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            AiReplyText(text, modifier = Modifier.weight(1f, fill = false))
            Box(
                modifier = Modifier
                    .padding(start = 3.dp, bottom = 4.dp)
                    .size(width = 2.dp, height = 16.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = cursorAlpha))
            )
        }
    }
}

@Composable
fun GeneratingIndicator(aiName: String = "Aura", modelUsed: AiModelUsed? = null) {
    AiTypingIndicator(
        aiName = aiName,
        statusText = "is thinking...",
        modelUsed = modelUsed
    )
}

@Composable
fun EmptyChatWelcome(
    aiName: String,
    archetype: String,
    values: String,
    onSuggestionClick: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "Welcome to $aiName",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Hybrid Personal AI Partner • $archetype",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary
        )

        Spacer(Modifier.height(16.dp))

        Text(
            text = "Autonomous execution bound by your approval. Uses built-in offline replies for simple commands, and Claude for real conversations when cloud chat is on.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )

        Spacer(Modifier.height(24.dp))

        Text(
            text = "Suggested Prompts",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(Modifier.height(10.dp))

        val suggestions = listOf(
            "Remember that I prefer Kotlin and concise code",
            "Create project Mobile Redesign",
            "What do you remember about me?",
            "Add task Schedule product review meeting",
            "Show my project library status"
        )

        suggestions.forEach { s ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clickable { onSuggestionClick(s) }
            ) {
                Text(
                    text = "✦  $s",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}


/** What the photo picker may return: up to [maxItems] files, images and/or videos. */
private data class PickMedia(val maxItems: Int, val videos: Boolean, val images: Boolean)

/** The photo picker for [PickMedia] (one file at a time when only one more fits). */
private class PickMediaUpTo : androidx.activity.result.contract.ActivityResultContract<PickMedia, List<android.net.Uri>>() {
    override fun createIntent(context: android.content.Context, input: PickMedia): android.content.Intent {
        val type = when {
            input.videos && input.images -> ActivityResultContracts.PickVisualMedia.ImageAndVideo
            input.videos -> ActivityResultContracts.PickVisualMedia.VideoOnly
            else -> ActivityResultContracts.PickVisualMedia.ImageOnly
        }
        val request = androidx.activity.result.PickVisualMediaRequest(type)
        return if (input.maxItems <= 1) ActivityResultContracts.PickVisualMedia().createIntent(context, request)
        else ActivityResultContracts.PickMultipleVisualMedia(input.maxItems).createIntent(context, request)
    }

    // Reads both a single pick and a multiple pick.
    override fun parseResult(resultCode: Int, intent: android.content.Intent?): List<android.net.Uri> =
        ActivityResultContracts.PickMultipleVisualMedia().parseResult(resultCode, intent)
}

/** The line under what's waiting to be sent: what goes to Claude, and what stays on the phone. */
private fun pendingCaption(images: Int, video: com.example.data.model.ChatVideos.Prepared?, withSound: Boolean = false): String {
    val pictures = when (images) {
        0 -> null
        1 -> "Your image goes to Claude with your message, without its location or other photo data."
        else -> "Your $images images go to Claude with your message, without their location or other photo data."
    }
    val clip = video?.let {
        val frames = if (it.frames.size == 1) "1 still frame" else "${it.frames.size} still frames"
        when {
            it.hasSound && withSound ->
                "Claude sees $frames from the video. Its sound (up to the first minute) goes to an OpenAI listener, which describes it for Claude. The video stays on this phone."
            else -> "Claude sees $frames from the video, not its sound; the video stays on this phone."
        }
    }
    return listOfNotNull(pictures, clip).joinToString(" ")
}

/** The video waiting to be sent: its first frame, its length, and a remove button. */
@Composable
private fun PendingVideo(video: com.example.data.model.ChatVideos.Prepared, onRemove: () -> Unit) {
    val poster = remember(video) {
        video.frames.firstOrNull()?.jpeg?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
    }
    Box(modifier = Modifier.size(64.dp).testTag("pending_video")) {
        if (poster != null) {
            androidx.compose.foundation.Image(
                bitmap = poster,
                contentDescription = "Video to send, ${com.example.data.model.ChatVideos.formatTime(video.durationMs)} long",
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp))
            )
        }
        VideoBadge(video.durationMs, Modifier.align(Alignment.BottomStart))
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(2.dp)
                .size(24.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                .clickable(onClickLabel = "Remove video", onClick = onRemove)
                .testTag("remove_pending_video"),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Close, contentDescription = "Remove video", modifier = Modifier.size(16.dp))
        }
    }
}

/** The described audio waiting to be sent: what Starai will get, with a way to take it off. */
@Composable
private fun PendingAudio(heard: com.example.data.model.ChatAudio.Heard, name: String, onRemove: () -> Unit) {
    val what = if (heard.voiceSample) "Your voice sample" else "Audio clip, ${com.example.data.model.ChatVideos.formatTime(heard.durationMs)}"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(start = 10.dp, top = 6.dp, bottom = 6.dp)
            .semantics(mergeDescendants = true) {}
            .testTag("pending_audio"),
        verticalAlignment = Alignment.Top
    ) {
        Icon(Icons.Default.Audiotrack, contentDescription = null, modifier = Modifier.padding(top = 2.dp).size(18.dp))
        Column(modifier = Modifier.weight(1f).padding(start = 8.dp)) {
            Text("$what: $name will get this description, not the sound", style = MaterialTheme.typography.labelMedium)
            Text(
                text = "Words: \u201c${heard.transcript.ifBlank { "(no words)" }}\u201d\nHow it sounds: ${heard.sound}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onRemove, modifier = Modifier.testTag("remove_pending_audio")) {
            Icon(Icons.Default.Close, contentDescription = "Remove audio")
        }
    }
}

/** A small play mark with the video's length, over its picture. */
@Composable
private fun VideoBadge(durationMs: Long, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .padding(4.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.6f))
            .padding(horizontal = 4.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Default.PlayArrow, contentDescription = null,
            tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(12.dp)
        )
        Text(
            text = com.example.data.model.ChatVideos.formatTime(durationMs),
            style = MaterialTheme.typography.labelSmall,
            color = androidx.compose.ui.graphics.Color.White
        )
    }
}

/** An image waiting to be sent: a small preview, its place in the order, and a remove button. */
@Composable
private fun PendingImage(image: com.example.data.model.ChatImages.Prepared, number: Int, onRemove: () -> Unit) {
    val preview = remember(image) {
        android.graphics.BitmapFactory.decodeByteArray(image.jpeg, 0, image.jpeg.size)?.asImageBitmap()
    }
    Box(modifier = Modifier.size(64.dp).testTag("pending_image")) {
        if (preview != null) {
            androidx.compose.foundation.Image(
                bitmap = preview,
                contentDescription = "Image $number to send",
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp))
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(2.dp)
                .size(24.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                .clickable(onClickLabel = "Remove image $number", onClick = onRemove)
                .testTag("remove_pending_image"),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Close, contentDescription = "Remove image $number", modifier = Modifier.size(16.dp))
        }
    }
}

/** The images a message came with, two to a row; tapping one opens it full screen. */
@Composable
private fun MessageImages(names: List<String>) {
    if (names.isEmpty()) return
    var open by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf<String?>(null) }
    val pictures = names.filterNot { com.example.data.model.Attachments.isVideo(it) }
    val videos = names.filter { com.example.data.model.Attachments.isVideo(it) }
    val single = pictures.size == 1
    Column(
        modifier = Modifier.padding(bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        pictures.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { name -> MessageImage(name, single = single, onOpen = { open = name }) }
            }
        }
        videos.forEach { name -> MessageVideo(name, onPlay = { playing = name }) }
    }
    open?.let { name -> com.example.ui.components.MediaViewer(name, onClose = { open = null }) }
    playing?.let { name -> com.example.ui.components.MediaViewer(name, onClose = { playing = null }) }
}

/** One image the user sent, loaded small from Aura's private storage. */
@Composable
private fun MessageImage(name: String, single: Boolean, onOpen: () -> Unit) {
    val context = LocalContext.current
    val bitmap by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, name) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.example.data.model.ChatImages.file(context, name)
                ?.let { com.example.data.model.ChatImages.thumbnail(it, if (single) 720 else 360) }?.asImageBitmap()
        }
    }
    val image = bitmap
    if (image != null) {
        androidx.compose.foundation.Image(
            bitmap = image,
            contentDescription = "Image. Tap to view full screen.",
            contentScale = if (single) androidx.compose.ui.layout.ContentScale.Fit else androidx.compose.ui.layout.ContentScale.Crop,
            modifier = (if (single) Modifier.widthIn(max = 260.dp).heightIn(max = 260.dp) else Modifier.size(128.dp))
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClickLabel = "View full screen", onClick = onOpen)
                .testTag("message_image")
        )
    } else {
        Text(
            text = "[Image no longer on this phone]",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** A video in a message: its first frame with a play mark; tapping plays it. */
@Composable
private fun MessageVideo(name: String, onPlay: () -> Unit) {
    val context = LocalContext.current
    val loaded by androidx.compose.runtime.produceState<Pair<androidx.compose.ui.graphics.ImageBitmap?, Long>?>(null, name) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.example.data.model.ChatVideos.file(context, name)?.let { f ->
                com.example.data.model.ChatVideos.poster(f, 720)?.asImageBitmap() to com.example.data.model.ChatVideos.durationOf(f)
            } ?: (null to -1L)
        }
    }
    val (poster, duration) = loaded ?: return
    if (duration < 0) {
        Text(
            text = "[Video no longer on this phone]",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    Box(
        modifier = Modifier
            .widthIn(max = 260.dp)
            .heightIn(min = 120.dp, max = 260.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(androidx.compose.ui.graphics.Color.Black)
            .clickable(onClickLabel = "Play video", onClick = onPlay)
            .testTag("message_video"),
        contentAlignment = Alignment.Center
    ) {
        if (poster != null) {
            androidx.compose.foundation.Image(
                bitmap = poster,
                contentDescription = "Video, ${com.example.data.model.ChatVideos.formatTime(duration)} long. Tap to play.",
                contentScale = androidx.compose.ui.layout.ContentScale.Fit
            )
        }
        Icon(
            Icons.Default.PlayArrow, contentDescription = null,
            tint = androidx.compose.ui.graphics.Color.White,
            modifier = Modifier
                .size(48.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f))
                .padding(8.dp)
        )
        VideoBadge(duration, Modifier.align(Alignment.BottomStart))
    }
}

