package com.example.ai

import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryEntity
import com.example.data.model.MemorySharing
import kotlin.math.ln

/**
 * Picks the memories that may go to Claude with one message (design "Smart memory"). Runs on the
 * phone; nothing here is sent anywhere. First version: word matching, weighted by how rare a word
 * is across your memories, by importance, and by recent use. It can be swapped for a meaning-based
 * model later without changing what callers or the user see.
 */
object MemoryMatcher {
    const val MAX_ALWAYS = 6
    const val MAX_RELEVANT = 6
    /**
     * Below this a match is too weak to send: one shared word that appears in about half the
     * candidate memories or fewer passes; a word nearly all of them share doesn't.
     */
    const val MIN_SCORE = 1.0

    /** Every Always memory (most important first, up to [MAX_ALWAYS]) + the best matching When relevant ones. */
    fun pick(memories: List<MemoryEntity>, message: String, previousMessage: String? = null): List<MemoryEntity> {
        val active = memories.filter { it.isActive }
        val always = active.filter { it.sharing == MemorySharing.ALWAYS }
            .sortedWith(compareByDescending<MemoryEntity> { it.importance }.thenByDescending { it.lastAccessedAt })
            .take(MAX_ALWAYS)
        val candidates = active.filter { it.sharing == MemorySharing.RELEVANT }
        val relevant = rank(candidates, message, previousMessage).take(MAX_RELEVANT).map { it.first }
        return always + relevant
    }

    /** When relevant candidates with their scores, best first, weak matches removed. */
    fun rank(candidates: List<MemoryEntity>, message: String, previousMessage: String? = null): List<Pair<MemoryEntity, Double>> {
        if (candidates.isEmpty()) return emptyList()
        val now = tokens(message)
        val before = previousMessage?.let(::tokens).orEmpty() - now
        if (now.isEmpty() && before.isEmpty()) return emptyList()
        val docs = candidates.map { it to (tokens(it.content) + categoryWords(it.category)) }
        val df = HashMap<String, Int>()
        docs.forEach { (_, words) -> words.forEach { df[it] = (df[it] ?: 0) + 1 } }
        val n = docs.size.toDouble()
        fun idf(t: String) = ln(1.0 + (n + 1.0) / ((df[t] ?: 0) + 0.5))
        return docs.mapNotNull { (memory, words) ->
            val matched = now.filter { it in words }.sumOf { idf(it) } +
                0.5 * before.filter { it in words }.sumOf { idf(it) }
            if (matched <= 0.0) return@mapNotNull null
            val score = matched * (0.8 + 0.1 * memory.importance.coerceIn(1, 5))
            if (score < MIN_SCORE) null else memory to score
        }.sortedWith(compareByDescending<Pair<MemoryEntity, Double>> { it.second }.thenByDescending { it.first.importance })
    }

    /** Lower-case words of 3+ letters, common words removed, simple endings trimmed. */
    fun tokens(text: String): Set<String> =
        Regex("[\\p{L}\\p{N}]+").findAll(text.lowercase()).map { it.value }
            .filter { it.length >= 3 && it !in STOP }
            .map(::stem)
            .filter { it.length >= 3 }
            .toSet()

    internal fun stem(word: String): String = when {
        word.length > 5 && word.endsWith("ies") -> word.dropLast(3) + "y"
        word.length > 5 && word.endsWith("ing") -> word.dropLast(3)
        word.length > 4 && word.endsWith("ed") -> word.dropLast(2)
        word.length > 4 && word.endsWith("es") && !word.endsWith("ses") -> word.dropLast(2)
        word.length > 3 && word.endsWith("s") && !word.endsWith("ss") -> word.dropLast(1)
        else -> word
    }

    private fun categoryWords(c: MemoryCategory): Set<String> = when (c) {
        MemoryCategory.PREFERENCE -> setOf("prefer", "like", "favorite", "favourite")
        MemoryCategory.FACT -> emptySet()
        MemoryCategory.GOAL -> setOf("goal", "plan", "want")
        MemoryCategory.CONTEXT -> setOf("work", "job", "project")
        MemoryCategory.IDENTITY_RULE -> setOf("answer", "reply", "respond")
    }.map(::stem).toSet()

    private val STOP = setOf(
        "the", "and", "for", "are", "but", "not", "you", "your", "yours", "all", "any", "can", "had", "has", "have",
        "her", "him", "his", "how", "its", "may", "our", "out", "she", "too", "use", "was", "way", "who", "why",
        "did", "does", "doing", "get", "got", "let", "put", "say", "see", "set", "this", "that", "these", "those",
        "with", "what", "when", "where", "which", "while", "will", "would", "could", "should", "there", "their",
        "them", "then", "than", "they", "from", "into", "about", "just", "like", "some", "very", "also", "been",
        "being", "were", "here", "make", "made", "know", "need", "want", "please", "thanks", "thank", "tell",
        "give", "help", "today", "tomorrow", "yes", "okay", "one", "two", "more", "most", "much", "many", "each",
        "other", "only", "own", "same", "such", "over", "under", "again", "after", "before", "because", "until",
        "something", "anything", "think", "really", "good", "great", "new", "now", "well", "yeah", "hey", "hello"
    )
}
