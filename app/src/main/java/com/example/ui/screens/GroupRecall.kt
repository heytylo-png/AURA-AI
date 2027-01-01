package com.example.ui.screens

internal object GroupRecall {
    const val shared = "Everyone"
    const val limit = 24
    const val length = 140
    val scopes = listOf(shared) + GroupMembers.all

    private val words = Regex("""[\p{L}\p{N}]+""")
    private val common = ("the and for that this you your about have what who how why where when with " +
        "can could should would does did was were from are our not just like its has they their them she " +
        "favorite favorites favourite favourites prefer prefers love likes view his her him all know think remember tell again saved memories memory group star starai nova grok").split(" ").toSet()
    fun terms(text: String) = words.findAll(text.lowercase()).map { it.value }
        .map { when (it) {
            "foods" -> "food"
            "colours", "colors", "colour" -> "color"
            "movies" -> "movie"
            "songs" -> "song"
            else -> it
        } }
        .filter { it.length >= 3 && it !in common }.toSet()

    // Count distinct speaker turns, ignoring topics the human explicitly brought back.
    fun repeatedTopic(lines: List<RoomLine>): Boolean {
        val i = lines.indexOfLast { it.speaker == "User" }
        if (i < 2) return false
        val requested = terms(lines[i].words + " " + lines[i].quote)
        val seen = mutableSetOf<String>()
        return lines.subList(maxOf(0, i - 6), i).filter { it.speaker != "User" }.any { line ->
            terms(line.words).any { it.length >= 5 && it !in requested && !seen.add(it) }
        }
    }

    // Let the user revive a joke immediately. Otherwise wait for repeated mentions to roll out.
    fun active(entries: List<JournalEntry>, lines: List<RoomLine>): List<String> {
        val recent = lines.takeLast(10)
        val human = recent.lastOrNull { it.speaker == "User" }
        val requested = if (human == null) emptySet() else terms(human.words + " " + human.quote)
        val mentions = recent.filter { it.speaker != "User" }.map { terms(it.words) }
        return entries.filterNot { it.paused }.filter { entry ->
            if (entry.kind != JournalKind.JOKE) return@filter true
            val keys = terms(entry.text) - setOf("human", "inside", "joke", "jokingly", "call")
            keys.any { it in requested } || mentions.count { row -> row.any { it in keys } } < 2
        }.map { it.text }
    }

    // Never load other speakers' collections. Rank locally, without a separate provider call.
    fun select(name: String, lines: List<RoomLine>, read: (String) -> List<String>): List<String> {
        if (name !in GroupMembers.all || lines.isEmpty()) return emptyList()
        val last = lines.last()
        val current = terms(last.words + " " + last.quote)
        val human = terms(lines.lastOrNull { it.speaker == "User" }?.words.orEmpty())
        return (read(name) + read(shared)).distinctBy { it.lowercase() }.map { text ->
            val keys = terms(text)
            val relevance = keys.count { it in current } * 2 + keys.count { it in human }
            // Interests break ties only. An unrelated memory never qualifies by style alone.
            val own = text.startsWith("$name’s view: ") && keys.any { it in human }
            text to if (relevance == 0) 0 else relevance * 8 + (if (own) 4 else 0) + GroupPerspectives.weight(name, keys)
        }.filter { it.second > 0 }.sortedByDescending { it.second }.take(3).map { it.first }
    }

    fun revise(items: List<String>, index: Int?, draft: String): List<String> {
        val value = draft.trim()
        require(value.length in 1..length && !value.last().isHighSurrogate())
        require(index == null || index in items.indices)
        val rest = items.filterIndexed { i, old -> i != index && !old.equals(value, true) }
        require(rest.size < limit)
        return listOf(value) + rest
    }
}
