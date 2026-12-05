package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.AuraPrompt
import com.example.ai.ChatTurn
import com.example.ai.CloudHistory
import com.example.ai.RelayMedia
import com.example.ai.ToolStatus
import com.example.ai.ToolStatus.Status
import com.example.data.local.AppDatabase
import com.example.data.model.ActionStatus
import com.example.data.model.ActionType
import com.example.data.model.AiIdentityConfig
import com.example.data.model.AiModelUsed
import com.example.data.model.ChatMessageEntity
import com.example.data.model.Sender
import com.example.data.model.TaskActionEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Claude sees what really happened to each tool call it made, on its next turn. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ToolStatusTest {

    @Test fun `each status reads clearly, and failures carry a short reason`() {
        assertEquals(
            "[Aura: your generate_image call: ok; the sticker was made and is shown in the chat.]",
            ToolStatus.image(sticker = true, status = Status.OK)
        )
        assertEquals(
            "[Aura: your generate_image call: error; the image was NOT made (OpenAI: Transparent background is not supported for this model).]",
            ToolStatus.image(sticker = false, status = Status.ERROR, reason = "OpenAI: Transparent background is not supported for this model.")
        )
        assertTrue(ToolStatus.image(true, Status.RUNNING).contains("still running; the sticker was still being made"))
        assertEquals(
            "[Aura: your generate_video call: pending approval; nothing is made until the user confirms the video; they haven't yet.]",
            ToolStatus.video(Status.PENDING_APPROVAL)
        )
        assertTrue(ToolStatus.video(Status.DISMISSED).contains(": dismissed; the user declined the video"))
        assertTrue(ToolStatus.video(Status.ERROR, "it was still not ready after 20 minutes").contains("NOT made (it was still not ready after 20 minutes)"))
        assertTrue(ToolStatus.video(Status.ERROR, null).contains("(no reason given)"))
        assertTrue(ToolStatus.librarySave("Mochi", saved = true).contains("save_to_library call: ok; the attachments were saved to the library as “Mochi”"))
        assertTrue(ToolStatus.librarySave("Mochi", saved = false).contains(": error; nothing could be saved"))
        assertTrue(ToolStatus.unreadable("generate_image").contains(": error; Aura couldn't read the request"))
        // A long or multi-line reason is cut down.
        val long = ToolStatus.image(false, Status.ERROR, "x\n".repeat(500))
        assertTrue(long.length < ToolStatus.MAX_REASON + 120)
        assertFalse(long.contains("\n"))
    }

    @Test fun `the note rides along with the reply on the next turn, next to a proposal's note`() {
        val note = ToolStatus.image(sticker = true, status = Status.ERROR, reason = RelayMedia.CONNECTION_PROBLEM)
        val history = CloudHistory.fromMessages(
            listOf(
                ChatMessageEntity(sender = Sender.USER, text = "make a sticker"),
                ChatMessageEntity(sender = Sender.AI, text = "Making it now.", modelUsed = AiModelUsed.CLOUD, toolStatus = note),
                // The media message itself stays on the phone.
                ChatMessageEntity(sender = Sender.AI, text = "Couldn't create the sticker", modelUsed = AiModelUsed.NONE),
                ChatMessageEntity(sender = Sender.USER, text = "remember I like cats"),
                ChatMessageEntity(sender = Sender.AI, text = "Suggested below.", modelUsed = AiModelUsed.CLOUD, proposedActionId = 7),
            ),
            actions = mapOf(7L to TaskActionEntity(id = 7, title = "Save memory", description = "Likes cats", actionType = ActionType.SAVE_MEMORY, reasoning = "r", status = ActionStatus.DISMISSED))
        )
        assertEquals(ChatTurn(ChatTurn.Role.ASSISTANT, "Making it now.\n\n$note"), history[1])
        assertEquals(4, history.size)
        assertTrue(history[3].text.endsWith("the user dismissed it; nothing was changed.]"))
        // Network details never reach Claude: the reason is a plain sentence.
        assertFalse(note.contains("192.") || note.contains("port"))
    }

    @Test fun `a reply's status is stored and updated in the database, and survives as the reply's own field`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val dao = db.chatMessageDao()
            val id = dao.insertMessage(
                ChatMessageEntity(sender = Sender.AI, text = "Making it.", modelUsed = AiModelUsed.CLOUD, sessionId = 1, toolStatus = ToolStatus.image(true, Status.RUNNING))
            )
            dao.setToolStatus(id, ToolStatus.image(true, Status.OK))
            val stored = dao.getRecentMessages(1).single()
            assertEquals(ToolStatus.image(true, Status.OK), stored.toolStatus)
            dao.setToolStatus(id, null)
            assertNull(dao.getRecentMessages(1).single().toolStatus)
        } finally {
            db.close()
        }
    }

    @Test fun `Starai is told to trust the notes and never claim a pending or failed action is done`() {
        val prompt = AuraPrompt.system(AiIdentityConfig())
        assertTrue(prompt.contains("ok, error, still running, pending approval, dismissed"))
        assertTrue(prompt.contains("never say something was made, saved or done unless its note says ok"))
        assertTrue(prompt.contains("Never write such notes yourself"))
    }
}
