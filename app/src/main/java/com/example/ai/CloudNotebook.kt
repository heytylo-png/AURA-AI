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
        /** Most entries sent for the read tool. Matches the relay. */
        const val MAX_READ_ENTRIES = 500
        /** Characters of id-bearing text the read-tool list may use. Matches the relay. */
        const val MAX_READ_CHARS = 2_000_000
        private const val MAX_READ_DATE = 40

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

        /**
         * Every entry the read tool may fetch, newest first, in full. Separate from the shortened preview
         * in the system prompt. Caps match the relay (relay/src/notebook.js) so a long notebook can't make
         * the chat request fail.
         */
        fun readEntries(entries: List<NotebookEntryEntity>, formatDate: (Long) -> String = ::isoDate): List<NotebookReadEntry> {
            if (entries.isEmpty()) return emptyList()
            val out = ArrayList<NotebookReadEntry>(minOf(entries.size, MAX_READ_ENTRIES))
            val seen = HashSet<Long>()
            var chars = 0
            for (e in entries.sortedWith(NotebookRules.order)) {
                if (out.size >= MAX_READ_ENTRIES) break
                if (e.id < 1 || !seen.add(e.id)) continue
                val title = e.title.trim().replace(Regex("""\s+"""), " ").take(NotebookRules.MAX_TITLE)
                if (title.isEmpty()) continue
                val body = e.body.take(NotebookRules.MAX_BODY)
                val question = e.openQuestion?.trim()?.replace(Regex("""\s+"""), " ")
                    ?.take(NotebookRules.MAX_QUESTION).orEmpty()
                val date = formatDate(e.createdAt).take(MAX_READ_DATE)
                val cost = title.length + body.length + question.length + date.length
                if (chars + cost > MAX_READ_CHARS) continue
                chars += cost
                out += NotebookReadEntry(e.id, title, date, body, question, e.resolved && question.isNotEmpty())
            }
            return out
        }

        private fun isoDate(millis: Long): String =
            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(millis))
    }
}

/**
 * One notebook entry as the relay's read tool sees it. The whole text, including entries the
 * shortened preview clips, lists as a title, or leaves out. Chat summaries are ordinary entries.
 */
data class NotebookReadEntry(
    val id: Long,
    val title: String,
    val date: String,
    val body: String,
    val openQuestion: String,
    val resolved: Boolean
) {
    fun toJson(): org.json.JSONObject = org.json.JSONObject()
        .put("id", id)
        .put("title", title)
        .put("date", date)
        .put("body", body)
        .put("open_question", openQuestion)
        .put("resolved", resolved)
}
