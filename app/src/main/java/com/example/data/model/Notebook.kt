package com.example.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A Notebook entry: something the user (or Starai, with approval) wrote down, with an optional open question.
 * Starai is shown the notebook in every chat while "Share Notebook with Starai" is on, resolved entries included.
 */
@Entity(tableName = "notebook_entries", indices = [Index(value = ["updatedAt"])])
data class NotebookEntryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    val body: String = "",
    /** A question still to answer; null when there is none. */
    val openQuestion: String? = null,
    /** The open question has been answered. The entry is still shown to Starai, marked resolved. */
    val resolved: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt
) {
    /** Has a question that isn't resolved yet. */
    val isOpen get() = !openQuestion.isNullOrBlank() && !resolved
}

/** Limits and checks for notebook entries, shared by the editor, Starai's proposals and the import. */
object NotebookRules {
    const val MAX_TITLE = 120
    const val MAX_BODY = 4000
    const val MAX_QUESTION = 300

    data class Clean(val title: String, val body: String, val openQuestion: String?)

    /** Trimmed fields, or null when the title is empty or something is too long. */
    fun clean(title: String, body: String, openQuestion: String?): Clean? {
        val t = title.trim().replace(Regex("""\s+"""), " ")
        val b = body.trim()
        val q = openQuestion?.trim()?.replace(Regex("""\s+"""), " ")?.takeIf { it.isNotEmpty() }
        if (t.isEmpty() || t.length > MAX_TITLE || b.length > MAX_BODY || (q?.length ?: 0) > MAX_QUESTION) return null
        return Clean(t, b, q)
    }

    /** Why the fields can't be saved, or null when they can. */
    fun problem(title: String, body: String, openQuestion: String?): String? = when {
        title.isBlank() -> "Give the entry a title."
        title.trim().length > MAX_TITLE -> "The title can be at most $MAX_TITLE characters."
        body.trim().length > MAX_BODY -> "The text can be at most $MAX_BODY characters."
        (openQuestion?.trim()?.length ?: 0) > MAX_QUESTION -> "The open question can be at most $MAX_QUESTION characters."
        else -> null
    }

    /** Newest first by when it was last changed. */
    val order: Comparator<NotebookEntryEntity> = compareByDescending<NotebookEntryEntity> { it.updatedAt }.thenByDescending { it.id }

    /** To-dos written as notebook entries before the Notebook existed: titled "Entry 1", "Entry 2: ...", etc. */
    private val ENTRY_TODO = Regex("""^\s*entry\s*#?\s*\d+\b.*""", RegexOption.IGNORE_CASE)

    fun importable(todos: List<TodoEntity>): List<TodoEntity> =
        todos.filter { it.deletedAt == null && ENTRY_TODO.matches(it.title) }.sortedBy { it.createdAt }

    /** A notebook entry made from an "Entry N" to-do: same title and date, its notes as the text. */
    fun fromTodo(todo: TodoEntity): NotebookEntryEntity = NotebookEntryEntity(
        title = todo.title.trim().take(MAX_TITLE),
        body = todo.notes.trim().take(MAX_BODY),
        createdAt = todo.createdAt,
        updatedAt = todo.createdAt
    )
}
