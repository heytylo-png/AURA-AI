package com.example

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.example.ui.components.HeaderMascot
import com.example.ui.components.StaraiMood
import com.example.ui.components.TypingPulse
import com.example.ui.components.memoryLabel
import com.example.viewmodel.ChatMemoryCue
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatFeedbackTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun editsRenewTheCueAndPausesAndClearsEndIt() {
        lateinit var pulse: TypingPulse
        compose.setContent {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            pulse = androidx.compose.runtime.remember { TypingPulse(scope) }
            HeaderMascot(StaraiMood.CONTENT, pulse.active)
        }
        val dots = compose.onNodeWithTag("typing_spark")
        dots.assertDoesNotExist()
        compose.runOnIdle { pulse.edited(true) }
        dots.assertExists()
        compose.mainClock.advanceTimeBy(1000)
        compose.runOnIdle { pulse.edited(true) }
        dots.assertExists()
        compose.mainClock.advanceTimeBy(1000)
        dots.assertExists()
        compose.mainClock.advanceTimeBy(900)
        dots.assertDoesNotExist()
        compose.runOnIdle { pulse.edited(true) }
        dots.assertExists()
        compose.runOnIdle { pulse.edited(false) }
        dots.assertDoesNotExist()
    }

    @Test fun savesTakePriorityAndEventsStayInTheirChat() {
        val events = MutableSharedFlow<ChatMemoryCue>(extraBufferCapacity = 8)
        var session by mutableStateOf(1L)
        compose.setContent { Text(memoryLabel(events, session) ?: "Chat") }
        compose.runOnIdle { events.tryEmit(ChatMemoryCue.Sent(2, 4)) }
        compose.onNodeWithText("Chat").assertExists()
        compose.runOnIdle { events.tryEmit(ChatMemoryCue.Sent(1, 1)) }
        compose.onNodeWithText("1 memory sent").assertExists()
        compose.runOnIdle {
            events.tryEmit(ChatMemoryCue.Saved(1))
            events.tryEmit(ChatMemoryCue.Sent(1, 3))
        }
        compose.onNodeWithText("Memory saved").assertExists()
        compose.mainClock.advanceTimeBy(3000)
        compose.onNodeWithText("Chat").assertExists()
        compose.runOnIdle { events.tryEmit(ChatMemoryCue.Sent(1, 2)) }
        compose.onNodeWithText("2 memories sent").assertExists()
        compose.runOnIdle { session = 2 }
        compose.onNodeWithText("Chat").assertExists()
        compose.runOnIdle { session = 1 }
        compose.onNodeWithText("Chat").assertExists()
    }
}
