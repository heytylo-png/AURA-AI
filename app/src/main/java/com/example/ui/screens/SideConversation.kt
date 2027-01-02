package com.example.ui.screens

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A single idle exchange, never a timer that starts itself again.
 * The host owns eligibility, snapshots, the daily ledger, and all state writes.
 * Only committed messages can enter the next member's context.
 */
internal object SideConversation {
    private val token = Regex("""[\p{L}\p{N}]+""")
    private val reaction = Regex("""(?:[\x{1F000}-\x{1FAFF}\u2600-\u27BF\u200D\uFE0F]\s*){1,12}""")
    private val pass = Regex("""(?i)\[\[\s*pass\s*\]\]""")
    private val echo = Regex("""[\s.!?…]+""")

    fun typingLeft(name: String, text: String, elapsedMs: Long): Long {
        val msg = text.trim()
        val characters = msg.codePointCount(0, msg.length).coerceAtMost(130)
        val base = when (name) { "Star" -> 340L; "Nova" -> 460L; else -> 390L }
        val duration = if (reaction.matches(msg)) 300L
            else (base + characters * 35L + msg.count { it == '\n' }.coerceAtMost(2) * 220L).coerceAtMost(4600L)
        return (duration - elapsedMs.coerceAtLeast(0)).coerceAtLeast(0)
    }

    // A named hand-off wins. Otherwise let someone new or interested take the floor.
    // Randomness only breaks ties, and never overrides a named recipient.
    fun next(members: List<String>, history: List<RoomLine>, spoken: List<String>,
             nickname: String, tie: (Int) -> Int): String? {
        val last = history.lastOrNull() ?: return null
        val text = last.words.trim()
        if (text.isEmpty() || reaction.matches(text) || GroupSocial.quickReaction(text) ||
            GroupTurns.brief(text) || GroupTurns.waitForUser(text, nickname)) return null
        val cue = GroupSocial.cue(text)
        if (cue != null) return cue.takeIf { it != last.speaker && it in members }
        // An unaddressed question should wait for the human instead of answering for them.
        if ('?' in text) return null
        val words = token.findAll(text.lowercase()).map { it.value }.toSet()
        val candidates = members.distinct().filter { it != last.speaker && it in GroupMembers.all }
        if (candidates.isEmpty()) return null
        val ranked = candidates.groupBy {
            GroupPerspectives.weight(it, words) - 2 * spoken.count { who -> who == it }
        }
        val best = ranked.getValue(ranked.keys.max())
        return best[tie(best.size)]
    }

    private fun duplicate(words: String, history: List<RoomLine>): Boolean {
        fun key(s: String) = echo.replace(s.lowercase(), " ").trim()
        val line = key(words)
        return line.isEmpty() || history.takeLast(6).any { key(it.words) == line }
    }

    /** On the main dispatcher, reserve before each request. A pass, cancellation or
     * failure still spends that attempt. There is no automatic retry. */
    suspend fun play(
        config: Initiative, members: List<String>, initial: List<RoomLine>,
        first: String, nickname: String,
        current: (List<RoomLine>) -> Boolean,
        reserve: (String, Int) -> Boolean,
        request: suspend (String, List<RoomLine>, Boolean) -> String,
        publish: (RoomLine, List<RoomLine>) -> Unit,
        time: () -> Long = System::currentTimeMillis,
        tie: (Int) -> Int = { kotlin.random.Random.nextInt(it) },
        pause: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
        saveReaction: ((List<RoomLine>) -> Unit)? = null
    ): Int {
        if (!config.enabled || !config.background || first !in members ||
            members.distinct().size < 2 || members.any { it !in GroupMembers.all }) return 0
        val limit = config.awayTurns
        val spoken = mutableListOf<String>()
        var history = initial.toList()
        var who = first
        for (turn in 0 until limit) {
            currentCoroutineContext().ensureActive()
            if (!current(history) || !reserve(who, turn)) break
            val started = time()
            val result = try {
                GroupTurns.request { request(who, history, turn == 0) }.trim()
            } catch (_: ReplyUnavailable) {
                break
            } catch (_: GrokUnavailable) {
                break
            }
            currentCoroutineContext().ensureActive()
            if (!current(history) || pass.containsMatchIn(result)) break
            if (limit > 1) {
                if (duplicate(result, history) ||
                    !GroupSocial.keep(result, turn > 0, history.lastOrNull()?.words)) break
                pause(typingLeft(who, result, time() - started))
                currentCoroutineContext().ensureActive()
                if (!current(history)) break
            }
            if (saveReaction != null) {
                val updated = GroupReactions.attach(history, who, result)
                if (updated != null) {
                    if (updated !== history) saveReaction(updated)
                    break // No message notification or further turn from a reaction.
                }
            }
            val line = RoomLine(who, result, sentAt = time())
            history = (history + line).takeLast(200)
            publish(line, history)
            spoken.add(who)
            if (turn + 1 >= limit) break
            who = next(members, history, spoken, nickname, tie) ?: break
            pause(600L)
        }
        return spoken.size
    }
}
