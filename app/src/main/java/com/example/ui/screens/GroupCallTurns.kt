package com.example.ui.screens

internal object GroupCallTurns {
    fun next(members: List<String>, current: String, answer: String): String {
        val cue = GroupSocial.cue(answer)
        return cue?.takeIf { it in members && it != current }
            ?: members[(members.indexOf(current) + 1) % members.size]
    }

    fun listenAfter(handsFree: Boolean, limit: Int, requested: Int, asked: Boolean) =
        handsFree && limit > 0 && (asked || requested >= limit)

    fun echo(spoken: String, last: String): Boolean {
        fun clean(text: String) = text.lowercase().replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
        val heard = clean(spoken)
        val previous = clean(last)
        return heard.isNotEmpty() && (heard == previous || (heard.length >= 8 && previous.endsWith(" $heard")))
    }
}
