package com.example.voice

/** Each mic opening can finish at most once, including after cancellation. */
internal class GroupHandoff {
    private var active: Any? = null

    fun open(): Any = Any().also { active = it }
    fun cancel() { active = null }
    fun owns(token: Any) = active === token

    fun finish(token: Any): Boolean {
        if (!owns(token)) return false
        cancel()
        return true
    }

    // Only resume an interrupted, bounded round. Never reset the paid request budget.
    fun canResume(words: String, confidence: Float?, requested: Int, limit: Int) =
        words.isNotBlank() && words.length <= 400 && confidence != null &&
            confidence in 0.70f..1f && requested in 0 until limit
}
