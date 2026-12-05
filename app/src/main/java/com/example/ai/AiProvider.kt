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
    /** Names of the library references at the start of [images], in order. */
    val referenceLabels: List<String> = emptyList(),
    /** Said to Claude before [prompt], about what is attached (when the video's frames were taken). */
    val attachmentNote: String? = null,
    /** Open to-dos the user chose to share: titles and due dates only (see [CloudTodos]). */
    val openTodos: List<CloudTodo> = emptyList(),
    /** How many open to-dos the user has in total, so Claude knows whether [openTodos] is the whole list. */
    val openTodosTotal: Int = openTodos.size,
    /** The project being chatted in, only if the user turned on sharing for it (see [CloudProjects]). */
    val sharedProject: CloudProject? = null
)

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
        customDirectives = ""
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
        allowPersonalContext = true
    )
}
