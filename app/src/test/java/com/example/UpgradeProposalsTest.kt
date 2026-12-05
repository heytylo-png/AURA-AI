package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.actions.ActionExecutor
import com.example.actions.ActionResult
import com.example.ai.AuraPrompt
import com.example.ai.CloudHistory
import com.example.ai.CloudProposals
import com.example.ai.ToolCall
import com.example.data.local.AppDatabase
import com.example.data.model.ActionStatus
import com.example.data.model.ActionType
import com.example.data.model.AiIdentityConfig
import com.example.data.model.UpgradeDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Propose Upgrade": Starai drafts a GitHub issue about itself; the user approves or dismisses it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpgradeProposalsTest {

    private lateinit var db: AppDatabase
    private lateinit var executor: ActionExecutor

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        executor = ActionExecutor(db, clock = { 1_000L })
    }

    @After
    fun tearDown() {
        db.close()
    }

    /** Claude's tool input, as the relay's propose_upgrade schema describes it. */
    private fun input(
        title: String = "Read reminders aloud",
        criteria: List<String> = listOf("A reminder can be read aloud", "It uses the chosen voice"),
        labels: List<String> = listOf("enhancement", "voice")
    ) = JSONObject()
        .put("title", title)
        .put("what", "Let Starai read a reminder aloud when it fires.")
        .put("reason", "Hands-free while cooking.")
        .put("approach", "Speak the title with the existing voice when the notification is shown.")
        .put("acceptance_criteria", JSONArray(criteria))
        .put("labels", JSONArray(labels))

    private fun card(json: JSONObject = input()) =
        (CloudProposals.toAction(ToolCall("propose_upgrade", json.toString()), emptyList(), now = 5L) as CloudProposals.Result.Card).action

    @Test fun `a draft is written as GitHub issue Markdown, in a fixed layout`() {
        val draft = CloudProposals.upgradeDraft(card())!!
        assertEquals(
            """
            # Read reminders aloud

            **Labels:** `enhancement`, `voice`

            ## What
            Let Starai read a reminder aloud when it fires.

            ## Why
            Hands-free while cooking.

            ## Suggested approach
            Speak the title with the existing voice when the notification is shown.

            ## Acceptance criteria
            - [ ] A reminder can be read aloud
            - [ ] It uses the chosen voice

            _Drafted by Starai in Aura. Review it before filing._
            """.trimIndent(),
            draft.markdown()
        )
        // The body is the same without the title, for GitHub's description box.
        assertEquals(draft.markdown().substringAfter("`voice`\n\n"), draft.body())
        // Without labels, there's no labels line.
        assertFalse(draft.copy(labels = emptyList()).markdown().contains("Labels"))
    }

    @Test fun `the same draft always gives the same Markdown, and labels are tidied the same way`() {
        val messy = input(labels = listOf("Enhancement", "voice", "enhancement", " UI ", "no spaces allowed?!", "a".repeat(31), "x", "y", "z"))
        val first = CloudProposals.upgradeDraft(card(messy))!!
        val second = CloudProposals.upgradeDraft(card(JSONObject(messy.toString())))!!
        assertEquals(first, second)
        assertEquals(first.markdown(), second.markdown())
        // Lower-cased, duplicates and odd ones dropped, given order kept, at most 5.
        assertEquals(listOf("enhancement", "voice", "ui", "x", "y"), first.labels)
        // A stored card reads back to the same draft.
        assertEquals(first, UpgradeDraft.fromJson(first.toJson()))
    }

    @Test fun `Claude's draft becomes an upgrade card only when every field passes`() {
        val action = card()
        assertEquals(ActionType.PROPOSE_UPGRADE, action.actionType)
        assertEquals(ActionStatus.PROPOSED, action.status)
        assertEquals("Read reminders aloud", action.description)
        assertEquals(5L, action.createdAt)

        fun dropped(json: JSONObject) =
            CloudProposals.toAction(ToolCall("propose_upgrade", json.toString()), emptyList()) as? CloudProposals.Result.Dropped
        assertNotNull("no title", dropped(input(title = "  ")))
        assertNotNull("title too long", dropped(input(title = "t".repeat(UpgradeDraft.MAX_TITLE + 1))))
        assertNotNull("no criteria", dropped(input(criteria = emptyList())))
        assertNotNull("too many criteria", dropped(input(criteria = (1..9).map { "c$it" })))
        assertNotNull("criterion too long", dropped(input(criteria = listOf("c".repeat(201)))))
        assertNotNull("no approach", dropped(input().put("approach", "")))
        assertNotNull("no reason", dropped(input().put("reason", " ")))
        assertNotNull("not JSON", CloudProposals.toAction(ToolCall("propose_upgrade", "{oops"), emptyList()) as? CloudProposals.Result.Dropped)
    }

    @Test fun `approving records the decision only, and nothing is written anywhere else`() = runBlocking {
        val id = db.taskActionDao().insertAction(card())
        assertEquals(ActionResult.Succeeded, executor.execute(id))
        val approved = db.taskActionDao().getActionById(id)!!
        assertEquals(ActionStatus.APPROVED_EXECUTED, approved.status)
        assertEquals(1_000L, approved.executedAt)
        // The draft is still on the card, ready to copy.
        assertEquals("Read reminders aloud", CloudProposals.upgradeDraft(approved)!!.title)
        // No memory, to-do, project or program came from it.
        assertTrue(db.memoryDao().getAllMemories().first().isEmpty())
        assertTrue(db.todoDao().getOpen().isEmpty())
        assertTrue(db.projectDao().getAllProjectsSnapshot().isEmpty())
        assertEquals(0, db.programDao().count())
        // A second tap does nothing.
        assertEquals(ActionResult.NotPending, executor.execute(id))
        assertTrue(ActionExecutor.isSupported(ActionType.PROPOSE_UPGRADE))
    }

    @Test fun `dismissing ends it and a dismissed draft can't be approved later`() = runBlocking {
        val id = db.taskActionDao().insertAction(card())
        assertEquals(1, db.taskActionDao().dismissIfProposed(id))
        assertEquals(ActionStatus.DISMISSED, db.taskActionDao().getActionById(id)!!.status)
        assertEquals(ActionResult.NotPending, executor.execute(id))
        assertEquals(ActionStatus.DISMISSED, db.taskActionDao().getActionById(id)!!.status)
    }

    @Test fun `a draft that can't be read fails honestly instead of being approved`() = runBlocking {
        val id = db.taskActionDao().insertAction(card().copy(payloadJson = "{}"))
        assertTrue(executor.execute(id) is ActionResult.Failed)
        assertEquals(ActionStatus.FAILED, db.taskActionDao().getActionById(id)!!.status)
    }

    @Test fun `Claude is told a draft is never filed, before and after approval`() {
        val prompt = AuraPrompt.system(AiIdentityConfig(), proposalsEnabled = true)
        assertTrue(prompt.contains("propose_upgrade"))
        assertTrue(prompt.contains("nothing is filed"))
        assertFalse(AuraPrompt.system(AiIdentityConfig()).contains("propose_upgrade"))

        val note = CloudHistory.outcomeNote(card().copy(status = ActionStatus.APPROVED_EXECUTED))
        assertTrue(note, note.contains("NOT filed on GitHub"))
        assertNull(CloudProposals.upgradeDraft(card().copy(actionType = ActionType.SAVE_MEMORY)))
    }
}
