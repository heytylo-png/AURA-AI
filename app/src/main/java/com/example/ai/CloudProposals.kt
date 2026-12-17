package com.example.ai

import com.example.data.model.ActionStatus
import com.example.data.model.ActionType
import com.example.data.model.MemoryCategory
import com.example.data.model.ProjectEntity
import com.example.data.model.Programs
import com.example.data.model.TaskActionEntity
import com.example.data.model.TodoRules
import org.json.JSONObject

/** A tool call Claude made in a reply: the tool's name and its input as JSON text. */
data class ToolCall(val name: String, val inputJson: String)

/**
 * Turns a proposal from Claude into an action card, after checking every field on the phone.
 *
 * The relay defines the tools (relay/src/index.js, PROPOSAL_TOOLS); these limits mirror its
 * schemas and are checked again here, because nothing from the network is trusted. A proposal
 * that fails a check is dropped with a reason; it never becomes a card.
 */
object CloudProposals {
    const val MAX_MEMORY_CHARS = 500
    const val MAX_PROJECT_TITLE = 80
    const val MAX_PROJECT_DESCRIPTION = 1000
    const val MAX_MILESTONE_TITLE = 120
    const val MAX_REASON = 300
    /** Most pictures one "move to folder" card may carry. */
    const val MAX_MOVE_PICTURES = 20

    sealed interface Result {
        data class Card(val action: TaskActionEntity) : Result
        data class Dropped(val problem: String) : Result
    }

    /** The relay's program tools (PROGRAM_TOOLS in relay/src/index.js). */
    val PROGRAM_TOOLS = setOf("propose_program", "propose_program_change")

    fun toAction(
        call: ToolCall,
        projects: List<ProjectEntity>,
        now: Long = System.currentTimeMillis(),
        programs: List<com.example.data.model.ProgramEntity> = emptyList(),
        /** The open to-dos Claude was shown, with ids; only these can be finished or changed. */
        sharedTodos: List<CloudTodo> = emptyList(),
        /** The newest picture Starai made in this chat (a chat image name), if any. */
        newestPicture: String? = null,
        /** The library items and programs Claude was shown; only these can be changed or removed. */
        ownItems: CloudItems? = null,
        /** The chat-saved memories Claude was shown, with ids; only these can be changed or removed. */
        sharedMemories: List<com.example.data.model.MemoryEntity> = emptyList(),
        /** The shortened notebook preview Claude was shown. Used when [notebookEntries] is empty. */
        notebook: CloudNotebook? = null,
        /** Every notebook entry in full. When this lists an entry, its real text is what a card may change. */
        notebookEntries: List<NotebookReadEntry> = emptyList(),
        /** The projects and milestones Claude was shown with ids (Full access); only these can be changed or removed. */
        shownProjects: List<CloudProjectSummary> = emptyList()
    ): Result {
        val input = runCatching { JSONObject(call.inputJson.ifBlank { "{}" }) }.getOrNull()
            ?: return Result.Dropped("its details weren't valid JSON")
        val reason = input.optString("reason").trim().take(MAX_REASON)
        return when (call.name) {
            "propose_save_memory" -> {
                val text = input.optString("text").trim()
                val category = runCatching { MemoryCategory.valueOf(input.optString("category")) }.getOrNull()
                val importance = if (input.has("importance")) input.optInt("importance", -1) else -1
                when {
                    text.isEmpty() -> Result.Dropped("the memory text was empty")
                    text.length > MAX_MEMORY_CHARS -> Result.Dropped("the memory text was over $MAX_MEMORY_CHARS characters")
                    category == null -> Result.Dropped("the memory category wasn't one Aura knows")
                    importance !in 1..5 -> Result.Dropped("the importance wasn't between 1 and 5")
                    else -> Result.Card(
                        TaskActionEntity(
                            title = "Save memory",
                            description = text,
                            actionType = ActionType.SAVE_MEMORY,
                            reasoning = reason,
                            payloadJson = memoryPayload(text, category, importance),
                            status = ActionStatus.PROPOSED,
                            createdAt = now
                        )
                    )
                }
            }
            "propose_create_project" -> {
                val title = input.optString("title").trim()
                val description = input.optString("description").trim()
                when {
                    title.isEmpty() -> Result.Dropped("the project title was empty")
                    title.length > MAX_PROJECT_TITLE -> Result.Dropped("the project title was over $MAX_PROJECT_TITLE characters")
                    description.length > MAX_PROJECT_DESCRIPTION -> Result.Dropped("the project description was too long")
                    else -> Result.Card(
                        TaskActionEntity(
                            title = "Create project",
                            description = title,
                            actionType = ActionType.CREATE_PROJECT,
                            reasoning = reason,
                            payloadJson = projectPayload(title, description),
                            status = ActionStatus.PROPOSED,
                            createdAt = now
                        )
                    )
                }
            }
            "propose_add_milestone" -> {
                val milestone = input.optString("milestone_title").trim()
                val projectName = input.optString("project_title").trim()
                when {
                    milestone.isEmpty() -> Result.Dropped("the milestone title was empty")
                    milestone.length > MAX_MILESTONE_TITLE -> Result.Dropped("the milestone title was over $MAX_MILESTONE_TITLE characters")
                    else -> {
                        // Claude can't see projects: pre-select only an exact (case-insensitive) name match.
                        val match = projects.singleOrNull { it.title.trim().equals(projectName, ignoreCase = true) }
                        Result.Card(
                            TaskActionEntity(
                                title = "Add milestone",
                                description = milestone,
                                actionType = ActionType.ADD_MILESTONE,
                                reasoning = reason,
                                payloadJson = milestonePayload(milestone, match?.id, projectName),
                                status = ActionStatus.PROPOSED,
                                associatedProjectId = match?.id,
                                createdAt = now
                            )
                        )
                    }
                }
            }
            "propose_add_todo" -> {
                val cleaned = TodoRules.clean(input.optString("title"), input.optString("notes"))
                val dueText = input.optString("due_date").trim()
                val due = runCatching { TodoRules.parseDue(dueText) }
                val projectName = input.optString("project_title").trim()
                // A reminder time is kept only if it's a real time in the future; otherwise the to-do
                // still becomes a card, without the reminder.
                val remindAt = com.example.reminders.ReminderPlan.parseRemindAt(input.optString("remind_at"))?.takeIf { it > now }
                when {
                    cleaned == null -> Result.Dropped("the to-do title was empty or too long, or its notes were too long")
                    due.isFailure -> Result.Dropped("the due date \"${dueText.take(20)}\" isn't a real date")
                    else -> {
                        val match = if (projectName.isEmpty()) null
                        else projects.singleOrNull { it.title.trim().equals(projectName, ignoreCase = true) }
                        val payload = JSONObject()
                            .put("title", cleaned.first)
                            .put("notes", cleaned.second)
                            .put("dueDate", due.getOrNull()?.let { TodoRules.formatDue(it) } ?: JSONObject.NULL)
                            .put("projectId", match?.id ?: JSONObject.NULL)
                            .put("projectTitle", projectName)
                            .put("remindAt", remindAt ?: JSONObject.NULL)
                            .put("origin", "claude")
                        Result.Card(
                            TaskActionEntity(
                                title = "Add to-do",
                                description = cleaned.first,
                                actionType = ActionType.CREATE_TODO,
                                reasoning = reason,
                                payloadJson = payload.toString(),
                                status = ActionStatus.PROPOSED,
                                associatedProjectId = match?.id,
                                createdAt = now
                            )
                        )
                    }
                }
            }
            "propose_program" -> {
                val title = input.optString("title").trim()
                val description = input.optString("description").trim()
                val html = input.optString("html")
                val projectName = input.optString("project_title").trim()
                val problem = programProblem(html)
                when {
                    title.isEmpty() -> Result.Dropped("the program had no title")
                    title.length > Programs.MAX_TITLE -> Result.Dropped("the program title was over ${Programs.MAX_TITLE} characters")
                    problem != null -> Result.Dropped(problem)
                    else -> {
                        val match = if (projectName.isEmpty()) null
                        else projects.singleOrNull { it.title.trim().equals(projectName, ignoreCase = true) }
                        Result.Card(
                            TaskActionEntity(
                                title = "Save program",
                                description = title,
                                actionType = ActionType.CREATE_PROGRAM,
                                reasoning = description.take(MAX_REASON),
                                payloadJson = JSONObject()
                                    .put("title", title).put("description", description.take(MAX_REASON)).put("html", html)
                                    .put("projectId", match?.id ?: JSONObject.NULL).put("projectTitle", projectName)
                                    .toString(),
                                status = ActionStatus.PROPOSED,
                                associatedProjectId = match?.id,
                                createdAt = now
                            )
                        )
                    }
                }
            }
            "propose_program_change" -> {
                val id = if (input.has("program_id")) input.optLong("program_id", -1) else -1
                val summary = input.optString("summary").trim()
                val html = input.optString("html")
                val problem = programProblem(html)
                val target = programs.firstOrNull { it.id == id }
                when {
                    id < 1 -> Result.Dropped("it didn't say which program to change")
                    target == null -> Result.Dropped("the program it wanted to change isn't on this phone")
                    summary.isEmpty() -> Result.Dropped("it didn't say what changed")
                    problem != null -> Result.Dropped(problem)
                    else -> Result.Card(
                        TaskActionEntity(
                            title = "Change \u201c${target.title}\u201d",
                            description = summary.take(200),
                            actionType = ActionType.UPDATE_PROGRAM,
                            reasoning = summary.take(MAX_REASON),
                            payloadJson = JSONObject().put("programId", id).put("summary", summary.take(200)).put("html", html).toString(),
                            status = ActionStatus.PROPOSED,
                            associatedProjectId = target.projectId,
                            createdAt = now
                        )
                    )
                }
            }
            "propose_complete_todo", "propose_edit_todo" -> {
                val id = if (input.has("todo_id")) input.optLong("todo_id", -1) else -1
                val named = input.optString("todo_title").trim()
                val target = sharedTodos.firstOrNull { it.id != null && it.id == id }
                when {
                    id < 1 -> Result.Dropped("it didn't say which to-do")
                    target == null -> Result.Dropped("it named a to-do that wasn't in the list Aura shared")
                    !target.title.trim().equals(named, ignoreCase = true) -> Result.Dropped("the to-do's id and title didn't match")
                    call.name == "propose_complete_todo" -> Result.Card(
                        TaskActionEntity(
                            title = "Mark done",
                            description = target.title,
                            actionType = ActionType.COMPLETE_TODO,
                            reasoning = reason,
                            payloadJson = JSONObject().put("todoId", id).put("title", target.title).toString(),
                            status = ActionStatus.PROPOSED,
                            createdAt = now
                        )
                    )
                    else -> todoEdit(input, id, target, reason, now)
                }
            }
            "propose_upgrade" -> when (val checked = com.example.data.model.UpgradeDraft.check(input)) {
                is com.example.data.model.UpgradeDraft.Checked.Problem -> Result.Dropped(checked.reason)
                is com.example.data.model.UpgradeDraft.Checked.Ok -> Result.Card(
                    TaskActionEntity(
                        title = "Upgrade idea",
                        description = checked.draft.title,
                        actionType = ActionType.PROPOSE_UPGRADE,
                        reasoning = "",
                        payloadJson = checked.draft.toJson(),
                        status = ActionStatus.PROPOSED,
                        createdAt = now
                    )
                )
            }
            "propose_save_picture" -> {
                val label = input.optString("label").trim()
                val reference = input.optBoolean("reference", false)
                val description = com.example.data.model.MediaLibrary.cleanDescription(input.optString("description"))
                val folder = com.example.data.model.LibraryFolders.clean(input.optString("folder"))
                when {
                    newestPicture == null -> Result.Dropped("there's no picture Starai made in this chat to save")
                    label.isEmpty() -> Result.Dropped("it didn't give the picture a name")
                    label.length > com.example.data.model.MediaLibrary.MAX_LABEL -> Result.Dropped("the name was too long")
                    folder.length > com.example.data.model.LibraryFolders.MAX_NAME -> Result.Dropped("the folder name was too long")
                    else -> Result.Card(
                        TaskActionEntity(
                            title = "Save picture",
                            description = label,
                            actionType = ActionType.SAVE_PICTURE,
                            reasoning = if (reference) "Saved as a reference: Starai sees it again when you mention \u201c$label\u201d." else "",
                            payloadJson = JSONObject().put("imageName", newestPicture).put("label", label).put("reference", reference)
                                .put("description", description).put("folder", folder).toString(),
                            status = ActionStatus.PROPOSED,
                            createdAt = now
                        )
                    )
                }
            }
            "propose_edit_picture" -> editPicture(input, ownItems, reason, now)
            "propose_move_picture" -> movePicture(input, ownItems, reason, now)
            "propose_edit_memory" -> {
                val id = if (input.has("memory_id")) input.optLong("memory_id", -1) else -1
                val target = sharedMemories.firstOrNull { it.id == id }
                val text = input.optString("new_text").trim()
                when {
                    id < 1 -> Result.Dropped("it didn't say which memory")
                    target == null -> Result.Dropped("it named a memory that wasn't in the list Aura shared")
                    text.isEmpty() -> Result.Dropped("the new memory text was empty")
                    text.length > MAX_MEMORY_CHARS -> Result.Dropped("the new memory text was over $MAX_MEMORY_CHARS characters")
                    com.example.data.model.ItemRemoval.same(text, target.content) -> Result.Dropped("the new text was the same as the old one")
                    else -> Result.Card(
                        TaskActionEntity(
                            title = "Change memory",
                            description = target.content.take(120),
                            actionType = ActionType.EDIT_MEMORY,
                            reasoning = reason,
                            payloadJson = JSONObject().put("memoryId", id).put("oldText", target.content).put("newText", text).toString(),
                            status = ActionStatus.PROPOSED,
                            createdAt = now
                        )
                    )
                }
            }
            "propose_delete_item" -> deleteItem(input, ownItems, sharedMemories, shownProjects, reason, now)
            "propose_edit_project" -> editProject(input, shownProjects, projects, reason, now)
            "propose_edit_milestone" -> editMilestone(input, shownProjects, reason, now)
            "propose_add_notebook_entry" -> {
                val question = input.optString("open_question").takeIf { input.has("open_question") }
                val clean = com.example.data.model.NotebookRules.clean(input.optString("title"), input.optString("body"), question)
                when {
                    input.optString("title").isBlank() -> Result.Dropped("the entry had no title")
                    clean == null -> Result.Dropped("the entry was too long")
                    else -> Result.Card(
                        TaskActionEntity(
                            title = "Add notebook entry",
                            description = clean.title,
                            actionType = ActionType.ADD_NOTEBOOK_ENTRY,
                            reasoning = reason,
                            payloadJson = JSONObject().put("title", clean.title).put("body", clean.body)
                                .put("openQuestion", clean.openQuestion ?: "").toString(),
                            status = ActionStatus.PROPOSED,
                            createdAt = now
                        )
                    )
                }
            }
            "propose_edit_notebook_entry" -> notebookEdit(input, notebook, notebookEntries, reason, now)
            "propose_song" -> {
                val title = input.optString("title").trim().replace(Regex("\\s+"), " ")
                val artist = input.optString("artist").trim().replace(Regex("\\s+"), " ")
                when {
                    title.isEmpty() || artist.isEmpty() -> Result.Dropped("the song had no title or artist")
                    title.length > 200 || artist.length > 200 -> Result.Dropped("the song's title or artist was too long")
                    else -> Result.Card(
                        TaskActionEntity(
                            title = "Add song to playlist",
                            description = "$title \u2014 $artist",
                            actionType = ActionType.ADD_SONG,
                            reasoning = reason,
                            payloadJson = JSONObject().put("title", title).put("artist", artist).toString(),
                            status = ActionStatus.PROPOSED,
                            createdAt = now
                        )
                    )
                }
            }
            else -> Result.Dropped("Aura doesn't support \"${call.name.take(40)}\"")
        }
    }

    /**
     * A change to a notebook entry. When the full entry was sent for the read tool, the card uses that real
     * text as "before", including entries the preview shortened or left out, so approving compares the real
     * entry. Without that list, the text can only be replaced when the preview showed all of it.
     */
    private fun notebookEdit(
        input: JSONObject,
        notebook: CloudNotebook?,
        entries: List<NotebookReadEntry>,
        reason: String,
        now: Long
    ): Result {
        val id = if (input.has("entry_id")) input.optLong("entry_id", -1) else -1
        val full = entries.firstOrNull { it.id == id }
        if (full != null) return notebookEditFull(input, full, reason, now)
        val target = notebook?.all?.firstOrNull { it.id == id }
        val shownTitle = input.optString("entry_title").trim()
        val newTitle = input.optString("new_title").trim().takeIf { input.has("new_title") }
        val newBody = input.optString("new_body").trim().takeIf { input.has("new_body") }
        val newQuestion = input.optString("new_open_question").trim().takeIf { input.has("new_open_question") }
        val newResolved = if (input.has("resolved")) input.optBoolean("resolved") else null
        val rules = com.example.data.model.NotebookRules
        return when {
            id < 1 -> Result.Dropped("it didn't say which notebook entry")
            target == null -> Result.Dropped("it named a notebook entry that wasn't in the notebook Aura shared")
            !com.example.data.model.ItemRemoval.same(shownTitle, target.title) -> Result.Dropped("the entry title didn't match the one listed")
            newTitle != null && (newTitle.isEmpty() || newTitle.length > rules.MAX_TITLE) -> Result.Dropped("the new title was empty or too long")
            newBody != null && (target.body == null || target.clipped) -> Result.Dropped("it would replace text Starai wasn't shown in full")
            newBody != null && newBody.length > rules.MAX_BODY -> Result.Dropped("the new text was too long")
            newQuestion != null && newQuestion.length > rules.MAX_QUESTION -> Result.Dropped("the open question was too long")
            newResolved == true && (newQuestion?.isEmpty() ?: (target.openQuestion == null)) -> Result.Dropped("there is no open question to resolve")
            else -> notebookCard(
                id, target.title, target.body, target.openQuestion, target.resolved,
                newTitle, newBody, newQuestion, newResolved, reason, now
            )
        }
    }

    /** A change whose "before" text is the entry stored on the phone, not the shortened preview. */
    private fun notebookEditFull(input: JSONObject, entry: NotebookReadEntry, reason: String, now: Long): Result {
        val shownTitle = input.optString("entry_title").trim()
        val newTitle = input.optString("new_title").trim().takeIf { input.has("new_title") }
        val newBody = input.optString("new_body").trim().takeIf { input.has("new_body") }
        val newQuestion = input.optString("new_open_question").trim().takeIf { input.has("new_open_question") }
        val newResolved = if (input.has("resolved")) input.optBoolean("resolved") else null
        val rules = com.example.data.model.NotebookRules
        val question = entry.openQuestion.takeIf { it.isNotEmpty() }
        return when {
            !com.example.data.model.ItemRemoval.same(shownTitle, entry.title) -> Result.Dropped("the entry title didn't match the one listed")
            newTitle != null && (newTitle.isEmpty() || newTitle.length > rules.MAX_TITLE) -> Result.Dropped("the new title was empty or too long")
            newBody != null && newBody.length > rules.MAX_BODY -> Result.Dropped("the new text was too long")
            newQuestion != null && newQuestion.length > rules.MAX_QUESTION -> Result.Dropped("the open question was too long")
            newResolved == true && (newQuestion?.isEmpty() ?: (question == null)) -> Result.Dropped("there is no open question to resolve")
            else -> notebookCard(
                entry.id, entry.title, entry.body, question, entry.resolved,
                newTitle, newBody, newQuestion, newResolved, reason, now
            )
        }
    }

    private fun notebookCard(
        id: Long,
        title: String,
        body: String?,
        question: String?,
        resolved: Boolean,
        newTitle: String?,
        newBody: String?,
        newQuestion: String?,
        newResolved: Boolean?,
        reason: String,
        now: Long
    ): Result {
        val p = JSONObject().put("entryId", id).put("oldTitle", title)
        if (newTitle != null && !com.example.data.model.ItemRemoval.same(newTitle, title)) p.put("newTitle", newTitle)
        if (newBody != null && newBody != (body ?: "").trim()) p.put("oldBody", body ?: "").put("newBody", newBody)
        if (newQuestion != null && newQuestion != (question ?: "")) p.put("oldQuestion", question ?: "").put("newQuestion", newQuestion)
        if (newResolved != null && newResolved != resolved) p.put("oldResolved", resolved).put("newResolved", newResolved)
        if (!(p.has("newTitle") || p.has("newBody") || p.has("newQuestion") || p.has("newResolved"))) {
            return Result.Dropped("it didn't change anything")
        }
        return Result.Card(
            TaskActionEntity(
                title = "Change notebook entry",
                description = title,
                actionType = ActionType.EDIT_NOTEBOOK_ENTRY,
                reasoning = reason,
                payloadJson = p.toString(),
                status = ActionStatus.PROPOSED,
                createdAt = now
            )
        )
    }

    /** The open question on an "Add notebook entry" card. */
    fun questionOf(action: TaskActionEntity): String =
        if (action.actionType != ActionType.ADD_NOTEBOOK_ENTRY) ""
        else runCatching { JSONObject(action.payloadJson).optString("openQuestion") }.getOrDefault("")

    /** An "Add notebook entry" card with the question the user typed; null when it's too long. */
    fun withQuestion(action: TaskActionEntity, question: String): TaskActionEntity? {
        if (action.actionType != ActionType.ADD_NOTEBOOK_ENTRY) return action
        val q = question.trim().replace(Regex("""\s+"""), " ")
        if (q.length > com.example.data.model.NotebookRules.MAX_QUESTION) return null
        val payload = runCatching { JSONObject(action.payloadJson) }.getOrElse { JSONObject() }.put("openQuestion", q)
        return action.copy(payloadJson = payload.toString())
    }

    /** The memories Claude was sent this turn that it may propose changing: only ones saved from chat. */
    fun changeableMemories(sent: AiProviderRequest): List<com.example.data.model.MemoryEntity> =
        if (!sent.allowProposals || !sent.allowPersonalContext) emptyList()
        else sent.activeMemories.filter { it.source == com.example.data.model.MemorySource.CHAT_APPROVED }

    private fun editPicture(input: JSONObject, items: CloudItems?, reason: String, now: Long): Result {
        val id = if (input.has("picture_id")) input.optLong("picture_id", -1) else -1
        val target = items?.library?.firstOrNull { it.id == id }
        val named = input.optString("picture_name")
        val newName = input.optString("new_name").trim().takeIf { input.has("new_name") }
        val newDescription = input.optString("new_description").trim().takeIf { input.has("new_description") }
        val newReference = if (input.has("reference") && !input.isNull("reference")) input.optBoolean("reference") else null
        val video = target?.kind == com.example.data.model.MediaLibrary.KIND_VIDEO
        return when {
            id < 1 -> Result.Dropped("it didn't say which picture")
            target == null -> Result.Dropped("it named a picture that wasn't in the list Aura shared")
            !com.example.data.model.ItemRemoval.same(target.name, named) -> Result.Dropped("the picture's id and name didn't match")
            newName != null && (newName.isEmpty() || newName.length > com.example.data.model.MediaLibrary.MAX_LABEL) ->
                Result.Dropped("the new name was empty or too long")
            newDescription != null && newDescription.length > com.example.data.model.MediaLibrary.MAX_DESCRIPTION ->
                Result.Dropped("the new description was too long")
            newReference == true && video -> Result.Dropped("a video can't be shown to Claude as a reference")
            (newName == null || newName == target.name) && (newDescription == null || newDescription == target.description) &&
                (newReference == null || newReference == target.reference) -> Result.Dropped("it didn't change anything")
            else -> {
                val payload = JSONObject().put("itemId", id).put("fileName", target.fileName).put("oldName", target.name)
                    .put("oldDescription", target.description).put("oldReference", target.reference)
                if (newName != null && newName != target.name) payload.put("newName", newName)
                if (newDescription != null && newDescription != target.description) payload.put("newDescription", newDescription)
                if (newReference != null && newReference != target.reference) payload.put("newReference", newReference)
                Result.Card(
                    TaskActionEntity(
                        title = "Change picture",
                        description = target.name,
                        actionType = ActionType.EDIT_PICTURE,
                        reasoning = reason,
                        payloadJson = payload.toString(),
                        status = ActionStatus.PROPOSED,
                        createdAt = now
                    )
                )
            }
        }
    }

    /**
     * A proposal to file listed library pictures into a folder. Pictures must be ones Claude was shown, by id and
     * name; the folder is matched to an existing one ignoring case (so there are never lookalikes) and is only made
     * on approval, and only if Claude said to. Pictures already in the folder are left off the card.
     */
    private fun movePicture(input: JSONObject, items: CloudItems?, reason: String, now: Long): Result {
        val L = com.example.data.model.LibraryFolders
        val typed = L.clean(input.optString("folder"))
        val create = input.optBoolean("create_folder", false)
        val entries = input.optJSONArray("pictures")
        val existing = items?.folders?.firstOrNull { it.equals(typed, ignoreCase = true) }
        val problem = when {
            entries == null || entries.length() == 0 -> "it didn't say which pictures to move"
            entries.length() > MAX_MOVE_PICTURES -> "it tried to move more than $MAX_MOVE_PICTURES pictures at once"
            typed.isEmpty() -> "it didn't name a folder"
            typed.length > L.MAX_NAME -> "the folder name was too long"
            typed.equals(L.UNSORTED, ignoreCase = true) -> "\u201c${L.UNSORTED}\u201d is not a folder"
            items == null -> "no library was shared"
            existing == null && !create -> "the folder \u201c${typed.take(40)}\u201d doesn't exist and it didn't ask to create it"
            else -> null
        }
        if (problem != null) return Result.Dropped(problem)
        val folder = existing ?: typed
        val moving = mutableListOf<CloudLibraryItem>()
        for (i in 0 until entries!!.length()) {
            val entry = entries.optJSONObject(i) ?: return Result.Dropped("a picture in its list wasn't readable")
            val id = if (entry.has("id")) entry.optLong("id", -1) else -1
            val target = items!!.library.firstOrNull { it.id == id }
            when {
                id < 1 -> return Result.Dropped("it didn't give a picture id")
                target == null -> return Result.Dropped("it named a picture that wasn't in the list Aura shared")
                !com.example.data.model.ItemRemoval.same(target.name, entry.optString("name")) ->
                    return Result.Dropped("a picture's id and name didn't match")
            }
            if (target!!.folder?.equals(folder, ignoreCase = true) == true || moving.any { it.id == target.id }) continue
            moving += target
        }
        if (moving.isEmpty()) return Result.Dropped("every one of those pictures is already in \u201c$folder\u201d")
        val list = org.json.JSONArray()
        moving.forEach {
            list.put(JSONObject().put("itemId", it.id).put("name", it.name).put("fileName", it.fileName).put("from", it.folder ?: ""))
        }
        return Result.Card(
            TaskActionEntity(
                title = "Move to folder",
                description = if (moving.size == 1) moving[0].name.take(120) else "${moving.size} pictures \u2192 $folder",
                actionType = ActionType.MOVE_PICTURE,
                reasoning = reason,
                payloadJson = JSONObject().put("folder", folder).put("createFolder", existing == null).put("items", list).toString(),
                status = ActionStatus.PROPOSED,
                createdAt = now
            )
        )
    }

    /** The before/after lines of a "Move to folder" card: each picture's folder now and after, then a new-folder note. */
    private fun moveLines(p: JSONObject): List<String> {
        val folder = p.optString("folder")
        val entries = p.optJSONArray("items") ?: return emptyList()
        val shown = (0 until minOf(entries.length(), MAX_MOVE_LINES)).map { i ->
            val e = entries.getJSONObject(i)
            val from = e.optString("from").ifBlank { com.example.data.model.LibraryFolders.UNSORTED }
            "\u201c${e.optString("name")}\u201d: $from \u2192 $folder"
        }
        return buildList {
            addAll(shown)
            if (entries.length() > MAX_MOVE_LINES) add("\u2026and ${entries.length() - MAX_MOVE_LINES} more \u2192 $folder")
            if (p.optBoolean("createFolder", false)) add("New folder \u201c$folder\u201d will be created when you approve.")
        }
    }

    private const val MAX_MOVE_LINES = 8

    /** The library files a "Move to folder" card moves (for thumbnails), in order. */
    fun movedPictures(action: TaskActionEntity): List<String> {
        if (action.actionType != ActionType.MOVE_PICTURE) return emptyList()
        val entries = runCatching { JSONObject(action.payloadJson).optJSONArray("items") }.getOrNull() ?: return emptyList()
        return (0 until entries.length()).mapNotNull { entries.optJSONObject(it)?.optString("fileName")?.takeIf { f -> f.isNotBlank() } }
    }

    /** The listed project with this id, if its name matches what Claude gave. */
    private fun shownProject(shown: List<CloudProjectSummary>, id: Long, named: String) =
        shown.firstOrNull { it.id == id }?.takeIf { com.example.data.model.ItemRemoval.same(it.title, named) }

    /** The listed milestone with this id (and its project), if its name matches what Claude gave. */
    private fun shownMilestone(shown: List<CloudProjectSummary>, id: Long, named: String): Pair<CloudProjectSummary, CloudMilestone>? =
        shown.firstNotNullOfOrNull { p -> p.milestones.firstOrNull { it.id == id }?.let { p to it } }
            ?.takeIf { com.example.data.model.ItemRemoval.same(it.second.title, named) }

    private fun editProject(input: JSONObject, shown: List<CloudProjectSummary>, projects: List<ProjectEntity>, reason: String, now: Long): Result {
        val id = if (input.has("project_id")) input.optLong("project_id", -1) else -1
        val target = shownProject(shown, id, input.optString("project_title"))
        val newTitle = input.optString("new_title").trim().takeIf { input.has("new_title") }
        val newDescription = input.optString("new_description").trim().takeIf { input.has("new_description") }
        return when {
            shown.isEmpty() -> Result.Dropped("no project list was shared")
            target == null -> Result.Dropped("it named a project that wasn't in the list Aura shared, or the id and name didn't match")
            newTitle != null && (newTitle.isEmpty() || newTitle.length > MAX_PROJECT_TITLE) -> Result.Dropped("the new project name was empty or too long")
            newDescription != null && newDescription.length > MAX_PROJECT_DESCRIPTION -> Result.Dropped("the new description was too long")
            newTitle == null && newDescription == null -> Result.Dropped("it didn't say what to change")
            newDescription == null && newTitle == target.title -> Result.Dropped("the new name is the same as the old one")
            else -> {
                val current = projects.firstOrNull { it.id == id }
                val payload = JSONObject().put("projectId", id).put("oldTitle", current?.title ?: target.title)
                if (newTitle != null) payload.put("newTitle", newTitle)
                if (newDescription != null) payload.put("newDescription", newDescription).put("oldDescription", current?.description.orEmpty())
                Result.Card(
                    TaskActionEntity(
                        title = "Change project",
                        description = target.title,
                        actionType = ActionType.EDIT_PROJECT,
                        reasoning = reason,
                        payloadJson = payload.toString(),
                        status = ActionStatus.PROPOSED,
                        associatedProjectId = id,
                        createdAt = now
                    )
                )
            }
        }
    }

    private fun editMilestone(input: JSONObject, shown: List<CloudProjectSummary>, reason: String, now: Long): Result {
        val id = if (input.has("milestone_id")) input.optLong("milestone_id", -1) else -1
        val found = shownMilestone(shown, id, input.optString("milestone_title"))
        val newTitle = input.optString("new_title").trim()
        return when {
            shown.isEmpty() -> Result.Dropped("no project list was shared")
            found == null -> Result.Dropped("it named a milestone that wasn't in the list Aura shared, or the id and name didn't match")
            newTitle.isEmpty() || newTitle.length > MAX_MILESTONE_TITLE -> Result.Dropped("the new milestone name was empty or too long")
            newTitle == found.second.title -> Result.Dropped("the new name is the same as the old one")
            else -> Result.Card(
                TaskActionEntity(
                    title = "Change milestone",
                    description = found.second.title,
                    actionType = ActionType.EDIT_MILESTONE,
                    reasoning = reason,
                    payloadJson = JSONObject().put("milestoneId", id).put("projectTitle", found.first.title)
                        .put("oldTitle", found.second.title).put("newTitle", newTitle).toString(),
                    status = ActionStatus.PROPOSED,
                    associatedProjectId = found.first.id,
                    createdAt = now
                )
            )
        }
    }

    private fun deleteItem(
        input: JSONObject,
        items: CloudItems?,
        memories: List<com.example.data.model.MemoryEntity>,
        shownProjects: List<CloudProjectSummary>,
        reason: String,
        now: Long
    ): Result {
        val R = com.example.data.model.ItemRemoval
        val kind = input.optString("kind")
        val id = if (input.has("item_id")) input.optLong("item_id", -1) else -1
        val named = input.optString("item_name")
        if (id < 1) return Result.Dropped("it didn't say which item")
        // (type, card title, the item's full name or text, library file for the thumbnail)
        val found: Triple<ActionType, String, String>? = when (kind) {
            R.KIND_PICTURE -> items?.library?.firstOrNull { it.id == id }
                ?.takeIf { R.same(it.name, named) }?.let { Triple(ActionType.DELETE_PICTURE, it.name, it.fileName) }
            R.KIND_PROGRAM -> items?.programs?.firstOrNull { it.id == id }
                ?.takeIf { R.same(it.title, named) }?.let { Triple(ActionType.DELETE_PROGRAM, it.title, "") }
            R.KIND_MEMORY -> memories.firstOrNull { it.id == id }
                // A memory is named by its text, or at least its first 12 characters.
                ?.takeIf { R.norm(named).length >= minOf(12, R.norm(it.content).length) && R.norm(it.content).startsWith(R.norm(named)) }
                ?.let { Triple(ActionType.DELETE_MEMORY, it.content, "") }
            R.KIND_PROJECT -> shownProject(shownProjects, id, named)?.let { Triple(ActionType.DELETE_PROJECT, it.title, "") }
            // The third value carries the milestone's project, for the card.
            R.KIND_MILESTONE -> shownMilestone(shownProjects, id, named)?.let { (p, m) -> Triple(ActionType.DELETE_MILESTONE, m.title, p.title) }
            else -> return Result.Dropped("it asked to remove a kind of item Aura doesn't know")
        }
        if (found == null) return Result.Dropped("it named something that wasn't in the list Aura shared, or the id and name didn't match")
        val (type, name, extra) = found
        val payload = JSONObject().put("kind", kind).put("itemId", id).put("name", name)
        if (type == ActionType.DELETE_MILESTONE) payload.put("projectTitle", extra) else payload.put("fileName", extra)
        return Result.Card(
            TaskActionEntity(
                title = type.title,
                description = name.take(120),
                actionType = type,
                reasoning = reason,
                payloadJson = payload.toString(),
                status = ActionStatus.PROPOSED,
                createdAt = now
            )
        )
    }

    /** What a picture or memory change card changes, as "before → after" lines. */
    fun itemChanges(action: TaskActionEntity): List<String> {
        val p = runCatching { JSONObject(action.payloadJson) }.getOrNull() ?: return emptyList()
        fun shown(s: String) = if (s.isBlank()) "(none)" else "\u201c$s\u201d"
        return when (action.actionType) {
            ActionType.EDIT_PICTURE -> buildList {
                if (p.has("newName")) add("Name: ${shown(p.optString("oldName"))} \u2192 ${shown(p.optString("newName"))}")
                if (p.has("newDescription")) add("Description: ${shown(p.optString("oldDescription"))} \u2192 ${shown(p.optString("newDescription"))}")
                if (p.has("newReference")) add(
                    "Claude sees it when you mention its name: ${if (p.optBoolean("oldReference")) "yes" else "no"} \u2192 " +
                        if (p.optBoolean("newReference")) "yes" else "no"
                )
            }
            ActionType.MOVE_PICTURE -> moveLines(p)
            ActionType.EDIT_MEMORY -> listOf("Before: ${shown(p.optString("oldText"))}", "After: ${shown(p.optString("newText"))}")
            ActionType.EDIT_NOTEBOOK_ENTRY -> buildList {
                if (p.has("newTitle")) add("Title: ${shown(p.optString("oldTitle"))} \u2192 ${shown(p.optString("newTitle"))}")
                // The whole entry (up to its length limit), so a change past the shortened preview is visible.
                if (p.has("newBody")) add(
                    "Text: ${shown(p.optString("oldBody").take(com.example.data.model.NotebookRules.MAX_BODY))} \u2192 " +
                        shown(p.optString("newBody").take(com.example.data.model.NotebookRules.MAX_BODY))
                )
                if (p.has("newQuestion")) add("Open question: ${shown(p.optString("oldQuestion"))} \u2192 ${shown(p.optString("newQuestion"))}")
                if (p.has("newResolved")) add(if (p.optBoolean("newResolved")) "Mark the open question resolved" else "Reopen the open question")
            }
            ActionType.EDIT_PROJECT -> buildList {
                if (p.has("newTitle")) add("Name: ${shown(p.optString("oldTitle"))} \u2192 ${shown(p.optString("newTitle"))}")
                if (p.has("newDescription")) add("Description: ${shown(p.optString("oldDescription"))} \u2192 ${shown(p.optString("newDescription"))}")
            }
            ActionType.EDIT_MILESTONE -> listOf(
                "In ${shown(p.optString("projectTitle"))}",
                "Name: ${shown(p.optString("oldTitle"))} \u2192 ${shown(p.optString("newTitle"))}"
            )
            ActionType.DELETE_MILESTONE -> listOf("In ${shown(p.optString("projectTitle"))}")
            ActionType.ADD_NOTEBOOK_ENTRY -> emptyList()
            else -> emptyList()
        }
    }

    /** What a removal card warns about before it's approved. */
    fun removalWarning(action: TaskActionEntity): String? = when (action.actionType) {
        ActionType.DELETE_PICTURE -> "Removes it from your library. Copies in chats stay. You can undo for 30 seconds after approving."
        ActionType.DELETE_MEMORY -> "Aura forgets this memory. You can undo for 30 seconds after approving."
        ActionType.DELETE_PROGRAM -> "Removes this program and anything it saved. You can undo for 30 seconds after approving."
        ActionType.DELETE_PROJECT -> "Removes this project with its milestones, notes and chat. Its to-dos and programs stay, " +
            "without a project. You can undo for 30 seconds after approving."
        ActionType.DELETE_MILESTONE -> "Removes this milestone from its project. You can undo for 30 seconds after approving."
        else -> null
    }

    /**
     * A proposed change to a to-do: only the fields given, each checked like a typed to-do. The card stores
     * the title Claude was shown, so approving can tell whether the to-do changed in the meantime.
     */
    private fun todoEdit(input: JSONObject, id: Long, target: CloudTodo, reason: String, now: Long): Result {
        val newTitle = input.optString("new_title").trim().takeIf { input.has("new_title") }
        val newNotes = input.optString("new_notes").trim().takeIf { input.has("new_notes") }
        val dueText = input.optString("new_due_date").trim().takeIf { input.has("new_due_date") && it.isNotEmpty() }
        val clearDue = input.optBoolean("clear_due_date", false)
        val due = runCatching { TodoRules.parseDue(dueText) }
        return when {
            newTitle != null && (newTitle.isEmpty() || newTitle.length > TodoRules.MAX_TITLE) -> Result.Dropped("the new title was empty or too long")
            newNotes != null && newNotes.length > TodoRules.MAX_NOTES -> Result.Dropped("the new notes were too long")
            due.isFailure -> Result.Dropped("the new due date \"${dueText.orEmpty().take(20)}\" isn't a real date")
            dueText != null && clearDue -> Result.Dropped("it asked to both set and remove the due date")
            newTitle == null && newNotes == null && dueText == null && !clearDue -> Result.Dropped("it didn't say what to change")
            else -> {
                val payload = JSONObject().put("todoId", id).put("title", target.title).put("oldDue", target.dueDate ?: JSONObject.NULL)
                if (newTitle != null) payload.put("newTitle", newTitle)
                if (newNotes != null) payload.put("newNotes", newNotes)
                if (dueText != null) payload.put("newDue", TodoRules.formatDue(due.getOrNull()!!))
                if (clearDue) payload.put("clearDue", true)
                Result.Card(
                    TaskActionEntity(
                        title = "Change to-do",
                        description = target.title,
                        actionType = ActionType.EDIT_TODO,
                        reasoning = reason,
                        payloadJson = payload.toString(),
                        status = ActionStatus.PROPOSED,
                        createdAt = now
                    )
                )
            }
        }
    }

    /** What a to-do change card changes, as "before → after" lines for the card. */
    fun todoChanges(action: TaskActionEntity): List<String> {
        if (action.actionType != ActionType.EDIT_TODO) return emptyList()
        val p = runCatching { JSONObject(action.payloadJson) }.getOrNull() ?: return emptyList()
        val lines = mutableListOf<String>()
        if (p.has("newTitle")) lines += "Title: \u201c${p.optString("title")}\u201d \u2192 \u201c${p.optString("newTitle")}\u201d"
        val oldDue = if (p.isNull("oldDue")) "none" else p.optString("oldDue", "none")
        if (p.has("newDue")) lines += "Due date: $oldDue \u2192 ${p.optString("newDue")}"
        if (p.optBoolean("clearDue", false)) lines += "Due date: $oldDue \u2192 none"
        if (p.has("newNotes")) lines += if (p.optString("newNotes").isEmpty()) "Notes: removed" else "Notes replaced with: ${p.optString("newNotes")}"
        return lines
    }

    /** The GitHub issue draft on an upgrade card, or null for other cards. */
    fun upgradeDraft(action: TaskActionEntity): com.example.data.model.UpgradeDraft? =
        if (action.actionType != ActionType.PROPOSE_UPGRADE) null
        else com.example.data.model.UpgradeDraft.fromJson(action.payloadJson)

    /** Why a program page can't be used, or null when it can. */
    fun programProblem(html: String): String? = when {
        html.isBlank() -> "the program was empty"
        html.length > Programs.MAX_CHARS -> "the program was over ${Programs.MAX_CHARS} characters"
        else -> null
    }

    /** The library file a picture change or removal card is about, for its thumbnail. */
    fun libraryPicture(action: TaskActionEntity): String? =
        if (action.actionType != ActionType.EDIT_PICTURE && action.actionType != ActionType.DELETE_PICTURE) null
        else runCatching { JSONObject(action.payloadJson).optString("fileName") }.getOrNull()?.takeIf { it.isNotBlank() }

    /** The picture a "Save picture" card would save (a chat image name), for its thumbnail. */
    fun picturePage(action: TaskActionEntity): String? =
        if (action.actionType != ActionType.SAVE_PICTURE) null
        else runCatching { JSONObject(action.payloadJson).optString("imageName") }.getOrNull()?.takeIf { it.isNotBlank() }

    /** The library folder a "Save picture" card saves into ("" = Unsorted). */
    fun folderOf(action: TaskActionEntity): String =
        if (action.actionType != ActionType.SAVE_PICTURE) ""
        else runCatching { JSONObject(action.payloadJson).optString("folder") }.getOrDefault("")

    /** A "Save picture" card with the folder the user chose; null when the name can't be a folder. */
    fun withFolder(action: TaskActionEntity, folder: String): TaskActionEntity? {
        if (action.actionType != ActionType.SAVE_PICTURE) return action
        val clean = com.example.data.model.LibraryFolders.clean(folder)
        if (clean.length > com.example.data.model.LibraryFolders.MAX_NAME ||
            clean.equals(com.example.data.model.LibraryFolders.UNSORTED, ignoreCase = true)) return null
        val payload = runCatching { JSONObject(action.payloadJson) }.getOrElse { JSONObject() }.put("folder", clean)
        return action.copy(payloadJson = payload.toString())
    }

    /** The page a program card would save or change to, for its preview. */
    fun programPage(action: TaskActionEntity): String? =
        if (action.actionType != ActionType.CREATE_PROGRAM && action.actionType != ActionType.UPDATE_PROGRAM) null
        else runCatching { JSONObject(action.payloadJson).optString("html") }.getOrNull()?.takeIf { it.isNotBlank() }

    /**
     * Applies the user's edits from the card. Returns null when an edit breaks a limit
     * (the card keeps Approve disabled until it's fixed).
     */
    fun withEdits(action: TaskActionEntity, primary: String, secondary: String, projectId: Long?): TaskActionEntity? {
        val main = primary.trim()
        val extra = secondary.trim()
        val old = runCatching { JSONObject(action.payloadJson) }.getOrElse { JSONObject() }
        return when (action.actionType) {
            ActionType.SAVE_MEMORY -> {
                if (main.isEmpty() || main.length > MAX_MEMORY_CHARS) return null
                val category = runCatching { MemoryCategory.valueOf(old.optString("category")) }.getOrDefault(MemoryCategory.PREFERENCE)
                action.copy(description = main, payloadJson = memoryPayload(main, category, old.optInt("importance", 3).coerceIn(1, 5)))
            }
            ActionType.CREATE_PROJECT -> {
                if (main.isEmpty() || main.length > MAX_PROJECT_TITLE || extra.length > MAX_PROJECT_DESCRIPTION) return null
                action.copy(description = main, payloadJson = projectPayload(main, extra, old.optString("category", "General")))
            }
            ActionType.ADD_MILESTONE -> {
                if (main.isEmpty() || main.length > MAX_MILESTONE_TITLE || projectId == null) return null
                action.copy(
                    description = main,
                    associatedProjectId = projectId,
                    payloadJson = milestonePayload(main, projectId, old.optString("projectTitle"))
                )
            }
            ActionType.CREATE_PROGRAM -> {
                if (main.isEmpty() || main.length > Programs.MAX_TITLE) return null
                val payload = JSONObject(old.toString()).put("title", main).put("projectId", projectId ?: JSONObject.NULL)
                action.copy(description = main, associatedProjectId = projectId, payloadJson = payload.toString())
            }
            ActionType.UPDATE_PROGRAM -> action
            ActionType.SAVE_PICTURE -> {
                if (main.isEmpty() || main.length > com.example.data.model.MediaLibrary.MAX_LABEL) return null
                if (extra.length > com.example.data.model.MediaLibrary.MAX_DESCRIPTION) return null
                action.copy(description = main, payloadJson = JSONObject(old.toString()).put("label", main).put("description", extra).toString())
            }
            // A draft is approved as written; its Markdown is what gets copied.
            ActionType.PROPOSE_UPGRADE -> action
            // Changes to an existing to-do are approved as proposed; the card shows the before and after.
            ActionType.COMPLETE_TODO, ActionType.EDIT_TODO -> action
            // Changes and removals of existing items are approved as proposed, after the before/after or warning.
            ActionType.EDIT_PICTURE, ActionType.MOVE_PICTURE, ActionType.EDIT_MEMORY,
            ActionType.DELETE_PICTURE, ActionType.DELETE_MEMORY, ActionType.DELETE_PROGRAM,
            ActionType.EDIT_PROJECT, ActionType.EDIT_MILESTONE, ActionType.DELETE_PROJECT, ActionType.DELETE_MILESTONE -> action
            ActionType.ADD_NOTEBOOK_ENTRY -> {
                val clean = com.example.data.model.NotebookRules.clean(main, extra, old.optString("openQuestion")) ?: return null
                action.copy(
                    description = clean.title,
                    payloadJson = JSONObject(old.toString()).put("title", clean.title).put("body", clean.body).toString()
                )
            }
            ActionType.EDIT_NOTEBOOK_ENTRY -> action
            ActionType.CREATE_TODO -> {
                val (title, notes) = TodoRules.clean(main, extra) ?: return null
                val payload = JSONObject(old.toString())
                    .put("title", title).put("notes", notes).put("projectId", projectId ?: JSONObject.NULL)
                action.copy(description = title, associatedProjectId = projectId, payloadJson = payload.toString())
            }
            else -> null
        }
    }

    /** The fields a card lets the user edit: (main text, second text). */
    fun editableFields(action: TaskActionEntity): Pair<String, String> {
        val p = runCatching { JSONObject(action.payloadJson) }.getOrElse { JSONObject() }
        return when (action.actionType) {
            ActionType.SAVE_MEMORY -> p.optString("content", action.description) to ""
            ActionType.CREATE_PROJECT -> p.optString("title", action.description) to p.optString("description")
            ActionType.ADD_MILESTONE -> p.optString("title", action.description) to p.optString("projectTitle")
            ActionType.CREATE_TODO -> p.optString("title", action.description) to p.optString("notes")
            ActionType.CREATE_PROGRAM -> p.optString("title", action.description) to ""
            ActionType.SAVE_PICTURE -> p.optString("label", action.description) to p.optString("description")
            ActionType.ADD_NOTEBOOK_ENTRY -> p.optString("title", action.description) to p.optString("body")
            else -> action.description to ""
        }
    }

    private fun memoryPayload(text: String, category: MemoryCategory, importance: Int) = JSONObject()
        .put("content", text).put("category", category.name).put("importance", importance).toString()

    private fun projectPayload(title: String, description: String, category: String = "General") = JSONObject()
        .put("title", title).put("description", description).put("category", category).toString()

    private fun milestonePayload(title: String, projectId: Long?, projectTitle: String) = JSONObject()
        .put("title", title).put("projectId", projectId ?: JSONObject.NULL).put("projectTitle", projectTitle).toString()

    /** The due date on a to-do card (day number), or null. */
    fun dueOf(action: TaskActionEntity): Long? {
        val p = runCatching { JSONObject(action.payloadJson) }.getOrNull() ?: return null
        if (!p.has("dueDate") || p.isNull("dueDate")) return null
        return runCatching { TodoRules.parseDue(p.optString("dueDate")) }.getOrNull()
    }

    /** The reminder time on a to-do card (epoch millis), or null. */
    fun remindAtOf(action: TaskActionEntity): Long? {
        if (action.actionType != ActionType.CREATE_TODO) return null
        val p = runCatching { JSONObject(action.payloadJson) }.getOrNull() ?: return null
        return if (!p.has("remindAt") || p.isNull("remindAt")) null else p.optLong("remindAt").takeIf { it > 0 }
    }

    /** Sets or clears the reminder time on a to-do card. */
    fun withRemindAt(action: TaskActionEntity, remindAt: Long?): TaskActionEntity {
        if (action.actionType != ActionType.CREATE_TODO) return action
        val p = runCatching { JSONObject(action.payloadJson) }.getOrElse { JSONObject() }
        p.put("remindAt", remindAt ?: JSONObject.NULL)
        return action.copy(payloadJson = p.toString())
    }

    /** Sets or clears the due date on a to-do card. */
    fun withDue(action: TaskActionEntity, dueEpochDay: Long?): TaskActionEntity {
        if (action.actionType != ActionType.CREATE_TODO) return action
        val p = runCatching { JSONObject(action.payloadJson) }.getOrElse { JSONObject() }
        p.put("dueDate", dueEpochDay?.let { TodoRules.formatDue(it) } ?: JSONObject.NULL)
        return action.copy(payloadJson = p.toString())
    }
}
