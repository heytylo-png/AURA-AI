package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.actions.ActionExecutor
import com.example.actions.ActionResult
import com.example.ai.AiProvider
import com.example.ai.AiProviderCapabilities
import com.example.ai.AiProviderEvent
import com.example.ai.AiProviderRequest
import com.example.ai.CloudProposals
import com.example.ai.HybridAiEngine
import com.example.ai.HybridAiState
import com.example.ai.HybridRoutingMode
import com.example.ai.MediaPrompts
import com.example.ai.ReferenceImage
import com.example.ai.ToolCall
import com.example.data.local.AppDatabase
import com.example.data.model.AiIdentityConfig
import com.example.data.model.MediaLibrary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A saved picture's text description reaches Starai whenever the picture's name is mentioned (issue #97). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PictureDescriptionTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db = AppDatabase.createInMemory(app)
    private val picture = "img_11111111-2222-3333-4444-555555555555.png"
    private val look = "teal fur, star-shaped ear tuft, round glasses"

    @After fun close() = db.close()

    private fun recorder() = object : AiProvider {
        var request: AiProviderRequest? = null
        override val providerId = "fake"
        override val capabilities = AiProviderCapabilities(streaming = true, supportsPersonalContext = true, supportsOffline = false)
        override fun generateStream(request: AiProviderRequest): Flow<AiProviderEvent> {
            this.request = request
            return flowOf(AiProviderEvent.Completed("Hi!", 3))
        }
    }

    private fun send(refs: List<ReferenceImage>): AiProviderRequest {
        val cloud = recorder()
        runBlocking {
            HybridAiEngine(app, cloudEngine = cloud, onlineStatusOverride = { true }).processHybridRequest(
                prompt = "Draw starai waving", mode = HybridRoutingMode.FORCE_CLOUD, identity = AiIdentityConfig(),
                activeMemories = emptyList(), projects = emptyList(), allowCloudRequest = true, references = refs
            ).toList().last() as HybridAiState.Completed
        }
        return cloud.request!!
    }

    @Test fun descriptionGoesWithTheMentionedPicture() {
        val sent = send(listOf(ReferenceImage("starai", byteArrayOf(7), look)))
        assertEquals(listOf(7.toByte()), sent.images.map { it.single() })
        assertEquals(listOf("starai"), sent.referenceLabels)
        assertTrue(sent.attachmentNote.orEmpty().contains("The first image is a picture the user saved in Aura and named: 1. “starai”"))
        assertTrue(sent.attachmentNote.orEmpty().contains("“starai”: $look"))
    }

    @Test fun descriptionStillGoesWhenThePictureFileIsGone() {
        val sent = send(listOf(ReferenceImage("starai", null, look)))
        assertTrue(sent.images.isEmpty())
        assertTrue(sent.referenceLabels.isEmpty())
        assertFalse(sent.attachmentNote.orEmpty().contains("first image"))
        assertTrue(sent.attachmentNote.orEmpty().contains("“starai”: $look"))
    }

    @Test fun noDescriptionMeansTheOldNote() {
        val engine = HybridAiEngine(app, cloudEngine = recorder(), onlineStatusOverride = { true })
        val note = engine.referenceNote(listOf(ReferenceImage("my dog", byteArrayOf(1))))!!
        assertFalse(note.contains("description"))
        assertNull(engine.referenceNote(emptyList()))
    }

    @Test fun imagePromptCarriesTheDescription() {
        val note = MediaPrompts.referenceNote(listOf("starai"), editing = false, descriptions = mapOf("starai" to look))
        assertTrue(note.contains("keep \"starai\" looking exactly as in them"))
        assertTrue(note.endsWith("\"starai\": $look."))
        assertFalse(MediaPrompts.referenceNote(listOf("starai"), editing = false).contains(look))
    }

    @Test fun descriptionsAreTrimmedAndCapped() {
        assertEquals("hi", MediaLibrary.cleanDescription("  hi  "))
        assertEquals(MediaLibrary.MAX_DESCRIPTION, MediaLibrary.cleanDescription("x".repeat(900)).length)
    }

    @Test fun suggestedDescriptionIsEditableAndSavedOnlyOnApproval() = runBlocking {
        val card = (CloudProposals.toAction(
            ToolCall("propose_save_picture", JSONObject().put("label", "starai").put("reference", true).put("description", look).toString()),
            emptyList(), newestPicture = picture
        ) as CloudProposals.Result.Card).action
        assertEquals("starai" to look, CloudProposals.editableFields(card))
        // Nothing is in the library until the card is approved.
        assertTrue(db.savedMediaDao().observeAll().first().isEmpty())

        val edited = CloudProposals.withEdits(card, "starai", "teal fur, no glasses", null)!!
        assertNull(CloudProposals.withEdits(card, "starai", "x".repeat(MediaLibrary.MAX_DESCRIPTION + 1), null))

        val executor = ActionExecutor(db, copyToLibrary = { "lib_00000000-0000-0000-0000-000000000000.png" })
        val id = db.taskActionDao().insertAction(edited)
        assertEquals(ActionResult.Succeeded, executor.execute(id))
        assertEquals("teal fur, no glasses", db.savedMediaDao().observeAll().first().single().description)
    }

    @Test fun cardWithoutADescriptionSavesNone() = runBlocking {
        val card = (CloudProposals.toAction(
            ToolCall("propose_save_picture", JSONObject().put("label", "starai").put("reference", true).toString()),
            emptyList(), newestPicture = picture
        ) as CloudProposals.Result.Card).action
        val id = db.taskActionDao().insertAction(card)
        ActionExecutor(db, copyToLibrary = { "lib_00000000-0000-0000-0000-000000000000.png" }).execute(id)
        assertEquals("", db.savedMediaDao().observeAll().first().single().description)
    }
}
