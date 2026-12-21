package com.example.rig

import com.example.ai.ExpressionRules

/** Ephemeral animation cue for a committed reply. Never added to chat history. */
internal data class ReplyFace(
    val session: Long,
    val reply: Long,
    val animation: StarAttention,
    val untilMs: Long,
) {
    companion object {
        private val concern = Regex("""\b(are you (okay|ok|safe)|that sounds (hard|rough|painful)|i'm (worried|concerned)|i'm sorry (to hear|you're)|take care of yourself)\b""")
        private val doubt = Regex("""\b(i doubt|i'm skeptical|i'm not convinced|are you sure|that doesn't add up|nice try)\b|🤨|🙄""")
        private val humor = Regex("""\b(ha(ha)+|he(he)+|you got me|well played|very funny|that's hilarious)\b|😂|😆|😏|🤣""")
        private val curious = Regex("""\b(i'm curious|tell me more|what if|i wonder|how come|what made you|which one|what do you think)\b""")

        fun choose(user: String, reply: String, tag: String?): StarAttention {
            if (reply.isBlank()) return StarAttention.IDLE
            if (ExpressionRules.serious(user) || ExpressionRules.serious(reply)) return StarAttention.CONCERNED
            val words = reply.substringBefore("```").take(650).lowercase().replace('’', '\'')
            return when {
                concern.containsMatchIn(words) -> StarAttention.CONCERNED
                tag == "annoyed" || doubt.containsMatchIn(words) -> StarAttention.SKEPTICAL
                tag in listOf("smug", "celebrating", "excited") || humor.containsMatchIn(words) -> StarAttention.AMUSED
                curious.containsMatchIn(words) -> StarAttention.CURIOUS
                tag == "thoughtful" -> StarAttention.THINKING
                else -> StarAttention.IDLE
            }
        }
    }
}
