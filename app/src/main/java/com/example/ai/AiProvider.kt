package com.example.ai

import com.example.data.model.AiIdentityConfig
import com.example.data.model.MemoryEntity
import com.example.data.model.ProjectEntity
import com.example.data.model.UserSettingsEntity
import kotlinx.coroutines.flow.Flow

/**
 * Provider-neutral request. Personal context is excluded unless the caller
 * explicitly grants consent for this request.
 */
data class AiProviderRequest(
    val prompt: String,
    val identity: AiIdentityConfig,
    val activeMemories: List<MemoryEntity> = emptyList(),
    val currentProject: ProjectEntity? = null,
    val userSettings: UserSettingsEntity? = null,
    val allowPersonalContext: Boolean = false,
    /** Earlier turns of this conversation, oldest first; see [CloudHistory]. */
    val history: List<ChatTurn> = emptyList(),
    /** Let Claude propose changes (save memory, create project, add milestone) as approval cards. */
    val allowProposals: Boolean = false,
    /** The user's "Let Claude search the web" switch: Claude may run web searches for this reply. */
    val allowWebSearch: Boolean = false,
    /** The user's "Let Claude open links" switch: Claude may open links that appear in this conversation. */
    val allowLinkReading: Boolean = false,
    /** The user's "Let Claude create images and videos" switch: Claude may ask for one with a tool. */
    val allowMedia: Boolean = false,
    /** The user attached pictures or a video: Claude may save them to the library (save_to_library). */
    val allowLibrarySave: Boolean = false,
    /** The user's "Let Starai make programs" switch: Claude may propose a program or a change to one. */
    val allowPrograms: Boolean = false,
    /** The chat has a picture Starai made: Claude may propose saving it to the library. */
    val allowSavePicture: Boolean = false,
    /** Images attached to [prompt]: JPEGs prepared on the phone (see ChatImages), then any video's still frames. */
    val images: List<ByteArray> = emptyList(),
    /** How many of [images], at the end, are still frames from a video (see ChatVideos). */
    val videoFrames: Int = 0,
    /** The video's sound was described by the OpenAI listener (shown in what was sent). */
    val videoSound: Boolean = false,
    /** Names of the library references at the start of [images], in order. */
    val referenceLabels: List<String> = emptyList(),
    /** Said to Claude before [prompt], about what is attached (when the video's frames were taken). */
    val attachmentNote: String? = null,
    /** Open to-dos the user chose to share: titles and due dates only (see [CloudTodos]). */
    val openTodos: List<CloudTodo> = emptyList(),
    /** How many open to-dos the user has in total, so Claude knows whether [openTodos] is the whole list. */
    val openTodosTotal: Int = openTodos.size,
    /** The project being chatted in, only if the user turned on sharing for it (see [CloudProjects]). */
    val sharedProject: CloudProject? = null,
    /** Every project, briefly; sent only with "Full access for Starai" on (see [CloudProjects.overview]). */
    val allProjects: List<CloudProjectSummary> = emptyList(),
    /** "Full access for Starai": her changes are applied without a card, except removals. */
    val fullAccess: Boolean = false,
    /** Library items and programs Claude may propose changing or removing (see [CloudItems]); personal context. */
    val ownItems: CloudItems? = null,
    /** Starai may end the reply with a `<<mood:...>>` tag (the user's expression stickers switch). */
    val allowExpressions: Boolean = false,
    /** Star's outfits and current outfit (her own, not the user's personal details). */
    val wardrobe: WardrobeState? = null,
    /** Star's kept mood, as prompt text (her own state, not the user's). */
    val moodGuide: String? = null,
    /** The Notebook preview, bounded (the user's "Share Notebook with Starai" switch); null = not sent. */
    val notebook: CloudNotebook? = null,
    /**
     * Every Notebook entry, in full, for the relay's read tool. Not copied into the system prompt.
     * Empty when the notebook isn't shared.
     */
    val notebookEntries: List<NotebookReadEntry> = emptyList(),
    /** Drive mode is on: replies are spoken, short and unhurried. */
    val drive: Boolean = false,
    /** With [drive]: hands-free talk mode rather than a drive (different spoken guide). */
    val talk: Boolean = false,
    /** Spoken conversation: the relay may answer with its quicker, cheaper model (not when writing a program). */
    val quick: Boolean = false,
    /** This request is "Summarize this chat": the task and template Claude is told (see ChatSummary.guide). */
    val summaryGuide: String? = null,
    /** Separately consented, read-only lookup; no library bytes leave the phone until requested. */
    val libraryView: LibraryImageView? = null,
    /** Single-turn Talk on Star's home, separate from read-aloud and hands-free modes. */
    val homeTalk: Boolean = false
)

/** A named library item Claude may propose changing or removing. [fileName] stays on the phone (card thumbnail). */
data class CloudLibraryItem(
    val id: Long,
    val name: String,
    val kind: String,
    val folder: String?,
    val description: String,
    val reference: Boolean,
    val fileName: String = ""
)

/** A saved program Claude may propose removing. */
data class CloudProgramItem(val id: Long, val title: String)

/**
 * What Claude is shown so it can propose tidying up: named library items (newest first) and programs, each with an
 * id. Only sent with "Let Claude propose changes" and "Share personal details" both on. Proposals naming anything
 * not in this list are dropped on the phone.
 */
data class CloudItems(
    val library: List<CloudLibraryItem> = emptyList(),
    val libraryTotal: Int = library.size,
    val programs: List<CloudProgramItem> = emptyList(),
    /** Names of the library's folders (even empty ones), so Starai can move pictures into an existing one. */
    val folders: List<String> = emptyList()
) {
    val isEmpty get() = library.isEmpty() && programs.isEmpty() && folders.isEmpty()

    companion object {
        const val MAX_LIBRARY = 40
        const val MAX_PROGRAMS = 30
        const val MAX_FOLDERS = 60
        /** Longest description shown in the list (the card shows the whole one). */
        const val MAX_LISTED_DESCRIPTION = 120

        fun from(
            library: List<com.example.data.model.SavedMediaEntity>,
            folders: List<com.example.data.model.MediaFolderEntity>,
            programs: List<com.example.data.model.ProgramEntity>
        ): CloudItems {
            val named = library.filter { it.label.isNotBlank() }
            val folderNames = folders.associate { it.id to it.name }
            return CloudItems(
                library = named.sortedByDescending { it.createdAt }.take(MAX_LIBRARY).map {
                    CloudLibraryItem(it.id, it.label.trim(), it.kind, it.folderId?.let(folderNames::get), it.description, it.isReference, it.fileName)
                },
                libraryTotal = named.size,
                programs = programs.take(MAX_PROGRAMS).map { CloudProgramItem(it.id, it.title) },
                folders = folders.map { it.name.trim() }.filter { it.isNotEmpty() }
                    .distinctBy { it.lowercase() }.sortedBy { it.lowercase() }.take(MAX_FOLDERS)
            )
        }
    }
}

/**
 * What Claude may see of one open to-do. Notes, project and history never leave the phone. [id] lets
 * Claude point at it when proposing to finish or change it.
 */
data class CloudTodo(val title: String, val dueDate: String?, val id: Long? = null)

object CloudTodos {
    const val MAX = 30

    /** How many open, non-deleted to-dos there are (the list sent may be capped at [MAX]). */
    fun openCount(todos: List<com.example.data.model.TodoEntity>): Int = todos.count { !it.done && it.deletedAt == null }

    /** Open, non-deleted to-dos, soonest due first (undated last), at most [MAX], titles and dates only. */
    fun from(todos: List<com.example.data.model.TodoEntity>): List<CloudTodo> = todos
        .filter { !it.done && it.deletedAt == null }
        .sortedWith(com.example.data.model.TodoRules.openOrder)
        .take(MAX)
        .map { CloudTodo(it.title, it.dueEpochDay?.let { d -> com.example.data.model.TodoRules.formatDue(d) }, it.id) }
}

/**
 * A library picture the user's message mentions by name ("my dog"), sent so Claude knows what they mean.
 * [bytes] is null when the picture's file is gone; its [description] is still sent.
 */
class ReferenceImage(val label: String, val bytes: ByteArray?, val description: String = "")

/** A web page Claude cited in its reply. */
data class WebSource(val url: String, val title: String)

sealed interface AiProviderEvent {
    data class Content(val text: String) : AiProviderEvent
    /** Claude is searching the web for [query] (shown while the reply is being written). */
    data class Searching(val query: String) : AiProviderEvent
    /** Claude is opening the web page at [url] (shown while the reply is being written). */
    data class ReadingLink(val url: String) : AiProviderEvent
    /** [modelName] is the model that actually answered, shown to the user (e.g. after a fallback). */
    data class Completed(
        val fullText: String,
        val latencyMs: Long,
        val modelName: String? = null,
        /** A change Claude proposed with a tool in this reply; becomes an approval card after checks. */
        val toolCall: ToolCall? = null,
        /** The model stopped because it hit the output length limit, so the reply is incomplete. */
        val cutOff: Boolean = false,
        /** The searches Claude ran for this reply, in order (the queries it wrote). */
        val webSearches: List<String> = emptyList(),
        /** Pages Claude cited, in the order first cited, each once. */
        val sources: List<WebSource> = emptyList(),
        /** The web search ran out of time (stop reason pause_turn), so the reply may be incomplete. */
        val searchCutShort: Boolean = false,
        /** The links Claude opened for this reply, in order. */
        val linksRead: List<String> = emptyList()
    ) : AiProviderEvent
    data class Error(val message: String) : AiProviderEvent
}

/** Describes a model provider without exposing provider-specific SDK types. */
data class AiProviderCapabilities(
    val streaming: Boolean,
    val supportsPersonalContext: Boolean,
    val supportsOffline: Boolean
)

/**
 * Common contract implemented by Gemini, OpenAI, Claude, and local adapters.
 * Implementations must not persist chat, memory, or project data themselves.
 */
interface AiProvider {
    val providerId: String
    val capabilities: AiProviderCapabilities

    fun generateStream(request: AiProviderRequest): Flow<AiProviderEvent>
}


/**
 * Removes every personal-context field before a request crosses the cloud
 * provider boundary. Keep this as the default until a consent and sensitivity
 * filtering policy is implemented centrally.
 */
internal fun AiProviderRequest.withoutPersonalContext(): AiProviderRequest = copy(
    identity = identity.forCloud(),
    activeMemories = emptyList(),
    currentProject = null,
    userSettings = null,
    sharedProject = null,
    allProjects = emptyList(),
    ownItems = null,
    libraryView = null,
    allowPersonalContext = false
)

/** Longest assistant name sent to the cloud. */
internal const val MAX_CLOUD_NAME_LENGTH = 40

/**
 * The parts of the assistant's identity that may go to the cloud: its name, personality preset and
 * answer length. Custom directives and core values are free text that can hold personal details,
 * so they are replaced with the app defaults until a consent setting covers them.
 */
internal fun AiIdentityConfig.forCloud(): AiIdentityConfig {
    val defaults = AiIdentityConfig()
    val cleanName = name.replace(Regex("\\s+"), " ").trim().take(MAX_CLOUD_NAME_LENGTH)
    return defaults.copy(
        name = cleanName.ifBlank { defaults.name },
        archetype = archetype,
        responseLength = responseLength,
        // The default directive talks about "active goals and project constraints", which the
        // cloud never receives; sending it made Claude claim context it does not have.
        customDirectives = "",
        // The self file is persona text the user writes for Claude on purpose; the Identity screen says
        // it is sent with every message. Capped so a pasted wall of text can't bloat every request.
        selfFile = selfFile.trim().take(com.example.data.model.StaraiSelf.MAX_LENGTH)
    )
}

/** Most memories sent to the cloud in one request. */
internal const val MAX_CLOUD_MEMORIES = 12

/**
 * What may leave the phone with a cloud request.
 *
 * Without the user's sharing switch: nothing personal (see [withoutPersonalContext]).
 * With it: the user's name and main interest, and the memories [MemoryMatcher] picks for this
 * message: every "Always" memory (up to 6) plus the best-matching "When relevant" ones (up to 6).
 * "Never" memories, projects, custom directives and core values never go.
 */
internal fun AiProviderRequest.forCloud(sharePersonalContext: Boolean): AiProviderRequest {
    if (!sharePersonalContext) return withoutPersonalContext()
    val previous = history.lastOrNull { it.role == ChatTurn.Role.USER }?.text
    return withoutPersonalContext().copy(
        activeMemories = MemoryMatcher.pick(activeMemories, prompt, previous).take(MAX_CLOUD_MEMORIES),
        userSettings = userSettings?.takeIf { it.userName.isNotBlank() || it.primaryInterest.isNotBlank() },
        // The list of library items and programs only goes when Claude may also propose changes to them.
        ownItems = ownItems?.takeIf { allowProposals && !it.isEmpty },
        allowPersonalContext = true
    )
}
