package com.example.voice

import com.example.data.model.ActionStatus
import com.example.data.model.TaskActionEntity

/** Drive mode: a hands-free, voice-only conversation with Starai (no cards or lists while driving). */
object DriveMode {
    /** The phone voice reads a little slower while driving. */
    const val SPEED_FACTOR = 0.9f

    /** After this many times in a row with nothing heard, the drive pauses instead of listening forever. */
    const val MAX_MISSES = 3

    /** What Starai is told during a drive. Only the delivery changes; the personality stays exactly as it is. */
    const val GUIDE =
        "DRIVE MODE: the user is driving and talking to you by voice; everything you write is read aloud. Keep your " +
            "personality exactly as it is (same warmth, same teasing), just shorter: one to three short spoken sentences, " +
            "unhurried, with natural pauses (commas and full stops). No markdown, lists, headings, links, emoji or code, " +
            "and nothing the user would need to look at or tap. Never ask them to look at the screen. Anything you propose " +
            "with a tool (a to-do, a memory, a notebook entry) waits until the drive ends, when they approve or dismiss it; " +
            "say it's saved for after the drive, never that it's done. Now and then, when a song would suit the moment, " +
            "you can suggest one for your shared playlist with propose_song (it waits too). If they sound stressed or something needs their " +
            "attention on the road, keep it very brief."

    /** The chat a drive is held in. */
    fun sessionTitle(now: Long): String =
        "Drive · " + java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(now))

    /** Suggestions made during the drive that still wait for a decision. */
    fun waiting(actions: List<TaskActionEntity>): List<TaskActionEntity> = actions.filter { it.status == ActionStatus.PROPOSED }

    /** "Starai suggested 2 things while you drove." */
    fun summary(aiName: String, waiting: Int): String =
        "$aiName suggested ${if (waiting == 1) "one thing" else "$waiting things"} while you drove. Nothing changes until you approve."
}
