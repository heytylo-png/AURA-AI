package com.example.ui.screens

import org.json.JSONArray

/** Local decorations, never extra messages, prompt context, or provider calls. */
internal object GroupReactions {
    val picker = listOf("💜", "😂", "👀", "😭", "👍", "❤️", "🙄", "💀", "🤨", "😮", "💡", "⭐")

    // Exactly one supported emoji. Keep sentences, punctuation, and strings of emoji intact.
    private val single = Regex("""(?:[\x{1F300}-\x{1FAF8}\u2600-\u27BF]\uFE0F?[\x{1F3FB}-\x{1F3FF}]?)""")
    private fun valid(s: String) = s in picker || (s.length <= 5 && single.matches(s) &&
        s.codePointAt(0) !in 0x1F3FB..0x1F3FF)

    fun byEmoji(line: RoomLine): Map<String, List<String>> {
        val entries = buildList {
            if (line.reaction.isNotEmpty()) add(line.reaction to "You")
            for (name in GroupMembers.all) line.memberReactions[name]?.let { add(it to name) }
        }
        return entries.groupBy({ it.first }, { it.second })
    }

    // An accepted, emoji-only member turn belongs to the exact last message it saw.
    // A repeated vote is idempotent; only the human's picker tap toggles off.
    fun attach(history: List<RoomLine>, speaker: String, words: String): List<RoomLine>? {
        val line = history.lastOrNull() ?: return null
        if (speaker !in GroupMembers.all || line.speaker == speaker) return null
        val emoji = words.trim().let { if (it == "❤") "❤️" else it }
        if (!valid(emoji)) return null
        if (line.memberReactions[speaker] == emoji) return history
        return history.dropLast(1) + line.copy(memberReactions = line.memberReactions + (speaker to emoji))
    }

    // A reaction during typing does not invalidate an otherwise current draft.
    // Quotes, membership, reminders and message changes still invalidate it.
    private fun matches(a: RoomLine, b: RoomLine) = a === b ||
        a.copy(reaction = b.reaction, memberReactions = b.memberReactions) == b

    fun sameHistory(a: List<RoomLine>, b: List<RoomLine>) =
        a === b || (a.size == b.size && a.indices.all { matches(a[it], b[it]) })

    // Resolve the original bubble again in case new posts have moved the 200-line window.
    fun locate(lines: List<RoomLine>, selected: RoomLine): Int {
        val exact = lines.indexOfFirst { it === selected }
        if (exact >= 0) return exact
        if (selected.sentAt <= 0L) return -1
        return lines.indices.singleOrNull { matches(lines[it], selected) } ?: -1
    }

    fun encode(line: RoomLine): JSONArray = JSONArray().apply {
        GroupMembers.all.forEach { name -> line.memberReactions[name]?.takeIf(::valid)?.let {
            put(JSONArray().put(name).put(it))
        } }
    }

    fun decode(raw: JSONArray?): Map<String, String> = buildMap {
        if (raw != null) for (i in 0 until minOf(raw.length(), GroupMembers.all.size)) {
            val entry = raw.optJSONArray(i) ?: continue
            val name = entry.optString(0)
            val emoji = entry.optString(1)
            if (name in GroupMembers.all && valid(emoji)) put(name, emoji)
        }
    }
}
