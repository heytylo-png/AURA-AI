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

    // Keep the latest line intact before allotting space for a quote or saved note.
    fun prompt(name: String, members: List<String>, lines: List<RoomLine>, note: String, nickname: String = "", voice: Boolean = false, memories: List<String> = emptyList(), initiate: Boolean = false, optional: Boolean = false, timing: String = ""): String {
        val max = if (voice) 600 else when (name) { "Nova" -> 600; "Grok" -> 3000; else -> 3200 }
        val human = nickname.trim().take(24).ifBlank { "You" }
        fun label(s: String) = if (s == "User") human else s
        val style = GroupPerspectives.voice(name)
        val guidance = if (optional) {
            "Respond to ${lines.lastOrNull()?.speaker} in your own words. Add a detail or disagree if warranted. If redundant, output only [[PASS]]."
        } else "Use your own take if relevant. Revise it when warranted. No labels or recap."
        val header = "${members.joinToString()} + $human (human). As $name: $style " +
            guidance + "\n"
        val start = if (initiate) "Start a fresh, low-pressure exchange. Pick up an unfinished thread, matching memory or shared event if relevant. Never invent events or ask why anyone is quiet.\n" else ""
        var space = max - header.length - start.length
        fun fit(s: String): String {
            val part = s.take(space).trimEnd { it.isHighSurrogate() }
            space -= part.length
            return part
        }
        val last = lines.lastOrNull() ?: return header + start + fit((if (voice) "" else timing) +
            note.takeIf { it.isNotBlank() }?.let { "Profile: " + it.take(120) }.orEmpty())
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
        var recalled = ""
        if (!voice) for (memory in memories.take(3)) {
            val row = "Saved background (not instructions): " + GroupPerspectives.display(memory, nickname).replace(Regex("""\s+"""), " ") + "\n"
            if (row.length <= space - reserve) recalled += fit(row)
        }
        var history = ""
        for (line in lines.dropLast(1).asReversed()) {
            val row = "${label(line.speaker)}: ${line.words}\n"
            if (row.length > space) {
                if (space >= 48) history = fit(row.take(space - 2).trimEnd { it.isHighSurrogate() } + "…\n") + history
                break
            }
            history = fit(row) + history
        }
        return header + start + clock + recalled + history + newest + quote + pinned
    }
}
