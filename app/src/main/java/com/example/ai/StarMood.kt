package com.example.ai

import com.example.ui.components.StaraiMood

/**
 * The mood Star keeps between replies. She sets it herself with a hidden `<<feel:KEY|why>>` tag when it
 * shifts; it carries into later chats, talk mode and her body on the home screen, and fades back to
 * content after [MoodPrompt.FADE_MS]. Like her other tags it describes the tone she's in as a character,
 * never a claim of real feelings.
 */
enum class Feeling(val key: String, val mascot: StaraiMood, val words: String) {
    CONTENT("content", StaraiMood.CONTENT, "content"),
    SMUG("smug", StaraiMood.SMUG, "smug, pleased with yourself"),
    WARM("warm", StaraiMood.HEART, "warm, soft for once"),
    EXCITED("excited", StaraiMood.EXCITED, "excited"),
    ANNOYED("annoyed", StaraiMood.ANNOYED, "annoyed"),
    SLEEPY("sleepy", StaraiMood.SLEEPY, "sleepy"),
    THOUGHTFUL("thoughtful", StaraiMood.THINKING, "thoughtful, turning something over");

    companion object {
        fun of(key: String?): Feeling? = entries.firstOrNull { it.key == key?.trim()?.lowercase() }
    }
}

/** Her kept mood: what, why (her words) and since when (epoch ms). */
data class MoodState(val feeling: Feeling, val reason: String?, val sinceMs: Long)

/** The `<<feel:KEY|why>>` tag: hidden from the chat, never saved, spoken or sent back. */
object FeelTag {
    const val MAX_REASON = 80
    private val TAG = Regex("""[ \t]*<<\s*feel\s*:\s*([A-Za-z]{1,20})\s*(?:\|\s*([^<>\n]{0,200}?))?\s*>>[ \t]*""", RegexOption.IGNORE_CASE)
    /** The start of a feel tag still streaming in, at the very end of the text. */
    private val PARTIAL = Regex("""[ \t]*<<\s*f(?:e(?:e(?:l(?:\s*:[^<>\n]{0,240})?)?)?)?$""", RegexOption.IGNORE_CASE)

    data class Choice(val feeling: Feeling, val reason: String?)
    data class Parsed(val text: String, val choice: Choice?)

    fun parse(text: String): Parsed {
        val choice = TAG.findAll(text).mapNotNull { m ->
            Feeling.of(m.groupValues[1])?.let { Choice(it, m.groupValues[2].replace(Regex("\\s+"), " ").trim().trimEnd('.').take(MAX_REASON).ifBlank { null }) }
        }.lastOrNull()
        val stripped = TAG.replace(text) { m ->
            val before = text.getOrNull(m.range.first - 1)
            val after = text.getOrNull(m.range.last + 1)
            if (before != null && after != null && !before.isWhitespace() && !after.isWhitespace()) " " else ""
        }
        return Parsed(stripped.replace(Regex("""\n{3,}"""), "\n\n").trim(), choice)
    }

    fun stripStreaming(text: String): String = PARTIAL.replace(parse(text).text, "").trimEnd()
}

object MoodPrompt {
    /** After this long without a change, her kept mood fades back to content. */
    const val FADE_MS = 6 * 60 * 60 * 1000L

    /** Her mood now: the kept one while fresh, else null (content). */
    fun current(state: MoodState?, nowMs: Long): MoodState? =
        state?.takeIf { nowMs - it.sinceMs in 0 until FADE_MS && it.feeling != Feeling.CONTENT }

    fun guide(state: MoodState?, nowMs: Long): String = buildString {
        val now = current(state, nowMs)
        append("Your mood carries between replies, chats and talk mode. ")
        if (now == null) {
            append("Right now you're content (your usual). ")
        } else {
            // No timestamps here: the text only changes when her mood does, so the prompt stays cacheable.
            append("Right now you're ${now.feeling.words}")
            now.reason?.let { append(" (because: \"${AuraPrompt.inert(it)}\")") }
            append(". Let it colour your replies naturally, and drop it if the moment calls for something else. ")
        }
        append("When your mood shifts noticeably, end that reply with <<feel:KEY|a few words why>>, KEY one of ")
        append(Feeling.entries.joinToString(", ") { it.key })
        append(". Leave it out when nothing changed (most replies). It's the tone you're in as a character, not a claim of ")
        append("real feelings; keep it consistent with what actually happened. It fades back to content after a few hours. ")
        append("Never mention or explain the tag.")
    }
}
