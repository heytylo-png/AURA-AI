package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class ActionType(val title: String) {
    // Short labels: the card shows this as its badge, so it names the kind of change, nothing more.
    CREATE_PROJECT("Project"),
    ADD_MILESTONE("Milestone"),
    SAVE_MEMORY("Memory"),
    CREATE_TODO("To-do"),
    GENERATE_SUMMARY("Project summary"),
    UPDATE_PREFERENCE("Preference"),
    CREATE_PROGRAM("Program"),
    UPDATE_PROGRAM("Program change"),
    SAVE_PICTURE("Picture"),
    /** Mark an existing open to-do as done. */
    COMPLETE_TODO("Finish to-do"),
    /** Change an existing open to-do's title, notes or due date. */
    EDIT_TODO("To-do change"),
    /** An improvement Starai suggests for itself, drafted as a GitHub issue (see [UpgradeDraft]). */
    PROPOSE_UPGRADE("Upgrade idea"),
    /** Rename a library item, or change its description or whether Claude may see it. */
    EDIT_PICTURE("Picture change"),
    /** Move one or more library pictures into a folder, creating the folder if it is missing (see CloudProposals). */
    MOVE_PICTURE("Move to folder"),
    /** Change the text of a memory saved from chat. */
    EDIT_MEMORY("Memory change"),
    ADD_NOTEBOOK_ENTRY("Notebook entry"),
    /** A song for the shared Spotify playlist, found by search when approved. */
    ADD_SONG("Song"),
    EDIT_NOTEBOOK_ENTRY("Notebook change"),
    /** Remove a library item (undoable for a short time, see [ItemRemoval]). */
    DELETE_PICTURE("Remove picture"),
    /** Remove a memory saved from chat (undoable for a short time). */
    DELETE_MEMORY("Remove memory"),
    /** Remove a saved program (undoable for a short time). */
    DELETE_PROGRAM("Remove program"),
    /** Rename a project or change its description. */
    EDIT_PROJECT("Project change"),
    /** Rename a milestone. */
    EDIT_MILESTONE("Milestone change"),
    /** Remove a project with its milestones and notes; its to-dos and programs stay (undoable for a short time). */
    DELETE_PROJECT("Remove project"),
    /** Remove a milestone (undoable for a short time). */
    DELETE_MILESTONE("Remove milestone")
}

// Stored by name (TEXT column), so adding values needs no schema migration.
enum class ActionStatus {
    PROPOSED, // Waiting for user approval
    EXECUTING, // Approved; the operation is running
    APPROVED_EXECUTED, // Approved and the operation completed successfully
    FAILED, // Approved but the operation did not complete; nothing it would have written was kept
    DISMISSED // User rejected
}

@Entity(tableName = "task_actions")
data class TaskActionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    val description: String,
    val actionType: ActionType,
    val reasoning: String, // Why the AI recommends this
    val payloadJson: String = "", // JSON string containing action parameters
    val status: ActionStatus = ActionStatus.PROPOSED,
    val associatedProjectId: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val executedAt: Long? = null
)
