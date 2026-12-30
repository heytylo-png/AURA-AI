package com.example.ui.screens

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object GroupTiming {
    private const val minute = 60000L

    fun gap(then: Long, now: Long): String? {
        if (then <= 0L || then >= now) return null
        val minutes = (now - then) / minute
        return when {
            minutes < 1 -> null
            minutes < 60 -> "${minutes}m"
            minutes < 1440 -> "${minutes / 60}h ${minutes % 60}m"
            else -> "${minutes / 1440}d ${minutes % 1440 / 60}h"
        }
    }

    fun stamp(time: Long, pattern: String): String =
        if (time <= 0) "" else SimpleDateFormat(pattern, Locale.US).format(Date(time))

    // Capture the gap BEFORE appending the new user message, once for the whole round.
    fun context(enabled: Boolean, previous: Long, away: String?, now: Long): String {
        if (!enabled) return ""
        val silence = gap(previous, now)
        return buildString {
            append("Local ").append(stamp(now, "EEE yyyy-MM-dd HH:mm"))
            if (silence != null) append(" · chat gap ").append(silence)
            if (away != null) append(" · chat closed ").append(away)
            append("\n")
        }
    }
}
