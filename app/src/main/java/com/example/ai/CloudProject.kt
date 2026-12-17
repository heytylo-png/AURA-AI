package com.example.ai

import com.example.data.model.MilestoneEntity
import com.example.data.model.ProjectArtifactEntity
import com.example.data.model.ProjectEntity
import com.example.data.model.TodoEntity
import com.example.data.model.TodoRules

/** What Claude may see of a project the user chose to share, while chatting in that project. */
data class CloudProject(
    val title: String,
    val status: String,
    val description: String,
    /** Milestone titles with done/not done. */
    val milestones: List<Pair<String, Boolean>>,
    val openTodos: List<CloudTodo>,
    val notes: List<CloudNote>,
    /** Titles of notes that didn't fit in the size budget (so Claude can say it can't see them). */
    val notesLeftOut: List<String>
)

data class CloudNote(val title: String, val content: String, val clipped: Boolean)

object CloudProjects {
    /** Most characters of notes sent in one request (the relay also caps the whole system prompt). */
    const val MAX_NOTES_CHARS = 18_000
    const val MAX_NOTE_CHARS = 6_000
    const val MAX_MILESTONES = 30
    const val MAX_TODOS = 30
    const val MAX_DESCRIPTION = 1_500

    fun from(
        project: ProjectEntity,
        milestones: List<MilestoneEntity>,
        todos: List<TodoEntity>,
        notes: List<ProjectArtifactEntity>
    ): CloudProject {
        var budget = MAX_NOTES_CHARS
        val sent = mutableListOf<CloudNote>()
        val leftOut = mutableListOf<String>()
        // Newest notes first: they are usually the most relevant to what's happening now.
        for (note in notes.filter { it.projectId == project.id }.sortedByDescending { it.createdAt }) {
            val room = minOf(MAX_NOTE_CHARS, budget)
            if (room < 200) { leftOut += note.title; continue }
            val clipped = note.content.length > room
            val content = if (clipped) note.content.take(room) else note.content
            sent += CloudNote(note.title.take(120), content, clipped)
            budget -= content.length + note.title.length
        }
        return CloudProject(
            title = project.title.take(120),
            status = project.status.label,
            description = project.description.take(MAX_DESCRIPTION),
            milestones = milestones.filter { it.projectId == project.id }.take(MAX_MILESTONES).map { it.title.take(120) to it.isCompleted },
            openTodos = todos.filter { it.projectId == project.id && !it.done && it.deletedAt == null }
                .sortedWith(TodoRules.openOrder).take(MAX_TODOS)
                .map { CloudTodo(it.title, it.dueEpochDay?.let(TodoRules::formatDue)) },
            notes = sent,
            notesLeftOut = leftOut
        )
    }

    /** Most projects listed in the overview, and most milestones listed for each. */
    const val MAX_OVERVIEW_PROJECTS = 40
    const val MAX_OVERVIEW_MILESTONES = 15

    /**
     * Every project, briefly (title, status, open to-do count, milestones), for "Full access for Starai".
     * Ordered by id, so the list stays the same between messages and the prompt can be cached.
     */
    fun overview(
        projects: List<ProjectEntity>,
        milestones: List<MilestoneEntity>,
        todos: List<TodoEntity>
    ): List<CloudProjectSummary> = projects.sortedBy { it.id }.take(MAX_OVERVIEW_PROJECTS).map { p ->
        val own = milestones.filter { it.projectId == p.id }.sortedBy { it.id }
        CloudProjectSummary(
            id = p.id,
            title = p.title.take(120),
            status = p.status.label,
            openTodos = todos.count { it.projectId == p.id && !it.done && it.deletedAt == null },
            milestones = own.take(MAX_OVERVIEW_MILESTONES).map { CloudMilestone(it.id, it.title.take(120), it.isCompleted) },
            milestonesLeftOut = (own.size - MAX_OVERVIEW_MILESTONES).coerceAtLeast(0)
        )
    }
}

/** One project in the full-access overview (see [CloudProjects.overview]). */
data class CloudProjectSummary(
    val id: Long,
    val title: String,
    val status: String,
    val openTodos: Int,
    val milestones: List<CloudMilestone>,
    val milestonesLeftOut: Int = 0
)

data class CloudMilestone(val id: Long, val title: String, val done: Boolean)
