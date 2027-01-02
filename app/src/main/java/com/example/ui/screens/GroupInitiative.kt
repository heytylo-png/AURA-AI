package com.example.ui.screens

import android.content.Context
import java.util.Calendar

internal data class Initiative(
    val enabled: Boolean = false,
    val minutes: Int = 5,
    val cap: Int = 3,
    val from: Int = 22,
    val until: Int = 8,
    val exchanges: Boolean = false,
    val background: Boolean = false,
    val notifyReply: Boolean = false,
    val awayRequests: Int = 1
) {
    // Old or unrecognized settings never enable a longer exchange.
    val awayTurns: Int get() = if (enabled && background && awayRequests in listOf(3, 6))
        minOf(awayRequests, cap.coerceIn(1, 6)) else 1

    fun canSpendAway(hour: Int, used: Int, waitingForUser: Boolean, turn: Int): Boolean =
        enabled && background && turn in 0 until awayTurns && waitingForUser == (turn > 0) &&
            !quiet(hour) && used < cap

    fun quiet(hour: Int) = if (from < until) hour >= from && hour < until
        else from != until && (hour >= from || hour < until)

    fun pauseReason(hour: Int, spent: Int, waiting: Boolean, hasOpener: Boolean): String? = when {
        quiet(hour) -> "Quiet hours until " + until.toString().padStart(2, '0') + ":00"
        spent >= cap -> "Daily limit reached ($spent/$cap)"
        waiting -> "Waiting for your next message"
        !hasOpener -> "Waiting for a new group topic"
        else -> null
    }

    fun countdown(seconds: Int): String =
        "Next attempt in ${seconds / 60}:" + (seconds % 60).toString().padStart(2, '0')

    fun allowed(hour: Int, spent: Int, waiting: Boolean, followUp: Boolean) =
        enabled && !quiet(hour) && spent < cap && if (followUp) exchanges && waiting else !waiting

    fun opener(members: List<String>, lines: List<RoomLine>, previous: String): String? {
        val last = lines.lastOrNull()
        if (members.size < 2 || last?.speaker == "User" || last?.words?.trimEnd()?.endsWith("?") == true) return null
        val human = lines.lastOrNull { it.speaker == "User" }
        if (human != null && (GroupTurns.brief(human.words) || GroupTurns.addressed(human.words).isNotEmpty())) return null
        val start = members.indexOf(previous)
        val order = members.drop(start + 1) + members.take(start + 1)
        return order.firstOrNull { it != last?.speaker }
    }

    fun backgroundOpener(members: List<String>, lines: List<RoomLine>, previous: String,
                         now: Long, waiting: Boolean, used: Int): String? {
        if (!enabled || !background || waiting || used >= cap) return null
        val human = lines.lastOrNull { it.speaker == "User" } ?: return null
        if (human.sentAt <= 0L || now - human.sentAt !in 0L until 86_400_000L) return null
        return opener(members, lines, previous)
    }

    fun backgroundDelay(now: Calendar): Long {
        val target = now.clone() as Calendar
        target.add(Calendar.MINUTE, minutes)
        if (quiet(target.get(Calendar.HOUR_OF_DAY))) {
            if (target.get(Calendar.HOUR_OF_DAY) >= until) target.add(Calendar.DAY_OF_YEAR, 1)
            target.set(Calendar.HOUR_OF_DAY, until)
            target.set(Calendar.MINUTE, 0)
            target.set(Calendar.SECOND, 0)
            target.add(Calendar.MINUTE, minutes)
        }
        return target.timeInMillis - now.timeInMillis
    }

    fun answer(text: String, first: String, members: List<String>, limit: Int): String? {
        if (!exchanges || limit < 2) return null
        val to = GroupTurns.lead(text) ?: GroupTurns.addressed(text).firstOrNull()
        return to?.takeIf { it != first && it in members }
    }
}

// The local allowance is independent of chat history and counts attempts, even when cancelled.
internal class InitiativeStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("apartment_initiative", Context.MODE_PRIVATE)
    fun read() = Initiative(prefs.getBoolean("on", false), prefs.getInt("minutes", 5),
        prefs.getInt("cap", 3), prefs.getInt("from", 22), prefs.getInt("until", 8),
        prefs.getBoolean("exchange", false), prefs.getBoolean("background", false),
        prefs.getBoolean("notify_reply", false), prefs.getInt("away_requests", 1))

    fun save(value: Initiative) {
        prefs.edit().putBoolean("on", value.enabled).putInt("minutes", value.minutes)
            .putInt("cap", value.cap).putInt("from", value.from).putInt("until", value.until)
            .putBoolean("exchange", value.exchanges)
            .putBoolean("background", value.enabled && value.background)
            .putBoolean("notify_reply", value.enabled && value.background && value.notifyReply)
            .putInt("away_requests", value.awayTurns).apply()
    }

    val previous get() = prefs.getString("last", "").orEmpty()
    val waiting get() = prefs.getBoolean("waiting", false)
    fun userSpoke() { prefs.edit().putBoolean("waiting", false).apply() }
    private fun day(now: Calendar) = now.get(Calendar.YEAR) * 1000 + now.get(Calendar.DAY_OF_YEAR)
    fun used(now: Calendar = Calendar.getInstance()) =
        if (day(now) > prefs.getInt("day", 0)) 0 else prefs.getInt("used", 0)

    // Called on the main thread immediately before each provider invocation.
    fun reserve(name: String, followUp: Boolean, now: Calendar = Calendar.getInstance()): Boolean {
        val spent = used(now)
        if (day(now) < prefs.getInt("day", 0) ||
            !read().allowed(now.get(Calendar.HOUR_OF_DAY), spent, waiting, followUp)) return false
        return spend(name, followUp, now, spent)
    }

    fun reserveAway(name: String, turn: Int, now: Calendar = Calendar.getInstance()): Boolean {
        val spent = used(now)
        if (day(now) < prefs.getInt("day", 0) ||
            !read().canSpendAway(now.get(Calendar.HOUR_OF_DAY), spent, waiting, turn)) return false
        return spend(name, turn > 0, now, spent)
    }

    private fun spend(name: String, followUp: Boolean, now: Calendar, spent: Int): Boolean {
        val edit = prefs.edit().putInt("day", day(now)).putInt("used", spent + 1).putBoolean("waiting", true)
        if (!followUp) edit.putString("last", name)
        edit.apply()
        return true
    }
}

/** Only time spent in eligible, foreground waits counts. Never save a wall-clock deadline. */
internal class InitiativeTimer(private val interval: Long, saved: Long = interval) {
    var remaining = saved.coerceIn(0L, interval)
        private set
    private var generation = 0L

    fun reset() {
        generation++
        remaining = interval
    }

    fun label(): String {
        val seconds = (remaining + 999L) / 1000L
        return "${seconds / 60}:" + (seconds % 60).toString().padStart(2, '0')
    }

    suspend fun tick(now: () -> Long, wait: suspend (Long) -> Unit) {
        val version = generation
        val start = now()
        val slice = minOf(1000L, remaining)
        try {
            wait(slice)
        } finally {
            // Effect cancellation can happen mid-tick, or after a new chat line reset the timer.
            if (generation == version) {
                remaining -= (now() - start).coerceIn(0L, slice)
            }
        }
    }
}
