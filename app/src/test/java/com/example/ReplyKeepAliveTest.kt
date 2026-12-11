package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.ai.ReplyKeepAliveService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A reply keeps going after the user leaves the app: a short foreground service runs while it's written. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReplyKeepAliveTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test fun startAsksForTheServiceWithHerName() {
        ReplyKeepAliveService.start(app, "Starai")
        val started = shadowOf(app).nextStartedService
        assertNotNull(started)
        assertEquals(ReplyKeepAliveService::class.java.name, started.component?.className)
        assertEquals("Starai", started.getStringExtra("name"))
    }

    @Test fun serviceGoesForegroundWithAQuietNotificationAndStopsOnTimeout() {
        val controller = Robolectric.buildService(
            ReplyKeepAliveService::class.java,
            android.content.Intent(app, ReplyKeepAliveService::class.java).putExtra("name", "Starai")
        ).create().startCommand(0, 1)
        val service = controller.get()
        val shadow = shadowOf(service)
        val notification = shadow.lastForegroundNotification
        assertNotNull(notification)
        assertEquals("Starai is replying…", notification.extras.getString(android.app.Notification.EXTRA_TITLE))
        service.onTimeout(1)
        assertEquals(true, shadow.isStoppedBySelf)
    }

    @Test fun stopNeverThrowsWhenNothingRuns() {
        ReplyKeepAliveService.stop(app)
    }
}
