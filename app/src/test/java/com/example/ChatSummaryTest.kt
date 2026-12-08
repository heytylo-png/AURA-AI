package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.actions.ActionExecutor
import com.example.actions.ActionResult
import com.example.ai.AuraPrompt
import com.example.ai.CloudNotebook
import com.example.ai.CloudProposals
import com.example.data.local.AppDatabase
import com.example.data.local.ChatSummaryPrefs
import com.example.data.model.ActionStatus
import com.example.data.model.ActionType
import com.example.data.model.AiIdentityConfig
import com.example.data.model.AiModelUsed
import com.example.data.model.ChatMessageEntity
import com.example.data.model.ChatSummary
import com.example.data.model.NotebookRules
import com.example.data.model.Sender
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Summarize this chat": the template, the draft card, approval and editing, what later chats see, and the quiet-chat offer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatSummaryTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db = AppDatabase.createInMemory(app)
    private val executor = ActionExecutor(db, clock = { 1_800_000_000_000L })
    private val chatDay = java.util.GregorianCalendar(2026, 11, 8, 14, 30).timeInMillis

    @After fun close() = db.close()

    private val reply = """
        CONTEXT
        - Planning the apartment room and the Starai sprites

        DECISIONS
        - Chibi sprites only
        - Furniture 30% bigger

        OPEN QUESTION
        - Should the window get rain?

        NEXT STEPS
        - Try the new build on the phone
    """.trimIndent()

    private fun draft(text: String = reply, title: String = "Apartment work") =
        ChatSummary.draft(text, title, chatDay, now = 5L)

    @Test fun summarizeProducesADraftNotebookCardInTheTemplateWithTheChatAndDate() {
        val card = draft()!!
        assertEquals(ActionType.ADD_NOTEBOOK_ENTRY, card.actionType)
        assertEquals(ActionStatus.PROPOSED, card.status)
        val p = JSONObject(card.payloadJson)
        assertEquals("Chat summary: Apartment work (2026-12-08)", p.getString("title"))
        val body = p.getString("body")
        assertEquals("Chat \u201cApartment work\u201d \u00b7 2026-12-08", body.lines().first())
        val order = listOf("CONTEXT", "DECISIONS", "OPEN QUESTION", "NEXT STEPS").map { body.indexOf("\n$it\n") }
        assertTrue(order.all { it > 0 })
        assertEquals(order.sorted(), order)
        assertTrue(body.contains("- Chibi sprites only"))
        assertTrue(body.contains("- Try the new build on the phone"))
        assertEquals("Should the window get rain?", p.getString("openQuestion"))
        assertEquals("Add notebook entry", card.title)
    }

    @Test fun theBodyStaysShortEvenWhenTheModelRambles() {
        val long = "word ".repeat(400)
        val card = draft("CONTEXT\n$long\nDECISIONS\n$long\nOPEN QUESTION\n$long\nNEXT STEPS\n$long", title = "T".repeat(200))!!
        val p = JSONObject(card.payloadJson)
        val body = p.getString("body")
        assertTrue(body.length <= ChatSummary.MAX_BODY)
        assertTrue(p.getString("title").length <= NotebookRules.MAX_TITLE)
        assertTrue(p.getString("openQuestion").length <= ChatSummary.MAX_OPEN_QUESTION)
        assertTrue(body.contains("\u2026"))
        // Short enough that Starai is shown the whole entry later.
        assertTrue(ChatSummary.MAX_BODY <= CloudNotebook.MAX_BODY)
        assertNotNull(NotebookRules.clean(p.getString("title"), body, p.getString("openQuestion")))
    }

    @Test fun markdownHeadingsAndMissingSectionsAreHandled() {
        val card = draft("**CONTEXT:** We talked about lunch\n## Decisions\n* Pizza\n\nNext steps: - order it")!!
        val body = JSONObject(card.payloadJson).getString("body")
        assertTrue(body.contains("CONTEXT\nWe talked about lunch"))
        assertTrue(body.contains("DECISIONS\n- Pizza"))
        assertTrue(body.contains("OPEN QUESTION\nNone"))
        assertTrue(body.contains("NEXT STEPS\n- order it"))
        assertEquals("", JSONObject(card.payloadJson).getString("openQuestion"))
    }

    @Test fun aReplyThatIsNotASummaryMakesNoCard() {
        assertNull(draft("Sure! Here is a nice chat about stuff."))
        assertNull(draft("CONTEXT\nonly one heading"))
        assertNull(draft(""))
        assertNull(draft("CONTEXT\nNone\nDECISIONS\nNone\nOPEN QUESTION\nNone\nNEXT STEPS\nNone"))
    }

    @Test fun nothingIsSavedUntilApprovalAndTheDraftCanBeEditedFirst() = runBlocking {
        val card = draft()!!
        val id = db.taskActionDao().insertAction(card)
        assertTrue(db.notebookDao().getAll().isEmpty())

        // The card's own editor: change the title and the text, keep the date line.
        val edited = CloudProposals.withEdits(card, "Chat summary: Apartment (edited)", "Chat \u201cApartment work\u201d \u00b7 2026-12-08\n\nCONTEXT\nMy words", null)!!
        db.taskActionDao().updateAction(edited.copy(id = id))
        assertTrue(db.notebookDao().getAll().isEmpty())

        assertEquals(ActionResult.Succeeded, executor.execute(id))
        val saved = db.notebookDao().getAll().single()
        assertEquals("Chat summary: Apartment (edited)", saved.title)
        assertTrue(saved.body.contains("My words"))
        assertEquals("Should the window get rain?", saved.openQuestion)
        assertEquals(ActionStatus.APPROVED_EXECUTED, db.taskActionDao().getActionById(id)!!.status)
    }

    @Test fun anApprovedSummaryIsInTheNotebookAndInTheContextOfABrandNewChat() = runBlocking {
        val id = db.taskActionDao().insertAction(draft()!!)
        executor.execute(id)
        val notebook = CloudNotebook.from(db.notebookDao().getAll())!!
        // A brand-new chat: no history at all, only the Notebook goes with the request.
        val prompt = AuraPrompt.system(AiIdentityConfig(), notebook = notebook)
        assertTrue(prompt.contains("Chat summary: Apartment work (2026-12-08)"))
        assertTrue(prompt.contains("DECISIONS"))
        assertTrue(prompt.contains("- Chibi sprites only"))
        assertTrue(prompt.contains("Should the window get rain?"))
        // And shown in full, not cut off.
        assertFalse(notebook.recent.single().clipped)
    }

    @Test fun dismissingSavesNothingAndTheChatIsNotOfferedAgain() = runBlocking {
        val id = db.taskActionDao().insertAction(draft()!!)
        db.taskActionDao().dismissIfProposed(id)
        assertTrue(executor.execute(id) is ActionResult.NotPending)
        assertTrue(db.notebookDao().getAll().isEmpty())

        val prefs = ChatSummaryPrefs(app.getSharedPreferences("summary_test_dismiss", 0))
        val chat = (1..10).map { msg(it, if (it % 2 == 1) Sender.USER else Sender.AI) }
        val now = chatDay + 2 * ChatSummary.IDLE_MS
        assertTrue(ChatSummary.shouldOffer(chat, now, handled = prefs.isHandled(7), enabled = true))
        // "Not now" (or a summary being drafted) flags the chat for good, even across restarts.
        prefs.markHandled(7)
        assertFalse(ChatSummary.shouldOffer(chat, now, handled = prefs.isHandled(7), enabled = true))
        assertTrue(ChatSummaryPrefs(app.getSharedPreferences("summary_test_dismiss", 0)).isHandled(7))
        assertFalse(prefs.isHandled(8))
    }

    private fun msg(n: Int, sender: Sender, model: AiModelUsed? = if (sender == Sender.AI) AiModelUsed.CLOUD else null, at: Long = chatDay + n * 1000L) =
        ChatMessageEntity(id = n.toLong(), sender = sender, text = "m$n", timestamp = at, modelUsed = model, sessionId = 7)

    private fun chat(count: Int) = (1..count).map { msg(it, if (it % 2 == 1) Sender.USER else Sender.AI) }

    @Test fun shortChatsNeverGetTheAutomaticOffer() {
        val quiet = chatDay + 5 * ChatSummary.IDLE_MS
        for (n in 0 until ChatSummary.MIN_MESSAGES_FOR_OFFER) {
            assertFalse("$n messages", ChatSummary.shouldOffer(chat(n), quiet, handled = false, enabled = true))
        }
        assertTrue(ChatSummary.shouldOffer(chat(ChatSummary.MIN_MESSAGES_FOR_OFFER), quiet, handled = false, enabled = true))
    }

    @Test fun theOfferWaitsForQuietAndRespectsTheSwitchAndFlag() {
        val c = chat(10)
        val last = c.maxOf { it.timestamp }
        assertFalse(ChatSummary.shouldOffer(c, last + ChatSummary.IDLE_MS - 1, handled = false, enabled = true))
        assertTrue(ChatSummary.shouldOffer(c, last + ChatSummary.IDLE_MS, handled = false, enabled = true))
        // Coming back to a chat the next day still counts; a chat quiet for over a week does not.
        assertTrue(ChatSummary.shouldOffer(c, last + 24 * 60 * 60 * 1000L, handled = false, enabled = true))
        assertFalse(ChatSummary.shouldOffer(c, last + ChatSummary.MAX_AGE_MS + 1, handled = false, enabled = true))
        assertFalse(ChatSummary.shouldOffer(c, last + ChatSummary.IDLE_MS, handled = true, enabled = true))
        assertFalse(ChatSummary.shouldOffer(c, last + ChatSummary.IDLE_MS, handled = false, enabled = false))
        assertFalse(ChatSummary.shouldOffer(c, last + ChatSummary.IDLE_MS, handled = false, enabled = true, generating = true))
    }

    @Test fun noticesAndLocalOnlyChatsDoNotCountTowardsAnOffer() {
        val quiet = chatDay + 5 * ChatSummary.IDLE_MS
        // Ten messages, but half are "cloud chat is off" notices.
        val notices = (1..10).map { if (it % 2 == 0) msg(it, Sender.AI, AiModelUsed.NONE) else msg(it, Sender.USER) }
        assertFalse(ChatSummary.shouldOffer(notices, quiet, handled = false, enabled = true))
        // Answered on the phone only: nothing went to Claude, so there's nothing to summarize.
        val local = (1..10).map { if (it % 2 == 0) msg(it, Sender.AI, AiModelUsed.LOCAL) else msg(it, Sender.USER) }
        assertFalse(ChatSummary.shouldOffer(local, quiet, handled = false, enabled = true))
    }

    @Test fun theSummaryTaskIsOnlyInThePromptForASummaryRequest() {
        assertFalse(AuraPrompt.system(AiIdentityConfig()).contains("SUMMARY TASK"))
        val prompt = AuraPrompt.system(AiIdentityConfig(), summaryGuide = ChatSummary.guide())
        assertTrue(prompt.contains("SUMMARY TASK"))
        listOf("CONTEXT", "DECISIONS", "OPEN QUESTION", "NEXT STEPS").forEach { assertTrue(it, prompt.contains(it)) }
    }

    @Test fun theOfferSwitchIsRememberedAndDeletedChatsAreForgotten() {
        val p = app.getSharedPreferences("summary_test_switch", 0)
        val prefs = ChatSummaryPrefs(p)
        assertTrue(prefs.autoOffer.value)
        prefs.setAutoOffer(false)
        assertFalse(ChatSummaryPrefs(p).autoOffer.value)
        prefs.markHandled(3)
        prefs.forget(3)
        assertFalse(ChatSummaryPrefs(p).isHandled(3))
    }
}
