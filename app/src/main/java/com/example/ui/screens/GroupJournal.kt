package com.example.ui.screens

internal enum class JournalKind(val label: String) {
    NOTE("Note"), EVENT("Event"), PREFERENCE("Preference"), JOKE("Inside joke"), OPEN("Unfinished");

    companion object {
        fun suggest(text: String): JournalKind {
            val line = text.removePrefix("Human: ").trim().lowercase()
            return when {
                line.startsWith("our inside joke") || line.startsWith("we jokingly call") -> JOKE
                line.startsWith("we still need to") || line.startsWith("we need to") ||
                    line.startsWith("let’s revisit") || line.startsWith("let's revisit") ||
                    line.startsWith("remember to") || line.startsWith("we left off") -> OPEN
                line.startsWith("we finished") || line.startsWith("we decided") ||
                    line.startsWith("we agreed") || line.startsWith("we celebrated") -> EVENT
                Regex("""^(i (prefer|love|like|dislike|hate)|my favou?rite)\b""").containsMatchIn(line) -> PREFERENCE
                else -> NOTE
            }
        }
    }
}

internal data class JournalEntry(
    val text: String,
    val kind: JournalKind = JournalKind.NOTE,
    val updated: Long = 0L,
    val paused: Boolean = false
) {
    fun matches(query: String, filter: JournalKind?, nickname: String) =
        (filter == null || kind == filter) &&
            GroupPerspectives.display(text, nickname).contains(query.trim(), ignoreCase = true)

    companion object {
        fun revise(entries: List<JournalEntry>, index: Int?, text: String, kind: JournalKind, now: Long): List<JournalEntry> {
            val existing = entries.associateBy { it.text }
            val revised = GroupRecall.revise(entries.map { it.text }, index, text)
            // An edit or duplicate save never silently reactivates a paused memory.
            val paused = entries.withIndex().any { (i, entry) ->
                entry.paused && (i == index || entry.text.equals(revised.first(), true))
            }
            return listOf(JournalEntry(revised.first(), kind, now, paused)) +
                revised.drop(1).map { existing.getValue(it) }
        }
    }
}
