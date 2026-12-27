package com.example.viewmodel

import androidx.room.withTransaction
import com.example.data.local.folderIdFor
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.CloudHistory
import com.example.ai.HybridAiEngine
import com.example.ai.HybridAiState
import com.example.ai.HybridRoutingMode
import com.example.data.local.AppDatabase
import com.example.BuildConfig
import com.example.actions.ActionExecutor
import com.example.auth.FirebaseRelayAuth
import com.example.data.model.ActionType
import com.example.data.model.AiIdentityConfig
import com.example.data.model.AiModelUsed
import com.example.data.model.ChatMessageEntity
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryEntity
import com.example.data.model.withSharing
import com.example.data.model.MemorySource
import com.example.data.model.TodoEntity
import com.example.data.model.TodoRules
import com.example.data.model.TodoSource
import com.example.data.model.movedToDeleted
import com.example.data.model.restored
import com.example.data.model.toggledDone
import com.example.data.model.edited
import com.example.data.model.MilestoneEntity
import com.example.data.model.PersonalityArchetype
import com.example.data.model.ProjectEntity
import com.example.data.model.ProjectStatus
import com.example.data.model.Sender
import com.example.data.model.TaskActionEntity
import com.example.voice.SpokenOpening
import com.example.voice.SpeechText
import com.example.voice.TalkStream
import com.example.voice.VoiceManager
import com.example.voice.VoiceState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import com.example.data.repository.ChatRepository
import com.example.data.repository.DefaultChatRepository
import com.example.data.repository.MemoryRepository
import com.example.data.repository.DefaultMemoryRepository
import com.example.data.repository.ProjectRepository
import com.example.data.repository.DefaultProjectRepository
import com.example.data.model.ProjectWithDetails
import kotlinx.coroutines.flow.stateIn
import android.content.Context
import com.example.data.model.ChatSessionEntity
import com.example.data.model.ProjectArtifactEntity
import com.example.data.model.ResponseLength
import com.example.data.model.UserSettingsEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

class AuraViewModel @JvmOverloads constructor(
    application: Application,
    private val chatRepository: ChatRepository = DefaultChatRepository(
        AppDatabase.getInstance(application).chatMessageDao(),
        AppDatabase.getInstance(application).chatSessionDao()
    ),
    private val memoryRepository: MemoryRepository = DefaultMemoryRepository(
        AppDatabase.getInstance(application).memoryDao()
    ),
    private val projectRepository: ProjectRepository = DefaultProjectRepository(
        AppDatabase.getInstance(application).projectDao()
    )
) : AndroidViewModel(application) {

    private val db = AppDatabase.getInstance(application)
    private val taskActionDao = db.taskActionDao()
    private val todoDao = db.todoDao()
    private val actionExecutor = ActionExecutor(db, copyToLibrary = { name ->
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val app = getApplication<Application>()
            val source = com.example.data.model.MediaLibrary.find(app, name)
                ?: throw IllegalStateException("That picture is no longer on this phone.")
            com.example.data.model.MediaLibrary.copyIn(app, source)
        }
    }, addSong = { title, artist -> spotify.addSong(title, artist) })
    private val userSettingsDao = db.userSettingsDao()

    val userSettings: StateFlow<UserSettingsEntity> = userSettingsDao.getUserSettings()
        .map { it ?: UserSettingsEntity() }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            UserSettingsEntity()
        )

    private val _showSettings = MutableStateFlow(false)
    val showSettings: StateFlow<Boolean> = _showSettings.asStateFlow()

    fun setShowSettings(show: Boolean) {
        _showSettings.value = show
        if (!show) _settingsFocus.value = null
    }

    private val _settingsFocus = MutableStateFlow<String?>(null)
    /** A Settings card to scroll to when Settings opens (e.g. [SETTINGS_SPOTIFY]); null = the top. */
    val settingsFocus: StateFlow<String?> = _settingsFocus.asStateFlow()

    /** Opens Settings scrolled to one card. Only opens it: nothing is changed or started. */
    fun openSettingsAt(card: String) {
        _settingsFocus.value = card
        _showSettings.value = true
    }

    fun clearSettingsFocus() {
        _settingsFocus.value = null
    }

    fun saveUserSettings(userName: String, primaryInterest: String) {
        viewModelScope.launch {
            userSettingsDao.saveUserSettings(
                UserSettingsEntity(
                    id = 1,
                    userName = userName.trim(),
                    primaryInterest = primaryInterest.trim()
                )
            )
        }
    }

    val voiceManager = VoiceManager(application)
    val voiceState: StateFlow<VoiceState> = voiceManager.voiceState

    private val hybridAiEngine = HybridAiEngine(application)
    private val identityPrefs = application.getSharedPreferences("aura_identity_prefs", Context.MODE_PRIVATE)
    private val memoryPrefs = application.getSharedPreferences("aura_memory_prefs", Context.MODE_PRIVATE)

    // Cloud chat is opt-in. Personal details go only with the separate sharing switch below.
    private val privacyPrefs = application.getSharedPreferences("aura_privacy_prefs", Context.MODE_PRIVATE)
    private val _cloudChatEnabled = MutableStateFlow(privacyPrefs.getBoolean("cloud_chat_enabled", false))
    val cloudChatEnabled: StateFlow<Boolean> = _cloudChatEnabled.asStateFlow()

    fun setCloudChatEnabled(enabled: Boolean) {
        privacyPrefs.edit().putBoolean("cloud_chat_enabled", enabled).apply()
        _cloudChatEnabled.value = enabled
        if (!enabled) stopVoice()
    }

    // Off by default. When on, Claude also gets your name, main interest, and only the
    // memories you marked "Share with Claude". Projects never go.
    private val _sharePersonalContext = MutableStateFlow(privacyPrefs.getBoolean("share_personal_context", false))
    val sharePersonalContext: StateFlow<Boolean> = _sharePersonalContext.asStateFlow()

    /**
     * When the user stops sharing something, earlier messages in their chats may still quote it
     * (e.g. Claude listing a project's to-dos). From this moment, only newer messages are sent to
     * Claude as conversation history, so turning sharing off really stops it (owner report, #46).
     */
    private fun markSharingReduced() {
        privacyPrefs.edit().putLong(HISTORY_CUTOFF_KEY, System.currentTimeMillis()).apply()
    }

    private fun historyCutoff(): Long = privacyPrefs.getLong(HISTORY_CUTOFF_KEY, 0L)

    fun setSharePersonalContext(enabled: Boolean) {
        if (!enabled && _sharePersonalContext.value) markSharingReduced()
        privacyPrefs.edit().putBoolean("share_personal_context", enabled).apply()
        _sharePersonalContext.value = enabled
    }

    // Read-only access to saved pictures is separate from memory and proposal sharing.
    private val _shareLibraryPictures = MutableStateFlow(privacyPrefs.getBoolean("share_library_pictures", false))
    val shareLibraryPictures: StateFlow<Boolean> = _shareLibraryPictures.asStateFlow()

    fun setShareLibraryPictures(enabled: Boolean) {
        if (!enabled && _shareLibraryPictures.value) markSharingReduced()
        privacyPrefs.edit().putBoolean("share_library_pictures", enabled).apply()
        _shareLibraryPictures.value = enabled
    }

    // Audio sharing is a new, independent opt-in; Full Access alone never enables it.
    private val _shareLibraryVideos = MutableStateFlow(privacyPrefs.getBoolean("share_library_videos", false))
    val shareLibraryVideos: StateFlow<Boolean> = _shareLibraryVideos.asStateFlow()
    fun setShareLibraryVideos(enabled: Boolean) {
        if (!enabled && _shareLibraryVideos.value) markSharingReduced()
        privacyPrefs.edit().putBoolean("share_library_videos", enabled).apply()
        _shareLibraryVideos.value = enabled
    }

    // On by default: Claude may suggest one change per reply (save memory, create project, add
    // milestone) as an approval card. Nothing happens unless the user approves it.
    private val _claudeProposals = MutableStateFlow(privacyPrefs.getBoolean("claude_proposals_enabled", true))
    val claudeProposals: StateFlow<Boolean> = _claudeProposals.asStateFlow()

    // "Let Starai make programs": on by default (owner's decision, 2026-12-03). Nothing is saved
    // without approval, and programs only run in the sandbox.
    private val _programsEnabled = MutableStateFlow(privacyPrefs.getBoolean("programs_enabled", true))
    val programsEnabled: StateFlow<Boolean> = _programsEnabled.asStateFlow()

    fun setProgramsEnabled(enabled: Boolean) {
        privacyPrefs.edit().putBoolean("programs_enabled", enabled).apply()
        _programsEnabled.value = enabled
    }

    // A program attached to the next message ("Ask Starai to change it"). Its code goes to Claude
    // with that one message only; the chat keeps just a note that it was attached.
    private val _attachedProgram = MutableStateFlow<com.example.data.model.ProgramEntity?>(null)
    val attachedProgram: StateFlow<com.example.data.model.ProgramEntity?> = _attachedProgram.asStateFlow()

    fun attachProgramForChange(program: com.example.data.model.ProgramEntity) {
        _attachedProgram.value = program
        setSelectedTab(1)
    }

    fun detachProgram() {
        _attachedProgram.value = null
    }

    fun setClaudeProposals(enabled: Boolean) {
        privacyPrefs.edit().putBoolean("claude_proposals_enabled", enabled).apply()
        _claudeProposals.value = enabled
    }

    // Off by default: Claude sees titles and due dates of up to 30 open to-dos. Notes, finished
    // to-dos and projects stay on the phone.
    private val _shareTodos = MutableStateFlow(privacyPrefs.getBoolean("share_open_todos", false))
    val shareTodos: StateFlow<Boolean> = _shareTodos.asStateFlow()

    // Projects the user chose to share with Claude while chatting in them (off for every project
    // by default). Stored as IDs; removed when the project is deleted.
    private val _sharedProjectIds = MutableStateFlow(
        privacyPrefs.getStringSet("shared_project_ids", emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()
    )
    val sharedProjectIds: StateFlow<Set<Long>> = _sharedProjectIds.asStateFlow()

    fun setProjectShared(projectId: Long, shared: Boolean) {
        if (!shared && projectId in _sharedProjectIds.value) markSharingReduced()
        val next = if (shared) _sharedProjectIds.value + projectId else _sharedProjectIds.value - projectId
        privacyPrefs.edit().putStringSet("shared_project_ids", next.map { it.toString() }.toSet()).apply()
        _sharedProjectIds.value = next
    }

    // "Full access for Starai" (owner's decision, 2026-12-17): on by default. Starai sees everything the
    // sharing switches would send (profile and memories, to-dos, every project, Notebook, library) and her
    // changes are applied without a card. Removals still wait for the user's OK. Off = the switches below rule.
    private val _fullAccess = MutableStateFlow(privacyPrefs.getBoolean("full_access", true))
    val fullAccess: StateFlow<Boolean> = _fullAccess.asStateFlow()

    fun setFullAccess(enabled: Boolean) {
        if (!enabled && _fullAccess.value) markSharingReduced()
        privacyPrefs.edit().putBoolean("full_access", enabled).apply()
        _fullAccess.value = enabled
    }

    fun setShareTodos(enabled: Boolean) {
        if (!enabled && _shareTodos.value) markSharingReduced()
        privacyPrefs.edit().putBoolean("share_open_todos", enabled).apply()
        _shareTodos.value = enabled
    }

    // Off by default: replies are read in the user's ElevenLabs voice. The text goes to ElevenLabs
    // through the relay; on any failure Aura says why and uses the phone's voice instead.
    // Off by default: Claude may search the web for a reply. Its search queries (which it writes,
    // and which can draw on the conversation) go to a search engine through Anthropic.
    private val _webSearch = MutableStateFlow(privacyPrefs.getBoolean("web_search_enabled", false))
    val webSearch: StateFlow<Boolean> = _webSearch.asStateFlow()

    fun setWebSearch(enabled: Boolean) {
        privacyPrefs.edit().putBoolean("web_search_enabled", enabled).apply()
        _webSearch.value = enabled
    }

    // On by default (the user asked for it): when a message or the chat has a link, Claude may open
    // that page. The page is fetched by Anthropic, so the site sees Anthropic, not this phone.
    private val _linkReading = MutableStateFlow(privacyPrefs.getBoolean("link_reading_enabled", true))
    val linkReading: StateFlow<Boolean> = _linkReading.asStateFlow()

    fun setLinkReading(enabled: Boolean) {
        privacyPrefs.edit().putBoolean("link_reading_enabled", enabled).apply()
        _linkReading.value = enabled
    }

    // Off by default: Claude may ask OpenAI's models for an image (made straight away) or a video
    // (made only after the user confirms). Claude's description of it goes to OpenAI through the relay.
    private val _mediaGeneration = MutableStateFlow(privacyPrefs.getBoolean("media_generation_enabled", false))
    val mediaGeneration: StateFlow<Boolean> = _mediaGeneration.asStateFlow()

    fun setMediaGeneration(enabled: Boolean) {
        privacyPrefs.edit().putBoolean("media_generation_enabled", enabled).apply()
        _mediaGeneration.value = enabled
    }

    /** A video waiting for the user to confirm it (videos cost much more than images). */
    data class VideoToConfirm(
        val request: com.example.ai.MediaRequest.Video,
        val sessionId: Long,
        val projectId: Long?,
        /** The picture the video starts from, if any (already the video's exact size). */
        val firstFrame: ByteArray? = null,
        /** The reply that asked for it, which records what happened (see [com.example.ai.ToolStatus]). */
        val replyId: Long? = null
    )

    private val _videoToConfirm = MutableStateFlow<VideoToConfirm?>(null)
    val videoToConfirm: StateFlow<VideoToConfirm?> = _videoToConfirm.asStateFlow()

    /** What's being created right now ("Creating an image…", "Creating a video… 40%"), or null. */
    private val _mediaStatus = MutableStateFlow<String?>(null)
    val mediaStatus: StateFlow<String?> = _mediaStatus.asStateFlow()
    private var mediaJob: kotlinx.coroutines.Job? = null

    private val relayMedia by lazy { com.example.ai.RelayMedia(BuildConfig.AURA_RELAY_URL, relayAuth) }

    /** Records on reply [replyId] what happened to the tool call it made, for Claude's next turn. */
    private suspend fun recordToolStatus(replyId: Long?, note: String) {
        if (replyId == null) return
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            runCatching { db.chatMessageDao().setToolStatus(replyId, note) }
        }
    }

    /** Claude asked for an image or video; [attached] is the first picture sent with that message, if any. */
    private fun onMediaRequested(
        request: com.example.ai.MediaRequest,
        sessionId: Long,
        projectId: Long?,
        attached: ByteArray?,
        replyId: Long? = null,
        references: List<com.example.ai.ReferenceImage> = emptyList()
    ) {
        when (request) {
            is com.example.ai.MediaRequest.Image -> {
                val source = attached?.takeIf { request.fromAttachedImage }
                if (request.fromAttachedImage && source == null) {
                    voiceNotice("Claude wanted to edit an attached picture, but none was attached, so it starts from scratch.")
                }
                createImage(request.prompt, request.shape, request.sticker, source, sessionId, projectId, replyId, references)
            }
            is com.example.ai.MediaRequest.Video -> {
                val frame = attached?.takeIf { request.fromAttachedImage }?.let { firstFrameFor(it, request.shape) }
                _videoToConfirm.value = VideoToConfirm(request, sessionId, projectId, frame, replyId)
            }
        }
    }

    private fun firstFrameFor(image: ByteArray, shape: String): ByteArray? = runCatching {
        val (w, h) = com.example.ai.MediaRequest.VIDEO_SIZES[shape] ?: (720 to 1280)
        com.example.data.model.ChatImages.fitExactly(image, w, h)
    }.getOrNull()

    fun declineVideo() {
        val pending = _videoToConfirm.value
        _videoToConfirm.value = null
        pending?.replyId?.let { id ->
            viewModelScope.launch { recordToolStatus(id, com.example.ai.ToolStatus.video(com.example.ai.ToolStatus.Status.DISMISSED)) }
        }
    }

    fun confirmVideo() {
        val pending = _videoToConfirm.value ?: return
        _videoToConfirm.value = null
        createVideo(pending.request, pending.sessionId, pending.projectId, pending.firstFrame, pending.replyId)
    }

    /** Reads a stored picture's bytes (chat image or library), for editing. */
    private fun storedImageBytes(name: String): ByteArray? =
        com.example.data.model.MediaLibrary.find(getApplication(), name)?.takeIf { !com.example.data.model.MediaLibrary.isVideoFile(name) }?.readBytes()

    private fun sessionForCreation(): Pair<Long, Long?>? {
        val id = activeSessionIdOrNull() ?: run { voiceNotice("Open a chat first; the result appears there."); return null }
        return id to _activeSession.value?.associatedProjectId
    }

    /** From the viewer: edit a stored picture as the user describes. */
    fun editImage(name: String, prompt: String) {
        val (session, project) = sessionForCreation() ?: return
        viewModelScope.launch {
            val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { storedImageBytes(name) }
                ?: return@launch voiceNotice("That picture is no longer on this phone.")
            createImage(prompt, "square", sticker = false, source = bytes, sessionId = session, projectId = project)
        }
    }

    /** From the viewer: cut a stored picture out as a sticker. */
    fun makeSticker(name: String) {
        val (session, project) = sessionForCreation() ?: return
        viewModelScope.launch {
            val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { storedImageBytes(name) }
                ?: return@launch voiceNotice("That picture is no longer on this phone.")
            createImage("The main subject of this picture.", "square", sticker = true, source = bytes, sessionId = session, projectId = project)
        }
    }

    /** From the viewer: a video that starts from a stored picture. Asks for confirmation first, like Claude's videos. */
    fun videoFromImage(name: String, prompt: String, seconds: Int) {
        val (session, project) = sessionForCreation() ?: return
        viewModelScope.launch {
            val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { storedImageBytes(name) }
                ?: return@launch voiceNotice("That picture is no longer on this phone.")
            val shape = runCatching {
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                if (o.outWidth > o.outHeight) "landscape" else "portrait"
            }.getOrDefault("portrait")
            val request = com.example.ai.MediaRequest.Video(prompt, seconds, shape, fromAttachedImage = true)
            _videoToConfirm.value = VideoToConfirm(request, session, project, firstFrameFor(bytes, shape))
        }
    }

    /** Stops waiting for an image or video. (A video OpenAI already started is still billed.) */
    fun cancelMedia() {
        mediaJob?.cancel()
    }

    private fun startMediaJob(block: suspend () -> Unit): Boolean {
        if (mediaJob?.isActive == true) {
            voiceNotice("Something is already being created. Wait for it to finish, or cancel it.")
            return false
        }
        mediaJob = viewModelScope.launch {
            try {
                block()
            } finally {
                _mediaStatus.value = null
            }
        }
        return true
    }

    private suspend fun insertMediaMessage(sessionId: Long, projectId: Long?, text: String, details: String, attachment: String? = null) {
        chatRepository.insertMessage(
            ChatMessageEntity(
                sender = Sender.AI,
                text = text,
                modelUsed = if (attachment != null) AiModelUsed.MEDIA else AiModelUsed.NONE,
                reasoningExplanation = details,
                associatedProjectId = projectId,
                sessionId = sessionId,
                imageName = attachment
            )
        )
    }

    private fun createImage(
        prompt: String, shape: String, sticker: Boolean, source: ByteArray?, sessionId: Long, projectId: Long?,
        replyId: Long? = null,
        references: List<com.example.ai.ReferenceImage> = emptyList()
    ) {
        // Saved references the message named (e.g. "starai") go to the image model too, so the character stays the same.
        val mentioned = references.take(com.example.data.model.MediaLibrary.MAX_REFERENCES_PER_MESSAGE)
        val refs = mentioned.filter { it.bytes != null }
        val names = refs.map { it.label }.distinct()
        val descriptions = mentioned.filter { it.description.isNotBlank() }.associate { it.label to it.description }
        val refNote = when {
            refs.isNotEmpty() -> "\n\n" + com.example.ai.MediaPrompts.referenceNote(names, editing = source != null, descriptions = descriptions)
            descriptions.isNotEmpty() -> "\n\n" + descriptions.entries.joinToString(" ") { (n, d) -> "\"$n\": $d." }
            else -> ""
        }
        val started = startMediaJob {
            _mediaStatus.value = when {
                sticker -> "Making a sticker with OpenAI\u2026"
                source != null -> "Editing the picture with OpenAI\u2026"
                else -> "Creating an image with OpenAI\u2026"
            }
            val what = if (sticker) "sticker" else "image"
            val details = "Made by OpenAI's image model through your Aura relay" +
                (if (source != null) ", from a picture you chose" else "") +
                (if (names.isNotEmpty()) ", using your saved reference ${names.joinToString { "\u201c$it\u201d" }}" else "") +
                (if (descriptions.isNotEmpty()) ", with your saved description of ${descriptions.keys.joinToString { "\u201c$it\u201d" }}" else "") +
                ", following: \u201c$prompt\u201d"
            val result = when {
                source != null -> relayMedia.editImage(prompt + refNote, source, sticker, refs.mapNotNull { it.bytes }, shape)
                refs.isNotEmpty() -> relayMedia.editImage(prompt + refNote, refs.first().bytes!!, sticker, refs.drop(1).mapNotNull { it.bytes }, shape)
                else -> relayMedia.generateImage(prompt + refNote, shape, sticker)
            }
            result
                .mapCatching { made ->
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val app = getApplication<Application>()
                        if (made.png && sticker) {
                            val name = com.example.data.model.ChatImages.savePng(app, made.bytes)
                            // Stickers also go straight to the library, ready to share or reuse.
                            val copy = com.example.data.model.MediaLibrary.writeIn(app, made.bytes, "png")
                            db.savedMediaDao().insert(
                                com.example.data.model.SavedMediaEntity(fileName = copy, kind = com.example.data.model.MediaLibrary.KIND_STICKER)
                            )
                            name
                        } else {
                            com.example.data.model.ChatImages.save(app, com.example.data.model.ChatImages.prepare(made.bytes))
                        }
                    }
                }
                .onSuccess { name ->
                    insertMediaMessage(
                        sessionId, projectId,
                        if (sticker) "Here's your sticker. It's also saved in your library." else "Here's the $what.",
                        details, name
                    )
                    reactMascot(com.example.ui.components.StaraiMood.CHEER)
                    recordToolStatus(replyId, com.example.ai.ToolStatus.image(sticker, com.example.ai.ToolStatus.Status.OK))
                }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) {
                        recordToolStatus(replyId, com.example.ai.ToolStatus.image(sticker, com.example.ai.ToolStatus.Status.ERROR, "it was stopped before it finished"))
                        throw e
                    }
                    insertMediaMessage(sessionId, projectId, "Couldn't create the $what: ${e.message}", details)
                    recordToolStatus(replyId, com.example.ai.ToolStatus.image(sticker, com.example.ai.ToolStatus.Status.ERROR, e.message))
                }
        }
        if (!started && replyId != null) viewModelScope.launch {
            recordToolStatus(replyId, com.example.ai.ToolStatus.image(sticker, com.example.ai.ToolStatus.Status.ERROR, "something else was still being made"))
        }
    }

    private fun createVideo(request: com.example.ai.MediaRequest.Video, sessionId: Long, projectId: Long?, firstFrame: ByteArray? = null, replyId: Long? = null) {
        val started = startMediaJob {
            recordToolStatus(replyId, com.example.ai.ToolStatus.video(com.example.ai.ToolStatus.Status.RUNNING))
            val details = "Made by OpenAI's video model through your Aura relay (${request.seconds} seconds, ${request.shape})" +
                (if (firstFrame != null) ", starting from a picture you chose" else "") +
                ", following: \u201c${request.prompt}\u201d"
            _mediaStatus.value = "Starting the video\u2026"
            val result = runCatching {
                val job = relayMedia.startVideo(request.prompt, request.seconds, request.shape, firstFrame).getOrThrow()
                // Videos take a few minutes; check every few seconds, for up to 20 minutes.
                val deadline = System.currentTimeMillis() + 20 * 60_000L
                while (true) {
                    kotlinx.coroutines.delay(5_000)
                    val status = relayMedia.videoStatus(job).getOrThrow()
                    if (status.failed) throw com.example.ai.RelayMedia.MediaError(status.error ?: "OpenAI couldn't make it")
                    if (status.done) break
                    _mediaStatus.value = "Creating a video with OpenAI\u2026 ${status.progress}%"
                    if (System.currentTimeMillis() > deadline) throw com.example.ai.RelayMedia.MediaError("it was still not ready after 20 minutes")
                }
                _mediaStatus.value = "Downloading the video\u2026"
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val app = getApplication<Application>()
                    val temp = java.io.File(com.example.data.model.ChatVideos.dir(app), "vid_${java.util.UUID.randomUUID()}.mp4.part")
                    try {
                        relayMedia.downloadVideo(job, temp).getOrThrow()
                        com.example.data.model.ChatVideos.save(app, com.example.data.model.ChatVideos.Prepared(temp, "mp4", 0, emptyList()))
                    } catch (e: Exception) {
                        temp.delete()
                        throw e
                    }
                }
            }
            result.onSuccess { name ->
                insertMediaMessage(sessionId, projectId, "Here's the video.", details, name)
                reactMascot(com.example.ui.components.StaraiMood.CHEER)
                recordToolStatus(replyId, com.example.ai.ToolStatus.video(com.example.ai.ToolStatus.Status.OK))
            }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) {
                        insertMediaMessage(sessionId, projectId, "Stopped waiting for the video.", details)
                        recordToolStatus(replyId, com.example.ai.ToolStatus.video(com.example.ai.ToolStatus.Status.ERROR, "the user stopped waiting for it"))
                        throw e
                    }
                    insertMediaMessage(sessionId, projectId, "Couldn't create the video: ${e.message}", details)
                    recordToolStatus(replyId, com.example.ai.ToolStatus.video(com.example.ai.ToolStatus.Status.ERROR, e.message))
                }
        }
        if (!started && replyId != null) viewModelScope.launch {
            recordToolStatus(replyId, com.example.ai.ToolStatus.video(com.example.ai.ToolStatus.Status.ERROR, "something else was still being made"))
        }
    }

    // ---- The media library: pictures, stickers and videos the user keeps, each with its own copy. ----

    // Programs Starai made (design "Starai programs"). They run only in ProgramSandbox.
    private val programDao = db.programDao()
    val programs: StateFlow<List<com.example.data.model.ProgramEntity>> = programDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Deletes a program and wipes its own saved data. */
    fun deleteProgram(id: Long) {
        viewModelScope.launch {
            programDao.delete(id)
            com.example.programs.ProgramSandbox.clearStorage(id)
        }
    }

    /** Puts back the version before the last approved change (one step only). */
    fun undoProgramChange(id: Long) {
        viewModelScope.launch {
            val p = programDao.getById(id) ?: return@launch
            val previous = p.previousHtml ?: return@launch
            programDao.update(p.copy(html = previous, previousHtml = null, updatedAt = System.currentTimeMillis()))
        }
    }

    val library: StateFlow<List<com.example.data.model.SavedMediaEntity>> = db.savedMediaDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private fun activeSessionIdOrNull(): Long? = _activeSession.value?.id

    /** Copies a picture or video from a chat into the library. */
    fun addToLibrary(name: String, label: String, reference: Boolean, sticker: Boolean = false) {
        viewModelScope.launch {
            val result = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val app = getApplication<Application>()
                    val source = com.example.data.model.MediaLibrary.find(app, name) ?: throw IllegalStateException("It's no longer on this phone.")
                    val copy = com.example.data.model.MediaLibrary.copyIn(app, source)
                    val kind = com.example.data.model.MediaLibrary.kindFor(copy, sticker)
                    db.savedMediaDao().insert(
                        com.example.data.model.SavedMediaEntity(
                            fileName = copy, kind = kind, label = label.trim().take(com.example.data.model.MediaLibrary.MAX_LABEL),
                            isReference = reference && kind != com.example.data.model.MediaLibrary.KIND_VIDEO && label.isNotBlank()
                        )
                    )
                }
            }
            voiceNotice(result.fold({ "Saved to your library." }, { "Couldn't save it: ${it.message}" }))
        }
    }

    /** Claude saved a message's attachments to the library (the user asked for it in that message). */
    private fun saveAttachmentsToLibrary(names: List<String>, save: com.example.ai.LibrarySave, replyId: Long? = null) {
        viewModelScope.launch {
            val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val app = getApplication<Application>()
                names.mapNotNull { name ->
                    runCatching {
                        val source = com.example.data.model.MediaLibrary.find(app, name) ?: return@runCatching null
                        val copy = com.example.data.model.MediaLibrary.copyIn(app, source)
                        val kind = com.example.data.model.MediaLibrary.kindFor(copy)
                        db.savedMediaDao().insert(
                            com.example.data.model.SavedMediaEntity(
                                fileName = copy, kind = kind, label = save.label,
                                isReference = save.reference && kind != com.example.data.model.MediaLibrary.KIND_VIDEO
                            )
                        )
                    }.getOrNull()
                }
            }
            recordToolStatus(replyId, com.example.ai.ToolStatus.librarySave(save.label, saved.isNotEmpty()))
            voiceNotice(
                if (saved.isEmpty()) "Nothing could be saved to your library."
                else "Saved ${com.example.data.model.Attachments.describe(names)} to your library as \u201c${save.label}\u201d."
            )
        }
    }

    fun updateLibraryItem(item: com.example.data.model.SavedMediaEntity) {
        viewModelScope.launch {
            db.savedMediaDao().update(
                item.copy(
                    label = item.label.trim().take(com.example.data.model.MediaLibrary.MAX_LABEL),
                    description = com.example.data.model.MediaLibrary.cleanDescription(item.description),
                    isReference = item.isReference && !item.isVideo && item.label.isNotBlank()
                )
            )
        }
    }

    val libraryFolders: StateFlow<List<com.example.data.model.MediaFolderEntity>> = db.savedMediaDao().observeFolders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun createLibraryFolder(name: String) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val dao = db.savedMediaDao()
            val clean = com.example.data.model.LibraryFolders.clean(name)
            val problem = com.example.data.model.LibraryFolders.problem(clean, dao.getFolders())
            if (problem != null) { voiceNotice(problem); return@launch }
            runCatching { dao.insertFolder(com.example.data.model.MediaFolderEntity(name = clean)) }
                .onFailure { voiceNotice("Couldn't make the folder: ${it.message}") }
        }
    }

    fun renameLibraryFolder(folder: com.example.data.model.MediaFolderEntity, name: String) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val dao = db.savedMediaDao()
            val clean = com.example.data.model.LibraryFolders.clean(name)
            val problem = com.example.data.model.LibraryFolders.problem(clean, dao.getFolders(), exceptId = folder.id)
            if (problem != null) { voiceNotice(problem); return@launch }
            runCatching { dao.renameFolder(folder.id, clean) }
                .onFailure { voiceNotice("Couldn't rename the folder: ${it.message}") }
        }
    }

    /** Deletes a folder. Its items go to Unsorted, unless [withItems] (the user confirmed deleting them too). */
    fun deleteLibraryFolder(folder: com.example.data.model.MediaFolderEntity, withItems: Boolean) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val dao = db.savedMediaDao()
            db.withTransaction {
                if (withItems) dao.deleteItemsInFolder(folder.id) else dao.unsortFolder(folder.id)
                dao.deleteFolder(folder.id)
            }
            if (withItems) deleteUnusedLibraryFiles()
        }
    }

    /** Moves an item into the folder called [folderName] (made if new); null or blank = Unsorted. */
    fun moveLibraryItem(item: com.example.data.model.SavedMediaEntity, folderName: String?) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val dao = db.savedMediaDao()
            runCatching { db.withTransaction { dao.moveToFolder(item.id, dao.folderIdFor(folderName)) } }
                .onFailure { voiceNotice("Couldn't move it: ${it.message}") }
        }
    }

    fun deleteLibraryItem(item: com.example.data.model.SavedMediaEntity) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            db.savedMediaDao().delete(item.id)
            deleteUnusedLibraryFiles()
        }
    }

    /** Library files no item or to-do uses any more are deleted. */
    private suspend fun deleteUnusedLibraryFiles() {
        runCatching {
            val inUse = db.savedMediaDao().fileNamesInUse().toSet() + db.todoDao().imageNamesInUse().toSet() + undoableFiles
            com.example.data.model.MediaLibrary.deleteUnused(getApplication(), inUse)
        }
    }

    /** Copies a stored picture or video to the phone's gallery. */
    fun saveToGallery(name: String) {
        viewModelScope.launch {
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val app = getApplication<Application>()
                val file = com.example.data.model.MediaLibrary.find(app, name)
                    ?: return@withContext Result.failure(IllegalStateException("It's no longer on this phone."))
                com.example.media.MediaActions.saveToGallery(app, file)
            }
            voiceNotice(result.fold({ "Saved to your gallery, in the Aura album." }, { "Couldn't save it: ${it.message}" }))
        }
    }

    /**
     * Prepares a library item to send with a message, like a picked file: a picture (re-encoded, no
     * metadata) or a video (copied, with its still frames).
     */
    suspend fun prepareFromLibrary(item: com.example.data.model.SavedMediaEntity): Result<Any> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val app = getApplication<Application>()
                val file = com.example.data.model.MediaLibrary.file(app, item.fileName) ?: throw IllegalStateException("It's no longer on this phone.")
                if (item.isVideo) {
                    val ext = com.example.data.model.MediaLibrary.extensionOf(file.name)
                    val temp = java.io.File(com.example.data.model.ChatVideos.dir(app), "vid_${java.util.UUID.randomUUID()}.$ext.part")
                    file.copyTo(temp)
                    try {
                        com.example.data.model.ChatVideos.prepareFile(temp, ext)
                    } catch (e: Exception) {
                        temp.delete()
                        throw e
                    }
                } else {
                    com.example.data.model.ChatImages.prepare(file.readBytes())
                }
            }
        }

    /** The library's references a message mentions, with their pictures, for Claude. */
    private suspend fun referencesFor(text: String): List<com.example.ai.ReferenceImage> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val app = getApplication<Application>()
                com.example.data.model.MediaLibrary.referencesIn(text, db.savedMediaDao().getReferences()).mapNotNull { item ->
                    val file = com.example.data.model.MediaLibrary.file(app, item.fileName)
                    // A missing picture still sends its description, if it has one.
                    if (file == null && item.description.isBlank()) return@mapNotNull null
                    com.example.ai.ReferenceImage(item.label, file?.readBytes(), item.description)
                }
            }.getOrDefault(emptyList())
        }

    private val _elevenLabsVoice = MutableStateFlow(privacyPrefs.getBoolean("elevenlabs_voice", false))
    val elevenLabsVoice: StateFlow<Boolean> = _elevenLabsVoice.asStateFlow()

    fun setElevenLabsVoice(enabled: Boolean) {
        privacyPrefs.edit().putBoolean("elevenlabs_voice", enabled).apply()
        if (enabled != _elevenLabsVoice.value) stopVoice()
        _elevenLabsVoice.value = enabled
    }

    // Device-specific microphone consent. This preference is excluded from backups.
    private val talkPrefs = application.getSharedPreferences("aura_interruptions", Context.MODE_PRIVATE)
    private val _voiceInterruptions = MutableStateFlow(talkPrefs.getBoolean("enabled", false))
    val voiceInterruptions = _voiceInterruptions.asStateFlow()

    fun setVoiceInterruptions(enabled: Boolean) {
        _voiceInterruptions.value = enabled
        talkPrefs.edit().putBoolean("enabled", enabled).apply()
        if (!enabled) voiceManager.cancelInterruption()
    }

    internal fun bindVoiceInterruptions(
        home: Boolean, onSpoken: (String, () -> Boolean) -> Unit
    ): () -> Unit {
        val owner = _activeSession.value?.id
        // A final result can wait for the current reply to save. Keep its permission
        // tied to this foreground visit, even if the same conversation reopens.
        var attached = true
        fun eligible(): Boolean = attached && owner != null && _voiceInterruptions.value &&
            owner == _activeSession.value?.id &&
            (if (home) !_driveMode.value && !_showSettings.value &&
                _selectedTab.value == com.example.ui.AuraTabs.STAR
            else _driveMode.value && _talkMode.value && !_driveMuted.value && !_drivePushToTalk.value)
        val detach = voiceManager.bindInterruptions(
            home = home,
            eligible = ::eligible,
            cancelRemainder = ::cancelSpokenRemainder,
            onSpoken = { onSpoken(it, ::eligible) },
            unavailable = { voiceNotice("On-device speech recognition is unavailable. Tap to interrupt instead.") }
        )
        return {
            attached = false
            detach()
        }
    }

    private val _earlyElevenLabs = MutableStateFlow(privacyPrefs.getBoolean("early_elevenlabs", false))
    val earlyElevenLabs: StateFlow<Boolean> = _earlyElevenLabs.asStateFlow()

    fun setEarlyElevenLabs(enabled: Boolean) {
        if (!enabled && _earlyElevenLabs.value) stopVoice()
        _earlyElevenLabs.value = enabled
        privacyPrefs.edit().putBoolean("early_elevenlabs", enabled).apply()
    }

    private val _quickVoiceModel = MutableStateFlow(privacyPrefs.getBoolean("quick_voice_model", true))
    /** Spoken conversation uses the relay's quicker, cheaper model (on by default). Typed chat never does. */
    val quickVoiceModel: StateFlow<Boolean> = _quickVoiceModel.asStateFlow()

    fun setQuickVoiceModel(enabled: Boolean) {
        privacyPrefs.edit().putBoolean("quick_voice_model", enabled).apply()
        _quickVoiceModel.value = enabled
    }

    private val relaySpeech by lazy {
        com.example.voice.RelaySpeech(BuildConfig.AURA_RELAY_URL, relayAuth, getApplication<Application>().cacheDir)
    }
    private var speechJob: kotlinx.coroutines.Job? = null
    // Stop invalidates the entire performance, including a not-yet-saved remainder.
    private var voiceEpoch = 0L

    private fun startStream(turn: TalkStream, session: Long, external: Boolean, talk: VoiceManager.Talk?) {
        val epoch = voiceEpoch
        val pitch = _identity.value.voicePitch
        val speed = _identity.value.voiceSpeed
        speechJob?.cancel()
        voiceManager.stopAll()
        voiceManager.markPreparing()
        speechJob = viewModelScope.launch {
            var relay = external
            fun ownsTurn() = epoch == voiceEpoch && _activeSession.value?.id == session
            fun canFetch() = relay && ownsTurn() && _cloudChatEnabled.value &&
                _elevenLabsVoice.value && _earlyElevenLabs.value
            try {
                val started = turn.play(
                    prepare = { line ->
                        if (canFetch()) {
                            val result = relaySpeech.fetch(line)
                            if (result.isFailure && ownsTurn()) {
                                relay = false
                                voiceNotice("ElevenLabs unavailable. Using the phone's voice for this reply.")
                            }
                            result.getOrNull()
                        } else null
                    },
                    start = { line, file ->
                        val segment = if (line == turn.opening) talk else talk?.copy(previous = turn.opening)
                        when {
                            !ownsTurn() -> { file?.delete(); false }
                            file != null && canFetch() && voiceManager.playAudio(file, line, segment) -> true
                            else -> {
                                file?.delete()
                                relay = false
                                voiceManager.speak(line, pitch, speed, segment).also { ok ->
                                    if (!ok) voiceNotice("The phone's voice isn't ready yet.")
                                }
                            }
                        }
                    },
                    waitUntilIdle = { voiceManager.voiceState.first { it == VoiceState.IDLE } },
                    waiting = { if (ownsTurn()) voiceManager.markPreparing() }
                )
                if (!started && ownsTurn()) voiceManager.stopAll()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (ownsTurn()) {
                    voiceManager.stopAll()
                    voiceNotice("Playback stopped. The text is still in Chat.")
                }
            }
        }
    }

    private val relayUsage by lazy { com.example.ai.RelayUsage(BuildConfig.AURA_RELAY_URL, relayAuth) }
    private val _spendToday = MutableStateFlow<String?>(null)
    /** Settings line: today's estimated spending and the daily cap, or why it couldn't be checked. */
    val spendToday: StateFlow<String?> = _spendToday.asStateFlow()

    /** Asks the relay for today's spending (only the sign-in token is sent). */
    fun refreshSpendToday() {
        _spendToday.value = "Checking today's spending…"
        viewModelScope.launch {
            _spendToday.value = relayUsage.today().fold(
                onSuccess = { it.describe() },
                onFailure = { "Couldn't check today's spending: ${it.message}" }
            )
        }
    }

    /**
     * Reads a reply aloud. The ElevenLabs voice is used only for replies that came from Claude
     * ([fromCloud]) and only when it is switched on; on failure the phone's voice reads it instead.
     * Replies answered on this phone are always read by the phone's voice, so text that was kept on
     * the phone (such as a list of memories) is never sent to ElevenLabs (audit 03, A3-02).
     */
    fun speakReply(markdown: String, fromCloud: Boolean) = playReply(markdown, fromCloud, null)

    private fun playReply(markdown: String, fromCloud: Boolean, talk: VoiceManager.Talk?) {
        val text = com.example.voice.SpeechText.prepare(markdown)
        if (text.isBlank()) return
        val pitch = _identity.value.voicePitch
        val speed = _identity.value.voiceSpeed * if (_driveMode.value && !_talkMode.value) com.example.voice.DriveMode.SPEED_FACTOR else 1f
        voiceEpoch++
        speechJob?.cancel()
        voiceManager.stopAll()
        if (!fromCloud || !_elevenLabsVoice.value || !cloudChatEnabled.value) {
            // While driving, show "speaking" at once so the hands-free loop doesn't open the mic in the gap.
            if (_driveMode.value) voiceManager.markPreparing()
            phoneVoice(text, pitch, speed, talk)
            return
        }
        voiceManager.markPreparing()
        val owner = _activeSession.value?.id
        speechJob = viewModelScope.launch {
            val audio = relaySpeech.fetch(text)
            if (!isActive || owner != _activeSession.value?.id) {
                audio.getOrNull()?.delete()
                if (isActive) voiceManager.stopAll()
                return@launch
            }
            val played = audio.getOrNull()?.let { voiceManager.playAudio(it, text, talk) } == true
            if (!played) {
                val reason = audio.exceptionOrNull()?.message ?: "the audio couldn't be played"
                voiceNotice("ElevenLabs voice unavailable ($reason). Using the phone's voice.")
                phoneVoice(text, pitch, speed, talk)
            }
        }
    }

    /** Stops whatever voice is running: listening, fetching an ElevenLabs reply, or speaking. */
    fun stopVoice() {
        cancelSpokenRemainder()
        voiceManager.stopAll()
    }

    private fun cancelSpokenRemainder() {
        voiceEpoch++
        retireReplyFace()
        speechJob?.cancel()
        speechJob = null
    }

    private fun phoneVoice(text: String, pitch: Float, speed: Float, talk: VoiceManager.Talk?) {
        if (!voiceManager.speak(text, pitch, speed, talk)) voiceNotice("The phone's voice isn't ready yet. Try again in a moment.")
    }

    /** A short message on screen. Safe from any thread: a Toast made off the main thread would crash. */
    fun voiceNotice(message: String) {
        val show = { android.widget.Toast.makeText(getApplication(), message, android.widget.Toast.LENGTH_LONG).show() }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) show()
        else android.os.Handler(android.os.Looper.getMainLooper()).post { show() }
    }

    // Encrypted backup and restore (audit 02, F-03). Nothing leaves the phone except to the file
    // the user picks; the passphrase is never stored.
    sealed interface BackupUiState {
        data object Idle : BackupUiState
        data class Working(val what: String) : BackupUiState
        data class Done(val message: String) : BackupUiState
        data class Failed(val message: String) : BackupUiState
        data class ConfirmRestore(val summary: com.example.backup.BackupManager.Summary) : BackupUiState
    }
    private val _backupState = MutableStateFlow<BackupUiState>(BackupUiState.Idle)
    val backupState: StateFlow<BackupUiState> = _backupState.asStateFlow()
    private val backupManager by lazy { com.example.backup.BackupManager(getApplication()) }
    private var pendingRestore: com.example.backup.BackupManager.Staged? = null

    fun dismissBackupMessage() {
        // Cancelling a restore removes the unlocked copy of the backup.
        pendingRestore?.discard()
        pendingRestore = null
        _backupState.value = BackupUiState.Idle
    }

    private fun backupError(e: Throwable): String = when (e) {
        is com.example.backup.BackupCrypto.BackupException -> e.message ?: "Something went wrong."
        is OutOfMemoryError -> "This phone ran out of memory. Close other apps and try again."
        else -> "Something went wrong (${e.message ?: e.javaClass.simpleName})."
    }

    fun exportBackup(uri: android.net.Uri, passphrase: CharArray) {
        _backupState.value = BackupUiState.Working("Encrypting your backup\u2026")
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            _backupState.value = try {
                backupManager.writeBackup(uri, passphrase)
                BackupUiState.Done("Backup saved. Keep the passphrase somewhere safe: without it the backup can't be opened.")
            } catch (e: Throwable) {
                BackupUiState.Failed("Backup not saved. ${backupError(e)}")
            } finally {
                passphrase.fill(' ')
            }
        }
    }

    fun inspectBackup(uri: android.net.Uri, passphrase: CharArray) {
        _backupState.value = BackupUiState.Working("Unlocking the backup\u2026")
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            _backupState.value = try {
                pendingRestore?.discard()
                val (summary, staged) = backupManager.inspect(uri, passphrase)
                pendingRestore = staged
                BackupUiState.ConfirmRestore(summary)
            } catch (e: Throwable) {
                BackupUiState.Failed("Nothing was changed. ${backupError(e)}")
            } finally {
                passphrase.fill(' ')
            }
        }
    }

    fun confirmRestore() {
        val entries = pendingRestore ?: return
        pendingRestore = null
        _backupState.value = BackupUiState.Working("Restoring\u2026 Aura will restart.")
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                backupManager.restore(entries)
                com.example.backup.BackupManager.restartApp(getApplication())
            } catch (e: Exception) {
                _backupState.value = BackupUiState.Failed(backupError(e))
            }
        }
    }

    // Why an approved action failed, shown on its card (kept for this session).
    private val _actionFailures = MutableStateFlow<Map<Long, String>>(emptyMap())
    val actionFailures: StateFlow<Map<Long, String>> = _actionFailures.asStateFlow()

    // Claude relay access: anonymous Firebase sign-in gives this install an "access ID",
    // which must be added to the relay's allowlist (AURA_ALLOWED_UIDS) before Claude answers.
    private val relayAuth = FirebaseRelayAuth()
    val relayConfigured: Boolean = BuildConfig.AURA_RELAY_URL.isNotBlank()
    private val _relayAccessId = MutableStateFlow(relayAuth.accessId())
    val relayAccessId: StateFlow<String?> = _relayAccessId.asStateFlow()
    private val _relayAccessStatus = MutableStateFlow<String?>(null)
    val relayAccessStatus: StateFlow<String?> = _relayAccessStatus.asStateFlow()

    fun requestRelayAccessId() {
        viewModelScope.launch {
            _relayAccessStatus.value = "Signing in\u2026"
            _relayAccessStatus.value = try {
                relayAuth.idToken()
                _relayAccessId.value = relayAuth.accessId()
                null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message ?: "Sign-in failed."
            }
        }
    }

    // Identity configuration loaded from SharedPreferences to survive app restarts
    private val _identity = MutableStateFlow(loadPersistedIdentity())
    val identity: StateFlow<AiIdentityConfig> = _identity.asStateFlow()

    private fun loadPersistedIdentity(): AiIdentityConfig {
        val name = identityPrefs.getString("name", "Aura") ?: "Aura"
        val archName = identityPrefs.getString("archetype", PersonalityArchetype.ANALYTICAL.name) ?: PersonalityArchetype.ANALYTICAL.name
        val archetype = try { PersonalityArchetype.valueOf(archName) } catch (e: Exception) { PersonalityArchetype.ANALYTICAL }
        val lenName = identityPrefs.getString("responseLength", ResponseLength.BALANCED.name) ?: ResponseLength.BALANCED.name
        val responseLength = try { ResponseLength.valueOf(lenName) } catch (e: Exception) { ResponseLength.BALANCED }
        val coreValues = identityPrefs.getString("coreValues", "Clarity, Autonomy, Proactivity, High Reliability, Learning")
            ?: "Clarity, Autonomy, Proactivity, High Reliability, Learning"
        val customDirectives = identityPrefs.getString(
            "customDirectives",
            "Proactively identify reusable insights, propose tasks when commitments are made, and respect human supervision."
        ) ?: "Proactively identify reusable insights, propose tasks when commitments are made, and respect human supervision."
        val voicePitch = identityPrefs.getFloat("voicePitch", 1.0f)
        val voiceSpeed = identityPrefs.getFloat("voiceSpeed", 1.05f)
        val autoSpeak = identityPrefs.getBoolean("autoSpeakResponses", false)
        // Absent on older installs: they get Star's agreed self file.
        val selfFile = identityPrefs.getString("selfFile", null) ?: com.example.data.model.StaraiSelf.DEFAULT

        return AiIdentityConfig(
            name = name,
            archetype = archetype,
            responseLength = responseLength,
            coreValues = coreValues,
            customDirectives = customDirectives,
            voicePitch = voicePitch,
            voiceSpeed = voiceSpeed,
            autoSpeakResponses = autoSpeak,
            selfFile = selfFile
        )
    }

    private fun savePersistedIdentity(config: AiIdentityConfig) {
        identityPrefs.edit()
            .putString("name", config.name)
            .putString("archetype", config.archetype.name)
            .putString("responseLength", config.responseLength.name)
            .putString("coreValues", config.coreValues)
            .putString("customDirectives", config.customDirectives)
            .putFloat("voicePitch", config.voicePitch)
            .putFloat("voiceSpeed", config.voiceSpeed)
            .putBoolean("autoSpeakResponses", config.autoSpeakResponses)
            .putString("selfFile", config.selfFile)
            .apply()
    }

    // Navigation & Context State
    private val _selectedTab = MutableStateFlow(com.example.ui.AuraTabs.STAR) // indices: see com.example.ui.AuraTabs
    val selectedTab: StateFlow<Int> = _selectedTab.asStateFlow()

    // Remembered across restarts (kept with the other privacy choices, so backups include it).
    private val _routingMode = MutableStateFlow(
        runCatching { HybridRoutingMode.valueOf(privacyPrefs.getString("routing_mode", null) ?: "") }
            .getOrDefault(HybridRoutingMode.AUTO_HYBRID)
    )
    val routingMode: StateFlow<HybridRoutingMode> = _routingMode.asStateFlow()

    private val _activeProject = MutableStateFlow<ProjectEntity?>(null)
    val activeProject: StateFlow<ProjectEntity?> = _activeProject.asStateFlow()

    // Streaming state for chat
    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    // While a reply is being written, keep it alive if the user leaves the app (see ReplyKeepAliveService).
    init {
        viewModelScope.launch {
            _isGenerating.collect { generating ->
                val app = getApplication<Application>()
                if (generating) com.example.ai.ReplyKeepAliveService.start(app, _identity.value.name)
                else com.example.ai.ReplyKeepAliveService.stop(app)
            }
        }
    }

    // ---- Starai's mascot: her expression follows what happens (see Mascot). ----

    // ---- Drive mode ----
    private val _driveMode = MutableStateFlow(false)
    /** A hands-free drive is on: the app shows only the drive screen. */
    val driveMode: StateFlow<Boolean> = _driveMode.asStateFlow()
    private var driveSessionId: Long? = null
    private val _driveBusy = MutableStateFlow(false)
    /** A drive turn is between "sent" and "reply handed to the voice": the mic must stay closed. */
    val driveBusy: StateFlow<Boolean> = _driveBusy.asStateFlow()
    private val _driveSummary = MutableStateFlow<String?>(null)
    /** After a drive: what Starai suggested and is waiting for a decision; null = nothing to show. */
    val driveSummary: StateFlow<String?> = _driveSummary.asStateFlow()
    fun clearDriveSummary() { _driveSummary.value = null }
    private val _talkMode = MutableStateFlow(false)
    /** The hands-free loop is running as talk mode (Star on screen in her outfit), not a drive. */
    val talkMode: StateFlow<Boolean> = _talkMode.asStateFlow()

    /**
     * Talk mode: the drive's hands-free loop for just talking with Star at home. It continues the open
     * chat, else the last talk-mode chat, else makes one. No Spotify opener, normal voice speed.
     */
    fun startTalk() = startDrive(talk = true)

    // ---- Spotify ----
    private val spotifyStore = com.example.spotify.SpotifyStore(application)
    private val spotify = com.example.spotify.SpotifyClient(spotifyStore)
    private val _spotifyConnected = MutableStateFlow(spotifyStore.connected)
    val spotifyConnected: StateFlow<Boolean> = _spotifyConnected.asStateFlow()
    private val _spotifyClientId = MutableStateFlow(spotifyStore.clientId)
    val spotifyClientId: StateFlow<String> = _spotifyClientId.asStateFlow()
    private val _spotifyPlayOpener = MutableStateFlow(spotifyStore.playOpener)
    val spotifyPlayOpener: StateFlow<Boolean> = _spotifyPlayOpener.asStateFlow()
    private val _spotifyMessage = MutableStateFlow<String?>(null)
    /** The last sign-in result or problem, shown on the Spotify card. */
    val spotifyMessage: StateFlow<String?> = _spotifyMessage.asStateFlow()

    fun setSpotifyClientId(id: String) {
        spotifyStore.clientId = id
        _spotifyClientId.value = spotifyStore.clientId
    }

    fun setSpotifyPlayOpener(on: Boolean) {
        spotifyStore.playOpener = on
        _spotifyPlayOpener.value = on
    }

    /** Starts the Spotify sign-in; returns the page to open, or null (with a message) if the Client ID is wrong. */
    fun spotifySignInUrl(): String? {
        val id = spotifyStore.clientId
        if (!com.example.spotify.SpotifyAuth.validClientId(id)) {
            _spotifyMessage.value = "Paste the Client ID from your Spotify developer app first (32 letters and numbers)."
            return null
        }
        val verifier = com.example.spotify.SpotifyAuth.randomToken()
        val state = com.example.spotify.SpotifyAuth.randomToken(16)
        spotifyStore.pendingVerifier = verifier
        spotifyStore.pendingState = state
        _spotifyMessage.value = null
        return com.example.spotify.SpotifyAuth.authorizeUrl(id, com.example.spotify.SpotifyAuth.challenge(verifier), state)
    }

    /** Spotify's redirect after sign-in (aura-spotify://callback?...). */
    fun finishSpotifySignIn(uri: String) {
        when (val result = com.example.spotify.SpotifyAuth.parseCallback(uri, spotifyStore.pendingState)) {
            is com.example.spotify.SpotifyAuth.Callback.Failed -> {
                spotifyStore.pendingVerifier = null
                spotifyStore.pendingState = null
                _spotifyMessage.value = result.message
            }
            is com.example.spotify.SpotifyAuth.Callback.Code -> viewModelScope.launch {
                _spotifyMessage.value = runCatching { spotify.exchange(result.code) }
                    .fold({ "Spotify is connected." }, { it.message ?: "Spotify sign-in failed." })
                _spotifyConnected.value = spotifyStore.connected
            }
        }
    }

    fun disconnectSpotify() {
        spotifyStore.signOut()
        _spotifyConnected.value = false
        _spotifyMessage.value = "Spotify is disconnected. Aura forgot its sign-in."
    }

    /** One quiet note about the opener, shown after the drive (never interrupts it). */
    private var driveNote: String? = null

    private fun startOpener() {
        if (!spotifyStore.connected || !spotifyStore.playOpener) return
        viewModelScope.launch {
            var result = spotify.playOpener()
            if (result is com.example.spotify.PlayResult.NoDevice) {
                // No Spotify device is open: open Spotify on this phone, then try once more.
                val app = getApplication<Application>()
                val opened = runCatching {
                    app.startActivity(
                        android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(result.trackUri))
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }.isSuccess
                if (opened) {
                    kotlinx.coroutines.delay(4000)
                    result = spotify.play(result.trackUri)
                    // Back to the drive screen (Android may not allow it; then the user switches back).
                    runCatching {
                        app.startActivity(
                            android.content.Intent(app, com.example.MainActivity::class.java)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                        )
                    }
                }
            }
            driveNote = when (result) {
                com.example.spotify.PlayResult.Played -> null
                com.example.spotify.PlayResult.PremiumRequired ->
                    "The opener didn't play: Spotify only lets apps start songs on Premium accounts."
                is com.example.spotify.PlayResult.NoDevice -> "The opener didn't play: Spotify wasn't open on any device."
                is com.example.spotify.PlayResult.Failed -> "The opener didn't play: ${result.message}"
            }
            _spotifyConnected.value = spotifyStore.connected
        }
    }

    private val drivePrefs = application.getSharedPreferences("aura_drive", android.content.Context.MODE_PRIVATE)
    private var driveStartedAt = 0L

    private val _driveMuted = MutableStateFlow(drivePrefs.getBoolean("muted", false))
    /** The drive mic is off until the user unmutes; kept across turns and drives. */
    val driveMuted: StateFlow<Boolean> = _driveMuted.asStateFlow()
    /** [remember] = false for an automatic pause (nothing heard several times), which isn't saved. */
    fun setDriveMuted(muted: Boolean, remember: Boolean = true) {
        _driveMuted.value = muted
        if (muted) voiceManager.cancelInterruption()
        if (remember) drivePrefs.edit().putBoolean("muted", muted).apply()
    }

    private val _drivePushToTalk = MutableStateFlow(drivePrefs.getBoolean("push_to_talk", false))
    /** Push-to-talk: the mic listens only while the drive button is held. */
    val drivePushToTalk: StateFlow<Boolean> = _drivePushToTalk.asStateFlow()
    fun setDrivePushToTalk(on: Boolean) {
        _drivePushToTalk.value = on
        if (on) voiceManager.cancelInterruption()
        drivePrefs.edit().putBoolean("push_to_talk", on).apply()
    }

    private val _driveSilenceMs = MutableStateFlow(
        drivePrefs.getLong("silence_ms", com.example.voice.DriveListening.DEFAULT_SILENCE_MS)
            .coerceIn(com.example.voice.DriveListening.MIN_SILENCE_MS, com.example.voice.DriveListening.MAX_SILENCE_MS)
    )
    /** How long a pause must last before what was said is sent. */
    val driveSilenceMs: StateFlow<Long> = _driveSilenceMs.asStateFlow()
    fun setDriveSilenceMs(ms: Long) {
        val v = ms.coerceIn(com.example.voice.DriveListening.MIN_SILENCE_MS, com.example.voice.DriveListening.MAX_SILENCE_MS)
        _driveSilenceMs.value = v
        drivePrefs.edit().putLong("silence_ms", v).apply()
    }

    /**
     * Starts a drive in the chat that's open, so Starai keeps the conversation (#115). With no chat
     * open, it continues the last drive's chat, or makes one and remembers it. Voice replies are
     * always on while driving. The Spotify opener runs on its own and never touches the chat.
     */
    fun startDrive(talk: Boolean = false) {
        if (_driveMode.value) return
        stopVoice()
        _driveSummary.value = null
        driveNote = null
        driveStartedAt = System.currentTimeMillis()
        _talkMode.value = talk
        if (!talk) startOpener()
        val lastKey = if (talk) "last_talk_session" else "last_session"
        viewModelScope.launch {
            val lastDrive = drivePrefs.getLong(lastKey, -1L).takeIf { it > 0 }
            val existing = com.example.voice.DriveMode.sessionToContinue(_activeSession.value?.id, lastDrive) { id ->
                chatRepository.getSessionById(id) != null
            }
            val id = if (existing != null) {
                if (_activeSession.value?.id != existing) {
                    _activeSession.value = chatRepository.getSessionById(existing)
                    loadChatMessages()
                }
                existing
            } else {
                val title = if (talk) com.example.voice.DriveMode.talkSessionTitle(driveStartedAt) else com.example.voice.DriveMode.sessionTitle(driveStartedAt)
                val newId = chatRepository.createNewSession(title = title, projectId = _activeProject.value?.id)
                _activeSession.value = chatRepository.getSessionById(newId) ?: ChatSessionEntity(id = newId, title = title)
                loadChatMessages()
                newId
            }
            drivePrefs.edit().putLong(lastKey, id).apply()
            driveSessionId = id
            _driveMode.value = true
        }
    }

    /**
     * Ends the drive and says what's waiting for approval (the cards are in the chat and in Approvals).
     * Returns the work that counts them, so a test can wait for it.
     */
    fun endDrive(): kotlinx.coroutines.Job? {
        if (!_driveMode.value) return null
        cancelSend()
        stopVoice()
        _driveMode.value = false
        val wasTalk = _talkMode.value
        _talkMode.value = false
        // A drive returns to the chat it was in, with its spoken turns; talk mode returns to Star's home.
        _selectedTab.value = if (wasTalk) com.example.ui.AuraTabs.STAR else com.example.ui.AuraTabs.CHAT
        val session = driveSessionId ?: return null
        driveSessionId = null
        return viewModelScope.launch {
            val actions = com.example.voice.DriveMode.actionIdsSince(chatRepository.getMessagesForSession(session).first(), driveStartedAt)
                .mapNotNull { taskActionDao.getActionById(it) }
            val waiting = com.example.voice.DriveMode.waiting(actions).size
            _driveSummary.value = listOfNotNull(
                (if (wasTalk) com.example.voice.DriveMode.talkSummary(_identity.value.name, waiting)
                else com.example.voice.DriveMode.summary(_identity.value.name, waiting)).takeIf { waiting > 0 },
                driveNote
            ).joinToString("\n\n").ifEmpty { null }
            driveNote = null
        }
    }

    // ---- Notebook ----
    private val notebookDao = db.notebookDao()
    val notebookEntries: StateFlow<List<com.example.data.model.NotebookEntryEntity>> = notebookDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** "Share Notebook with Starai": the notebook goes with every Claude chat (bounded, see CloudNotebook). */
    private val _shareNotebook = MutableStateFlow(privacyPrefs.getBoolean("share_notebook", true))
    val shareNotebook: StateFlow<Boolean> = _shareNotebook.asStateFlow()
    fun setShareNotebook(enabled: Boolean) {
        privacyPrefs.edit().putBoolean("share_notebook", enabled).apply()
        _shareNotebook.value = enabled
    }

    /** Returns false (and saves nothing) when the title is empty or something is too long. */
    fun addNotebookEntry(title: String, body: String, openQuestion: String?): Boolean {
        val clean = com.example.data.model.NotebookRules.clean(title, body, openQuestion) ?: return false
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            notebookDao.insert(com.example.data.model.NotebookEntryEntity(title = clean.title, body = clean.body, openQuestion = clean.openQuestion))
        }
        return true
    }

    fun editNotebookEntry(entry: com.example.data.model.NotebookEntryEntity, title: String, body: String, openQuestion: String?, resolved: Boolean): Boolean {
        val clean = com.example.data.model.NotebookRules.clean(title, body, openQuestion) ?: return false
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            notebookDao.update(
                entry.copy(
                    title = clean.title, body = clean.body, openQuestion = clean.openQuestion,
                    resolved = resolved && clean.openQuestion != null, updatedAt = System.currentTimeMillis()
                )
            )
        }
        return true
    }

    fun setNotebookResolved(entry: com.example.data.model.NotebookEntryEntity, resolved: Boolean) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            notebookDao.update(entry.copy(resolved = resolved && !entry.openQuestion.isNullOrBlank(), updatedAt = System.currentTimeMillis()))
        }
    }

    fun deleteNotebookEntry(entry: com.example.data.model.NotebookEntryEntity) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { notebookDao.delete(entry.id) }
    }

    /** "Entry 1", "Entry 2" to-dos from before the Notebook existed, offered for import until the user says "Not now". */
    private val _notebookImportDismissed = MutableStateFlow(privacyPrefs.getBoolean("notebook_import_dismissed", false))
    val notebookImportOffer: StateFlow<List<TodoEntity>> = kotlinx.coroutines.flow.combine(todoDao.observeVisible(), _notebookImportDismissed) { todos, dismissed ->
        if (dismissed) emptyList() else com.example.data.model.NotebookRules.importable(todos)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun dismissNotebookImport() {
        privacyPrefs.edit().putBoolean("notebook_import_dismissed", true).apply()
        _notebookImportDismissed.value = true
    }

    /** Makes each "Entry N" to-do a notebook entry, then moves the to-dos to Recently deleted (restorable). */
    fun importEntryTodos() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val now = System.currentTimeMillis()
            db.withTransaction {
                com.example.data.model.NotebookRules.importable(todoDao.getVisible()).forEach { todo ->
                    notebookDao.insert(com.example.data.model.NotebookRules.fromTodo(todo))
                    todoDao.update(todo.movedToDeleted(now))
                }
            }
            voiceNotice("Imported into the Notebook. The to-dos are in Recently deleted for 30 days.")
        }
    }

    // Expression stickers: a small Starai sticker by some replies, matching their tone.
    private val _expressionStickers = MutableStateFlow(privacyPrefs.getBoolean("expression_stickers", true))
    val expressionStickersEnabled: StateFlow<Boolean> = _expressionStickers.asStateFlow()
    fun setExpressionStickersEnabled(enabled: Boolean) {
        privacyPrefs.edit().putBoolean("expression_stickers", enabled).apply()
        _expressionStickers.value = enabled
    }

    /** Stickers picked in Settings: expression key to library file name, or [com.example.ai.ExpressionStickers.NONE]. */
    private val _chosenExpressionStickers = MutableStateFlow(
        com.example.ai.Expression.entries.mapNotNull { e -> privacyPrefs.getString("expression_sticker_${e.key}", null)?.let { e.key to it } }.toMap()
    )
    val chosenExpressionStickers: StateFlow<Map<String, String>> = _chosenExpressionStickers.asStateFlow()

    /** [file] = a library file name, [com.example.ai.ExpressionStickers.NONE], or null to go back to the automatic match. */
    fun chooseExpressionSticker(expression: com.example.ai.Expression, file: String?) {
        val key = "expression_sticker_${expression.key}"
        privacyPrefs.edit().apply { if (file == null) remove(key) else putString(key, file) }.apply()
        _chosenExpressionStickers.value = if (file == null) _chosenExpressionStickers.value - expression.key
        else _chosenExpressionStickers.value + (expression.key to file)
    }

    /** The sticker file shown for each expression (only those that have one); empty while the switch is off. */
    val expressionStickerFiles: StateFlow<Map<com.example.ai.Expression, String>> = kotlinx.coroutines.flow.combine(
        _expressionStickers, _chosenExpressionStickers, db.savedMediaDao().observeAll(), db.savedMediaDao().observeFolders()
    ) { on, chosen, items, folders ->
        if (!on) emptyMap()
        else com.example.ai.Expression.entries.mapNotNull { e ->
            com.example.ai.ExpressionStickers.fileFor(e, items, folders, chosen)?.let { e to it }
        }.toMap()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    private val _mascotEnabled = MutableStateFlow(privacyPrefs.getBoolean("mascot_enabled", true))
    val mascotEnabled: StateFlow<Boolean> = _mascotEnabled.asStateFlow()

    fun setMascotEnabled(enabled: Boolean) {
        privacyPrefs.edit().putBoolean("mascot_enabled", enabled).apply()
        _mascotEnabled.value = enabled
    }

    /** The latest reaction, shown for [com.example.ui.components.Mascot.MOMENT_MS]; null when none. */
    private val _mascotMoment = MutableStateFlow<com.example.ui.components.StaraiMood?>(null)
    private var mascotMomentJob: kotlinx.coroutines.Job? = null

    /** The hour of day, refreshed every few minutes, so she falls asleep (and wakes) on time. */
    private val mascotHour = kotlinx.coroutines.flow.flow {
        while (true) {
            emit(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
            kotlinx.coroutines.delay(5 * 60_000L)
        }
    }

    private val moodPrefs by lazy { getApplication<Application>().getSharedPreferences("aura_mood", android.content.Context.MODE_PRIVATE) }
    private val _keptMood = MutableStateFlow(loadKeptMood())
    /** The mood Star keeps between replies (see com.example.ai.MoodState); fades after a few hours. */
    val keptMood: StateFlow<com.example.ai.MoodState?> = _keptMood.asStateFlow()

    private fun loadKeptMood(): com.example.ai.MoodState? {
        val prefs = getApplication<Application>().getSharedPreferences("aura_mood", android.content.Context.MODE_PRIVATE)
        val feeling = com.example.ai.Feeling.of(prefs.getString("feeling", null)) ?: return null
        return com.example.ai.MoodState(feeling, prefs.getString("reason", null), prefs.getLong("since", 0L))
    }

    private fun keepMood(choice: com.example.ai.FeelTag.Choice) {
        val now = System.currentTimeMillis()
        moodPrefs.edit()
            .putString("feeling", choice.feeling.key)
            .putString("reason", choice.reason)
            .putLong("since", now)
            .apply()
        _keptMood.value = com.example.ai.MoodState(choice.feeling, choice.reason, now)
    }

    val staraiMood: StateFlow<com.example.ui.components.StaraiMood> =
        kotlinx.coroutines.flow.combine(_isGenerating, _mascotMoment, mascotHour, _keptMood) { generating, moment, hour, kept ->
            val fresh = com.example.ai.MoodPrompt.current(kept, System.currentTimeMillis())
            com.example.ui.components.Mascot.moodFor(generating, moment, hour, fresh?.feeling?.mascot)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.example.ui.components.StaraiMood.CONTENT)

    /** Shows a reaction for a few seconds; a newer one replaces it. */
    fun reactMascot(mood: com.example.ui.components.StaraiMood) {
        mascotMomentJob?.cancel()
        _mascotMoment.value = mood
        mascotMomentJob = viewModelScope.launch {
            kotlinx.coroutines.delay(com.example.ui.components.Mascot.MOMENT_MS)
            _mascotMoment.value = null
        }
    }

    private val _currentStreamingText = MutableStateFlow<String?>(null)
    val currentStreamingText: StateFlow<String?> = _currentStreamingText.asStateFlow()

    /** What Claude is doing while it writes, e.g. searching the web (null when nothing to show). */
    private val _streamingActivity = MutableStateFlow<String?>(null)
    val streamingActivity: StateFlow<String?> = _streamingActivity.asStateFlow()

    private val _streamingModelUsed = MutableStateFlow<AiModelUsed?>(null)
    val streamingModelUsed: StateFlow<AiModelUsed?> = _streamingModelUsed.asStateFlow()

    // Memory Search & Filter
    val memorySearchQuery = MutableStateFlow("")
    val selectedMemoryCategory = MutableStateFlow<MemoryCategory?>(null)

    // Data Flows from Room
    val allMemories = memoryRepository.getAllMemories().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    val filteredMemories = combine(allMemories, memorySearchQuery, selectedMemoryCategory) { memories, query, category ->
        memories.filter { mem ->
            val matchesQuery = query.isBlank() || mem.content.contains(query, ignoreCase = true)
            val matchesCategory = category == null || mem.category == category
            matchesQuery && matchesCategory
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allProjects = projectRepository.getAllProjects().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    val allProjectsWithDetails = projectRepository.getAllProjectsWithDetails().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    val pendingApprovalCount = taskActionDao.getPendingApprovalCount().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        0
    )

    val allTaskActions = taskActionDao.getAllActions().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    // ---- To-dos ----
    val visibleTodos: StateFlow<List<TodoEntity>> = todoDao.observeVisible()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val deletedTodos: StateFlow<List<TodoEntity>> = todoDao.observeDeleted()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val openTodoCount: StateFlow<Int> = todoDao.observeOpenCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    // ---- Folders and collapsible sections (to-dos and projects) ----
    private val sectionPrefs = com.example.data.local.SectionPrefs(application)
    /** Sections the user opened or closed; read with `isCollapsed(key)`. */
    val collapsedSections: StateFlow<Map<String, Boolean>> = sectionPrefs.collapsed
    fun toggleSection(key: String) = sectionPrefs.toggle(key)

    private val itemFolderDao = db.itemFolderDao()
    val todoFolders: StateFlow<List<com.example.data.model.ItemFolderEntity>> =
        itemFolderDao.observe(com.example.data.model.FolderKind.TODO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val projectFolders: StateFlow<List<com.example.data.model.ItemFolderEntity>> =
        itemFolderDao.observe(com.example.data.model.FolderKind.PROJECT)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun createItemFolder(kind: com.example.data.model.FolderKind, name: String) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val clean = com.example.data.model.LibraryFolders.clean(name)
            val problem = com.example.data.model.ItemFolders.problem(clean, itemFolderDao.get(kind))
            if (problem != null) { voiceNotice(problem); return@launch }
            runCatching { itemFolderDao.insert(com.example.data.model.ItemFolderEntity(kind = kind, name = clean)) }
                .onFailure { voiceNotice("Couldn't make the folder: ${it.message}") }
        }
    }

    fun renameItemFolder(folder: com.example.data.model.ItemFolderEntity, name: String) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val clean = com.example.data.model.LibraryFolders.clean(name)
            val problem = com.example.data.model.ItemFolders.problem(clean, itemFolderDao.get(folder.kind), exceptId = folder.id)
            if (problem != null) { voiceNotice(problem); return@launch }
            runCatching { itemFolderDao.rename(folder.id, clean) }
                .onFailure { voiceNotice("Couldn't rename the folder: ${it.message}") }
        }
    }

    /** Deletes the folder only: its to-dos or projects move to Unsorted. */
    fun deleteItemFolder(folder: com.example.data.model.ItemFolderEntity) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { itemFolderDao.delete(folder) }
                .onSuccess { sectionPrefs.forget(com.example.data.model.Sections.folder(folder.kind, folder.id)) }
                .onFailure { voiceNotice("Couldn't delete the folder: ${it.message}") }
        }
    }

    /** Moves a to-do into the folder called [folderName] (made if new); null or blank = Unsorted. */
    fun moveTodoToFolder(todo: TodoEntity, folderName: String?) = moveToFolder(folderName, com.example.data.model.FolderKind.TODO) {
        itemFolderDao.moveTodo(todo.id, it)
    }

    /** Moves a project into the folder called [folderName] (made if new); null or blank = Unsorted. */
    fun moveProjectToFolder(project: ProjectEntity, folderName: String?) = moveToFolder(folderName, com.example.data.model.FolderKind.PROJECT) {
        itemFolderDao.moveProject(project.id, it)
    }

    private fun moveToFolder(folderName: String?, kind: com.example.data.model.FolderKind, move: suspend (Long?) -> Unit) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val problem = folderName?.takeIf { it.isNotBlank() }?.let { name ->
                val existing = itemFolderDao.get(kind)
                if (existing.any { it.name.equals(com.example.data.model.LibraryFolders.clean(name), ignoreCase = true) }) null
                else com.example.data.model.ItemFolders.problem(name, existing)
            }
            if (problem != null) { voiceNotice(problem); return@launch }
            runCatching { db.withTransaction { move(itemFolderDao.folderIdFor(kind, folderName)) } }
                .onFailure { voiceNotice("Couldn't move it: ${it.message}") }
        }
    }

    // Due-date reminders: one notification at the chosen hour on the due day. Rescheduled
    // whenever to-dos change (added, edited, finished, deleted, restored, approved from chat).
    private val reminderPrefs = com.example.reminders.ReminderPrefs(application)
    private val _remindersEnabled = MutableStateFlow(reminderPrefs.enabled)
    val remindersEnabled: StateFlow<Boolean> = _remindersEnabled.asStateFlow()
    private val _reminderHour = MutableStateFlow(reminderPrefs.hour)
    val reminderHour: StateFlow<Int> = _reminderHour.asStateFlow()

    fun setRemindersEnabled(enabled: Boolean) {
        reminderPrefs.enabled = enabled
        _remindersEnabled.value = enabled
        resyncReminders()
    }

    fun setReminderHour(hour: Int) {
        reminderPrefs.hour = hour
        _reminderHour.value = reminderPrefs.hour
        resyncReminders()
    }

    /** Whether reminders play the user's own sound (from a video) instead of the phone's default. */
    private val _customAlertSound = MutableStateFlow(reminderPrefs.customSound != null)
    val customAlertSound: StateFlow<Boolean> = _customAlertSound.asStateFlow()

    /** Uses the sound of a stored video (its first 30 seconds) for reminders. */
    fun useAsAlertSound(name: String) {
        if (!com.example.reminders.AlertSounds.supported) {
            voiceNotice("Custom reminder sounds need Android 10 or newer.")
            return
        }
        viewModelScope.launch {
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val app = getApplication<Application>()
                    val video = com.example.data.model.MediaLibrary.find(app, name)?.takeIf { com.example.data.model.MediaLibrary.isVideoFile(name) }
                        ?: throw IllegalStateException("That video is no longer on this phone.")
                    val temp = java.io.File(app.cacheDir, "aura_alert_${System.nanoTime()}.m4a")
                    try {
                        com.example.reminders.AlertSounds.extractSound(video, temp)
                        val previous = reminderPrefs.customSound?.let { android.net.Uri.parse(it) }
                        val uri = com.example.reminders.AlertSounds.install(app, temp, previous)
                        com.example.reminders.Reminders.useSound(app, uri)
                    } finally {
                        temp.delete()
                    }
                }
            }
            result.onSuccess { _customAlertSound.value = true }
            voiceNotice(result.fold({ "Reminders now play this video's sound." }, { "Couldn't use its sound: ${it.message}" }))
        }
    }

    /** Back to the phone's default reminder sound; removes the sound Aura added. */
    fun resetAlertSound() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val app = getApplication<Application>()
            reminderPrefs.customSound?.let { com.example.reminders.AlertSounds.remove(app, android.net.Uri.parse(it)) }
            com.example.reminders.Reminders.useSound(app, null)
            _customAlertSound.value = false
        }
    }

    /** Puts a library picture on a to-do (shown in the list and in its reminder), or removes it with null. */
    fun setTodoImage(todo: TodoEntity, item: com.example.data.model.SavedMediaEntity?) {
        if (item != null && item.isVideo) return voiceNotice("Reminders can show a picture, not a video.")
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            todoDao.update(todo.copy(imageName = item?.fileName, updatedAt = System.currentTimeMillis()))
            if (item == null) deleteUnusedLibraryFiles()
        }
    }

    /** Puts a picture from the phone on a to-do: it's prepared like a chat image and kept with the to-do. */
    fun setTodoImageFromPhone(todo: TodoEntity, uri: android.net.Uri) {
        viewModelScope.launch {
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val app = getApplication<Application>()
                    val prepared = com.example.data.model.ChatImages.prepare(app, uri)
                    val name = com.example.data.model.MediaLibrary.writeIn(app, prepared.jpeg, prepared.extension)
                    todoDao.update(todo.copy(imageName = name, updatedAt = System.currentTimeMillis()))
                    deleteUnusedLibraryFiles()
                }
            }
            result.onFailure { voiceNotice(it.message ?: "That picture couldn't be used.") }
        }
    }

    private fun resyncReminders() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.example.reminders.Reminders.sync(getApplication(), todoDao.getOpen())
        }
    }

    init {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // Show anything that came due while the app was closed and the alarm didn't run.
            runCatching { com.example.reminders.Reminders.handleDue(getApplication()) }
            todoDao.observeVisible().collect { todos ->
                runCatching { com.example.reminders.Reminders.sync(getApplication(), todos.filter { !it.done }) }
            }
        }
    }

    /** Adds a to-do typed by the user. Returns false (and saves nothing) if the text breaks a limit. */
    fun addTodo(title: String, notes: String, dueEpochDay: Long?, projectId: Long?): Boolean {
        val (t, n) = TodoRules.clean(title, notes) ?: return false
        viewModelScope.launch {
            todoDao.insert(TodoEntity(title = t, notes = n, dueEpochDay = dueEpochDay, projectId = projectId, source = TodoSource.TYPED))
        }
        return true
    }

    fun editTodo(todo: TodoEntity, title: String, notes: String, dueEpochDay: Long?, projectId: Long?): Boolean {
        val updated = todo.edited(title, notes, dueEpochDay, projectId, System.currentTimeMillis()) ?: return false
        viewModelScope.launch { todoDao.update(updated) }
        return true
    }

    /** Ticks a to-do off, or reopens a finished one. */
    fun toggleTodoDone(todo: TodoEntity) {
        viewModelScope.launch {
            todoDao.update(todo.toggledDone(System.currentTimeMillis()))
            if (!todo.done) reactMascot(com.example.ui.components.Mascot.forTodoDone(todoDao.getOpen().size))
        }
    }

    /** Moves a to-do to Recently deleted (restorable for 30 days). */
    fun deleteTodo(todo: TodoEntity) {
        viewModelScope.launch { todoDao.update(todo.movedToDeleted(System.currentTimeMillis())) }
    }

    fun restoreTodo(todo: TodoEntity) {
        viewModelScope.launch { todoDao.update(todo.restored()) }
    }

    /** Removes a to-do from Recently deleted for good. */
    fun deleteTodoForever(todo: TodoEntity) {
        viewModelScope.launch {
            todoDao.deleteForever(todo.id)
            if (todo.imageName != null) deleteUnusedLibraryFiles()
        }
    }

    // Recent 5 Sessions for Persistent Drawer
    val recentSessions: StateFlow<List<ChatSessionEntity>> = chatRepository.getLastSessions(5)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

    private val _activeSession = MutableStateFlow<ChatSessionEntity?>(null)
    val activeSession: StateFlow<ChatSessionEntity?> = _activeSession.asStateFlow()

    // Active Chat Messages
    // No replay: opening a conversation must not replay old saves or memory sends.
    private val _replyFace = MutableStateFlow<com.example.rig.ReplyFace?>(null)
    internal val replyFace = _replyFace.asStateFlow()

    // Do not revive a completed reaction or start a delayed read-aloud over a new draft.
    private var editedDuringReply = false

    internal fun retireReplyFace() {
        _replyFace.value = null
    }

    internal fun onChatEdit() {
        retireReplyFace()
        val owner = _generatingSessionId.value
        if (sendJob != null && (owner == null || owner == _activeSession.value?.id)) {
            editedDuringReply = true
        }
        if (speechJob?.isActive == true || voiceManager.voiceState.value != VoiceState.IDLE ||
            voiceManager.utterance.value != null) {
            stopVoice()
        } else {
            // A spoken follow-up may be awaiting the preceding save with the mic already idle.
            voiceEpoch++
        }
    }

    private val _memoryCues = MutableSharedFlow<ChatMemoryCue>(extraBufferCapacity = 8)
    internal val memoryCues = _memoryCues.asSharedFlow()

    private val _chatMessages = MutableStateFlow<List<ChatMessageEntity>>(emptyList())
    val chatMessages: StateFlow<List<ChatMessageEntity>> = _chatMessages.asStateFlow()

    // ---- Summarize this chat ----
    private val chatSummaryPrefs = com.example.data.local.ChatSummaryPrefs(privacyPrefs)

    /** The user's "Offer to summarize quiet chats" switch. */
    val summaryAutoOffer: StateFlow<Boolean> = chatSummaryPrefs.autoOffer
    fun setSummaryAutoOffer(enabled: Boolean) = chatSummaryPrefs.setAutoOffer(enabled)

    private val summaryClock: Flow<Long> = kotlinx.coroutines.flow.flow {
        while (true) {
            emit(System.currentTimeMillis())
            kotlinx.coroutines.delay(30_000)
        }
    }

    /**
     * Whether the chat on screen should show the small "Summarize this chat?" offer: it has gone quiet (or the user
     * came back to it later), is long enough, hasn't been offered before and no reply is being written.
     */
    val summaryOffer: StateFlow<Boolean> = kotlinx.coroutines.flow.combine(
        _chatMessages, _activeSession, chatSummaryPrefs.handled, chatSummaryPrefs.autoOffer, summaryClock
    ) { messages, session, handled, enabled, now ->
        session != null && com.example.data.model.ChatSummary.shouldOffer(
            messages, now, handled = session.id in handled, enabled = enabled
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** "Not now": this chat is not offered a summary again. */
    fun dismissSummaryOffer() {
        _activeSession.value?.let { chatSummaryPrefs.markHandled(it.id) }
    }

    /**
     * "Summarize this chat": asks Claude for the summary in the fixed template and shows it as a draft Notebook
     * entry card. Nothing is saved until the user approves the card (they can edit it first). Returns false when it
     * can't start (and says why); the chat is marked so it isn't offered a summary again.
     */
    fun summarizeChat(): Boolean {
        val session = _activeSession.value
        val messages = _chatMessages.value
        when {
            _isGenerating.value -> return false
            session == null || messages.none { it.sender == Sender.USER } -> { voiceNotice("There's nothing to summarize yet."); return false }
            !cloudChatEnabled.value -> { voiceNotice("Summaries are written by Claude. Turn on \"Cloud chat\" in Settings first."); return false }
            messages.none { it.sender == Sender.AI && it.modelUsed == AiModelUsed.CLOUD } -> {
                voiceNotice("There's nothing from Claude in this chat to summarize yet."); return false
            }
        }
        val started = sendMessage(com.example.data.model.ChatSummary.REQUEST_TEXT, summarize = true)
        if (started) chatSummaryPrefs.markHandled(session!!.id)
        return started
    }


    init {
        loadChatMessages()
        seedInitialDataIfNeeded()
        // An action left EXECUTING means the app was killed mid-run; its writes were rolled back.
        viewModelScope.launch { actionExecutor.recoverInterrupted() }
        // Images from chats deleted while the app was closed (or before a crash) are removed.
        deleteUnusedImages()
        // Chats and sharing of a project Starai removed while the app was closed during its undo window.
        viewModelScope.launch { finishRemovedProjects() }
        // Recently deleted to-dos are kept for 30 days, then removed for good.
        viewModelScope.launch { todoDao.purgeDeletedBefore(TodoRules.purgeCutoff(System.currentTimeMillis())) }
    }

    fun setSelectedTab(tabIndex: Int) {
        _selectedTab.value = tabIndex
    }

    private val wardrobePrefs by lazy { getApplication<Application>().getSharedPreferences("aura_wardrobe", android.content.Context.MODE_PRIVATE) }
    private val _wardrobe = MutableStateFlow(loadWardrobe())
    /** What Star is wearing, why, and since when. She changes it herself (see [com.example.ai.OutfitTag]). */
    val wardrobe: StateFlow<com.example.ai.WardrobeState> = _wardrobe.asStateFlow()

    private fun loadWardrobe(): com.example.ai.WardrobeState {
        val prefs = getApplication<Application>().getSharedPreferences("aura_wardrobe", android.content.Context.MODE_PRIVATE)
        val outfit = com.example.ai.Outfit.of(prefs.getString("outfit", null)) ?: com.example.ai.Outfit.DEFAULT
        return com.example.ai.WardrobeState(outfit, prefs.getString("reason", null), prefs.getString("since", null))
    }

    /** Applies Star's choice from a reply's tag, with her reason. */
    private fun wearOutfit(choice: com.example.ai.OutfitTag.Choice) {
        val since = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        wardrobePrefs.edit()
            .putString("outfit", choice.outfit.key)
            .putString("reason", choice.reason)
            .putString("since", since)
            .apply()
        _wardrobe.value = com.example.ai.WardrobeState(choice.outfit, choice.reason, since)
    }

    /** "Suggest" in Star's closet: puts a suggestion in the chat box for the user to send (or not). She decides. */
    fun suggestOutfit(outfit: com.example.ai.Outfit) {
        _chatDraft.value = "How about the ${outfit.title.lowercase()} today?"
        _selectedTab.value = com.example.ui.AuraTabs.CHAT
    }

    private val _chatDraft = MutableStateFlow<String?>(null)
    /** Text to put in Chat's message box once (e.g. an outfit suggestion); Chat clears it. */
    val chatDraft: StateFlow<String?> = _chatDraft.asStateFlow()
    fun consumeChatDraft() { _chatDraft.value = null }

    /** Set just before a Talk message from Star's home is sent; read and cleared by [sendMessage]. */
    private var speakNextReply = false

    /**
     * Talk on Star's home: sends what was heard as a message and has her read the reply aloud
     * (her ElevenLabs voice when that's on, else the phone's). The user stays on her home screen.
     * Anything she proposes still waits for approval in Chat. Returns false if nothing was sent.
     */
    fun sendFromHome(spoken: String): Boolean {
        if (spoken.isBlank()) return false
        speakNextReply = true
        val sent = sendMessage(spoken.trim())
        if (!sent) speakNextReply = false
        return sent
    }

    // A user can interrupt playback before the first answer is saved. Keep that
    // answer in history, and serialize the next turn behind its owner's job.
    internal fun sendSpokenTurn(
        spoken: String, home: Boolean, stillAllowed: (() -> Boolean)? = null, sent: (Long) -> Unit = {}
    ) {
        val previous = sendJob
        val session = _activeSession.value?.id
        val epoch = voiceEpoch
        viewModelScope.launch {
            previous?.join()
            if (stillAllowed?.invoke() == false || previous?.isCancelled == true ||
                epoch != voiceEpoch || sendJob != null ||
                session != _activeSession.value?.id) return@launch
            val at = System.currentTimeMillis()
            if (home) {
                if (!_driveMode.value && _selectedTab.value == com.example.ui.AuraTabs.STAR &&
                    sendFromHome(spoken)) sent(at)
            } else if (_talkMode.value && _driveMode.value && !_driveMuted.value && !_drivePushToTalk.value) {
                sendMessage(spoken)
            }
        }
    }

    fun setRoutingMode(mode: HybridRoutingMode) {
        privacyPrefs.edit().putString("routing_mode", mode.name).apply()
        _routingMode.value = mode
    }

    private var chatJob: kotlinx.coroutines.Job? = null

    fun selectSession(session: ChatSessionEntity) {
        _activeSession.value = session
        // Leave the previous project at once, before anything can be sent: looking up the new
        // chat's project takes a moment, and a message sent meanwhile must not carry the old one
        // (audit 04, A4-02).
        if (_activeProject.value?.id != session.associatedProjectId) _activeProject.value = null
        loadChatMessages()
        // The chat decides the project: opening a project's chat makes that project active, and
        // opening any other chat leaves the project, so a shared project is only ever sent in its
        // own chat and the header always matches the chat on screen (audit 03, A3-08).
        viewModelScope.launch {
            val project = session.associatedProjectId?.let { projectRepository.getProjectById(it) }
            if (_activeSession.value?.id == session.id) _activeProject.value = project
        }
    }

    fun startNewChatSession(title: String = "New Conversation") {
        viewModelScope.launch {
            val newId = chatRepository.createNewSession(title = title, projectId = _activeProject.value?.id)
            val session = chatRepository.getSessionById(newId)
            _activeSession.value = session ?: ChatSessionEntity(id = newId, title = title)
            loadChatMessages()
        }
    }

    /** Reads an image the user picked and prepares it on the phone (upright, shrunk, no metadata). */
    suspend fun prepareImage(uri: android.net.Uri): Result<com.example.data.model.ChatImages.Prepared> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.example.data.model.ChatImages.prepare(getApplication(), uri) }
        }

    /** Copies a video the user picked into Aura's storage and takes its still frames, on the phone. */
    suspend fun prepareVideo(uri: android.net.Uri): Result<com.example.data.model.ChatVideos.Prepared> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.example.data.model.ChatVideos.prepare(getApplication(), uri) }
        }

    /** Decodes a picked audio clip on the phone, then has the relay's OpenAI listener describe it. */
    suspend fun listenToAudio(uri: android.net.Uri): Result<com.example.data.model.ChatAudio.Heard> {
        val prepared = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.example.data.model.ChatAudio.prepare(getApplication(), uri) }
        }
        val (wav, duration) = prepared.getOrElse { return Result.failure(it) }
        return relayMedia.listen(wav, duration).recoverCatching { throw IllegalStateException(listenFailed(it)) }
    }

    /** Has Starai's own voice read a short line, then has the listener describe it. */
    suspend fun listenToOwnVoice(): Result<com.example.data.model.ChatAudio.Heard> {
        val name = _identity.value.name.ifBlank { "Starai" }
        val line = "Hi, it's $name. This is what my voice sounds like when I talk with you."
        return relayMedia.listenToVoice(line).recoverCatching { throw IllegalStateException(listenFailed(it)) }
    }

    private fun listenFailed(e: Throwable) = "The listener couldn't hear that: ${e.message ?: "unknown error"}."

    /** A video's sound (first minute), decoded on the phone and described by the relay's OpenAI listener. */
    suspend fun listenToVideo(video: com.example.data.model.ChatVideos.Prepared): Result<com.example.data.model.ChatAudio.Heard> {
        val sound = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.example.data.model.ChatAudio.soundOfVideo(video.file) }
        }.getOrElse { return Result.failure(IllegalStateException(listenFailed(it))) }
            ?: return Result.failure(IllegalStateException("That video has no sound Aura can read."))
        return relayMedia.listen(sound.first, sound.second, timeline = true).recoverCatching { throw IllegalStateException(listenFailed(it)) }
    }

    /** Whether a picked file is a video (otherwise it's treated as an image). */
    fun isVideo(uri: android.net.Uri): Boolean =
        com.example.data.model.ChatVideos.isVideoType(getApplication<Application>().contentResolver.getType(uri))

    /** Deletes stored images that no message refers to any more (after chats are cleared or deleted). */
    private fun deleteUnusedImages() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val inUse = db.chatMessageDao().imageNamesInUse()
                    .flatMap { com.example.data.model.Attachments.names(it) }.toSet()
                com.example.data.model.ChatImages.deleteUnused(getApplication(), inUse)
                com.example.data.model.ChatVideos.deleteUnused(getApplication(), inUse)
            }
        }
    }

    fun deleteChatSession(session: ChatSessionEntity) {
        viewModelScope.launch {
            if (_activeSession.value?.id == session.id) cancelSend()
            chatRepository.deleteSession(session.id)
            chatSummaryPrefs.forget(session.id)
            if (_activeSession.value?.id == session.id) {
                val remaining = recentSessions.value.filter { it.id != session.id }
                if (remaining.isNotEmpty()) {
                    _activeSession.value = remaining.first()
                } else {
                    val newId = chatRepository.createNewSession("New Conversation")
                    _activeSession.value = chatRepository.getSessionById(newId)
                }
                loadChatMessages()
            }
            deleteUnusedImages()
        }
    }

    fun setActiveProject(project: ProjectEntity?) {
        _activeProject.value = project
        viewModelScope.launch {
            if (project != null) {
                var projectSession = chatRepository.getSessionForProject(project.id)
                if (projectSession == null) {
                    val newId = chatRepository.createNewSession(title = project.title, projectId = project.id)
                    projectSession = chatRepository.getSessionById(newId)
                }
                _activeSession.value = projectSession
            } else if (_activeSession.value?.associatedProjectId != null) {
                // Leaving a project also leaves its chat, so the chat on screen never belongs to a
                // project the header no longer shows. Goes to the latest general chat, or a new one.
                _activeSession.value = chatRepository.getAllSessions().firstOrNull()?.firstOrNull { it.associatedProjectId == null }
                    ?: chatRepository.getSessionById(chatRepository.createNewSession("New Conversation"))
            }
            loadChatMessages()
        }
    }

    private var loadedSession: Long? = null

    private fun loadChatMessages() {
        val next = _activeSession.value?.id
        if (loadedSession != null && loadedSession != next) stopVoice()
        loadedSession = next
        if (_replyFace.value?.session != next) retireReplyFace()
        chatJob?.cancel()
        chatJob = viewModelScope.launch {
            val session = _activeSession.value
            val project = _activeProject.value
            val flow = when {
                session != null -> chatRepository.getMessagesForSession(session.id)
                project != null -> chatRepository.getMessagesForProject(project.id)
                else -> chatRepository.getGlobalMessages()
            }
            flow.collect { msgs ->
                _chatMessages.value = msgs
            }
        }
    }

    /**
     * Sends a message. Returns false, and does nothing, if it can't be sent right now (it is blank,
     * or a reply is still being written), so the caller can keep the text instead of losing it.
     */
    fun sendMessage(
        text: String,
        images: List<com.example.data.model.ChatImages.Prepared> = emptyList(),
        video: com.example.data.model.ChatVideos.Prepared? = null,
        audio: com.example.data.model.ChatAudio.Heard? = null,
        /** What the listener heard in [video]'s sound, when the user left "Include sound" on. */
        videoSound: com.example.data.model.ChatAudio.Heard? = null,
        /** "Summarize this chat": Claude answers in the summary template and the reply becomes a draft Notebook card. */
        summarize: Boolean = false
    ): Boolean {
        if ((text.isBlank() && images.isEmpty() && video == null && audio == null) || _isGenerating.value) return false
        // Talk on Star's home: this one reply is read aloud even with auto-speak off. Cleared here, so it never lingers.
        _replyFace.value = null
        editedDuringReply = false
        val speakThisReply = speakNextReply
        speakNextReply = false
        if (speechJob?.isActive == true) stopVoice()
        val voiceAtSend = ++voiceEpoch
        val isTalkTurn = !summarize && (speakThisReply || (_driveMode.value && _talkMode.value))
        val useExternal = _elevenLabsVoice.value
        val interruptible = if (isTalkTurn && _voiceInterruptions.value &&
            (speakThisReply || (!_drivePushToTalk.value && !_driveMuted.value))
        ) VoiceManager.Talk(home = speakThisReply) else null
        val allowEarly = isTalkTurn && (!useExternal || _earlyElevenLabs.value)
        val currentProj = _activeProject.value
        // Set before anything else runs, so a second tap can't send the message twice.
        _isGenerating.value = true
        if (_driveMode.value) _driveBusy.value = true
        _currentStreamingText.value = ""
        _streamingModelUsed.value = null

        val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val thisJob = coroutineContext[kotlinx.coroutines.Job]
            var sessionId: Long? = null
            var early: TalkStream? = null
            var handedOff = false
            try {
                if (_activeSession.value == null) {
                    val newId = chatRepository.createNewSession(title = "New Conversation", projectId = currentProj?.id)
                    _activeSession.value = chatRepository.getSessionById(newId)
                    loadChatMessages()
                }
                val currentSessionId = _activeSession.value?.id ?: 1L
                sessionId = currentSessionId
                _generatingSessionId.value = currentSessionId

                // Earlier Claude exchanges in this chat, read before the new message is saved.
                // Only used if this message goes to the cloud.
                val earlier = chatRepository.getMessagesForSession(currentSessionId).first()
                val linkedActions = earlier.mapNotNull { it.proposedActionId }.distinct()
                    .mapNotNull { taskActionDao.getActionById(it) }.associateBy { it.id }
                val cloudHistory = CloudHistory.fromMessages(
                    earlier, actions = linkedActions, since = historyCutoff(),
                    maxExchanges = if (summarize) com.example.data.model.ChatSummary.MAX_EXCHANGES else CloudHistory.MAX_EXCHANGES
                )
                val full = _fullAccess.value
                val sharePersonal = full || sharePersonalContext.value
                val shareLibrary = full || _shareLibraryPictures.value
                val openTodosNow = if (full || shareTodos.value) todoDao.getOpen() else emptyList()
                val sharedTodoList = com.example.ai.CloudTodos.from(openTodosNow)
                val sharedTodoTotal = com.example.ai.CloudTodos.openCount(openTodosNow)
                val allProjects = if (full && !summarize) {
                    val every = projectRepository.getAllProjectsSnapshot()
                    com.example.ai.CloudProjects.overview(
                        every, every.flatMap { projectRepository.getMilestonesForProjectList(it.id) }, todoDao.getOpen()
                    )
                } else emptyList()
                val sharedProject = currentProj?.takeIf { full || it.id in sharedProjectIds.value }?.let { p ->
                    com.example.ai.CloudProjects.from(
                        project = p,
                        milestones = projectRepository.getMilestonesForProjectList(p.id),
                        todos = todoDao.getOpen(),
                        notes = projectRepository.getArtifactsForProject(p.id).first()
                    )
                }

                // 1. Insert User Message
                // Attached images and video are stored on the phone with the message, then sent once
                // with it (the video as still frames).
                val imageNames = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    images.map { com.example.data.model.ChatImages.save(getApplication(), it) } +
                        listOfNotNull(video?.let { com.example.data.model.ChatVideos.save(getApplication(), it) })
                }
                val program = _attachedProgram.value
                _attachedProgram.value = null
                val programNote = program?.let { com.example.programs.ProgramChange.noteForClaude(it) }
                val userMsg = ChatMessageEntity(
                    sender = Sender.USER,
                    text = (text.trim() + (program?.let { "\n\n[Program attached: ${it.title}]" } ?: "") +
                        (audio?.let { "\n\n" + com.example.data.model.ChatAudio.messageText(it) } ?: "") +
                        (videoSound?.takeIf { video != null }?.let { "\n\n" + com.example.data.model.ChatVideos.soundText(it) } ?: "")).trim(),
                    associatedProjectId = currentProj?.id,
                    sessionId = currentSessionId,
                    imageName = com.example.data.model.Attachments.join(imageNames)
                )
                chatRepository.insertMessage(userMsg)

                // Refresh active session snippet/title
                val updatedSess = chatRepository.getSessionById(currentSessionId)
                if (updatedSess != null && _activeSession.value?.id == currentSessionId) {
                    _activeSession.value = updatedSess
                }

                val references = referencesFor(text)
                val sentFrames = video?.let { prepared ->
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val videos = com.example.data.model.ChatVideos
                        videos.chatFrames(prepared, videos.file(getApplication(), imageNames.last()),
                            videoSound, images.size + references.size) { ensureActive() }
                    }
                }.orEmpty()
                val memories = memoryRepository.getActiveMemories()
                val projects = projectRepository.getAllProjectsSnapshot()
                val sharedNotebook = if ((full || _shareNotebook.value) && !summarize) notebookDao.getAll() else emptyList()

                hybridAiEngine.processHybridRequest(
                    // With a clip, what the listener heard goes with the words (it's stored the same way).
                    prompt = (text.trim() +
                        (audio?.let { "\n\n" + com.example.data.model.ChatAudio.messageText(it) } ?: "") +
                        (videoSound?.takeIf { video != null }?.let { "\n\n" + com.example.data.model.ChatVideos.soundText(it) } ?: "")).trim(),
                    // A clip is for Starai (Claude): in Auto it isn't answered by the phone's keyword replies.
                    mode = if (summarize || (audio != null && _routingMode.value == HybridRoutingMode.AUTO_HYBRID)) HybridRoutingMode.FORCE_CLOUD else _routingMode.value,
                    identity = _identity.value,
                    activeMemories = memories,
                    projects = projects,
                    currentProject = currentProj,
                    userSettings = userSettings.value,
                    allowCloudRequest = cloudChatEnabled.value,
                    history = cloudHistory,
                    sharePersonalContext = sharePersonal,
                    // A summary request uses no tools and no extras: just the chat, answered in the template.
                    allowProposals = claudeProposals.value && !summarize,
                    sharedTodos = sharedTodoList,
                    sharedTodosTotal = sharedTodoTotal,
                    sharedProject = sharedProject,
                    allProjects = allProjects,
                    fullAccess = full && !summarize,
                    allowWebSearch = webSearch.value && !summarize,
                    allowLinkReading = linkReading.value && !summarize,
                    allowMedia = mediaGeneration.value && !summarize,
                    allowLibrarySave = imageNames.isNotEmpty(),
                    images = images.map { it.jpeg } + sentFrames.map { it.jpeg },
                    videoFrames = sentFrames.size,
                    videoSound = video != null && videoSound != null,
                    attachmentNote = listOfNotNull(
                        video?.takeIf { sentFrames.isNotEmpty() }?.let {
                            com.example.data.model.ChatVideos.noteForClaude(it.durationMs, sentFrames, picturesBefore = images.size + references.size, sound = videoSound)
                        },
                        programNote,
                        audio?.let { com.example.data.model.ChatAudio.noteForClaude(it) }
                    ).joinToString("\n\n").ifEmpty { null },
                    references = references,
                    allowPrograms = programsEnabled.value && cloudChatEnabled.value && !summarize,
                    programs = programDao.getAll(),
                    programAttached = program != null,
                    // The newest picture Starai made in this chat, so it can offer to save it (with approval).
                    newestPicture = earlier.lastOrNull {
                        it.sender == Sender.AI && it.modelUsed == AiModelUsed.MEDIA && it.imageName != null &&
                            com.example.data.model.ChatImages.isValidName(it.imageName)
                    }?.imageName,
                    // Named library items and programs, so Claude can propose tidying them (both switches needed).
                    ownItems = if (claudeProposals.value && sharePersonal && !summarize) {
                        val dao = db.savedMediaDao()
                        com.example.ai.CloudItems.from(dao.getAll(), dao.getFolders(), programDao.getAll())
                    } else null,
                    allowExpressions = _expressionStickers.value && !summarize,
                    wardrobe = if (summarize) null else _wardrobe.value,
                    moodGuide = if (summarize) null else com.example.ai.MoodPrompt.guide(_keptMood.value, System.currentTimeMillis()),
                    notebook = com.example.ai.CloudNotebook.from(sharedNotebook),
                    notebookEntries = com.example.ai.CloudNotebook.readEntries(sharedNotebook),
                    libraryView = if (shareLibrary && !summarize) com.example.ai.PhoneLibraryImageView(
                        getApplication(), db.savedMediaDao(),
                        videoAllowed = { _shareLibraryVideos.value },
                        listen = { wav, length -> relayMedia.listen(wav, length, timeline = true) }
                    ) { (_fullAccess.value || _shareLibraryPictures.value) && cloudChatEnabled.value } else null,
                    drive = _driveMode.value && !summarize,
                    talk = _talkMode.value && !summarize,
                    homeTalk = speakThisReply && !summarize,
                    // Spoken conversation (drives, talk mode, Talk on Star's home) may use the quicker model.
                    quick = _quickVoiceModel.value && !summarize && (_driveMode.value || speakThisReply),
                    summaryGuide = if (summarize) com.example.data.model.ChatSummary.guide() else null
                ).collect { state ->
                    when (state) {
                        is HybridAiState.Starting -> {}
                        is HybridAiState.Streaming -> {
                            val visible = com.example.ai.ExpressionTag.stripStreaming(
                                com.example.ai.FeelTag.stripStreaming(com.example.ai.OutfitTag.stripStreaming(com.example.rig.GestureTag.strip(state.text)))
                            )
                            _currentStreamingText.value = visible
                            if (allowEarly && early == null && state.modelUsed == AiModelUsed.CLOUD &&
                                voiceEpoch == voiceAtSend && sendJob === thisJob && !editedDuringReply &&
                                _activeSession.value?.id == currentSessionId &&
                                voiceManager.voiceState.value == VoiceState.IDLE && _cloudChatEnabled.value) {
                                val first = SpokenOpening.find(visible)
                                if (first != null && SpeechText.prepare(visible).startsWith(first + " ")) {
                                    val stream = TalkStream(first)
                                    early = stream
                                    startStream(stream, currentSessionId, useExternal, interruptible)
                                }
                            }
                            _streamingModelUsed.value = state.modelUsed
                            // New text means the search is done and Claude is writing again.
                            _streamingActivity.value = null
                        }
                        is HybridAiState.Searching -> _streamingActivity.value = "Searching the web for \u201c${state.query}\u201d\u2026"
                        is HybridAiState.ReadingLink -> _streamingActivity.value = "Reading ${com.example.ai.ChatLinks.host(state.url)}\u2026"
                        is HybridAiState.Completed -> {
                            _isGenerating.value = false
                            _currentStreamingText.value = null
                            _streamingActivity.value = null
                            _streamingModelUsed.value = null

                            // Save proposed action if any
                            // A summary reply becomes a draft Notebook card made on the phone from the template;
                            // anything else Claude said (or no Claude answer at all) is not turned into a card.
                            val summaryDraft = if (summarize && state.modelUsed == AiModelUsed.CLOUD) {
                                val sess = _activeSession.value
                                com.example.data.model.ChatSummary.draft(
                                    com.example.rig.GestureTag.strip(state.fullText),
                                    chatTitle = sess?.title.orEmpty(),
                                    dateMillis = (earlier.maxOfOrNull { it.timestamp } ?: System.currentTimeMillis())
                                )
                            } else null
                            val cardToSave = if (summarize) summaryDraft else state.proposedAction
                            var actionId: Long? = null
                            if (cardToSave != null) {
                                actionId = taskActionDao.insertAction(cardToSave)
                                // Full access: her change is applied straight away; removals and upgrade drafts stay cards.
                                if (!summarize && full && com.example.data.model.FullAccess.appliesWithoutCard(cardToSave.actionType)) {
                                    taskActionDao.getActionById(actionId)?.let { approveFromChat(it, currentSessionId) }
                                }
                            }

                            // Star's <<outfit:...>> choice is applied here and never reaches the chat.
                            val outfitTagged = com.example.ai.OutfitTag.parse(com.example.rig.GestureTag.strip(state.fullText))
                            if (!summarize && state.modelUsed == AiModelUsed.CLOUD) outfitTagged.choice?.let(::wearOutfit)
                            // Her <<feel:...>> mood change is kept between replies and never reaches the chat.
                            val feelTagged = com.example.ai.FeelTag.parse(outfitTagged.text)
                            if (!summarize && state.modelUsed == AiModelUsed.CLOUD) feelTagged.choice?.let(::keepMood)
                            // The <<mood:...>> tag never reaches the chat; its expression is kept only when allowed.
                            val tagged = com.example.ai.ExpressionTag.parse(feelTagged.text).let { parsed ->
                                if (!summarize) parsed
                                else parsed.copy(
                                    text = if (summaryDraft != null) {
                                        "I've drafted a summary of this chat below. Read it, edit it if you like, then approve it to save it in your Notebook. Nothing is saved until you approve."
                                    } else if (state.modelUsed == AiModelUsed.CLOUD) {
                                        "I couldn't turn that into a summary this time, so nothing was drafted. You can try \u201cSummarize this chat\u201d again."
                                    } else "I couldn't reach Claude, so no summary was drafted. Try \u201cSummarize this chat\u201d again when you're online.",
                                    expression = null
                                )
                            }
                            val expression = if (!_expressionStickers.value) null else com.example.ai.ExpressionRules.keep(
                                tagged.expression,
                                previousReplyExpression = earlier.lastOrNull { it.sender == Sender.AI }?.expression,
                                userText = text,
                                replyText = tagged.text
                            )

                            // Save AI message to DB
                            val aiMsg = ChatMessageEntity(
                                sender = Sender.AI,
                                text = tagged.text,
                                expression = expression?.key,
                                modelUsed = state.modelUsed,
                                reasoningExplanation = state.reasoningRationale,
                                associatedProjectId = currentProj?.id,
                                sessionId = currentSessionId,
                                proposedActionId = actionId,
                                sentMemoryIds = state.sentMemoryIds.takeIf { it.isNotEmpty() }?.joinToString(","),
                                // Until the tool runs: an image is being made, a video waits for the user's OK.
                                toolStatus = state.toolStatus ?: when (val media = state.mediaRequest) {
                                    is com.example.ai.MediaRequest.Image ->
                                        com.example.ai.ToolStatus.image(media.sticker, com.example.ai.ToolStatus.Status.RUNNING)
                                    is com.example.ai.MediaRequest.Video ->
                                        com.example.ai.ToolStatus.video(com.example.ai.ToolStatus.Status.PENDING_APPROVAL)
                                    null -> null
                                }
                            )
                            val replyId = chatRepository.insertMessage(aiMsg)
                            // The database and memory updates can suspend. Recheck ownership
                            // after each wait without discarding the actual saved answer.
                            fun performHere() = sendJob === thisJob && !editedDuringReply &&
                                (!isTalkTurn || voiceEpoch == voiceAtSend) &&
                                _activeSession.value?.id == currentSessionId
                            if (!summarize && performHere()) {
                                val tone = expression?.key ?: feelTagged.choice?.feeling?.key?.takeIf {
                                    state.modelUsed == AiModelUsed.CLOUD
                                }
                                _replyFace.value = com.example.rig.ReplyFace.plan(
                                    currentSessionId, replyId, text, tagged.text, tone,
                                    if (state.modelUsed == AiModelUsed.CLOUD) com.example.rig.GestureTag.read(state.fullText)
                                    else emptyList(),
                                    android.os.SystemClock.elapsedRealtime()
                                )
                            }
                            if (state.sentMemoryIds.isNotEmpty()) {
                                db.memoryDao().markSent(state.sentMemoryIds, System.currentTimeMillis())
                                _memoryCues.tryEmit(ChatMemoryCue.Sent(currentSessionId, state.sentMemoryIds.distinct().size))
                            }
                            state.mediaRequest?.let { onMediaRequested(it, currentSessionId, currentProj?.id, images.firstOrNull()?.jpeg, replyId, references) }
                            state.librarySave?.let { saveAttachmentsToLibrary(imageNames, it, replyId) }

                            // If auto-speak enabled, speak the answer
                            if (performHere() && (_identity.value.autoSpeakResponses || _driveMode.value || speakThisReply)) {
                                val started = early
                                if (started == null) {
                                    playReply(tagged.text, state.modelUsed == AiModelUsed.CLOUD, interruptible)
                                } else if (state.modelUsed == AiModelUsed.CLOUD) {
                                    started.finish(SpeechText.prepare(tagged.text))
                                    handedOff = true
                                }
                            }
                            _driveBusy.value = false
                        }
                        is HybridAiState.Error -> {
                            reactMascot(com.example.ui.components.StaraiMood.ANNOYED)
                            _isGenerating.value = false
                            _driveBusy.value = false
                            _currentStreamingText.value = null
                            _streamingActivity.value = null
                            val errorMsg = ChatMessageEntity(
                                sender = Sender.AI,
                                text = "Error: ${state.message}",
                                modelUsed = AiModelUsed.NONE,
                                reasoningExplanation = "Model execution encountered an error.",
                                associatedProjectId = currentProj?.id,
                                sessionId = currentSessionId
                            )
                            chatRepository.insertMessage(errorMsg)
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Say what happened in the chat instead of leaving it waiting for a reply.
                android.util.Log.w("AuraViewModel", "Sending a message failed", e)
                val failedIn = sessionId
                if (failedIn != null) {
                    runCatching {
                        chatRepository.insertMessage(
                            ChatMessageEntity(
                                sender = Sender.AI,
                                text = "Aura couldn't finish this reply (${e.message ?: e.javaClass.simpleName}). Try sending it again.",
                                modelUsed = AiModelUsed.NONE,
                                reasoningExplanation = "Something went wrong inside Aura while handling this message.",
                                associatedProjectId = currentProj?.id,
                                sessionId = failedIn
                            )
                        )
                    }
                }
            } finally {
                if (early != null && !handedOff && voiceEpoch == voiceAtSend) stopVoice()
                // Whatever happened (finished, failed or cancelled), the chat must accept messages again.
                // (If the chat was cleared or deleted meanwhile, [cancelSend] already did this.)
                if (sendJob === thisJob) {
                    _driveBusy.value = false
                    sendJob = null
                    _generatingSessionId.value = null
                    _isGenerating.value = false
                    _currentStreamingText.value = null
                    _streamingActivity.value = null
                    _streamingModelUsed.value = null
                }
            }
        }
        sendJob = job
        job.start()
        return true
    }

    /**
     * The chat the reply in progress belongs to (null when none, or before its chat is known), so
     * only that chat shows the reply being written when the user looks at another one meanwhile.
     */
    private val _generatingSessionId = MutableStateFlow<Long?>(null)
    val generatingSessionId: StateFlow<Long?> = _generatingSessionId.asStateFlow()

    /** The reply being produced, if any. */
    private var sendJob: kotlinx.coroutines.Job? = null

    /** Stops the reply in progress (its chat was cleared or deleted) so it isn't saved afterwards. */
    private fun cancelSend() {
        stopVoice()
        sendJob?.cancel()
        sendJob = null
        _driveBusy.value = false
        _generatingSessionId.value = null
        _isGenerating.value = false
        _currentStreamingText.value = null
        _streamingActivity.value = null
        _streamingModelUsed.value = null
    }

    /**
     * Runs an approved action. If the card's version differs from the stored one (the user edited
     * its fields), the edit is saved first, and only while the action is still waiting for approval.
     */
    fun approveAction(action: TaskActionEntity) = executeApproval(action, null)

    internal fun approveFromChat(action: TaskActionEntity, sessionId: Long) =
        executeApproval(action, sessionId)

    private fun executeApproval(action: TaskActionEntity, sessionId: Long?) {
        viewModelScope.launch {
            val current = taskActionDao.getActionById(action.id) ?: return@launch
            if (current.status != com.example.data.model.ActionStatus.PROPOSED) return@launch
            if (action != current) {
                taskActionDao.updateAction(action.copy(status = current.status, createdAt = current.createdAt))
            }
            // The executor records APPROVED_EXECUTED only when the operation succeeds, FAILED otherwise,
            // and refuses to run an action that is no longer PROPOSED (double tap, second screen).
            // A project can't be removed from inside its own chat: the chat it's being asked in would go with it.
            if (action.actionType == com.example.data.model.ActionType.DELETE_PROJECT &&
                runCatching { org.json.JSONObject(action.payloadJson).optLong("itemId", -1) }.getOrNull() == _activeSession.value?.associatedProjectId
            ) {
                _actionFailures.value = _actionFailures.value + (action.id to "Open a chat outside this project to remove it.")
                return@launch
            }
            val result = actionExecutor.execute(action.id)
            if (result is com.example.actions.ActionResult.Failed) {
                _actionFailures.value = _actionFailures.value + (action.id to result.reason)
                reactMascot(com.example.ui.components.StaraiMood.ANNOYED)
            } else if (result is com.example.actions.ActionResult.Succeeded) {
                if (sessionId != null && action.actionType == com.example.data.model.ActionType.SAVE_MEMORY) {
                    _memoryCues.tryEmit(ChatMemoryCue.Saved(sessionId))
                }
                holdFileForUndo(action)
                finishProjectRemovalLater(action)
                reactMascot(com.example.ui.components.Mascot.forApproval(action.actionType, todoDao.getOpen().size))
            }
        }
    }

    /** Library files of removals that can still be undone; kept on disk until the undo window has passed. */
    private val undoableFiles = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Puts back what an approved removal took away (within 30 seconds of approving it). */
    fun undoRemoval(action: TaskActionEntity) {
        viewModelScope.launch {
            val result = actionExecutor.undoRemoval(action.id)
            voiceNotice(
                when (result) {
                    is com.example.actions.ActionResult.Failed -> "Couldn't undo: ${result.reason}"
                    else -> "Undone: it's back."
                }
            )
        }
    }

    /** After an approved picture removal, its file is deleted only once Undo is no longer offered. */
    private fun holdFileForUndo(action: TaskActionEntity) {
        if (action.actionType != com.example.data.model.ActionType.DELETE_PICTURE) return
        val file = runCatching { org.json.JSONObject(action.payloadJson).optString("fileName") }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
        undoableFiles += file
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.delay(com.example.data.model.ItemRemoval.UNDO_MS + 2_000)
            undoableFiles -= file
            deleteUnusedLibraryFiles()
        }
    }

    fun dismissAction(action: TaskActionEntity) {
        viewModelScope.launch {
            taskActionDao.dismissIfProposed(action.id)
        }
    }

    fun addManualMemory(content: String, category: MemoryCategory, importance: Int) {
        viewModelScope.launch {
            memoryRepository.insertMemory(
                MemoryEntity(
                    content = content.trim(),
                    category = category,
                    importance = importance,
                    source = MemorySource.TYPED
                )
            )
        }
    }

    /** The memories listed under a reply as sent with it (ones deleted since are left out). */
    suspend fun memoriesSentWith(message: ChatMessageEntity): List<MemoryEntity> {
        val ids = message.sentMemoryIds?.split(",")?.mapNotNull { it.trim().toLongOrNull() }.orEmpty()
        if (ids.isEmpty()) return emptyList()
        val found = db.memoryDao().getByIds(ids).associateBy { it.id }
        return ids.mapNotNull { found[it] }
    }

    // One-time offer after smart memory arrives: existing Never memories may become When relevant.
    private val _offerRelevantUpgrade = MutableStateFlow(!privacyPrefs.getBoolean("relevant_upgrade_offered", false))
    val offerRelevantUpgrade: StateFlow<Boolean> = _offerRelevantUpgrade.asStateFlow()

    fun answerRelevantUpgrade(accept: Boolean) {
        privacyPrefs.edit().putBoolean("relevant_upgrade_offered", true).apply()
        _offerRelevantUpgrade.value = false
        if (accept) viewModelScope.launch { db.memoryDao().neverToRelevant() }
    }

    /** Sets when a memory may be sent to Claude. Lowering it also stops older messages being sent. */
    fun setMemorySharing(memory: MemoryEntity, choice: com.example.data.model.MemorySharing) {
        if (choice == memory.sharing) return
        viewModelScope.launch {
            if (choice.ordinal < memory.sharing.ordinal) markSharingReduced()
            memoryRepository.updateMemory(memory.withSharing(choice))
        }
    }

    /** Saves the user's edit of a memory; blank text is ignored. */
    fun editMemory(memory: MemoryEntity, content: String, category: MemoryCategory, importance: Int) {
        val updated = memory.edited(content, category, importance, System.currentTimeMillis()) ?: return
        viewModelScope.launch {
            memoryRepository.updateMemory(updated)
        }
    }

    fun toggleMemoryActive(memory: MemoryEntity) {
        viewModelScope.launch {
            memoryRepository.setMemoryActive(memory.id, !memory.isActive)
        }
    }

    fun deleteMemory(memory: MemoryEntity) {
        viewModelScope.launch {
            // A deliberate deletion must not cause starter memories to reappear.
            memoryPrefs.edit().putBoolean("memory_initialized", true).apply()
            memoryRepository.deleteMemory(memory)
        }
    }

    fun clearAllMemories() {
        viewModelScope.launch {
            // This operation is intentionally limited to the memories table.
            memoryPrefs.edit().putBoolean("memory_initialized", true).apply()
            memoryRepository.clearAllMemories()
        }
    }

    fun createProject(title: String, description: String, category: String) {
        viewModelScope.launch {
            val id = projectRepository.insertProject(
                ProjectEntity(
                    title = title,
                    description = description,
                    category = category,
                    status = ProjectStatus.PLANNING
                )
            )
            projectRepository.insertMilestone(
                MilestoneEntity(
                    projectId = id,
                    title = "Phase 1: Foundation & Setup",
                    isCompleted = false
                )
            )
        }
    }

    fun updateProjectStatus(project: ProjectEntity, status: ProjectStatus) {
        viewModelScope.launch {
            projectRepository.updateProject(project.copy(status = status))
        }
    }

    fun deleteProject(project: ProjectEntity) {
        viewModelScope.launch {
            if (_activeProject.value?.id == project.id) {
                _activeProject.value = null
            }
            if (_activeSession.value?.associatedProjectId == project.id) cancelSend()
            projectRepository.deleteProject(project)
            // Its to-dos stay, just without a project.
            todoDao.clearProject(project.id)
            programDao.clearProject(project.id)
            finishProjectDeletion(project.id)
        }
    }

    /**
     * What goes once a project row is gone: its chats (they can quote the project's notes, audit 03, A3-09), its
     * section state and its sharing (a later project could reuse the id and must not inherit it). Used when the user
     * deletes a project, and when a removal Starai proposed can no longer be undone.
     */
    private suspend fun finishProjectDeletion(projectId: Long) {
        db.chatMessageDao().deleteForProjectChats(projectId)
        db.chatSessionDao().deleteForProject(projectId)
        val open = _activeSession.value
        if (open != null && chatRepository.getSessionById(open.id) == null) {
            val next = chatRepository.getAllSessions().firstOrNull()?.firstOrNull()
                ?: chatRepository.getSessionById(chatRepository.createNewSession("New Conversation"))
            _activeSession.value = next
            _activeProject.value = next?.associatedProjectId?.let { projectRepository.getProjectById(it) }
            loadChatMessages()
        }
        sectionPrefs.forget(com.example.data.model.Sections.projectTodos(projectId))
        setProjectShared(projectId, false)
        deleteUnusedImages()
    }

    /**
     * After an approved project removal, its chats and sharing are kept until Undo is no longer offered, then
     * removed unless it was undone.
     */
    private fun finishProjectRemovalLater(action: TaskActionEntity) {
        if (action.actionType != com.example.data.model.ActionType.DELETE_PROJECT) return
        viewModelScope.launch {
            kotlinx.coroutines.delay(com.example.data.model.ItemRemoval.UNDO_MS + 2_000)
            finishRemovedProjects()
        }
    }

    /**
     * Finishes every project removal that can no longer be undone: chats and sharing left behind by a project that is
     * gone (also after the app was closed during the undo window).
     */
    private suspend fun finishRemovedProjects() {
        val now = System.currentTimeMillis()
        val pending = taskActionDao.projectRemovalsSince(now - com.example.data.model.ItemRemoval.UNDO_MS)
            .mapNotNull { com.example.data.model.ItemRemoval.pendingProject(it, now) }.toSet()
        val existing = projectRepository.getAllProjectsSnapshot().map { it.id }.toSet()
        val gone = (db.chatSessionDao().projectIdsWithoutProject() + _sharedProjectIds.value.filter { it !in existing })
            .toSet() - pending
        for (id in gone) finishProjectDeletion(id)
    }

    fun addMilestone(projectId: Long, title: String) {
        viewModelScope.launch {
            projectRepository.insertMilestone(
                MilestoneEntity(
                    projectId = projectId,
                    title = title,
                    isCompleted = false
                )
            )
        }
    }

    fun toggleMilestoneCompleted(milestone: MilestoneEntity) {
        viewModelScope.launch {
            projectRepository.setMilestoneCompleted(milestone.id, !milestone.isCompleted)
        }
    }

    fun getMilestonesFlow(projectId: Long) = projectRepository.getMilestonesForProject(projectId)

    fun getArtifactsFlow(projectId: Long): Flow<List<ProjectArtifactEntity>> = projectRepository.getArtifactsForProject(projectId)

    fun addArtifact(projectId: Long, title: String, content: String, type: String = "NOTE") {
        viewModelScope.launch {
            projectRepository.insertArtifact(
                ProjectArtifactEntity(
                    projectId = projectId,
                    title = title,
                    content = content,
                    type = type
                )
            )
        }
    }

    fun updateArtifact(artifact: ProjectArtifactEntity, title: String, content: String) {
        if (title.isBlank()) return
        viewModelScope.launch { projectRepository.updateArtifact(artifact.copy(title = title.trim(), content = content)) }
    }

    /** Reads a text file or PDF the user picked into a project note (on the phone). Returns a reason on failure. */
    suspend fun readTextFile(uri: android.net.Uri): Result<Pair<String, String>> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val resolver = getApplication<Application>().contentResolver
            val name = resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: "Imported file"
            val bytes = resolver.openInputStream(uri)?.use { input ->
                val buffer = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    buffer.write(chunk, 0, n)
                    if (buffer.size() > com.example.data.model.PdfText.MAX_BYTES) throw IllegalArgumentException("That file is larger than 10 MB.")
                }
                buffer.toByteArray()
            } ?: throw IllegalArgumentException("Couldn't open that file.")
            val text = if (com.example.data.model.PdfText.isPdf(bytes)) {
                com.example.data.model.PdfText.extract(getApplication(), bytes)
            } else {
                com.example.data.model.NoteImport.decode(bytes)
            }
            name to text
        }
    }

    fun deleteArtifact(artifact: ProjectArtifactEntity) {
        viewModelScope.launch {
            projectRepository.deleteArtifact(artifact)
        }
    }

    fun updateIdentity(newConfig: AiIdentityConfig) {
        _identity.value = newConfig
        savePersistedIdentity(newConfig)
    }

    suspend fun clearCurrentChatDirect() {
        cancelSend()
        val sess = _activeSession.value
        val proj = _activeProject.value
        if (sess != null) {
            chatRepository.clearSessionChat(sess.id)
            _activeSession.value = chatRepository.getSessionById(sess.id)
        } else if (proj == null) {
            chatRepository.clearGlobalChat()
        } else {
            chatRepository.clearProjectChat(proj.id)
        }
        _currentStreamingText.value = null
        _streamingActivity.value = null
        _isGenerating.value = false
        _chatMessages.value = emptyList()
        deleteUnusedImages()
    }

    fun clearCurrentChat() {
        viewModelScope.launch {
            clearCurrentChatDirect()
        }
    }

    private fun seedInitialDataIfNeeded() {
        viewModelScope.launch {
            // Never recreate demo conversations or welcome messages.
            // Reuse an existing conversation, or create one empty conversation
            // only when the user has none.
            val sessions = chatRepository.getAllSessions().first()
            val sessionToUse = sessions.firstOrNull()
                ?: chatRepository.createNewSession("New Conversation")
                    .let { chatRepository.getSessionById(it) }

            if (_activeSession.value == null && sessionToUse != null) {
                _activeSession.value = sessionToUse
                loadChatMessages()
            }

            // Never invent memories. Aura only stores what the user saves or approves.
            // Memories created by older versions are left alone; the user can delete them.

            // Do not recreate demo projects or milestones when the project list is empty.
        }
    }

    override fun onCleared() {
        super.onCleared()
        voiceManager.cleanup()
    }

    companion object {
        /** [openSettingsAt]: the Spotify card. */
        const val SETTINGS_SPOTIFY = "spotify"
        const val SETTINGS_APARTMENT = "apartment"
    }
}

/** Privacy setting: conversation history older than this (epoch ms) is never sent to Claude. */
private const val HISTORY_CUTOFF_KEY = "cloud_history_since"
