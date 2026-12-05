package com.example

import android.app.Application
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.ActionType
import com.example.ui.components.Mascot
import com.example.ui.components.StaraiMascot
import com.example.ui.components.StaraiMood
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Issue #80: Starai's mascot, whose expression follows what happens in the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MascotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test fun `thinking while replying, else the latest reaction, else content by day and asleep at night`() {
        assertEquals(StaraiMood.CONTENT, Mascot.moodFor(generating = false, moment = null, hour = 14))
        assertEquals(StaraiMood.SLEEPY, Mascot.moodFor(generating = false, moment = null, hour = 23))
        assertEquals(StaraiMood.SLEEPY, Mascot.moodFor(generating = false, moment = null, hour = 3))
        assertEquals(StaraiMood.CONTENT, Mascot.moodFor(generating = false, moment = null, hour = 6))
        assertEquals(StaraiMood.THINKING, Mascot.moodFor(generating = true, moment = StaraiMood.SMUG, hour = 14))
        assertEquals(StaraiMood.THINKING, Mascot.moodFor(generating = true, moment = null, hour = 2))
        // A reaction shows even at night.
        assertEquals(StaraiMood.HEART, Mascot.moodFor(generating = false, moment = StaraiMood.HEART, hour = 2))
    }

    @Test fun `finishing a to-do makes her proud, the last one makes her celebrate, approvals please her`() {
        assertEquals(StaraiMood.HEART, Mascot.forTodoDone(openTodosLeft = 3))
        assertEquals(StaraiMood.CELEBRATE, Mascot.forTodoDone(openTodosLeft = 0))
        assertEquals(StaraiMood.HEART, Mascot.forApproval(ActionType.COMPLETE_TODO, openTodosLeft = 1))
        assertEquals(StaraiMood.CELEBRATE, Mascot.forApproval(ActionType.COMPLETE_TODO, openTodosLeft = 0))
        for (type in listOf(ActionType.CREATE_PROJECT, ActionType.CREATE_PROGRAM, ActionType.PROPOSE_UPGRADE)) {
            assertEquals(type.name, StaraiMood.EXCITED, Mascot.forApproval(type, openTodosLeft = 5))
        }
        for (type in listOf(ActionType.SAVE_MEMORY, ActionType.CREATE_TODO, ActionType.ADD_MILESTONE, ActionType.EDIT_TODO, ActionType.UPDATE_PROGRAM)) {
            assertEquals(type.name, StaraiMood.SMUG, Mascot.forApproval(type, openTodosLeft = 5))
        }
    }

    @Test fun `every expression is a small square sticker with a transparent background`() {
        for (mood in StaraiMood.values()) {
            val bitmap = app.resources.openRawResource(mood.drawable).use { BitmapFactory.decodeStream(it) }
            assertNotNull(mood.name, bitmap)
            assertEquals(mood.name, 320, bitmap.width)
            assertEquals(mood.name, 320, bitmap.height)
            assertTrue(mood.name, bitmap.hasAlpha())
            // The corners are see-through, so the sticker sits on light and dark themes alike.
            for ((x, y) in listOf(0 to 0, 319 to 0, 0 to 319, 319 to 319)) {
                assertEquals("${mood.name} corner ($x,$y)", 0, android.graphics.Color.alpha(bitmap.getPixel(x, y)))
            }
        }
    }

    @Test fun `the mascot shows the sticker for her mood and switches when it changes`() {
        var mood by mutableStateOf(StaraiMood.CONTENT)
        compose.setContent { StaraiMascot(mood) }
        compose.onNodeWithTag("starai_mascot_content").assertIsDisplayed()
        mood = StaraiMood.HEART
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag("starai_mascot_heart").assertIsDisplayed()
    }
}
