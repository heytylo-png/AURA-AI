package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.actions.ActionExecutor
import com.example.actions.ActionResult
import com.example.ai.AuraPrompt
import com.example.ai.CloudProposals
import com.example.ai.ToolCall
import com.example.data.local.AppDatabase
import com.example.data.model.ActionStatus
import com.example.data.model.ActionType
import com.example.data.model.AiIdentityConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Starai can only propose saving a picture it made; it is saved (named, as a reference) only on approval. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SavePictureTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db = AppDatabase.createInMemory(app)
    private val picture = "img_11111111-2222-3333-4444-555555555555.png"

    @After fun close() = db.close()

    private fun propose(label: String = "starai", reference: Boolean = true, newest: String? = picture) =
        CloudProposals.toAction(
            ToolCall("propose_save_picture", JSONObject().put("label", label).put("reference", reference).toString()),
            emptyList(), newestPicture = newest
        )

    @Test fun cardOnlyWhenStaraiMadeAPicture() {
        val card = (propose() as CloudProposals.Result.Card).action
        assertEquals(ActionType.SAVE_PICTURE, card.actionType)
        assertEquals(ActionStatus.PROPOSED, card.status)
        assertEquals(picture, CloudProposals.picturePage(card))
        assertTrue(propose(newest = null) is CloudProposals.Result.Dropped)
        assertTrue(propose(label = "") is CloudProposals.Result.Dropped)
        // The name can be edited before approving.
        assertEquals("Star", CloudProposals.withEdits(card, "Star", "", null)!!.description)
    }

    @Test fun approveSavesNamedReferenceAndFailsHonestlyWithoutTheFile() = runBlocking {
        val copied = mutableListOf<String>()
        val executor = ActionExecutor(db, copyToLibrary = { name -> copied += name; "lib_00000000-0000-0000-0000-000000000000.png" })
        val id = db.taskActionDao().insertAction((propose() as CloudProposals.Result.Card).action)
        assertEquals(ActionResult.Succeeded, executor.execute(id))
        assertEquals(listOf(picture), copied)
        val saved = db.savedMediaDao().observeAll().first().single()
        assertEquals("starai", saved.label)
        assertTrue(saved.isReference)

        val missing = ActionExecutor(db, copyToLibrary = { throw IllegalStateException("That picture is no longer on this phone.") })
        val id2 = db.taskActionDao().insertAction((propose(label = "again") as CloudProposals.Result.Card).action)
        assertTrue(missing.execute(id2) is ActionResult.Failed)
        assertEquals(ActionStatus.FAILED, db.taskActionDao().getActionById(id2)!!.status)
        assertEquals(1, db.savedMediaDao().observeAll().first().size)
    }

    @Test fun promptForbidsClaimingASave() {
        val p = AuraPrompt.system(AiIdentityConfig(), savePicture = true)
        assertTrue(p.contains("Never say a picture was saved unless an [Aura:] note confirms it."))
        assertTrue(p.contains("propose_save_picture"))
    }

    @Test fun relayAndAppAgreeOnTheTool() {
        val relay = listOf(File("relay/src/index.js"), File("../relay/src/index.js")).first { it.exists() }.readText()
        assertTrue(relay.contains("name: \"propose_save_picture\""))
        assertTrue(relay.contains("madePicture"))
    }
}
