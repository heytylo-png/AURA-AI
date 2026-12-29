package com.example.ui.screens

import com.example.data.model.AiIdentityConfig

internal object GroupMembers {
    val original = listOf("Star", "Nova")
    val all = original + "Claude"
    fun canonical(name: String) = all.firstOrNull { it.equals(name, true) } ?: "Star"
    val claude = AiIdentityConfig(
        name = "Claude",
        selfFile = "I am Claude, a guest in the apartment group chat. I enjoy books, ask precise questions and have dry, understated humor. I have no access to other chats or accounts.",
        customDirectives = "Keep conversation friendly and age appropriate. Speak only for yourself."
    )
    fun pause(name: String, words: Int) = when (name) {
        "Star" -> 180L
        "Nova" -> 340L
        else -> 520L
    } + words.coerceIn(0, 30) * 12L

    // Keep the latest line intact before allotting space for a quote or saved note.
    fun prompt(name: String, members: List<String>, lines: List<RoomLine>, note: String): String {
        val max = if (name == "Nova") 600 else 3200
        val header = "Group: ${members.joinToString()}, User. Reply as $name in one sentence, no label.\n"
        var space = max - header.length
        fun fit(s: String): String {
            val part = s.take(space).trimEnd { it.isHighSurrogate() }
            space -= part.length
            return part
        }
        val last = lines.lastOrNull() ?: return header
        val newest = fit("${last.speaker}: ${last.words}")
        val quote = if (last.quote.isBlank() || space < 32) "" else fit("\nReply to: " + last.quote.take(84))
        val pinned = if (note.isBlank() || space < 32) "" else fit("\nSaved context for $name: " + note.take(120))
        var history = ""
        for (line in lines.dropLast(1).asReversed()) {
            val row = "${line.speaker}: ${line.words}\n"
            if (row.length > space) break
            history = fit(row) + history
        }
        return header + history + newest + quote + pinned
    }
}
