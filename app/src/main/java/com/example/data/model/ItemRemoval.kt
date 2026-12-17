package com.example.data.model

import org.json.JSONObject

/**
 * Removing a library item, memory, program, project or milestone that Starai proposed and the user approved. The removed row is kept
 * on the approved card as a snapshot, so the user can undo the removal for [UNDO_MS].
 */
object ItemRemoval {
    const val UNDO_MS = 30_000L

    const val KIND_PICTURE = "picture"
    const val KIND_MEMORY = "memory"
    const val KIND_PROGRAM = "program"
    const val KIND_PROJECT = "project"
    const val KIND_MILESTONE = "milestone"

    val DELETE_TYPES = setOf(
        ActionType.DELETE_PICTURE, ActionType.DELETE_MEMORY, ActionType.DELETE_PROGRAM,
        ActionType.DELETE_PROJECT, ActionType.DELETE_MILESTONE
    )

    fun isRemoval(type: ActionType) = type in DELETE_TYPES

    private fun payload(action: TaskActionEntity): JSONObject? = runCatching { JSONObject(action.payloadJson) }.getOrNull()

    /** The removal was approved, then undone. */
    fun undone(action: TaskActionEntity): Boolean = payload(action)?.optBoolean("undone", false) == true

    /** Whether the card may still offer Undo at [now]. */
    fun canUndo(action: TaskActionEntity, now: Long): Boolean {
        val executedAt = action.executedAt ?: return false
        val p = payload(action) ?: return false
        return isRemoval(action.actionType) && action.status == ActionStatus.APPROVED_EXECUTED &&
            now - executedAt in 0 until UNDO_MS && p.has("snapshot") && !p.optBoolean("undone", false)
    }

    /** Milliseconds of the undo window left at [now] (0 when it has passed). */
    fun undoLeft(action: TaskActionEntity, now: Long): Long =
        if (!canUndo(action, now)) 0 else UNDO_MS - (now - action.executedAt!!)

    fun picture(e: SavedMediaEntity): JSONObject = JSONObject()
        .put("id", e.id).put("fileName", e.fileName).put("kind", e.kind).put("label", e.label)
        .put("isReference", e.isReference).put("createdAt", e.createdAt).put("description", e.description)
        .put("folderId", e.folderId ?: JSONObject.NULL)

    fun pictureFrom(j: JSONObject): SavedMediaEntity = SavedMediaEntity(
        id = j.getLong("id"),
        fileName = j.getString("fileName"),
        kind = j.getString("kind"),
        label = j.optString("label"),
        isReference = j.optBoolean("isReference"),
        createdAt = j.optLong("createdAt"),
        description = j.optString("description"),
        folderId = if (j.isNull("folderId")) null else j.optLong("folderId")
    )

    fun memory(e: MemoryEntity): JSONObject = JSONObject()
        .put("id", e.id).put("content", e.content).put("category", e.category.name).put("importance", e.importance)
        .put("isActive", e.isActive).put("createdAt", e.createdAt).put("lastAccessedAt", e.lastAccessedAt)
        .put("source", e.source?.name ?: JSONObject.NULL).put("updatedAt", e.updatedAt ?: JSONObject.NULL)
        .put("shareWithCloud", e.shareWithCloud).put("sharing", e.sharing.name)
        .put("lastSentAt", e.lastSentAt ?: JSONObject.NULL)

    fun memoryFrom(j: JSONObject): MemoryEntity = MemoryEntity(
        id = j.getLong("id"),
        content = j.getString("content"),
        category = MemoryCategory.valueOf(j.getString("category")),
        importance = j.optInt("importance", 3),
        isActive = j.optBoolean("isActive", true),
        createdAt = j.optLong("createdAt"),
        lastAccessedAt = j.optLong("lastAccessedAt"),
        source = if (j.isNull("source")) null else runCatching { MemorySource.valueOf(j.getString("source")) }.getOrNull(),
        updatedAt = if (j.isNull("updatedAt")) null else j.optLong("updatedAt"),
        shareWithCloud = j.optBoolean("shareWithCloud"),
        sharing = runCatching { MemorySharing.valueOf(j.getString("sharing")) }.getOrDefault(MemorySharing.RELEVANT),
        lastSentAt = if (j.isNull("lastSentAt")) null else j.optLong("lastSentAt")
    )

    fun program(e: ProgramEntity): JSONObject = JSONObject()
        .put("id", e.id).put("title", e.title).put("description", e.description).put("html", e.html)
        .put("projectId", e.projectId ?: JSONObject.NULL).put("previousHtml", e.previousHtml ?: JSONObject.NULL)
        .put("createdAt", e.createdAt).put("updatedAt", e.updatedAt)

    fun programFrom(j: JSONObject): ProgramEntity = ProgramEntity(
        id = j.getLong("id"),
        title = j.getString("title"),
        description = j.optString("description"),
        html = j.getString("html"),
        projectId = if (j.isNull("projectId")) null else j.optLong("projectId"),
        previousHtml = if (j.isNull("previousHtml")) null else j.optString("previousHtml"),
        createdAt = j.optLong("createdAt"),
        updatedAt = j.optLong("updatedAt")
    )

    fun milestone(e: MilestoneEntity): JSONObject = JSONObject()
        .put("id", e.id).put("projectId", e.projectId).put("title", e.title)
        .put("isCompleted", e.isCompleted).put("targetDateMillis", e.targetDateMillis)

    fun milestoneFrom(j: JSONObject): MilestoneEntity = MilestoneEntity(
        id = j.getLong("id"),
        projectId = j.getLong("projectId"),
        title = j.getString("title"),
        isCompleted = j.optBoolean("isCompleted"),
        targetDateMillis = j.optLong("targetDateMillis")
    )

    fun note(e: ProjectArtifactEntity): JSONObject = JSONObject()
        .put("id", e.id).put("projectId", e.projectId).put("title", e.title).put("content", e.content)
        .put("type", e.type).put("createdAt", e.createdAt)

    fun noteFrom(j: JSONObject): ProjectArtifactEntity = ProjectArtifactEntity(
        id = j.getLong("id"),
        projectId = j.getLong("projectId"),
        title = j.getString("title"),
        content = j.getString("content"),
        type = j.optString("type", "NOTE"),
        createdAt = j.optLong("createdAt")
    )

    /**
     * A removed project with everything the removal changed: its milestones and notes (deleted with it), and the
     * to-dos and programs that were in it (kept, without a project). Undo puts all of it back.
     */
    fun project(e: ProjectEntity, milestones: List<MilestoneEntity>, notes: List<ProjectArtifactEntity>, todoIds: List<Long>, programIds: List<Long>): JSONObject =
        JSONObject()
            .put("id", e.id).put("title", e.title).put("description", e.description).put("category", e.category)
            .put("status", e.status.name).put("colorHex", e.colorHex).put("targetDateMillis", e.targetDateMillis)
            .put("createdAt", e.createdAt).put("folderId", e.folderId ?: JSONObject.NULL)
            .put("milestones", org.json.JSONArray().apply { milestones.forEach { put(milestone(it)) } })
            .put("notes", org.json.JSONArray().apply { notes.forEach { put(note(it)) } })
            .put("todoIds", org.json.JSONArray(todoIds))
            .put("programIds", org.json.JSONArray(programIds))

    fun projectFrom(j: JSONObject): ProjectEntity = ProjectEntity(
        id = j.getLong("id"),
        title = j.getString("title"),
        description = j.optString("description"),
        category = j.optString("category", "General"),
        status = runCatching { ProjectStatus.valueOf(j.getString("status")) }.getOrDefault(ProjectStatus.PLANNING),
        colorHex = j.optString("colorHex", "#00F2FE"),
        targetDateMillis = j.optLong("targetDateMillis"),
        createdAt = j.optLong("createdAt"),
        folderId = if (j.isNull("folderId")) null else j.optLong("folderId")
    )

    fun ids(j: JSONObject, key: String): List<Long> =
        j.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getLong(it) } }.orEmpty()

    fun objects(j: JSONObject, key: String): List<JSONObject> =
        j.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()

    /** The project a removal card removes, while its removal can still be undone (its chats are kept until then). */
    fun pendingProject(action: TaskActionEntity, now: Long): Long? =
        if (action.actionType == ActionType.DELETE_PROJECT && canUndo(action, now)) payload(action)?.optLong("itemId", -1)?.takeIf { it > 0 } else null

    /** Text matching used to check that an item is still the one Starai named: case and spacing don't matter. */
    fun same(a: String, b: String): Boolean = norm(a) == norm(b)

    fun norm(s: String) = s.trim().replace(Regex("\\s+"), " ").lowercase()
}
