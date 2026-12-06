package com.example.ai

import com.example.data.model.NotebookEntryEntity
import com.example.data.model.NotebookRules

/** One notebook entry as Claude sees it. [body] is null for older entries, which go as a one-line summary. */
data class CloudNotebookEntry(
    val id: Long,
    val title: String,
    val date: String,
    val body: String?,
    val openQuestion: String?,
    val resolved: Boolean,
    val clipped: Boolean = false
)

/**
 * The part of the Notebook sent with a chat: the newest entries in full, then older ones as one-liners, with
 * every unresolved open question kept. Bounded however big the notebook grows (see [from]).
 */
data class CloudNotebook(
    val recent: List<CloudNotebookEntry>,
    val older: List<CloudNotebookEntry>,
    /** Entries in the notebook; more than recent + older means some weren't sent. */
    val total: Int
) {
    val all get() = recent + older
    val leftOut get() = total - recent.size - older.size
    val openCount get() = all.count { it.openQuestion != null && !it.resolved }
    fun has(id: Long) = all.any { it.id == id }

    companion object {
        const val RECENT = 8
        const val MAX_BODY = 600
        const val MAX_OLDER = 40
        const val MAX_OPEN = 20
        /** Characters the whole notebook section may use. */
        const val BUDGET = 9000

        fun from(entries: List<NotebookEntryEntity>, formatDate: (Long) -> String = ::isoDate): CloudNotebook? {
            if (entries.isEmpty()) return null
            val sorted = entries.sortedWith(NotebookRules.order)
            fun cloud(e: NotebookEntryEntity, full: Boolean): CloudNotebookEntry {
                val body = e.body.trim()
                return CloudNotebookEntry(
                    id = e.id,
                    title = e.title,
                    date = formatDate(e.createdAt),
                    body = if (full) body.take(MAX_BODY) else null,
                    openQuestion = e.openQuestion?.takeIf { it.isNotBlank() },
                    resolved = e.resolved,
                    clipped = full && body.length > MAX_BODY
                )
            }
            val recent = sorted.take(RECENT).map { cloud(it, true) }
            val rest = sorted.drop(RECENT)
            // Unresolved questions first (up to MAX_OPEN in all), then the newest of the rest.
            val openRoom = (MAX_OPEN - recent.count { it.openQuestion != null && !it.resolved }).coerceAtLeast(0)
            val openOlder = rest.filter { it.isOpen }.take(openRoom)
            val others = rest.filterNot { it in openOlder }.take((MAX_OLDER - openOlder.size).coerceAtLeast(0))
            var older = (openOlder + others).sortedWith(NotebookRules.order).map { cloud(it, false) }

            // Keep inside the budget: drop resolved or question-less one-liners first (oldest first), then any.
            fun size() = (recent + older).sumOf { it.title.length + (it.body?.length ?: 0) + (it.openQuestion?.length ?: 0) + 40 }
            while (size() > BUDGET && older.isNotEmpty()) {
                val drop = older.lastOrNull { it.openQuestion == null || it.resolved } ?: older.last()
                older = older - drop
            }
            return CloudNotebook(recent, older, entries.size)
        }

        private fun isoDate(millis: Long): String =
            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(millis))
    }
}
