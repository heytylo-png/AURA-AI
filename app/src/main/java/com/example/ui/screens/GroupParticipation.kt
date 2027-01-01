package com.example.ui.screens

internal data class GroupParticipation(val order: List<String>, val poll: Boolean, val casual: Boolean, val reaction: Boolean = false) {
    companion object {
        private val audience = Regex("""(?i)\b((?:you|u)\s+(guys|all|both|three|[23])|all (?:three|3) of you|y['’]?all|everyone|everybody|each of you|both of you|all of you)\b""")
        private val question = Regex("""(?i)^(what|whats|which|how|who|where|when|why|would|do|does|can|could|tell me|give me|pick|choose)\b""")
        private val word = Regex("""[\p{L}\p{N}]+""")

        fun choose(text: String, plan: List<String>, open: Boolean, targeted: Boolean): GroupParticipation {
            if (!open || targeted || text.isBlank() || GroupTurns.addressed(text).isNotEmpty() ||
                GroupSocial.cue(text) != null || GroupTurns.brief(text)) {
                return GroupParticipation(plan, false, false)
            }
            val asks = '?' in text || question.containsMatchIn(text.trim())
            if (asks && audience.containsMatchIn(text)) {
                return GroupParticipation(plan.distinct(), true, false)
            }
            // Only reorder scheduled speakers. Stable ties preserve the usual rotation.
            val keys = word.findAll(text.lowercase()).map { it.value }.toSet()
            val ranked = plan.distinct().sortedByDescending { GroupPerspectives.weight(it, keys) }
            val order = ranked + plan.drop(ranked.size)
            val casual = !asks && keys.size <= 10 && !audience.containsMatchIn(text)
            return GroupParticipation(order, false, casual, casual && GroupSocial.quickReaction(text))
        }
    }

    fun stopAfter(answer: String, nickname: String, delivered: Int): Boolean {
        if (poll) return false
        if (GroupTurns.waitForUser(answer, nickname) || GroupTurns.brief(answer)) return true
        return casual && GroupSocial.cue(answer) == null && (reaction || delivered >= 2 || GroupSocial.quickReaction(answer))
    }
}
