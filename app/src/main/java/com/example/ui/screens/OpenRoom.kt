package com.example.ui.screens

import kotlinx.coroutines.*
import kotlinx.coroutines.selects.select

/** Optional text-only overlap. Every start spends a slot, including discarded work.
 * The first deliverable message changes the transcript; sibling drafts cannot publish.
 */
internal object OpenRoom {
    private val named = Regex("""(?i)\b(starai|star|nova|grok|claude)\b""")
    private val emoji = Regex("""(?:[\x{1F000}-\x{1FAFF}\u2600-\u27BF\u200D\uFE0F]\s*){1,12}""")

    fun eligible(text: String, openFloor: Boolean, overlap: Boolean, limit: Int,
                 targeted: Boolean, poll: Boolean): Boolean =
        overlap && openFloor && limit == 4 && !targeted && !poll && text.isNotBlank() &&
            !GroupTurns.brief(text) && !GroupSocial.quickReaction(text) && !named.containsMatchIn(text) &&
            GroupTurns.addressed(text).isEmpty() && GroupSocial.cue(text) == null

    data class Report(val attempts: Int, val posted: Int, val skipped: Set<String>)
    private data class Draft(val name: String, val text: String?, val failure: Boolean = false)

    suspend fun run(
        plan: List<String>, members: List<String>, nickname: String,
        snapshot: () -> List<RoomLine>,
        current: (List<RoomLine>) -> Boolean,
        typing: (List<String>) -> Unit,
        ask: suspend (String, List<RoomLine>, Boolean) -> String,
        post: (String, String) -> Unit,
        now: () -> Long = { System.nanoTime() / 1_000_000L },
        pause: suspend (Long) -> Unit = { delay(it) },
        react: (String, String) -> Boolean = { _, _ -> false }
    ): Report {
        val eligible = plan.distinct().filter { it in members && it in GroupMembers.all }
        val remaining = eligible.toMutableList()
        val budget = plan.size.coerceAtMost(4)
        val failures = linkedSetOf<String>()
        var used = 0
        var posted = 0
        var reacted = false
        var expected = snapshot().toList()

        suspend fun draft(name: String, history: List<RoomLine>, optional: Boolean): Draft {
            currentCoroutineContext().ensureActive()
            if (!current(history)) return Draft(name, null)
            val start = now()
            val words = try {
                GroupTurns.request { ask(name, history, optional) }.trim()
            } catch (_: ReplyUnavailable) {
                return Draft(name, null, true)
            } catch (_: GrokUnavailable) {
                return Draft(name, null, true)
            }
            currentCoroutineContext().ensureActive()
            if (!current(history) || words.contains("[[PASS]]", ignoreCase = true) ||
                !GroupSocial.keep(words, optional, history.lastOrNull()?.words)) return Draft(name, null)
            pause(SideConversation.typingLeft(name, words, now() - start))
            currentCoroutineContext().ensureActive()
            return Draft(name, words)
        }

        fun settle(d: Draft, history: List<RoomLine>): Boolean {
            if (d.failure) failures += d.name
            val words = d.text ?: return false
            if (!current(history)) return false
            // A reaction decorates the same message. Let a pending sibling finish
            // against that transcript instead of canceling and spending another slot.
            if (react(d.name, words)) {
                reacted = true
                expected = snapshot().toList()
                return false
            }
            post(d.name, words)
            expected = snapshot().toList()
            posted++
            return true
        }

        if (remaining.size < 2 || budget < 2) return Report(0, 0, emptySet())
        val original = expected
        if (!current(original)) return Report(0, 0, emptySet())
        val pair = List(2) { remaining.removeAt(0) }
        typing(pair)
        // Provider children only prepare text. This parent alone may append it.
        coroutineScope {
            val pending = pair.associateWith { name ->
                used++
                async { draft(name, original, false) }
            }.toMutableMap()
            while (pending.isNotEmpty()) {
                val d = select<Draft> { pending.values.forEach { it.onAwait { value -> value } } }
                pending.remove(d.name)
                ensureActive()
                if (!current(original)) {
                    pending.values.forEach { it.cancel() }
                    break
                }
                if (settle(d, original)) {
                    for ((name, other) in pending) {
                        // Never retry a known pass or failure. A canceled speaker gets
                        // at most one fresh opportunity, using the winner's posted words.
                        if (!other.isCompleted) {
                            other.cancel()
                            remaining.add(0, name)
                        } else {
                            val stale = other.await()
                            if (stale.failure) failures += name
                            if (stale.text != null) remaining.add(0, name)
                        }
                    }
                    break
                }
                typing(pending.keys.toList())
            }
        }
        if (posted == 0 && reacted) return Report(used, posted, failures)
        while (used < budget && remaining.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val history = expected
            if (!current(history)) break
            val last = history.lastOrNull()?.words.orEmpty()
            val cue = if (posted > 0) GroupSocial.cue(last) else null
            if (posted > 0 && (GroupTurns.waitForUser(last, nickname) || GroupTurns.brief(last) ||
                    GroupSocial.quickReaction(last) || emoji.matches(last))) break
            if (cue != null && cue !in remaining) break
            val who = cue ?: remaining.first()
            remaining.remove(who)
            typing(listOf(who))
            used++
            val response = draft(who, history, posted > 0 && cue == null)
            currentCoroutineContext().ensureActive()
            if (!current(history)) break
            if (!settle(response, history) && !response.failure) break
        }
        return Report(used, posted, failures)
    }
}
