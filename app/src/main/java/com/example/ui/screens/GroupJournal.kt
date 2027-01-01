package com.example.ui.screens

internal enum class JournalKind(val label: String) {
    NOTE("Note"), EVENT("Event"), PREFERENCE("Preference"), JOKE("Inside joke"), OPEN("Unfinished");

    companion object {
        fun suggest(text: String): JournalKind {
            val line = text.removePrefix("Human: ").substringAfter("’s view: ").trim().lowercase()
            return when {
                line.startsWith("our inside joke") || line.startsWith("we jokingly call") -> JOKE
                line.startsWith("we still need to") || line.startsWith("we need to") ||
                    line.startsWith("let’s revisit") || line.startsWith("let's revisit") ||
                    line.startsWith("remember to") || line.startsWith("we left off") -> OPEN
                line.startsWith("we finished") || line.startsWith("we decided") ||
                    line.startsWith("we agreed") || line.startsWith("we celebrated") -> EVENT
                Regex("""^(i (now prefer|no longer like|think|would choose|prefer|love|like|dislike|hate)|my favou?rite)\b""").containsMatchIn(line) -> PREFERENCE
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


internal object JournalUpdates {
    private val favorite = Regex("""^my favou?rite (.+?) (?:is|are)\b""")
    private val noise = "now longer hate dislike love prefer think would choose really much more less very than instead still anymore always".split(" ").toSet()

    // A candidate is only a comparison for review, never an automatic edit.
    fun related(entries: List<JournalEntry>, draft: String): JournalEntry? {
        val author = draft.substringBefore(": ", "")
        if (author != "Human" && GroupMembers.all.none { author == "$it’s view" }) return null
        if (entries.any { it.text.equals(draft, true) }) return null
        val body = draft.substringAfter(": ").lowercase()
        val subject = favorite.find(body)?.groupValues?.get(1)
        val keys = GroupRecall.terms(body) - noise
        return entries.singleOrNull { old ->
            if (old.paused || !old.text.startsWith("$author: ") ||
                (old.kind != JournalKind.PREFERENCE && !(old.kind == JournalKind.NOTE &&
                    JournalKind.suggest(old.text) == JournalKind.PREFERENCE))) return@singleOrNull false
            val prior = old.text.substringAfter(": ").lowercase()
            val previous = favorite.find(prior)?.groupValues?.get(1)
            if (subject != null && previous != null) subject == previous
            else GroupRecall.terms(prior).any { it in keys }
        }
    }

    fun save(entries: List<JournalEntry>, draft: String, now: Long, earlier: JournalEntry): List<JournalEntry> {
        require(earlier == related(entries, draft))
        return JournalEntry.revise(entries.map { if (it == earlier) it.copy(paused = true) else it },
            null, draft, JournalKind.PREFERENCE, now)
    }
}
