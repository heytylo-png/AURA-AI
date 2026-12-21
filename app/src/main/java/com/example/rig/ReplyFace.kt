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

        // Only classify a direct opening. Quoted speech, code and later examples
        // should not trigger a yes/no gesture.
        private val unsure = Regex("""^(?:i'm not sure|i don't know|hard to say|who knows|maybe|it depends|could go either way|i can't tell)\b""")
        private val disagree = Regex("""^(?:nope|nah|not quite|i disagree|i don't think so|that's not right|absolutely not)\b|^no(?:[,.!—]|$)""")
        private val agree = Regex("""^(?:yes|yep|yeah|absolutely|exactly|i agree|you're right|that makes sense|sounds good|good point|you got it)\b""")

        fun choose(user: String, reply: String, tag: String?): StarAttention {
            if (reply.isBlank()) return StarAttention.IDLE
            if (ExpressionRules.serious(user) || ExpressionRules.serious(reply)) return StarAttention.CONCERNED
            val words = reply.substringBefore("```").take(650).trimStart().removePrefix("**").lowercase().replace('’', '\'')
            return when {
                concern.containsMatchIn(words) -> StarAttention.CONCERNED
                unsure.containsMatchIn(words) -> StarAttention.SHRUG
                disagree.containsMatchIn(words) -> StarAttention.SHAKE
                agree.containsMatchIn(words) && !words.startsWith("absolutely no") -> StarAttention.NOD
                tag == "annoyed" || doubt.containsMatchIn(words) -> StarAttention.SKEPTICAL
                tag in listOf("smug", "celebrating", "excited") || humor.containsMatchIn(words) -> StarAttention.AMUSED
                curious.containsMatchIn(words) -> StarAttention.CURIOUS
                tag == "thoughtful" -> StarAttention.THINKING
                else -> StarAttention.IDLE
            }
        }
    }
}
