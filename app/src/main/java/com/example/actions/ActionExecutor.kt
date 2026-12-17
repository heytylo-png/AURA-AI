package com.example.actions

import android.util.Log
import androidx.room.withTransaction
import com.example.data.local.AppDatabase
import com.example.data.local.folderIdFor
import com.example.data.model.ActionStatus
import com.example.data.model.ActionType
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryEntity
import com.example.data.model.MemorySource
import com.example.ai.CloudProposals
import com.example.data.model.ItemRemoval
import com.example.data.model.LibraryFolders
import com.example.data.model.MilestoneEntity
import com.example.data.model.ProjectEntity
import com.example.data.model.ProjectStatus
import com.example.data.model.TaskActionEntity
import com.example.data.model.TodoSource
import com.example.data.model.TodoRules
import com.example.data.model.TodoEntity
import com.example.data.model.edited
import com.example.data.model.toggledDone
import com.example.data.model.ProgramEntity
import com.example.data.model.Programs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Outcome of an approval attempt. The stored action status always matches it. */
sealed interface ActionResult {
    /** The operation completed and the action is recorded as APPROVED_EXECUTED. */
    data object Succeeded : ActionResult

    /** The operation did not complete; nothing it would have written was kept. Recorded as FAILED. */
    data class Failed(val reason: String) : ActionResult

    /** The action was not PROPOSED (already running, done, failed or dismissed). Nothing was run. */
    data object NotPending : ActionResult
}

/**
 * Executes user-approved actions and records an honest status.
 *
 * Rules:
 * - Only a PROPOSED action can run. It is claimed (PROPOSED -> EXECUTING) with a single
 *   conditional update, so a double tap or a second screen cannot run it twice.
 * - The action's writes and its APPROVED_EXECUTED status are committed in one transaction.
 *   If anything fails, the writes are rolled back and the action is marked FAILED.
 * - Action types without an implementation are marked FAILED, never "executed".
 * - An EXECUTING action left behind by a killed process had its transaction rolled back,
 *   so [recoverInterrupted] marks it FAILED at startup.
 */
class ActionExecutor(
    private val db: AppDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Copies a chat picture into the library and returns the library file name (needs the app's files). */
    private val copyToLibrary: (suspend (String) -> String)? = null,
    /** Finds a song on Spotify and adds it to the shared playlist (title, artist); null when unavailable. */
    private val addSong: (suspend (String, String) -> Unit)? = null
) {
    private val taskActionDao = db.taskActionDao()
    private val memoryDao = db.memoryDao()
    private val projectDao = db.projectDao()
    private val todoDao = db.todoDao()
    private val programDao = db.programDao()

    suspend fun execute(actionId: Long): ActionResult {
        if (taskActionDao.claimForExecution(actionId) == 0) return ActionResult.NotPending

        val action = taskActionDao.getActionById(actionId)
            ?: return ActionResult.Failed("Action no longer exists.")

        if (!isSupported(action.actionType)) {
            markFailed(actionId)
            return ActionResult.Failed("${action.actionType.title} is not available yet.")
        }

        return try {
            // A network call never runs inside the database transaction.
            if (action.actionType == ActionType.ADD_SONG) {
                val payload = JSONObject(action.payloadJson)
                val add = addSong ?: error("Spotify isn't available here.")
                add(payload.optString("title"), payload.optString("artist"))
            }
            db.withTransaction {
                perform(action)
                taskActionDao.updateActionStatus(actionId, ActionStatus.APPROVED_EXECUTED, clock())
            }
            ActionResult.Succeeded
        } catch (e: CancellationException) {
            withContext(NonCancellable) { markFailed(actionId) }
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Action $actionId (${action.actionType}) failed", e)
            markFailed(actionId)
            ActionResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Marks actions left in EXECUTING by an interrupted run as FAILED. Returns how many. */
    suspend fun recoverInterrupted(): Int = taskActionDao.failInterruptedExecutions()

    private suspend fun markFailed(actionId: Long) {
        taskActionDao.updateActionStatus(actionId, ActionStatus.FAILED, null)
    }

    private suspend fun perform(action: TaskActionEntity) {
        val payload = JSONObject(action.payloadJson)
        when (action.actionType) {
            ActionType.SAVE_MEMORY -> {
                val content = payload.optString("content").ifBlank { action.description }.trim()
                require(content.isNotEmpty()) { "Memory text is empty." }
                val category = runCatching { MemoryCategory.valueOf(payload.optString("category")) }
                    .getOrDefault(MemoryCategory.PREFERENCE)
                memoryDao.insertMemory(
                    MemoryEntity(
                        content = content,
                        category = category,
                        importance = payload.optInt("importance", 3).coerceIn(1, 5),
                        isActive = true,
                        source = MemorySource.CHAT_APPROVED
                    )
                )
            }
            ActionType.CREATE_PROJECT -> {
                val title = payload.optString("title").ifBlank { action.title }.trim()
                require(title.isNotEmpty()) { "Project title is empty." }
                val projectId = projectDao.insertProject(
                    ProjectEntity(
                        title = title,
                        description = payload.optString("description", action.description),
                        category = payload.optString("category", "General"),
                        status = ProjectStatus.PLANNING
                    )
                )
                projectDao.insertMilestone(
                    MilestoneEntity(projectId = projectId, title = "Kickoff & Requirements Discovery", isCompleted = false)
                )
            }
            ActionType.ADD_MILESTONE -> {
                val projectId = if (payload.has("projectId") && !payload.isNull("projectId")) {
                    payload.getLong("projectId")
                } else {
                    action.associatedProjectId
                }
                requireNotNull(projectId) { "No project was given for the milestone." }
                requireNotNull(projectDao.getProjectById(projectId)) { "Project $projectId no longer exists." }
                val title = payload.optString("title").ifBlank { action.description }.trim()
                require(title.isNotEmpty()) { "Milestone title is empty." }
                projectDao.insertMilestone(MilestoneEntity(projectId = projectId, title = title, isCompleted = false))
            }
            ActionType.CREATE_TODO -> {
                val (title, notes) = requireNotNull(
                    TodoRules.clean(payload.optString("title").ifBlank { action.description }, payload.optString("notes"))
                ) { "The to-do title is empty or too long." }
                val due = runCatching { TodoRules.parseDue(payload.optString("dueDate").takeIf { payload.has("dueDate") && !payload.isNull("dueDate") }) }
                    .getOrElse { throw IllegalArgumentException("The due date isn't a real date.") }
                val projectId = if (payload.has("projectId") && !payload.isNull("projectId")) payload.getLong("projectId") else action.associatedProjectId
                if (projectId != null) {
                    requireNotNull(projectDao.getProjectById(projectId)) { "Project $projectId no longer exists." }
                }
                // A reminder time that has passed while the card waited is dropped; the to-do is still added.
                val remindAt = if (payload.has("remindAt") && !payload.isNull("remindAt")) payload.optLong("remindAt").takeIf { it > clock() } else null
                todoDao.insert(
                    TodoEntity(
                        title = title,
                        notes = notes,
                        dueEpochDay = due,
                        remindAt = remindAt,
                        projectId = projectId,
                        source = if (payload.optString("origin") == "claude") TodoSource.CHAT_APPROVED else TodoSource.ON_PHONE_RULE,
                        createdAt = clock()
                    )
                )
            }
            ActionType.CREATE_PROGRAM -> {
                val title = payload.optString("title").ifBlank { action.description }.trim()
                require(title.isNotEmpty() && title.length <= Programs.MAX_TITLE) { "The program title is empty or too long." }
                val html = payload.optString("html")
                require(html.isNotBlank() && html.length <= Programs.MAX_CHARS) { "The program is empty or too large." }
                require(programDao.count() < Programs.MAX_PROGRAMS) { "You already have ${Programs.MAX_PROGRAMS} programs. Delete one first." }
                val projectId = if (payload.has("projectId") && !payload.isNull("projectId")) payload.getLong("projectId") else action.associatedProjectId
                if (projectId != null) {
                    requireNotNull(projectDao.getProjectById(projectId)) { "Project $projectId no longer exists." }
                }
                programDao.insert(
                    ProgramEntity(
                        title = title,
                        description = payload.optString("description").take(300),
                        html = html,
                        projectId = projectId,
                        createdAt = clock(),
                        updatedAt = clock()
                    )
                )
            }
            ActionType.UPDATE_PROGRAM -> {
                val id = payload.optLong("programId", -1)
                val current = requireNotNull(programDao.getById(id)) { "That program no longer exists." }
                val html = payload.optString("html")
                require(html.isNotBlank() && html.length <= Programs.MAX_CHARS) { "The new version is empty or too large." }
                programDao.update(current.copy(html = html, previousHtml = current.html, updatedAt = clock()))
            }
            ActionType.COMPLETE_TODO, ActionType.EDIT_TODO -> {
                // The to-do must still be the open one Starai was shown, with the same title; otherwise
                // nothing changes and the card says why.
                val todo = todoDao.getById(payload.optLong("todoId", -1))
                    ?: error("That to-do no longer exists, so nothing was changed.")
                check(todo.deletedAt == null && !todo.done) { "That to-do was already finished or deleted, so nothing was changed." }
                check(todo.title.trim().equals(payload.optString("title").trim(), ignoreCase = true)) {
                    "That to-do was changed since Starai suggested this, so nothing was changed."
                }
                if (action.actionType == ActionType.COMPLETE_TODO) {
                    todoDao.update(todo.toggledDone(clock()))
                } else {
                    val due = when {
                        payload.optBoolean("clearDue", false) -> null
                        payload.has("newDue") -> TodoRules.parseDue(payload.optString("newDue"))
                        else -> todo.dueEpochDay
                    }
                    val updated = requireNotNull(
                        todo.edited(
                            title = if (payload.has("newTitle")) payload.optString("newTitle") else todo.title,
                            notes = if (payload.has("newNotes")) payload.optString("newNotes") else todo.notes,
                            dueEpochDay = due,
                            projectId = todo.projectId,
                            now = clock()
                        )
                    ) { "The new title or notes are empty or too long." }
                    todoDao.update(updated)
                }
            }
            ActionType.PROPOSE_UPGRADE -> {
                // Approving only records the decision: nothing is written or sent anywhere. The approved
                // draft stays on the card, where it can be copied as Markdown for a GitHub issue.
                requireNotNull(com.example.data.model.UpgradeDraft.fromJson(action.payloadJson)) { "The upgrade draft can't be read." }
            }
            ActionType.SAVE_PICTURE -> {
                val name = payload.optString("imageName")
                val label = payload.optString("label").ifBlank { action.description }.trim()
                require(label.isNotEmpty() && label.length <= com.example.data.model.MediaLibrary.MAX_LABEL) { "The picture's name is empty or too long." }
                val copier = requireNotNull(copyToLibrary) { "Saving pictures isn't available here." }
                // Found by name (ignoring case) or created; in the same transaction as the save.
                val folderId = db.savedMediaDao().folderIdFor(payload.optString("folder"))
                val copy = copier(name)
                db.savedMediaDao().insert(
                    com.example.data.model.SavedMediaEntity(
                        fileName = copy,
                        kind = com.example.data.model.MediaLibrary.kindFor(copy, sticker = copy.endsWith(".png")),
                        label = label,
                        isReference = payload.optBoolean("reference", false),
                        description = com.example.data.model.MediaLibrary.cleanDescription(payload.optString("description")),
                        folderId = folderId
                    )
                )
            }
            ActionType.EDIT_PICTURE -> {
                val dao = db.savedMediaDao()
                val item = dao.getById(payload.optLong("itemId", -1)) ?: error("That item is no longer in your library, so nothing was changed.")
                check(ItemRemoval.same(item.label, payload.optString("oldName"))) {
                    "That item was renamed since Starai suggested this, so nothing was changed."
                }
                val label = if (payload.has("newName")) payload.optString("newName").trim() else item.label
                require(label.isNotEmpty() && label.length <= com.example.data.model.MediaLibrary.MAX_LABEL) { "The new name is empty or too long." }
                val description = if (payload.has("newDescription")) com.example.data.model.MediaLibrary.cleanDescription(payload.optString("newDescription")) else item.description
                val reference = if (payload.has("newReference")) payload.optBoolean("newReference") else item.isReference
                dao.update(item.copy(label = label, description = description, isReference = reference && !item.isVideo))
            }
            ActionType.MOVE_PICTURE -> {
                val dao = db.savedMediaDao()
                val entries = payload.optJSONArray("items")
                require(entries != null && entries.length() in 1..CloudProposals.MAX_MOVE_PICTURES) { "There's nothing to move." }
                // Everything is checked before anything moves, so one missing picture means nothing is moved.
                val pictures = (0 until entries.length()).map { i ->
                    val entry = entries.getJSONObject(i)
                    val item = dao.getById(entry.optLong("itemId", -1)) ?: error("A picture is no longer in your library, so nothing was moved.")
                    check(ItemRemoval.same(item.label, entry.optString("name"))) {
                        "\u201c${entry.optString("name").take(40)}\u201d was renamed since Starai suggested this, so nothing was moved."
                    }
                    item
                }
                val folder = LibraryFolders.clean(payload.optString("folder"))
                // Found by name (ignoring case); only made when the card said it would be created.
                val folderId = dao.folderNamed(folder)?.id ?: run {
                    check(payload.optBoolean("createFolder", false)) { "The folder \u201c${folder.take(40)}\u201d is gone, so nothing was moved." }
                    requireNotNull(dao.folderIdFor(folder)) { "Give the folder a name." }
                }
                pictures.forEach { dao.moveToFolder(it.id, folderId) }
            }
            ActionType.EDIT_MEMORY -> {
                val memory = memoryDao.getMemoryByIdSnapshot(payload.optLong("memoryId", -1))
                    ?: error("That memory no longer exists, so nothing was changed.")
                check(ItemRemoval.same(memory.content, payload.optString("oldText"))) {
                    "That memory was changed since Starai suggested this, so nothing was changed."
                }
                val updated = requireNotNull(memory.edited(payload.optString("newText"), memory.category, memory.importance, clock())) {
                    "The new memory text is empty."
                }
                memoryDao.updateMemory(updated)
            }
            ActionType.ADD_SONG -> Unit // added to Spotify before the transaction (see [execute])
            ActionType.ADD_NOTEBOOK_ENTRY -> {
                val clean = requireNotNull(
                    com.example.data.model.NotebookRules.clean(payload.optString("title"), payload.optString("body"), payload.optString("openQuestion"))
                ) { "The entry has no title or is too long." }
                val now = clock()
                db.notebookDao().insert(
                    com.example.data.model.NotebookEntryEntity(
                        title = clean.title, body = clean.body, openQuestion = clean.openQuestion, createdAt = now, updatedAt = now
                    )
                )
            }
            ActionType.EDIT_NOTEBOOK_ENTRY -> {
                val dao = db.notebookDao()
                val entry = dao.getById(payload.optLong("entryId", -1)) ?: error("That notebook entry no longer exists, so nothing was changed.")
                check(ItemRemoval.same(entry.title, payload.optString("oldTitle"))) {
                    "That entry was renamed since Starai suggested this, so nothing was changed."
                }
                if (payload.has("newBody")) check(entry.body.trim() == payload.optString("oldBody").trim()) {
                    "That entry's text was changed since Starai suggested this, so nothing was changed."
                }
                val title = if (payload.has("newTitle")) payload.optString("newTitle") else entry.title
                val body = if (payload.has("newBody")) payload.optString("newBody") else entry.body
                val question = if (payload.has("newQuestion")) payload.optString("newQuestion") else entry.openQuestion
                val clean = requireNotNull(com.example.data.model.NotebookRules.clean(title, body, question)) { "The new text is empty or too long." }
                val resolved = when {
                    clean.openQuestion == null -> false
                    payload.has("newResolved") -> payload.optBoolean("newResolved")
                    // A new question starts open.
                    payload.has("newQuestion") -> false
                    else -> entry.resolved
                }
                dao.update(entry.copy(title = clean.title, body = clean.body, openQuestion = clean.openQuestion, resolved = resolved, updatedAt = clock()))
            }
            ActionType.DELETE_PICTURE, ActionType.DELETE_MEMORY, ActionType.DELETE_PROGRAM -> {
                val id = payload.optLong("itemId", -1)
                val name = payload.optString("name")
                val snapshot = when (action.actionType) {
                    ActionType.DELETE_PICTURE -> {
                        val item = db.savedMediaDao().getById(id) ?: error("That item is no longer in your library.")
                        check(ItemRemoval.same(item.label, name)) { "That item was renamed since Starai suggested this, so nothing was removed." }
                        // The file stays until the undo window has passed (the app cleans unused files later).
                        db.savedMediaDao().delete(id)
                        ItemRemoval.picture(item)
                    }
                    ActionType.DELETE_MEMORY -> {
                        val memory = memoryDao.getMemoryByIdSnapshot(id) ?: error("That memory no longer exists.")
                        check(ItemRemoval.same(memory.content, name)) { "That memory was changed since Starai suggested this, so nothing was removed." }
                        memoryDao.deleteMemoryById(id)
                        ItemRemoval.memory(memory)
                    }
                    else -> {
                        val program = programDao.getById(id) ?: error("That program no longer exists.")
                        check(ItemRemoval.same(program.title, name)) { "That program was renamed since Starai suggested this, so nothing was removed." }
                        programDao.delete(id)
                        ItemRemoval.program(program)
                    }
                }
                // Kept on the card so the removal can be undone for a short time.
                taskActionDao.setPayload(action.id, payload.put("snapshot", snapshot).toString())
            }
            ActionType.EDIT_PROJECT -> {
                val project = projectDao.getProjectById(payload.optLong("projectId", -1))
                    ?: error("That project no longer exists, so nothing was changed.")
                check(ItemRemoval.same(project.title, payload.optString("oldTitle"))) {
                    "That project was renamed since Starai suggested this, so nothing was changed."
                }
                val title = if (payload.has("newTitle")) payload.optString("newTitle").trim() else project.title
                val description = if (payload.has("newDescription")) payload.optString("newDescription").trim() else project.description
                require(title.isNotEmpty() && title.length <= CloudProposals.MAX_PROJECT_TITLE) { "The new name is empty or too long." }
                require(description.length <= CloudProposals.MAX_PROJECT_DESCRIPTION) { "The new description is too long." }
                projectDao.updateProject(project.copy(title = title, description = description))
            }
            ActionType.EDIT_MILESTONE -> {
                val milestone = projectDao.getMilestoneById(payload.optLong("milestoneId", -1))
                    ?: error("That milestone no longer exists, so nothing was changed.")
                check(ItemRemoval.same(milestone.title, payload.optString("oldTitle"))) {
                    "That milestone was renamed since Starai suggested this, so nothing was changed."
                }
                val title = payload.optString("newTitle").trim()
                require(title.isNotEmpty() && title.length <= CloudProposals.MAX_MILESTONE_TITLE) { "The new name is empty or too long." }
                projectDao.updateMilestone(milestone.copy(title = title))
            }
            ActionType.DELETE_PROJECT -> {
                val id = payload.optLong("itemId", -1)
                val project = projectDao.getProjectById(id) ?: error("That project no longer exists.")
                check(ItemRemoval.same(project.title, payload.optString("name"))) {
                    "That project was renamed since Starai suggested this, so nothing was removed."
                }
                val snapshot = ItemRemoval.project(
                    project,
                    projectDao.getMilestonesForProjectList(id),
                    projectDao.getArtifactsForProjectList(id),
                    todoDao.idsInProject(id),
                    programDao.idsInProject(id)
                )
                // Milestones and notes go with it (foreign-key cascade); to-dos and programs stay, without a project.
                // Its chats are deleted by the app once Undo is no longer offered (AuraViewModel).
                projectDao.deleteProjectById(id)
                todoDao.clearProject(id)
                programDao.clearProject(id)
                taskActionDao.setPayload(action.id, payload.put("snapshot", snapshot).toString())
            }
            ActionType.DELETE_MILESTONE -> {
                val id = payload.optLong("itemId", -1)
                val milestone = projectDao.getMilestoneById(id) ?: error("That milestone no longer exists.")
                check(ItemRemoval.same(milestone.title, payload.optString("name"))) {
                    "That milestone was renamed since Starai suggested this, so nothing was removed."
                }
                projectDao.deleteMilestoneById(id)
                taskActionDao.setPayload(action.id, payload.put("snapshot", ItemRemoval.milestone(milestone)).toString())
            }
            else -> error("${action.actionType.title} is not available yet.")
        }
    }

    /**
     * Puts back what an approved removal took away, within [ItemRemoval.UNDO_MS]. The card then records that it was
     * undone, so Starai's next [Aura:] note says nothing was removed.
     */
    suspend fun undoRemoval(actionId: Long): ActionResult {
        val action = taskActionDao.getActionById(actionId) ?: return ActionResult.Failed("That card no longer exists.")
        if (!ItemRemoval.canUndo(action, clock())) return ActionResult.Failed("It's too late to undo this.")
        return try {
            db.withTransaction {
                val payload = JSONObject(action.payloadJson)
                val snapshot = payload.getJSONObject("snapshot")
                when (action.actionType) {
                    ActionType.DELETE_PICTURE -> {
                        val item = ItemRemoval.pictureFrom(snapshot)
                        // Its folder may have been deleted meanwhile; then it comes back unsorted.
                        val folder = item.folderId?.takeIf { id -> db.savedMediaDao().getFolders().any { it.id == id } }
                        db.savedMediaDao().insert(item.copy(folderId = folder))
                    }
                    ActionType.DELETE_MEMORY -> memoryDao.insertMemory(ItemRemoval.memoryFrom(snapshot))
                    ActionType.DELETE_PROJECT -> {
                        val project = ItemRemoval.projectFrom(snapshot)
                        // Insert replaces on a clash, so never put it back over a project that took its id meanwhile.
                        check(projectDao.getProjectById(project.id) == null) { "A new project is using its place." }
                        val folder = project.folderId?.takeIf { id ->
                            db.itemFolderDao().get(com.example.data.model.FolderKind.PROJECT).any { it.id == id }
                        }
                        projectDao.insertProject(project.copy(folderId = folder))
                        projectDao.insertMilestones(ItemRemoval.objects(snapshot, "milestones").map(ItemRemoval::milestoneFrom))
                        ItemRemoval.objects(snapshot, "notes").forEach { projectDao.insertArtifact(ItemRemoval.noteFrom(it)) }
                        ItemRemoval.ids(snapshot, "todoIds").takeIf { it.isNotEmpty() }?.let { todoDao.rejoinProject(project.id, it) }
                        ItemRemoval.ids(snapshot, "programIds").takeIf { it.isNotEmpty() }?.let { programDao.rejoinProject(project.id, it) }
                    }
                    ActionType.DELETE_MILESTONE -> {
                        val milestone = ItemRemoval.milestoneFrom(snapshot)
                        checkNotNull(projectDao.getProjectById(milestone.projectId)) { "Its project was removed." }
                        check(projectDao.getMilestoneById(milestone.id) == null) { "A new milestone is using its place." }
                        projectDao.insertMilestone(milestone)
                    }
                    else -> programDao.insert(ItemRemoval.programFrom(snapshot))
                }
                taskActionDao.setPayload(actionId, payload.put("undone", true).toString())
            }
            ActionResult.Succeeded
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Undo of action $actionId failed", e)
            ActionResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    companion object {
        private const val TAG = "ActionExecutor"

        private val SUPPORTED = setOf(
            ActionType.SAVE_MEMORY, ActionType.CREATE_PROJECT, ActionType.ADD_MILESTONE, ActionType.CREATE_TODO,
            ActionType.CREATE_PROGRAM, ActionType.UPDATE_PROGRAM, ActionType.PROPOSE_UPGRADE,
            ActionType.COMPLETE_TODO, ActionType.EDIT_TODO, ActionType.SAVE_PICTURE,
            ActionType.EDIT_PICTURE, ActionType.MOVE_PICTURE, ActionType.EDIT_MEMORY,
            ActionType.DELETE_PICTURE, ActionType.DELETE_MEMORY, ActionType.DELETE_PROGRAM,
            ActionType.ADD_NOTEBOOK_ENTRY, ActionType.EDIT_NOTEBOOK_ENTRY, ActionType.ADD_SONG,
            ActionType.EDIT_PROJECT, ActionType.EDIT_MILESTONE, ActionType.DELETE_PROJECT, ActionType.DELETE_MILESTONE
        )

        /** Whether approving this type can actually do anything. The UI hides Approve otherwise. */
        fun isSupported(type: ActionType): Boolean = type in SUPPORTED
    }
}
