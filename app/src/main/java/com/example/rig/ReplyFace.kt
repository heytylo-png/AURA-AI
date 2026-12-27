package com.example.rig

import com.example.ai.ExpressionRules

/** Ephemeral animation cue for a committed reply. Never added to chat history. */
internal data class ReplyFace(
    val session: Long,
    val reply: Long,
    val animation: StarAttention,
    val untilMs: Long,
    val sequence: List<StarAttention> = listOf(animation),
) {
    fun duration(index: Int): Long = when (sequence[index]) {
        StarAttention.SHRUG -> 1950L
        StarAttention.SHAKE -> 1800L
        StarAttention.NOD -> 1250L
        else -> 1250L
    }

    val totalMs: Long get() = if (sequence.size == 1) 3600L else sequence.indices.sumOf { duration(it) }

    fun frame(now: Long): Pair<StarAttention, Long>? {
        if (now >= untilMs) return null
        if (sequence.size == 1) return animation to (untilMs - now)
        var end = untilMs - totalMs
        for (index in sequence.indices) {
            end += duration(index)
            if (end > now) return sequence[index] to (end - now)
        }
        return null
    }

    companion object {
        fun plan(session: Long, reply: Long, user: String, text: String, tone: String?,
                 directed: List<StarAttention>, now: Long): ReplyFace {
            val fallback = choose(user, text, tone)
            val steps = if (directed.isEmpty() || fallback == StarAttention.CONCERNED || text.isBlank())
                listOf(fallback) else directed
            val cue = ReplyFace(session, reply, steps.first(), now, steps)
            return cue.copy(untilMs = now + cue.totalMs)
        }
        private val concern = Regex("""\b(are you (okay|ok|safe)|that sounds (hard|rough|painful)|i'm (worried|concerned)|i'm sorry (to hear|you're)|take care of yourself)\b""")
        private val doubt = Regex("""\b(i doubt|i'm skeptical|i'm not convinced|are you sure|that doesn't add up|nice try)\b|🤨|🙄""")
        private val humor = Regex("""\b(ha(ha)+|he(he)+|you got me|well played|very funny|that's hilarious)\b|😂|😆|😏|🤣""")
        private val curious = Regex("""\b(i'm curious|tell me more|what if|i wonder|how come|what made you|which one|what do you think)\b""")

        // Only classify a direct opening. Quoted speech, code and later examples
        // should not trigger a yes/no gesture.
        private val preface = Regex("""^(?:(?:well|honestly|actually|hmm+|to be honest)[, …—]+){1,2}""")
        private val unsure = Regex("""^(?:i'm not sure|i don't know|hard to say|who knows|maybe|it depends|could go either way|i can't tell)\b""")
        private val disagree = Regex("""^(?:nope|nah|not quite|i disagree|i don't think so|that's not right|absolutely not)\b|^no(?:[,.!—]|$)""")
        private val agree = Regex("""^(?:yes|yep|yeah|absolutely|exactly|i agree|you're right|that makes sense|sounds good|good point|you got it)\b""")

        fun choose(user: String, reply: String, tag: String?): StarAttention {
            if (reply.isBlank()) return StarAttention.IDLE
            if (ExpressionRules.serious(user) || ExpressionRules.serious(reply)) return StarAttention.CONCERNED
            val words = reply.substringBefore("```").take(650).trimStart().removePrefix("**").lowercase().replace('’', '\'')
            val opening = words.replaceFirst(preface, "")
            return when {
                concern.containsMatchIn(words) -> StarAttention.CONCERNED
                unsure.containsMatchIn(opening) -> StarAttention.SHRUG
                disagree.containsMatchIn(opening) -> StarAttention.SHAKE
                agree.containsMatchIn(opening) && !opening.startsWith("absolutely no") -> StarAttention.NOD
                tag == "annoyed" || doubt.containsMatchIn(words) -> StarAttention.SKEPTICAL
                tag in listOf("smug", "celebrating", "excited") || humor.containsMatchIn(words) -> StarAttention.AMUSED
                curious.containsMatchIn(words) -> StarAttention.CURIOUS
                tag == "thoughtful" -> StarAttention.THINKING
                else -> StarAttention.IDLE
            }
        }
    }
}

/** One optional suffix. Never interpret arbitrary text as a method or action. */
internal object GestureTag {
    private val complete = Regex("""<<\s*gesture\s*:\s*([^<>]*)>>""", RegexOption.IGNORE_CASE)
    private val partial = Regex("""<<?\s*(?:g(?:e(?:s(?:t(?:u(?:r(?:e(?:\s*:[^<>]*>?)?)?)?)?)?)?)?)?$""", RegexOption.IGNORE_CASE)
    val names = linkedMapOf(
        "nod" to StarAttention.NOD, "shake" to StarAttention.SHAKE, "shrug" to StarAttention.SHRUG,
        "smirk" to StarAttention.AMUSED, "curious" to StarAttention.CURIOUS,
        "skeptical" to StarAttention.SKEPTICAL, "concerned" to StarAttention.CONCERNED,
        "thinking" to StarAttention.THINKING
    )
    fun strip(text: String) = partial.replace(complete.replace(text, ""), "").trimEnd()

    fun read(text: String): List<StarAttention> {
        val last = complete.findAll(text).lastOrNull() ?: return emptyList()
        val parts = last.groupValues[1].split(',', limit = 4)
        if (parts.size > 3) return emptyList()
        return parts.map { names[it.trim().lowercase()] ?: return emptyList() }
            .fold(emptyList<StarAttention>()) { seq, item -> if (seq.lastOrNull() == item) seq else seq + item }
    }
}

/** Re-entering Star or opening Chat resumes the original timeline. */
@androidx.compose.runtime.Composable
internal fun activeGesture(cue: ReplyFace?): StarAttention? {
    val state = androidx.compose.runtime.remember(cue) {
        androidx.compose.runtime.mutableStateOf(cue?.frame(android.os.SystemClock.elapsedRealtime())?.first)
    }
    androidx.compose.runtime.LaunchedEffect(cue) {
        while (cue != null) {
            val frame = cue.frame(android.os.SystemClock.elapsedRealtime()) ?: break
            state.value = frame.first
            kotlinx.coroutines.delay(frame.second)
        }
        state.value = null
    }
    return state.value
}
