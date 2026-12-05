package com.example

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.actions.ActionExecutor
import com.example.actions.ActionResult
import com.example.ai.AuraPrompt
import com.example.ai.CloudProposals
import com.example.ai.ToolCall
import com.example.data.local.AppDatabase
import com.example.data.model.ActionStatus
import com.example.data.model.AiIdentityConfig
import com.example.data.model.TodoEntity
import com.example.reminders.ReminderPlan
import com.example.reminders.ReminderPrefs
import com.example.reminders.Reminders
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.TimeZone

/** Issue #76: Starai can suggest a reminder time on a to-do; it's set only when the user approves. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RemindAtTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val utc = TimeZone.getTimeZone("UTC")
    // 2026-12-04 12:00 in the phone's zone.
    private val noon = ReminderPlan.localAt(20_791, 12 * 60)

    @After fun cleanUp() {
        runBlocking(kotlinx.coroutines.Dispatchers.IO) { AppDatabase.getInstance(app).clearAllTables() }
        ReminderPrefs(app).lastHandledAt = 0L
    }

    private fun todoCard(remindAt: String?, now: Long = noon) = (CloudProposals.toAction(
        ToolCall(
            "propose_add_todo",
            JSONObject().put("title", "Merge PR #74").put("reason", "Asked to be reminded.")
                .apply { if (remindAt != null) put("remind_at", remindAt) }.toString()
        ),
        emptyList(), now = now
    ) as CloudProposals.Result.Card).action

    @Test fun `reminder times are read as local times, and anything else is refused`() {
        assertEquals(ReminderPlan.localAt(20_792, 15 * 60 + 30, utc), ReminderPlan.parseRemindAt("2026-12-05T15:30", utc))
        assertEquals(1_796_484_600_000L, ReminderPlan.parseRemindAt("2026-12-05T15:30", utc))
        // A time in another zone is that zone's wall-clock time.
        val newYork = TimeZone.getTimeZone("America/New_York")
        assertEquals(1_796_484_600_000L + 5 * 3_600_000L, ReminderPlan.parseRemindAt("2026-12-05T15:30", newYork))
        for (bad in listOf("2026-02-30T10:00", "2026-12-05T24:00", "2026-12-05T10:60", "2026-12-05 10:00", "tomorrow", "", null)) {
            assertNull(bad, ReminderPlan.parseRemindAt(bad, utc))
        }
        assertEquals("Dec 5, 3:30 PM", ReminderPlan.timeLabel(1_796_484_600_000L, utc))
    }

    @Test fun `a future time goes on the card, while a past or unreadable one is dropped but the to-do stays`() {
        val later = todoCard("2026-12-04T15:30")
        assertEquals(ReminderPlan.parseRemindAt("2026-12-04T15:30"), CloudProposals.remindAtOf(later))
        assertEquals("Merge PR #74", later.description)

        for (bad in listOf("2026-12-04T09:00", "2026-13-01T10:00", "soon")) {
            val card = todoCard(bad)
            assertNull(bad, CloudProposals.remindAtOf(card))
            assertEquals("Merge PR #74", card.description)
        }
        assertNull(CloudProposals.remindAtOf(todoCard(null)))

        // The card can change or clear it before approving.
        val moved = CloudProposals.withRemindAt(later, noon + 7_200_000L)
        assertEquals(noon + 7_200_000L, CloudProposals.remindAtOf(moved))
        assertNull(CloudProposals.remindAtOf(CloudProposals.withRemindAt(moved, null)))
    }

    @Test fun `a timed reminder fires at its own time, without a due date, and never when stale or done`() {
        val at = noon + 3_600_000L
        val timed = TodoEntity(id = 1, title = "Call back", remindAt = at)
        assertEquals(at, ReminderPlan.nextAt(listOf(timed), 9, noon))
        assertEquals(listOf(timed), ReminderPlan.due(listOf(timed), 9, after = noon, now = at))
        assertTrue(ReminderPlan.due(listOf(timed), 9, after = at, now = at + 1).isEmpty())
        // A phone off for two days doesn't fire it late.
        assertTrue(ReminderPlan.due(listOf(timed), 9, after = noon, now = at + 2 * 86_400_000L).isEmpty())
        assertNull(ReminderPlan.nextAt(listOf(timed.copy(done = true)), 9, noon))
        // Its own time wins over the due-day hour.
        val both = timed.copy(dueEpochDay = 20_791)
        assertEquals(at, ReminderPlan.timeOf(both, 9))
    }

    @Test fun `approving adds the to-do with its reminder, and the alarm follows, while dismissing sets nothing`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val now = System.currentTimeMillis()
            val at = now + 3_600_000L
            val executor = ActionExecutor(db, clock = { now })
            val approved = db.taskActionDao().insertAction(CloudProposals.withRemindAt(todoCard(null, now), at))
            assertEquals(ActionResult.Succeeded, executor.execute(approved))
            val saved = db.todoDao().getOpen().single()
            assertEquals(at, saved.remindAt)

            ReminderPrefs(app).enabled = true
            val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
            Reminders.sync(app, db.todoDao().getOpen(), now)
            assertEquals(at, alarms.nextScheduledAlarm!!.triggerAtTime)

            // A dismissed card adds nothing, so no alarm.
            val dismissed = db.taskActionDao().insertAction(CloudProposals.withRemindAt(todoCard(null, now), at))
            db.taskActionDao().dismissIfProposed(dismissed)
            assertEquals(ActionResult.NotPending, executor.execute(dismissed))
            assertEquals(ActionStatus.DISMISSED, db.taskActionDao().getActionById(dismissed)!!.status)
            assertEquals(1, db.todoDao().getOpen().size)
            Reminders.sync(app, emptyList(), now)
            assertNull(alarms.nextScheduledAlarm)

            // A time that passed while the card waited: the to-do is still added, without a reminder.
            val stale = db.taskActionDao().insertAction(CloudProposals.withRemindAt(todoCard(null, now), now - 1))
            assertEquals(ActionResult.Succeeded, executor.execute(stale))
            assertEquals(2, db.todoDao().getOpen().size)
            assertTrue(db.todoDao().getOpen().any { it.remindAt == null })
        } finally {
            db.close()
        }
    }

    @Test fun `with notifications denied, a due reminder is skipped without a crash, and when allowed it shows`() = runBlocking {
        val prefs = ReminderPrefs(app)
        prefs.enabled = true
        val now = System.currentTimeMillis()
        AppDatabase.getInstance(app).todoDao().insert(TodoEntity(title = "Merge PR #74", remindAt = now - 60_000L))
        val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))

        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        prefs.lastHandledAt = now - 120_000L
        Reminders.handleDue(app, now)
        assertTrue(notifications.allNotifications.isEmpty())

        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        prefs.lastHandledAt = now - 120_000L
        Reminders.handleDue(app, now)
        val shown = notifications.allNotifications.single()
        assertEquals("Reminder", shown.extras.getString("android.title"))
        assertEquals("Merge PR #74", shown.extras.getString("android.text"))
    }

    @Test fun `Starai knows the time and never claims a reminder is set before approval`() {
        val prompt = AuraPrompt.system(AiIdentityConfig(), proposalsEnabled = true, today = "2026-12-04", localTime = "12:00")
        assertTrue(prompt.contains("The user's local time is 12:00."))
        assertTrue(prompt.contains("remind_at"))
        assertTrue(prompt.contains("never say a reminder is set"))
        assertNotNull(prompt)
    }
}
