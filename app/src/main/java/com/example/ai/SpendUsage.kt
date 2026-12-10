package com.example.ai

import org.json.JSONObject

/** Holds numeric metadata only. One instance per reply, not per HTTP leg. */
internal class SpendUsage {
    data class Tokens(val input: Long, val output: Long)
    private val totals = mutableMapOf<String, Tokens>()
    private val raw = mutableMapOf<String, Tokens>()
    private var model: String? = null
    private var input: Long? = null
    private var output: Long? = null
    private var summary: JSONObject? = null
    private var incomplete = false
    private var rawStarts = 0

    private fun number(obj: JSONObject?, key: String): Long? =
        obj?.optLong(key, -1)?.takeIf { it >= 0 }

    private fun add(target: MutableMap<String, Tokens>, name: String, i: Long, o: Long) {
        val previous = target[name] ?: Tokens(0, 0)
        target[name] = Tokens(previous.input + i, previous.output + o)
    }

    fun observe(line: String) {
        runCatching {
            if (!line.startsWith("data:")) return
            val event = JSONObject(line.substringAfter("data:").trim())
            when (event.optString("type")) {
                "message_start" -> {
                    rawStarts++
                    val message = event.optJSONObject("message")
                    model = message?.optString("model")?.takeIf { it.isNotBlank() }
                    input = number(message?.optJSONObject("usage"), "input_tokens")
                    output = number(message?.optJSONObject("usage"), "output_tokens")
                }
                "message_delta" -> output = number(event.optJSONObject("usage"), "output_tokens") ?: output
                "message_stop" -> {
                    val m = model
                    val i = input
                    val o = output
                    if (m != null && i != null && o != null) add(raw, m, i, o)
                    else incomplete = true
                }
                "aura_usage" -> summary = event
            }
        }.onFailure { incomplete = true }
    }

    fun finishLeg(legacyMayHideCalls: Boolean) {
        val reported = summary
        if (reported != null) {
            val rows = reported.optJSONArray("models")
            if (rows == null || !reported.optBoolean("complete")) incomplete = true
            for (index in 0 until (rows?.length() ?: 0)) {
                val row = rows?.optJSONObject(index)
                val name = row?.optString("model").orEmpty()
                val i = number(row, "input_tokens")
                val o = number(row, "output_tokens")
                if (name.isNotBlank() && i != null && o != null) add(totals, name, i, o)
                else incomplete = true
            }
        } else {
            raw.forEach { (name, tokens) -> add(totals, name, tokens.input, tokens.output) }
            if (legacyMayHideCalls || rawStarts != 1 || raw.isEmpty()) incomplete = true
        }
        raw.clear()
        rawStarts = 0
        model = null
        input = null
        output = null
        summary = null
    }

    fun snapshot(): Map<String, Tokens> = totals.toMap()
    fun isUnknown(): Boolean = incomplete || totals.isEmpty()
}
