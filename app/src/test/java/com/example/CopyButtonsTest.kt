package com.example

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.data.model.AiModelUsed
import com.example.data.model.ChatMessageEntity
import com.example.data.model.Sender
import com.example.ui.components.CopyBlocks
import com.example.ui.components.MarkdownRenderer
import com.example.ui.screens.ChatMessageItem
import com.example.ui.theme.AuraTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** One tap copies a reply, a code block or a divider section, as clean text. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class CopyButtonsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val reply = """
        Here is the **brief** for [Claude Code](https://claude.ai/code):

        ────────
        ## Task
        Add a *Copy* button.
        - 48 dp targets
        ────────

        And the config:

        ```json
        {
          "copy": true,
          "note": "**not bold**"
        }
        ```
        > Paste it in.
    """.trimIndent()

    @Test fun splitsCodeAndDividerSections() {
        val parts = CopyBlocks.segments(reply)
        val section = parts.filterIsInstance<CopyBlocks.Section>().single()
        assertEquals("Task\nAdd a Copy button.\n• 48 dp targets", section.copyText)
        val code = parts.filterIsInstance<CopyBlocks.Code>().single()
        assertEquals("json", code.language)
        assertEquals("{\n  \"copy\": true,\n  \"note\": \"**not bold**\"\n}", code.code)
    }

    @Test fun copyAllHasNoMarkdownOrUiMarks() {
        val all = CopyBlocks.copyAll(reply)
        assertEquals(
            "Here is the brief for Claude Code (https://claude.ai/code):\n\n" +
                "────────\nTask\nAdd a Copy button.\n• 48 dp targets\n────────\n\n" +
                "And the config:\n\n{\n  \"copy\": true,\n  \"note\": \"**not bold**\"\n}\nPaste it in.",
            all
        )
    }

    @Test fun plainRepliesHaveNoBlocks() {
        assertEquals(listOf(CopyBlocks.Prose("Just **one** line\n---")), CopyBlocks.segments("Just **one** line\n---"))
        // An unclosed fence still copies what was written.
        assertEquals("x = 1", (CopyBlocks.segments("```py\nx = 1").single() as CopyBlocks.Code).code)
        assertEquals("https://a.example/b", MarkdownRenderer.copyText("https://a.example/b"))
    }

    private fun clipboard(): String {
        val cm = rule.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return cm.primaryClip!!.getItemAt(0).text.toString()
    }

    @Test fun buttonsCopyAndSayCopied() {
        val message = ChatMessageEntity(id = 7, sender = Sender.AI, text = reply, modelUsed = AiModelUsed.CLOUD)
        rule.setContent {
            AuraTheme {
                ChatMessageItem(
                    message = message, proposedAction = null,
                    onApproveAction = {}, onDismissAction = {}, onSpeakText = {}
                )
            }
        }
        rule.onNodeWithTag("reply_7_code_0").assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Copy json code block").performClick()
        assertEquals("{\n  \"copy\": true,\n  \"note\": \"**not bold**\"\n}", clipboard())
        rule.onNodeWithTag("reply_7_code_0").assertContentDescriptionEquals("Copied")

        rule.onNodeWithTag("reply_7_section_0").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals("Task\nAdd a Copy button.\n• 48 dp targets", clipboard())

        rule.onNodeWithTag("copy_reply_7").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Copy reply").performClick()
        assertEquals(CopyBlocks.copyAll(reply), clipboard())
    }
}
