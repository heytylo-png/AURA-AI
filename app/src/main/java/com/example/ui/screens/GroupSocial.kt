package com.example.ui.screens

internal object GroupSocial {
    private val trailing = Regex("""(?i),\s*(starai|star|nova|grok)\s*\?[!?]*$""")
    private val invitation = Regex("""(?i)\b(?:what about|how about|over to|your turn,?|let['’]s hear from)\s+(starai|star|nova|grok)\b""")
    private val pass = Regex("""(?i)^\s*(?:(?:starai|star|nova|grok):\s*)?\[\[pass\]\]\s*[.!]?\s*$""")

    fun cue(text: String): String? {
        val words = text.trim()
        val match = trailing.find(words) ?: invitation.find(words)
        return GroupTurns.addressed(words).firstOrNull()
            ?: match?.groupValues?.get(1)?.let { GroupMembers.canonical(it) }
            ?: GroupTurns.lead(words)
    }

    fun optional(name: String, asked: List<String>, prior: RoomLine?, answered: Boolean): Boolean =
        answered && name !in asked && prior != null && prior.speaker != "User" && cue(prior.words) != name

    fun guidance(lines: List<RoomLine>, optional: Boolean, voice: Boolean): String {
        val last = lines.lastOrNull()
        val style = if (voice) "Speak naturally." else "Chat casually."
        return when {
            optional && last != null && last.speaker in GroupMembers.all -> "Respond to ${last.speaker} briefly. New point or honest disagreement only. Skip echoed jokes and filler questions. Otherwise [[PASS]]."
            last == null -> "$style Start simply."
            GroupTurns.brief(last.words) -> "$style A few words. Let it end without a question."
            last.speaker != "User" -> "$style React to one thing. No recap, recycled punchline or forced question."
            else -> "$style Match their pace. Go deeper when asked. No recap or routine follow-up question."
        }
    }

    private val word = Regex("""[\p{L}\p{N}’']+""")
    private fun words(text: String) = word.findAll(text.lowercase()).map { it.value }.toList()

    fun keep(text: String, optional: Boolean, previous: String?): Boolean {
        if (!optional) return true
        if (pass.matches(text)) return false
        val clean = text.trim().trimEnd('.', '!', '?')
        if ('?' in text && previous?.contains('?') != true) return true
        if (clean.equals(previous?.trim()?.trimEnd('.', '!', '?'), ignoreCase = true)) return false
        if (previous == null || '?' in text) return true
        // Drop only verbatim runs with optional agreement filler. Keep corrections and new details.
        val filler = setOf("yeah", "exactly", "yep", "agreed")
        val tokens = words(text).dropWhile { it in filler }
        return tokens.size < 5 || tokens != words(previous).dropWhile { it in filler }
    }
}
