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

    fun keep(text: String, optional: Boolean, previous: String?): Boolean {
        if (!optional) return true
        if (pass.matches(text)) return false
        val clean = text.trim().trimEnd('.', '!', '?')
        return !clean.equals(previous?.trim()?.trimEnd('.', '!', '?'), ignoreCase = true)
    }
}
