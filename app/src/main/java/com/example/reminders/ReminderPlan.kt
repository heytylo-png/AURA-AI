package com.example.reminders

import com.example.data.model.TodoEntity
import java.util.TimeZone

/**
 * When to-do reminders fire. Pure logic (no Android), so it is unit-tested directly.
 *
 * One reminder per open to-do: at its own time ([TodoEntity.remindAt]) when it has one, otherwise at
 * [hour]:00 local time on the due day. A reminder fires if its time falls after the last time
 * reminders were handled and not after now, and only if it isn't stale (a due-day reminder for a
 * to-do due today or later; a timed one less than a day old), so a phone that was off for days
 * doesn't flood old ones.
 */
object ReminderPlan {
    const val DEFAULT_HOUR = 9
    val HOURS = 5..22

    /** Epoch millis of [hour]:00 local time on [epochDay] in [zone]. */
    fun reminderAt(epochDay: Long, hour: Int, zone: TimeZone = TimeZone.getDefault()): Long =
        localAt(epochDay, hour * 60, zone)

    /** Epoch millis of a local time ([minuteOfDay] minutes after midnight) on [epochDay] in [zone]. */
    fun localAt(epochDay: Long, minuteOfDay: Int, zone: TimeZone = TimeZone.getDefault()): Long {
        val local = epochDay * DAY + minuteOfDay * MINUTE_MS
        val guess = local - zone.getOffset(local)
        return local - zone.getOffset(guess)
    }

    /** When a to-do's reminder fires: its own time, or the due-day hour; null when it has neither. */
    fun timeOf(todo: TodoEntity, hour: Int, zone: TimeZone = TimeZone.getDefault()): Long? =
        todo.remindAt ?: todo.dueEpochDay?.let { reminderAt(it, hour, zone) }

    private fun candidates(todos: List<TodoEntity>) =
        todos.filter { !it.done && it.deletedAt == null && (it.dueEpochDay != null || it.remindAt != null) }

    /** To-dos whose reminder time is in (after, now] and isn't stale. */
    fun due(
        todos: List<TodoEntity>, hour: Int, after: Long, now: Long,
        zone: TimeZone = TimeZone.getDefault()
    ): List<TodoEntity> {
        val today = Math.floorDiv(now + zone.getOffset(now), DAY)
        return candidates(todos).filter { t ->
            val at = timeOf(t, hour, zone)!!
            val fresh = if (t.remindAt != null) at > now - DAY else t.dueEpochDay!! >= today
            fresh && at > after && at <= now
        }.sortedBy { it.createdAt }
    }

    /** The next reminder time after [now], or null if none is coming. */
    fun nextAt(todos: List<TodoEntity>, hour: Int, now: Long, zone: TimeZone = TimeZone.getDefault()): Long? =
        candidates(todos).mapNotNull { timeOf(it, hour, zone) }.filter { it > now }.minOrNull()

    private val REMIND_AT = Regex("""(\d{4}-\d{2}-\d{2})T(\d{2}):(\d{2})""")

    /**
     * Epoch millis of a local "YYYY-MM-DDTHH:MM" time (Claude's remind_at), or null when it isn't
     * a real date and time.
     */
    fun parseRemindAt(text: String?, zone: TimeZone = TimeZone.getDefault()): Long? {
        val m = REMIND_AT.matchEntire(text?.trim().orEmpty()) ?: return null
        val (date, h, min) = m.destructured
        val day = runCatching { com.example.data.model.TodoRules.parseDue(date) }.getOrNull() ?: return null
        val hours = h.toInt(); val minutes = min.toInt()
        if (hours !in 0..23 || minutes !in 0..59) return null
        return localAt(day, hours * 60 + minutes, zone)
    }

    /** "Dec 5, 3:30 PM" for a reminder time. */
    fun timeLabel(millis: Long, zone: TimeZone = TimeZone.getDefault()): String =
        java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.US).apply { timeZone = zone }.format(java.util.Date(millis))

    /** "9:00 AM" style label for an hour. */
    fun hourLabel(hour: Int): String {
        val h12 = if (hour % 12 == 0) 12 else hour % 12
        return "$h12:00 ${if (hour < 12) "AM" else "PM"}"
    }

    private const val MINUTE_MS = 60_000L
    private const val DAY = 86_400_000L
}
