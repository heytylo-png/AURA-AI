package com.example

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.ui.screens.StarHomePanel
import com.example.ui.theme.AuraTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The owner's bug: after a reply, Talk and Type went missing from Star's home. A long reply (with what you said
 * above it) on a short screen with large text must leave the buttons on screen, and the reply still shows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h520dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StarHomePanelTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(heard: String, reply: String?, showReply: Boolean, fontScale: Float) {
        rule.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
                AuraTheme(darkTheme = true) {
                    Box(Modifier.fillMaxSize()) {
                        StarHomePanel(name = "Starai", heard = heard, showReply = showReply, reply = reply) {
                            Button(onClick = {}, modifier = Modifier.height(52.dp).testTag("talk")) { Text("Talk") }
                            Button(onClick = {}, modifier = Modifier.height(52.dp).testTag("type")) { Text("Type") }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    @Test fun buttonsStayAfterALongReplyWithLargeText() {
        val reply = (1..60).joinToString(" ") { "This is a long reply line number $it." }
        val heard = (1..30).joinToString(" ") { "words" }
        show(heard, reply, showReply = true, fontScale = 1.6f)
        rule.onNodeWithTag("talk").assertIsDisplayed()
        rule.onNodeWithTag("type").assertIsDisplayed()
        rule.onNodeWithTag("star_home_reply").assertIsDisplayed()
    }

    @Test fun buttonsStayWhileSheIsStillWriting() {
        show("hello", null, showReply = true, fontScale = 1.3f)
        rule.onNodeWithTag("talk").assertIsDisplayed()
        rule.onNodeWithTag("type").assertIsDisplayed()
    }
}
