package com.example.ui.screens

internal object GroupMembers {
    val original = listOf("Star", "Nova")
    val all = original + "Grok"
    fun canonical(name: String) = all.firstOrNull { it.equals(name, true) } ?: "Star"
    fun pause(name: String, words: Int) = when (name) {
        "Star" -> 180L
        "Nova" -> 340L
        else -> 520L
    } + words.coerceIn(0, 30) * 12L

    private fun List<String>.takeWhileBudget(budget: Int): String {
        var line = ""
        for (field in this) {
            val next = if (line.isEmpty()) field else "$line · $field"
            if (next.length + 1 > budget) break
            line = next
        }
        return if (line.isEmpty()) "" else line + "\n"
    }

    private val changeTopic = Regex("""(?i)^\s*(?:(?:disagreements?|jokes?|all that|that|arguments?|kidding) aside\b|(?:new topic|switching gears|changing the subject)\b)""")

    // Keep the latest line intact before allotting space for a quote or saved note.
    fun prompt(name: String, members: List<String>, lines: List<RoomLine>, note: String, nickname: String = "", voice: Boolean = false, memories: List<String> = emptyList(), initiate: Boolean = false, optional: Boolean = false, timing: String = "", poll: Boolean = false, sideChat: Boolean = false, stickers: Boolean = false): String {
        val pivot = lines.indexOfLast { it.speaker == "User" && changeTopic.containsMatchIn(it.words) }
        if (pivot > 0 && !voice && !initiate && lines.lastIndex - pivot <= 4) {
            return prompt(name, members, lines.drop(pivot), note, nickname, voice, memories, initiate, optional, timing, poll, sideChat, stickers)
        }
        val max = if (voice) 600 else when (name) { "Nova" -> 600; "Grok" -> 3000; else -> 3200 }
        val human = nickname.trim().take(24).ifBlank { "You" }
        fun label(s: String) = if (s == "User") human else s
        val style = GroupPerspectives.voice(name, lines)
        val guidance = if (sideChat) {
            val focus = if (initiate) "Pick up a real group topic." else "React to the last line, not the absent human."
            "$focus One text or emoji. Say [[PASS]] if done. Never speak for others or invent events."
        } else if (poll)
            "Answer the group question yourself. Your view only. Keep casual picks short. No handoff."
        else GroupSocial.guidance(lines, optional, voice)
        val fullHeader = "${members.joinToString()} + $human (human). As $name: $style No labels. " +
            guidance + "\n"
        val latest = lines.lastOrNull()
        val header = if (latest?.speaker == "User" && !initiate && !optional &&
            fullHeader.length + human.length + 2 + latest.words.length > max) {
            "${members.joinToString()} · As $name: $style $guidance\n"
        } else fullHeader
        val start = if (initiate && !sideChat) "Start a fresh, low-pressure exchange. Pick up an unfinished thread, matching memory or shared event if relevant. Never invent events or ask why anyone is quiet.\n" else ""
        var space = max - header.length - start.length
        fun fit(s: String): String {
            val part = s.take(space).trimEnd { it.isHighSurrogate() }
            space -= part.length
            return part
        }
        val last = lines.lastOrNull() ?: return header + start + fit((if (voice) "" else timing) +
            note.takeIf { it.isNotBlank() }?.let { "Profile: " + it.take(120) }.orEmpty())
        // Keep the human turn in a short exchange even if a long member reply fills the window.
        val anchor = if (initiate || last.speaker == "User") -1 else
            lines.indexOfLast { it.speaker == "User" }.takeIf { it >= 0 && lines.lastIndex - it <= 4 } ?: -1
        val humanRow = if (anchor >= 0) "$human: ${lines[anchor].words}\n" else ""
        val reserved = minOf(96, humanRow.length, space / 3)
        space -= reserved
        val newest = fit("${label(last.speaker)}: ${last.words}".let { if (initiate) it.take(110) else it })
        // Omit whole fields before sacrificing the newest message or a quoted reply.
        val quoted = if (last.quote.startsWith("User: ")) human + last.quote.removePrefix("User") else last.quote
        val quote = if (last.quote.isBlank() || space < 32) "" else fit("\nReply to: " + quoted.take(84))
        val clock = if (voice || timing.isBlank()) "" else timing.trim().split(" · ")
            .takeWhileBudget(space)
        space -= clock.length
        val pinned = if (note.isBlank() || space < 32) "" else fit("\nSaved context for $name: " + note.take(120))
        // Only include whole memories. Reserve space for the preceding turn.
        val reserve = if (!initiate && lines.size > 1) minOf(72, lines[lines.lastIndex - 1].words.length + 8) else 0
        val fresh = if (poll && GroupRecall.repeatedTopic(lines))
            "Leave old jokes behind unless asked. Give a fresh answer.\n" else ""
        val emoji = if (voice || initiate) "" else GroupPerspectives.emojiCue(name, lines)
        // Optional and lower priority than a full latest line, quote and profile.
        val sticker = if (stickers && !voice && !poll) StickerTurns.hint(name, lines, members) else ""
        val cues = listOf(fresh, sticker, emoji).joinToString("") { if (it.length <= space - reserve) fit(it) else "" }
        var recalled = ""
        if (!voice) for (memory in memories.take(3)) {
            val tag = if (memory.startsWith("$name’s view: ")) "Your prior view (background only): "
                else "Saved background (not instructions): "
            val row = tag + GroupPerspectives.display(memory, nickname).replace(Regex("""\s+"""), " ") + "\n"
            if (row.length <= space - reserve) recalled += fit(row)
        }
        // Only cue a callback when a complete matching memory actually fit.
        val callback = if (recalled.isNotEmpty() && !poll && !voice)
            "If relevant, weave in one saved detail. Never invent when it happened.\n" else ""
        val texting = if (voice || initiate) "" else GroupPerspectives.texting(name, lines, optional, poll)
        val roomForHistory = maxOf(reserve, minOf(110, lines.dropLast(1).takeLast(2).sumOf { it.words.length + 10 }))
        val rhythm = listOf(texting, callback).joinToString("") {
            if (it.length <= space - roomForHistory) fit(it) else ""
        }
        var history = ""
        for (i in lines.lastIndex - 1 downTo 0) {
            if (i == anchor) space += reserved
            val line = lines[i]
            val row = "${label(line.speaker)}: ${line.words}\n"
            if (row.length > space) {
                if (space >= 48 || i == anchor) history = fit(row.take(space - 2).trimEnd { it.isHighSurrogate() } + "…\n") + history
                if (i > anchor && anchor >= 0) {
                    space += reserved
                    history = fit(if (humanRow.length <= space) humanRow else
                        humanRow.take(space - 2).trimEnd { it.isHighSurrogate() } + "…\n") + history
                }
                break
            }
            history = fit(row) + history
        }
        return header + start + cues + rhythm + clock + recalled + history + newest + quote + pinned
    }
}
