package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.actions.ActionExecutor
import com.example.actions.ActionResult
import com.example.ai.AuraPrompt
import com.example.ai.CloudHistory
import com.example.ai.CloudItems
import com.example.ai.CloudProposals
import com.example.ai.ToolCall
import com.example.data.local.AppDatabase
import com.example.data.local.folderIdFor
import com.example.data.model.ActionStatus
import com.example.data.model.ActionType
import com.example.data.model.AiIdentityConfig
import com.example.data.model.MediaLibrary
import com.example.data.model.SavedMediaEntity
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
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

/** Starai can propose filing listed pictures into a folder; nothing moves or gets created until the user approves. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MovePictureTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db = AppDatabase.createInMemory(app)
    private val media = db.savedMediaDao()
    private val executor = ActionExecutor(db, clock = { 1_000_000L })

    @After fun close() = db.close()

    private fun lib(n: Int) = "lib_00000000-0000-0000-0000-00000000000$n.png"

    private suspend fun picture(n: Int, label: String, folder: String? = null): Long =
        media.insert(SavedMediaEntity(fileName = lib(n), kind = MediaLibrary.KIND_STICKER, label = label, createdAt = n.toLong(), folderId = folder?.let { media.folderIdFor(it) }))

    private suspend fun items(): CloudItems = CloudItems.from(media.getAll(), media.getFolders(), db.programDao().getAll())

    private fun pics(vararg p: Pair<Long, String>) = JSONArray().apply { p.forEach { put(JSONObject().put("id", it.first).put("name", it.second)) } }

    private suspend fun propose(pictures: JSONArray, folder: String, create: Boolean = false): CloudProposals.Result =
        CloudProposals.toAction(
            ToolCall("propose_move_picture", JSONObject().put("pictures", pictures).put("folder", folder).put("create_folder", create).put("reason", "tidy").toString()),
            emptyList(), ownItems = items()
        )

    private suspend fun approve(result: CloudProposals.Result): Pair<Long, ActionResult> {
        val id = db.taskActionDao().insertAction((result as CloudProposals.Result.Card).action)
        return id to executor.execute(id)
    }

    @Test fun listedPictureCanBeProposedForAnExistingFolderAndMovesOnlyOnApproval() = runBlocking {
        val id = picture(1, "sit 1")
        picture(2, "other", folder = "Starai anim - sitting")
        val result = propose(pics(id to "sit 1"), "Starai anim - sitting")
        val action = (result as CloudProposals.Result.Card).action
        assertEquals(ActionType.MOVE_PICTURE, action.actionType)
        assertEquals(ActionStatus.PROPOSED, action.status)
        assertEquals(listOf("\u201csit 1\u201d: Unsorted \u2192 Starai anim - sitting"), CloudProposals.itemChanges(action))
        assertEquals(listOf(lib(1)), CloudProposals.movedPictures(action))
        // Proposing changes nothing, even after the card is saved.
        val actionId = db.taskActionDao().insertAction(action)
        assertNull(media.getById(id)!!.folderId)
        assertEquals(ActionResult.Succeeded, executor.execute(actionId))
        assertEquals(media.folderNamed("Starai anim - sitting")!!.id, media.getById(id)!!.folderId)
        assertEquals(1, media.getFolders().size)
        assertTrue(CloudHistory.outcomeNote(db.taskActionDao().getActionById(actionId)!!).contains("moved into the folder"))
    }

    @Test fun aMissingFolderIsOnlyCreatedOnApproval() = runBlocking {
        val id = picture(1, "sit 1")
        val action = (propose(pics(id to "sit 1"), "  Starai   anim - sitting ", create = true) as CloudProposals.Result.Card).action
        assertTrue(CloudProposals.itemChanges(action).contains("New folder \u201cStarai anim - sitting\u201d will be created when you approve."))
        val actionId = db.taskActionDao().insertAction(action)
        // Waiting on the card: no folder yet.
        assertTrue(media.getFolders().isEmpty())
        assertEquals(ActionResult.Succeeded, executor.execute(actionId))
        assertEquals(listOf("Starai anim - sitting"), media.getFolders().map { it.name })
        assertEquals(media.getFolders().single().id, media.getById(id)!!.folderId)
    }

    @Test fun missingFolderWithoutCreateIsDropped() = runBlocking {
        val id = picture(1, "sit 1")
        assertTrue(propose(pics(id to "sit 1"), "Nowhere", create = false) is CloudProposals.Result.Dropped)
        assertTrue(media.getFolders().isEmpty())
    }

    @Test fun folderNamesMatchIgnoringCaseSoThereAreNoDuplicates() = runBlocking {
        val a = picture(1, "sit 1")
        picture(2, "other", folder = "Starai anim - sitting")
        // Starai says it should be created, but a folder with that name (any capitals) exists, so it is reused.
        val action = (propose(pics(a to "sit 1"), "STARAI ANIM - SITTING", create = true) as CloudProposals.Result.Card).action
        val p = JSONObject(action.payloadJson)
        assertEquals("Starai anim - sitting", p.getString("folder"))
        assertFalse(p.getBoolean("createFolder"))
        assertEquals(ActionResult.Succeeded, approve(CloudProposals.Result.Card(action)).second)
        assertEquals(1, media.getFolders().size)
        assertEquals(media.getFolders().single().id, media.getById(a)!!.folderId)
    }

    @Test fun aFolderMadeMeanwhileWithOtherCapitalsIsReusedOnApproval() = runBlocking {
        val id = picture(1, "sit 1")
        val action = (propose(pics(id to "sit 1"), "Anim Sitting", create = true) as CloudProposals.Result.Card).action
        val actionId = db.taskActionDao().insertAction(action)
        media.folderIdFor("anim sitting")
        assertEquals(ActionResult.Succeeded, executor.execute(actionId))
        assertEquals(1, media.getFolders().size)
        assertEquals(media.getFolders().single().id, media.getById(id)!!.folderId)
    }

    @Test fun severalPicturesMoveInOneApproval() = runBlocking {
        val a = picture(1, "sit 1")
        val b = picture(2, "sit 2")
        val c = picture(3, "already", folder = "Anim")
        val action = (propose(pics(a to "sit 1", b to "SIT 2", c to "already", a to "sit 1"), "anim") as? CloudProposals.Result.Card
            ?: error("expected a card")).action
        // "already" is in the folder and the duplicate is ignored.
        assertEquals(listOf(lib(1), lib(2)), CloudProposals.movedPictures(action))
        assertEquals("2 pictures \u2192 Anim", action.description)
        assertEquals(ActionResult.Succeeded, approve(CloudProposals.Result.Card(action)).second)
        val folder = media.folderNamed("Anim")!!.id
        assertEquals(listOf(folder, folder, folder), listOf(a, b, c).map { media.getById(it)!!.folderId })
    }

    @Test fun badPictureIdsAreDroppedNotCards() = runBlocking {
        val id = picture(1, "sit 1")
        picture(2, "x", folder = "Anim")
        assertTrue(propose(pics(999L to "sit 1"), "Anim") is CloudProposals.Result.Dropped)
        assertTrue(propose(pics(id to "wrong name"), "Anim") is CloudProposals.Result.Dropped)
        assertTrue(propose(pics(0L to "sit 1"), "Anim") is CloudProposals.Result.Dropped)
        // One bad id spoils the whole proposal.
        assertTrue(propose(pics(id to "sit 1", 999L to "ghost"), "Anim") is CloudProposals.Result.Dropped)
        assertTrue(propose(JSONArray(), "Anim") is CloudProposals.Result.Dropped)
        assertTrue(propose(pics(id to "sit 1"), "", create = true) is CloudProposals.Result.Dropped)
        assertTrue(propose(pics(id to "sit 1"), "Unsorted", create = true) is CloudProposals.Result.Dropped)
        assertTrue(propose(pics(id to "sit 1"), "x".repeat(41), create = true) is CloudProposals.Result.Dropped)
        // A picture that's already there is not a move.
        val inFolder = picture(3, "there", folder = "Anim")
        assertTrue(propose(pics(inFolder to "there"), "anim") is CloudProposals.Result.Dropped)
        // Garbage in the list.
        val garbage = ToolCall("propose_move_picture", """{"pictures":["a",1],"folder":"Anim","create_folder":false}""")
        assertTrue(CloudProposals.toAction(garbage, emptyList(), ownItems = items()) is CloudProposals.Result.Dropped)
        assertTrue(CloudProposals.toAction(garbage, emptyList(), ownItems = null) is CloudProposals.Result.Dropped)
        assertNull(media.getById(id)!!.folderId)
    }

    @Test fun aPictureDeletedOrRenamedBeforeApprovalMovesNothingAndCreatesNothing() = runBlocking {
        val a = picture(1, "sit 1")
        val b = picture(2, "sit 2")
        val action = (propose(pics(a to "sit 1", b to "sit 2"), "Brand new", create = true) as CloudProposals.Result.Card).action
        media.delete(b)
        val (actionId, result) = approve(CloudProposals.Result.Card(action))
        assertTrue(result is ActionResult.Failed)
        assertEquals(ActionStatus.FAILED, db.taskActionDao().getActionById(actionId)!!.status)
        assertNull(media.getById(a)!!.folderId)
        assertTrue(media.getFolders().isEmpty())

        val c = picture(3, "old name")
        val second = (propose(pics(c to "old name"), "Brand new", create = true) as CloudProposals.Result.Card).action
        media.update(media.getById(c)!!.copy(label = "renamed"))
        assertTrue(approve(CloudProposals.Result.Card(second)).second is ActionResult.Failed)
        assertNull(media.getById(c)!!.folderId)
        assertTrue(media.getFolders().isEmpty())
    }

    @Test fun anExistingFolderDeletedBeforeApprovalIsNotQuietlyRecreated() = runBlocking {
        val a = picture(1, "sit 1")
        val folder = media.folderIdFor("Anim")!!
        val action = (propose(pics(a to "sit 1"), "Anim") as CloudProposals.Result.Card).action
        media.deleteFolder(folder)
        assertTrue(approve(CloudProposals.Result.Card(action)).second is ActionResult.Failed)
        assertTrue(media.getFolders().isEmpty())
        assertNull(media.getById(a)!!.folderId)
    }

    @Test fun decliningChangesNothing() = runBlocking {
        val id = picture(1, "sit 1")
        val action = (propose(pics(id to "sit 1"), "Brand new", create = true) as CloudProposals.Result.Card).action
        val actionId = db.taskActionDao().insertAction(action)
        db.taskActionDao().dismissIfProposed(actionId)
        assertTrue(executor.execute(actionId) is ActionResult.NotPending)
        assertNull(media.getById(id)!!.folderId)
        assertTrue(media.getFolders().isEmpty())
        assertTrue(CloudHistory.outcomeNote(db.taskActionDao().getActionById(actionId)!!).contains("dismissed it; nothing was changed"))
    }

    @Test fun contextListsFolderNamesAndPictureIds() = runBlocking {
        val id = picture(1, "sit 1")
        picture(2, "walk 1", folder = "Starai anim - walking")
        media.folderIdFor("Starai anim - empty")
        val list = items()
        assertEquals(listOf("Starai anim - empty", "Starai anim - walking"), list.folders)
        val prompt = AuraPrompt.system(AiIdentityConfig(), proposalsEnabled = true, ownItems = list)
        assertTrue(prompt.contains("Library folders (2; pictures with no folder are Unsorted): \"Starai anim - empty\", \"Starai anim - walking\""))
        assertTrue(prompt.contains("[picture id $id] \"sit 1\""))
        assertTrue(prompt.contains("propose_move_picture"))
        // With proposals off, the folders stay out of the prompt.
        assertFalse(AuraPrompt.system(AiIdentityConfig(), proposalsEnabled = false, ownItems = list).contains("Starai anim - empty"))
    }

    @Test fun anEmptyFolderListStillSendsWhenFoldersExistAndSaysSoWhenThereAreNone() = runBlocking {
        media.folderIdFor("Only folder")
        assertFalse(items().isEmpty)
        val none = CloudItems.from(emptyList(), emptyList(), emptyList())
        assertTrue(none.isEmpty)
        picture(1, "sit 1")
        val prompt = AuraPrompt.system(AiIdentityConfig(), proposalsEnabled = true, ownItems = CloudItems.from(media.getAll(), emptyList(), emptyList()))
        assertTrue(prompt.contains("The library has no folders yet"))
    }

    @Test fun relayDefinesTheTool() {
        val text = listOf(java.io.File("relay/src/index.js"), java.io.File("../relay/src/index.js")).first { it.exists() }.readText()
        assertTrue(text.contains("name: \"propose_move_picture\""))
    }
}
