package com.example.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.data.model.AiIdentityConfig
import com.example.data.model.AiModelUsed
import com.example.data.model.MemoryEntity
import com.example.data.model.ProjectEntity
import com.example.data.model.TaskActionEntity
import com.example.data.model.UserSettingsEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow

enum class HybridRoutingMode(val label: String, val description: String) {
    AUTO_HYBRID("Auto Hybrid Router", "Claude answers when online and cloud chat is on; typed commands (remember…, add task:, create project…) and offline messages stay on this phone"),
    FORCE_LOCAL("Local Model Only", "100% on-device offline edge reasoning"),
    FORCE_CLOUD("Cloud Claude", "Anthropic's Claude via your private Aura relay")
}

sealed interface HybridAiState {
    data object Starting : HybridAiState
    data class Streaming(val text: String, val modelUsed: AiModelUsed) : HybridAiState
    /** Claude is searching the web for [query] while it writes the reply. */
    data class Searching(val query: String) : HybridAiState
    data class ReadingLink(val url: String) : HybridAiState
    data class Completed(
        val fullText: String,
        val modelUsed: AiModelUsed,
        val latencyMs: Long,
        val reasoningRationale: String,
        val proposedAction: TaskActionEntity? = null,
        /** An image or video Claude asked to create in this reply. */
        val mediaRequest: MediaRequest? = null,
        /** Claude asked to keep this message's attachments in the library. */
        val librarySave: LibrarySave? = null,
        /** Ids of the memories that went to Claude with this request (shown under the reply). */
        val sentMemoryIds: List<Long> = emptyList(),
        /** A tool call that already failed before anything ran (see [ToolStatus]); stored on the reply. */
        val toolStatus: String? = null
    ) : HybridAiState
    data class Error(val message: String) : HybridAiState
}

class HybridAiEngine(
    private val context: Context,
    private val localEngine: LocalModelEngine = LocalModelEngine(),
    private val cloudEngine: AiProvider = ClaudeRelayProvider.create(),
    private val onlineStatusOverride: (() -> Boolean)? = null
) {

    private fun isOnline(): Boolean {
        onlineStatusOverride?.let { return it() }
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Inspects query characteristics to determine if local execution is ideal.
     */
    /**
     * Auto mode, online, cloud chat on: Claude answers everything except a few typed commands that
     * the phone handles itself (and that never need to leave it). A command must START the message,
     * so "I prefer Kotlin, explain coroutines" or "who are you?" go to Claude, not to canned replies.
     */
    fun shouldRouteToLocal(prompt: String): Boolean {
        val lower = prompt.trim().lowercase()
        return LOCAL_COMMANDS.any { lower.startsWith(it) } || lower == "show memories"
    }

    fun processHybridRequest(
        prompt: String,
        mode: HybridRoutingMode,
        identity: AiIdentityConfig,
        activeMemories: List<MemoryEntity>,
        projects: List<ProjectEntity>,
        currentProject: ProjectEntity? = null,
        userSettings: UserSettingsEntity? = null,
        allowCloudRequest: Boolean = false,
        /** Earlier cloud exchanges of this conversation (see [CloudHistory]); sent only to the cloud. */
        history: List<ChatTurn> = emptyList(),
        /** The user's "share with Claude" switch: profile + memories they marked. Off = nothing personal. */
        sharePersonalContext: Boolean = false,
        /** The user's "Let Claude propose changes" switch: Claude may suggest one change per reply as a card. */
        allowProposals: Boolean = false,
        /** Open to-dos to share, already chosen by the user's "Share open to-dos" switch (empty = off). */
        sharedTodos: List<CloudTodo> = emptyList(),
        /** Total open to-dos, when [sharedTodos] may be capped. */
        sharedTodosTotal: Int = sharedTodos.size,
        /** Set only when the user shared the project being chatted in. */
        sharedProject: CloudProject? = null,
        /** Every project, briefly; only with "Full access for Starai" on. */
        allProjects: List<CloudProjectSummary> = emptyList(),
        /** "Full access for Starai" is on (her changes apply without a card, except removals). */
        fullAccess: Boolean = false,
        /** The user's "Let Claude search the web" switch. */
        allowWebSearch: Boolean = false,
        /** The user's "Let Claude open links" switch. */
        allowLinkReading: Boolean = false,
        /** The user's "Let Claude create images and videos" switch. */
        allowMedia: Boolean = false,
        /** The message has attachments Claude may save to the library. */
        allowLibrarySave: Boolean = false,
        /** Images attached to [prompt] (JPEGs, prepared on the phone). Only Claude can read them. */
        images: List<ByteArray> = emptyList(),
        /** How many of [images], at the end, are still frames from a video. */
        videoFrames: Int = 0,
        videoSound: Boolean = false,
        /** Said to Claude before [prompt], about the attachments. */
        attachmentNote: String? = null,
        /**
         * Library pictures the message mentions by name. Sent only if the message goes to Claude anyway;
         * unlike attachments, they never decide where it goes.
         */
        references: List<ReferenceImage> = emptyList(),
        /** The user's "Let Starai make programs" switch. */
        allowPrograms: Boolean = false,
        /** Saved programs, so a proposed change can name the program it changes. */
        programs: List<com.example.data.model.ProgramEntity> = emptyList(),
        /** A program is attached to [prompt] (in [attachmentNote]): only Claude can change it. */
        programAttached: Boolean = false,
        /** The newest picture Starai made in this chat (chat image name), so Claude may propose saving it. */
        newestPicture: String? = null,
        /** Library items and programs Claude may propose changing; sent only with proposals and sharing on. */
        ownItems: CloudItems? = null,
        /** The user's expression stickers switch. */
        allowExpressions: Boolean = false,
        /** Star's wardrobe (see [WardrobePrompt]). */
        wardrobe: WardrobeState? = null,
        moodGuide: String? = null,
        /** The shortened Notebook preview (the user's notebook switch); null = none. */
        notebook: CloudNotebook? = null,
        /** Every Notebook entry, in full, for the read tool. Empty when the notebook isn't shared. */
        notebookEntries: List<NotebookReadEntry> = emptyList(),
        /** Drive mode is on. */
        drive: Boolean = false,
        talk: Boolean = false,
        quick: Boolean = false,
        /** "Summarize this chat": the task and template for Claude (see ChatSummary.guide); null = a normal message. */
        summaryGuide: String? = null,
        libraryView: LibraryImageView? = null,
        homeTalk: Boolean = false
    ): Flow<HybridAiState> = flow {
        emit(HybridAiState.Starting)
        val online = isOnline()

        // The phone can't read images, so a message with one goes to Claude or isn't answered.
        // Never answered on the phone as if the image weren't there.
        if (images.isNotEmpty() || programAttached) {
            val what = if (images.isEmpty()) "change programs" else "see pictures and videos"
            val blocked = when {
                images.isEmpty() && !allowCloudRequest -> notice(
                    "Nothing was sent: only Claude can $what, and cloud chat is off. Turn on \"Cloud chat\" in Settings \u2192 Cloud AI.",
                    "Program attached with cloud chat off; nothing was sent."
                )
                images.isEmpty() && mode == HybridRoutingMode.FORCE_LOCAL -> notice(
                    "Nothing was sent: Local mode can't $what. Switch to Auto or Cloud.",
                    "Program attached in Local mode; nothing was sent."
                )
                images.isEmpty() && !online -> notice(
                    "You're offline, and only Claude can $what. Nothing was sent; try again when you're connected.",
                    "Program attached while offline; nothing was sent."
                )
                !allowCloudRequest -> notice(
                    "Nothing was sent: only Claude can see pictures and videos, and cloud chat is off. Turn on \"Cloud chat\" " +
                        "in Settings \u2192 Cloud AI to ask about what you attached.",
                    "Image attached with cloud chat off; nothing was sent."
                )
                mode == HybridRoutingMode.FORCE_LOCAL -> notice(
                    "Nothing was sent: Local mode can't see pictures or videos. Switch to Auto or Cloud to ask Claude about what you attached.",
                    "Image attached in Local mode; nothing was sent."
                )
                !online -> notice(
                    "You're offline, and only Claude can see pictures and videos. Nothing was sent; try again when you're connected.",
                    "Image attached while offline; nothing was sent."
                )
                else -> null
            }
            if (blocked != null) {
                emit(blocked)
                return@flow
            }
        }

        val routeToLocal = when (mode) {
            HybridRoutingMode.FORCE_LOCAL -> true
            HybridRoutingMode.FORCE_CLOUD -> !online // Force cloud unless device is strictly offline
            HybridRoutingMode.AUTO_HYBRID -> !online || (images.isEmpty() && !programAttached && shouldRouteToLocal(prompt))
        }

        // Cloud use is explicitly opt-in.
        if (!routeToLocal && !allowCloudRequest) {
            if (mode == HybridRoutingMode.FORCE_CLOUD) {
                emit(notice(
                    "Nothing was sent: cloud chat is off. Turn on \"Cloud chat\" in Settings \u2192 Cloud AI, " +
                        "or switch to Auto or Local mode.",
                    "Cloud-only mode with cloud chat turned off."
                ))
            } else {
                val localResult = localEngine.processQuery(prompt, identity, activeMemories, projects, currentProject, userSettings)
                emit(
                    HybridAiState.Completed(
                        fullText = localResult.responseText,
                        modelUsed = AiModelUsed.LOCAL,
                        latencyMs = localResult.latencyMs,
                        reasoningRationale = "Cloud chat is off, so this was answered on this phone and nothing was sent.",
                        proposedAction = localResult.proposedAction
                    )
                )
            }
            return@flow
        }

        if (routeToLocal) {
            if (mode == HybridRoutingMode.FORCE_CLOUD) {
                emit(notice(
                    "You're offline, and Cloud-only mode can't answer without a connection. Nothing was sent.",
                    "Cloud-only mode while offline."
                ))
                return@flow
            }
            val localResult = localEngine.processQuery(prompt, identity, activeMemories, projects, currentProject, userSettings)
            val rationale = when {
                mode == HybridRoutingMode.FORCE_LOCAL -> "Local-only mode: answered on this phone; nothing was sent."
                !online -> "Offline: answered on this phone; nothing was sent."
                else -> "Auto mode: a simple command, answered on this phone; nothing was sent."
            }
            emit(
                HybridAiState.Completed(
                    fullText = localResult.responseText,
                    modelUsed = AiModelUsed.LOCAL,
                    latencyMs = localResult.latencyMs,
                    reasoningRationale = rationale,
                    proposedAction = localResult.proposedAction
                )
            )
            return@flow
        }

        val providerRequest = AiProviderRequest(
            prompt = prompt,
            identity = identity,
            activeMemories = activeMemories,
            currentProject = currentProject,
            userSettings = userSettings,
            history = history,
            allowProposals = allowProposals,
            allowWebSearch = allowWebSearch,
            allowLinkReading = allowLinkReading,
            allowMedia = allowMedia,
            allowLibrarySave = allowLibrarySave,
            allowPrograms = allowPrograms,
            allowSavePicture = newestPicture != null,
            images = references.mapNotNull { it.bytes } + images,
            videoFrames = videoFrames,
            videoSound = videoSound,
            referenceLabels = references.filter { it.bytes != null }.map { it.label },
            attachmentNote = listOfNotNull(referenceNote(references), attachmentNote).joinToString("\n\n").ifEmpty { null },
            ownItems = ownItems,
            allowExpressions = allowExpressions,
            wardrobe = wardrobe,
            moodGuide = moodGuide,
            notebook = notebook,
            notebookEntries = notebookEntries,
            drive = drive,
            talk = talk,
            homeTalk = homeTalk,
            quick = quick,
            summaryGuide = summaryGuide
        ).forCloud(sharePersonalContext).copy(
            openTodos = sharedTodos.take(CloudTodos.MAX),
            openTodosTotal = if (sharedTodos.isEmpty()) 0 else maxOf(sharedTodosTotal, sharedTodos.take(CloudTodos.MAX).size),
            sharedProject = sharedProject,
            allProjects = allProjects,
            fullAccess = fullAccess,
            libraryView = libraryView
        )

        var streamedText = ""
        var failure: String? = null
        var completed: AiProviderEvent.Completed? = null
        // catch{} only sees provider (upstream) failures, never exceptions from our own collector,
        // which keeps Kotlin's flow exception rules intact (audit FB-07).
        cloudEngine.generateStream(providerRequest)
            .catch { e ->
                // A cancelled chat/request must stop; it must not launch fallback work.
                if (e is CancellationException) throw e
                emit(AiProviderEvent.Error(e.message ?: e.javaClass.simpleName))
            }
            .collect { event ->
                when (event) {
                    is AiProviderEvent.Content -> {
                        streamedText = event.text
                        emit(HybridAiState.Streaming(event.text, AiModelUsed.CLOUD))
                    }
                    is AiProviderEvent.Searching -> emit(HybridAiState.Searching(event.query))
                    is AiProviderEvent.ReadingLink -> emit(HybridAiState.ReadingLink(event.url))
                    is AiProviderEvent.Completed -> completed = event
                    is AiProviderEvent.Error -> failure = event.message
                }
            }

        val done = completed
        when {
            done != null -> {
                // Never keyword-scanned cards under a cloud reply (audit SEC-07 / FB-06). The only card is
                // one Claude itself proposed with a relay tool, after every field passed the phone's checks.
                val save = done.toolCall?.takeIf { allowLibrarySave }?.let { LibrarySave.fromToolCall(it) }
                val saveCall = done.toolCall?.takeIf { it.name == LibrarySave.TOOL_NAME }
                val mediaCall = done.toolCall?.takeIf { it.name in MediaRequest.TOOL_NAMES }
                val media = mediaCall?.takeIf { allowMedia }?.let { MediaRequest.fromToolCall(it) }
                val isProgramCall = done.toolCall?.name in CloudProposals.PROGRAM_TOOLS
                val proposal = done.toolCall
                    ?.takeIf {
                        mediaCall == null && saveCall == null && when {
                            isProgramCall -> allowPrograms
                            it.name == "propose_save_picture" -> newestPicture != null
                            else -> allowProposals
                        }
                    }
                    ?.let { CloudProposals.toAction(
                        it, projects, programs = programs, sharedTodos = providerRequest.openTodos, newestPicture = newestPicture,
                        ownItems = providerRequest.ownItems, sharedMemories = CloudProposals.changeableMemories(providerRequest),
                        notebook = providerRequest.notebook,
                        notebookEntries = providerRequest.notebookEntries,
                        shownProjects = providerRequest.allProjects
                    ) }
                val card = (proposal as? CloudProposals.Result.Card)?.action
                val dropped = (proposal as? CloudProposals.Result.Dropped)?.let {
                    " Claude suggested a change, but it was not shown because ${it.problem}."
                }.orEmpty()
                val mediaNote = when {
                    media is MediaRequest.Image -> " Claude asked for an image; its description goes to OpenAI to make it."
                    media is MediaRequest.Video -> " Claude suggested a video; nothing is made unless you confirm, and then its description goes to OpenAI."
                    mediaCall != null -> " Claude asked to create an image or video, but Aura couldn't read the request."
                    save != null -> " Claude saved what you attached to your library as \u201c${save.label}\u201d" +
                        (if (save.reference) ", to be shown to Claude when you mention that name." else ".")
                    else -> ""
                }
                val body = done.fullText.ifBlank {
                    when {
                        media is MediaRequest.Image -> "Creating that image now."
                        media is MediaRequest.Video -> "I can make that video. It needs your OK first, because videos cost more than images."
                        save != null -> "Saved to your library as \u201c${save.label}\u201d."
                        card != null && isProgramCall -> "I've made a program for you below. Preview it, then save it if you like it."
                        card?.actionType == com.example.data.model.ActionType.SAVE_PICTURE -> "I've suggested saving it to your library below. It isn't saved until you approve."
                        card?.actionType == com.example.data.model.ActionType.MOVE_PICTURE -> "I've suggested moving ${if (card.description.contains("\u2192")) "those pictures" else "that picture"} into a folder below. Nothing moves until you approve."
                        card != null -> "I've suggested a change below. Nothing happens unless you approve it."
                        mediaCall != null -> "Claude tried to create an image or video, but Aura couldn't read the request."
                        else -> "Claude suggested a change that Aura couldn't show."
                    }
                }
                // The relay caps how long a reply may be; say so instead of showing a cut-off answer as whole.
                val withSources = body + sourcesSection(done.sources)
                val text = when {
                    done.cutOff -> "$withSources\n\n\u26a0 $CUT_OFF_NOTE"
                    done.searchCutShort -> "$withSources\n\n\u26a0 $SEARCH_CUT_SHORT_NOTE"
                    else -> withSources
                }
                val cutOffNote = when {
                    done.cutOff -> " The reply reached the length limit and was cut off."
                    done.searchCutShort -> " The web search ran out of time, so the reply may be incomplete."
                    else -> ""
                }
                emit(
                    HybridAiState.Completed(
                        fullText = text,
                        modelUsed = AiModelUsed.CLOUD,
                        latencyMs = done.latencyMs,
                        reasoningRationale = "Answered by ${done.modelName ?: "Claude"} via your Aura relay. " +
                            sentSummary(history, providerRequest) + searchSummary(done.webSearches) + linkSummary(done.linksRead) + mediaNote + dropped + cutOffNote,
                        proposedAction = card,
                        mediaRequest = media,
                        librarySave = save,
                        toolStatus = mediaCall?.takeIf { media == null }?.let { ToolStatus.unreadable(it.name) },
                        sentMemoryIds = providerRequest.activeMemories.map { it.id }
                    )
                )
            }
            streamedText.isNotBlank() -> {
                // Keep what arrived, and say plainly that it is incomplete.
                emit(
                    HybridAiState.Completed(
                        fullText = "$streamedText\n\n\u26a0 This answer is incomplete: ${failure ?: "the stream ended early"}",
                        modelUsed = AiModelUsed.CLOUD,
                        latencyMs = 0L,
                        reasoningRationale = "Claude's reply was cut off: ${failure ?: "the stream ended early"}",
                        proposedAction = null,
                        sentMemoryIds = providerRequest.activeMemories.map { it.id }
                    )
                )
            }
            // The phone can't stand in for Claude on an image: say what failed instead of a keyword reply.
            mode == HybridRoutingMode.FORCE_CLOUD || images.isNotEmpty() || programAttached -> {
                emit(notice(
                    "Claude couldn't answer this message.\n\n${failure ?: "No reply was received."}",
                    "Cloud request failed: ${failure ?: "no reply"}. Your message was sent to the relay."
                ))
            }
            else -> {
                // Auto mode: fall back on this phone, and label it as a fallback.
                val localFallback = localEngine.processQuery(prompt, identity, activeMemories, projects, currentProject, userSettings)
                emit(
                    HybridAiState.Completed(
                        fullText = "\u26a0 Claude is unavailable (${failure ?: "no reply"}). Offline reply:\n\n${localFallback.responseText}",
                        modelUsed = AiModelUsed.LOCAL,
                        latencyMs = localFallback.latencyMs,
                        reasoningRationale = "Cloud request failed (${failure ?: "no reply"}), so Aura answered on this phone. " +
                            "Your message was sent to the relay before it failed.",
                        proposedAction = localFallback.proposedAction
                    )
                )
            }
        }
    }

    /** Says exactly what went to the cloud, for the message's details sheet. */
    internal fun sentSummary(history: List<ChatTurn>, sent: AiProviderRequest): String {
        val earlier = history.count { it.role == ChatTurn.Role.USER }
        val parts = mutableListOf(
            if (earlier == 0) "this message" else
                "this message and the last $earlier earlier Claude exchange${if (earlier == 1) "" else "s"} in this chat",
            "the assistant's name and personality"
        )
        if (sent.referenceLabels.isNotEmpty()) {
            parts += "${plural(sent.referenceLabels.size, "saved picture")} from your library that your message mentions (" +
                sent.referenceLabels.joinToString(", ") { "\u201c$it\u201d" } + ")"
        }
        when (val pictures = sent.images.size - sent.videoFrames - sent.referenceLabels.size) {
            0 -> {}
            1 -> parts += "the image you attached (shrunk, with its location and other photo data removed)"
            else -> parts += "the $pictures images you attached (shrunk, with their location and other photo data removed)"
        }
        if (sent.videoFrames > 0) {
            parts += "${plural(sent.videoFrames, "still frame")} from your video " +
                (if (sent.videoSound) "(its sound went to OpenAI's listener, which described it; the video itself stayed on this phone)"
                else "(no sound; the video itself stayed on this phone)")
        }
        if (sent.allowPersonalContext) {
            val n = sent.activeMemories.size
            if (n > 0) parts += "$n memor${if (n == 1) "y" else "ies"} (set to Always, or matching this message)"
            if (sent.userSettings != null) parts += "your name and main interest"
        }
        if (sent.openTodos.isNotEmpty()) {
            val n = sent.openTodos.size
            parts += "$n open to-do${if (n == 1) "" else "s"}" +
                (if (sent.openTodosTotal > n) " of ${sent.openTodosTotal}" else "") + " (titles and due dates)"
        }
        sent.notebook?.let { nb ->
            val n = nb.recent.size + nb.older.size
            parts += "your Notebook (" + (if (n == 1) "1 entry" else "$n entries") +
                (if (nb.leftOut > 0) " of ${nb.total}" else "") +
                (if (nb.older.isNotEmpty()) ", older ones as titles only" else "") +
                (if (sent.notebookEntries.isNotEmpty()) "; she can read any entry in full" else "") + ")"
        }
        sent.ownItems?.let { items ->
            val listed = mutableListOf<String>()
            if (items.library.isNotEmpty()) listed += plural(items.library.size, "library item") +
                (if (items.libraryTotal > items.library.size) " of ${items.libraryTotal}" else "")
            if (items.folders.isNotEmpty()) listed += plural(items.folders.size, "library folder")
            if (items.programs.isNotEmpty()) listed += plural(items.programs.size, "program")
            if (listed.isNotEmpty()) parts += "the names of ${listed.joinToString(" and ")} (so Claude can suggest tidying them)"
        }
        val project = sent.sharedProject
        if (project != null) {
            val contents = mutableListOf("description")
            if (project.milestones.isNotEmpty()) contents += plural(project.milestones.size, "milestone")
            if (project.openTodos.isNotEmpty()) contents += plural(project.openTodos.size, "open to-do")
            if (project.notes.isNotEmpty()) {
                val clipped = project.notes.count { it.clipped }
                contents += plural(project.notes.size, "note") + (if (clipped > 0) " ($clipped shortened)" else "")
            }
            parts += "the project \"${project.title}\" you shared (${contents.joinToString(", ")})" +
                (if (project.notesLeftOut.isNotEmpty()) "; ${plural(project.notesLeftOut.size, "note")} didn't fit and stayed on the phone" else "")
        }
        if (sent.allProjects.isNotEmpty()) {
            parts += "the titles and milestones of all ${plural(sent.allProjects.size, "project")} (Full access)"
        }
        val projects = when {
            sent.allProjects.isNotEmpty() -> "other projects' notes"
            project != null -> "your other projects"
            else -> "projects"
        }
        val notSent = if (sent.allowPersonalContext)
            "Not sent: memories set to Never or not matching this message, $projects, custom directives."
        else
            "Not sent: memories, $projects, profile, custom directives."
        return "Sent: ${parts.joinToString(", ")}. $notSent"
    }

    /** A status message from Aura itself, not an AI answer. */
    private fun notice(text: String, rationale: String) = HybridAiState.Completed(
        fullText = text,
        modelUsed = AiModelUsed.NONE,
        latencyMs = 0L,
        reasoningRationale = rationale,
        proposedAction = null
    )

    private fun plural(n: Int, word: String) = "$n $word${if (n == 1) "" else "s"}"

    /** Says what Claude searched for: the queries are written by Claude and go to a search engine. */
    internal fun searchSummary(queries: List<String>): String {
        if (queries.isEmpty()) return ""
        val shown = queries.take(MAX_QUERIES_SHOWN).joinToString(", ") { "\"$it\"" }
        val more = if (queries.size > MAX_QUERIES_SHOWN) " and ${queries.size - MAX_QUERIES_SHOWN} more" else ""
        return " Claude searched the web ${if (queries.size == 1) "once" else "${queries.size} times"}: $shown$more."
    }

    /**
     * Tells Claude which of the first images are the user's saved references, what they're called, and the
     * description the user keeps with each.
     */
    internal fun referenceNote(references: List<ReferenceImage>): String? {
        if (references.isEmpty()) return null
        val parts = mutableListOf<String>()
        val shown = references.filter { it.bytes != null }
        if (shown.isNotEmpty()) {
            val names = shown.mapIndexed { i, r -> "${i + 1}. \u201c${r.label}\u201d" }.joinToString(", ")
            val which = if (shown.size == 1) "The first image is a picture" else "The first ${shown.size} images are pictures"
            parts += "$which the user saved in Aura and named: $names. It's shown because the message mentions that name; " +
                "use it to know what they mean."
        }
        val described = references.filter { it.description.isNotBlank() }
        if (described.isNotEmpty()) {
            parts += "The user's saved description" + (if (described.size == 1) "" else "s") + ": " +
                described.joinToString("; ") { "\u201c${it.label}\u201d: ${it.description}" } +
                ". Use it to describe them and in any image prompt for them."
        }
        return parts.joinToString(" ", prefix = "[", postfix = "]")
    }

    /** Says which links Claude opened: the page's site was asked for it, through Anthropic. */
    internal fun linkSummary(links: List<String>): String {
        if (links.isEmpty()) return ""
        val shown = links.take(MAX_QUERIES_SHOWN).joinToString(", ") { it }
        val more = if (links.size > MAX_QUERIES_SHOWN) " and ${links.size - MAX_QUERIES_SHOWN} more" else ""
        return " Claude opened ${if (links.size == 1) "a link" else "${links.size} links"}: $shown$more."
    }

    /** The pages Claude cited, as links under the reply. */
    internal fun sourcesSection(sources: List<WebSource>): String {
        if (sources.isEmpty()) return ""
        return buildString {
            append("\n\n**Sources**")
            sources.take(MAX_SOURCES_SHOWN).forEachIndexed { i, s ->
                // Brackets in a title would end the link text early.
                val title = s.title.replace('[', '(').replace(']', ')').take(120)
                append("\n${i + 1}. [$title](${s.url})")
            }
        }
    }

    internal companion object {
        const val CUT_OFF_NOTE = "This answer was cut off because it reached the length limit. Ask Claude to continue."
        const val SEARCH_CUT_SHORT_NOTE = "The web search ran out of time, so this answer may be incomplete."
        const val MAX_QUERIES_SHOWN = 5
        const val MAX_SOURCES_SHOWN = 8

        /** Typed commands handled on the phone in Auto mode (see [shouldRouteToLocal]). */
        val LOCAL_COMMANDS = listOf(
            "remember that ", "remember:", "remember i ", "remember my ",
            "add task:", "add task ", "todo:", "task:",
            "create project", "new project"
        )
    }
}
