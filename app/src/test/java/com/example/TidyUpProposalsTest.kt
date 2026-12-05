package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.actions.ActionExecutor
import com.example.actions.ActionResult
import com.example.ai.AiProviderRequest
import com.example.ai.AuraPrompt
import com.example.ai.CloudHistory
import com.example.ai.CloudItems
import com.example.ai.CloudProposals
import com.example.ai.ToolCall
import com.example.ai.forCloud
import com.example.data.local.AppDatabase
import com.example.data.local.folderIdFor
import com.example.data.model.ActionStatus
import com.example.data.model.ActionType
import com.example.data.model.AiIdentityConfig
import com.example.data.model.ItemRemoval
import com.example.data.model.MediaLibrary
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryEntity
import com.example.data.model.MemorySharing
import com.example.data.model.MemorySource
import com.example.data.model.ProgramEntity
import com.example.data.model.SavedMediaEntity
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

/** Starai can propose changing or removing listed items; nothing changes until approved, and removals can be undone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TidyUpProposalsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db = AppDatabase.createInMemory(app)
    private val media = db.savedMediaDao()
    private var now = 1_000_000L
    private val executor = ActionExecutor(db, clock = { now })

    @After fun close() = db.close()

    private fun lib(n: Int) = "lib_00000000-0000-0000-0000-00000000000$n.png"

    private suspend fun items(): CloudItems = CloudItems.from(media.getAll(), media.getFolders(), db.programDao().getAll())

    private fun call(name: String, input: JSONObject) = ToolCall(name, input.put("reason", "tidy up").toString())

    private suspend fun card(name: String, input: JSONObject, memories: List<MemoryEntity> = emptyList()): CloudProposals.Result =
        CloudProposals.toAction(call(name, input), emptyList(), ownItems = items(), sharedMemories = memories)

    private suspend fun approve(result: CloudProposals.Result): Pair<Long, ActionResult> {
        val id = db.taskActionDao().insertAction((result as CloudProposals.Result.Card).action)
        return id to executor.execute(id)
    }

    @Test fun listHasOnlyNamedItemsNewestFirstWithFolders() = runBlocking {
        val folder = media.folderIdFor("Starai stickers")
        media.insert(SavedMediaEntity(fileName = lib(1), kind = MediaLibrary.KIND_STICKER, label = "starai - sleepy", createdAt = 1, folderId = folder))
        media.insert(SavedMediaEntity(fileName = lib(2), kind = MediaLibrary.KIND_STICKER, label = "sleepy v2", createdAt = 2, folderId = folder))
        media.insert(SavedMediaEntity(fileName = lib(3), kind = MediaLibrary.KIND_IMAGE, label = "", createdAt = 3))
        db.programDao().insert(ProgramEntity(title = "Tip calc", html = "<p>x</p>"))
        val list = items()
        assertEquals(listOf("sleepy v2", "starai - sleepy"), list.library.map { it.name })
        assertEquals("Starai stickers", list.library.first().folder)
        assertEquals(listOf("Tip calc"), list.programs.map { it.title })

        val prompt = AuraPrompt.system(AiIdentityConfig(), proposalsEnabled = true, ownItems = list)
        assertTrue(prompt.contains("[picture id ${list.library.first().id}] \"sleepy v2\" (sticker, folder \"Starai stickers\")"))
        assertTrue(prompt.contains("propose_delete_item"))
        // Without proposals, nothing about the library is in the prompt.
        assertFalse(AuraPrompt.system(AiIdentityConfig(), proposalsEnabled = false, ownItems = list).contains("picture id"))
    }

    @Test fun listOnlyLeavesThePhoneWithSharingAndProposals() = runBlocking {
        media.insert(SavedMediaEntity(fileName = lib(1), kind = MediaLibrary.KIND_IMAGE, label = "my dog"))
        val request = AiProviderRequest(prompt = "hi", identity = AiIdentityConfig(), ownItems = items(), allowProposals = true)
        assertNotNull(request.forCloud(sharePersonalContext = true).ownItems)
        assertNull(request.forCloud(sharePersonalContext = false).ownItems)
        assertNull(request.copy(allowProposals = false).forCloud(sharePersonalContext = true).ownItems)
    }

    @Test fun renameShowsBeforeAndAfterAndOnlyHappensOnApproval() = runBlocking {
        val id = media.insert(SavedMediaEntity(fileName = lib(1), kind = MediaLibrary.KIND_STICKER, label = "sleepy v2", description = "eyes half shut"))
        val ok = card("propose_edit_picture", JSONObject().put("picture_id", id).put("picture_name", "Sleepy V2").put("new_name", "starai - sleepy"))
        val action = (ok as CloudProposals.Result.Card).action
        assertEquals(ActionType.EDIT_PICTURE, action.actionType)
        assertEquals(listOf("Name: “sleepy v2” → “starai - sleepy”"), CloudProposals.itemChanges(action))
        // Not changed until approved.
        assertEquals("sleepy v2", media.getById(id)!!.label)

        // Unknown id, wrong name, or no change: dropped, never a card.
        assertTrue(card("propose_edit_picture", JSONObject().put("picture_id", 999).put("picture_name", "sleepy v2").put("new_name", "x")) is CloudProposals.Result.Dropped)
        assertTrue(card("propose_edit_picture", JSONObject().put("picture_id", id).put("picture_name", "other").put("new_name", "x")) is CloudProposals.Result.Dropped)
        assertTrue(card("propose_edit_picture", JSONObject().put("picture_id", id).put("picture_name", "sleepy v2").put("new_name", "sleepy v2")) is CloudProposals.Result.Dropped)

        assertEquals(ActionResult.Succeeded, approve(ok).second)
        val after = media.getById(id)!!
        assertEquals("starai - sleepy", after.label)
        assertEquals("eyes half shut", after.description)
    }

    @Test fun anItemChangedSinceTheProposalIsLeftAlone() = runBlocking {
        val id = media.insert(SavedMediaEntity(fileName = lib(1), kind = MediaLibrary.KIND_IMAGE, label = "old"))
        val proposal = card("propose_delete_item", JSONObject().put("kind", "picture").put("item_id", id).put("item_name", "old"))
        media.update(media.getById(id)!!.copy(label = "renamed by me"))
        val (actionId, result) = approve(proposal)
        assertTrue(result is ActionResult.Failed)
        assertEquals(ActionStatus.FAILED, db.taskActionDao().getActionById(actionId)!!.status)
        assertNotNull(media.getById(id))
    }

    @Test fun dismissingLeavesTheItem() = runBlocking {
        val id = media.insert(SavedMediaEntity(fileName = lib(1), kind = MediaLibrary.KIND_IMAGE, label = "keep me"))
        val actionId = db.taskActionDao().insertAction(
            (card("propose_delete_item", JSONObject().put("kind", "picture").put("item_id", id).put("item_name", "keep me")) as CloudProposals.Result.Card).action
        )
        db.taskActionDao().dismissIfProposed(actionId)
        assertTrue(executor.execute(actionId) is ActionResult.NotPending)
        assertNotNull(media.getById(id))
        assertTrue(CloudHistory.outcomeNote(db.taskActionDao().getActionById(actionId)!!).contains("dismissed it; nothing was changed"))
    }

    @Test fun removedPictureComesBackWithUndoInItsFolderUntilTheWindowCloses() = runBlocking {
        val folder = media.folderIdFor("Starai stickers")
        val id = media.insert(SavedMediaEntity(fileName = lib(1), kind = MediaLibrary.KIND_STICKER, label = "starai - sleepy", isReference = true, description = "old look", folderId = folder))
        val (actionId, result) = approve(card("propose_delete_item", JSONObject().put("kind", "picture").put("item_id", id).put("item_name", "starai - sleepy")))
        assertEquals(ActionResult.Succeeded, result)
        assertNull(media.getById(id))
        var action = db.taskActionDao().getActionById(actionId)!!
        assertTrue(CloudHistory.outcomeNote(action).contains("approved it and it was removed"))

        now += 10_000
        assertTrue(ItemRemoval.canUndo(action, now))
        assertEquals(ActionResult.Succeeded, executor.undoRemoval(actionId))
        val back = media.getById(id)!!
        assertEquals("starai - sleepy", back.label)
        assertEquals(folder, back.folderId)
        assertTrue(back.isReference)
        action = db.taskActionDao().getActionById(actionId)!!
        assertTrue(CloudHistory.outcomeNote(action).contains("then undid it, so nothing was removed"))
        // Undo works once.
        assertTrue(executor.undoRemoval(actionId) is ActionResult.Failed)

        // A second removal can't be undone after 30 seconds.
        val (second, _) = approve(card("propose_delete_item", JSONObject().put("kind", "picture").put("item_id", id).put("item_name", "starai - sleepy")))
        now += ItemRemoval.UNDO_MS
        assertTrue(executor.undoRemoval(second) is ActionResult.Failed)
        assertNull(media.getById(id))
    }

    @Test fun onlyChatSavedMemoriesShownToClaudeCanBeChangedOrRemoved() = runBlocking {
        val chat = MemoryEntity(content = "Prefers teal over purple for Starai", category = MemoryCategory.PREFERENCE, source = MemorySource.CHAT_APPROVED, sharing = MemorySharing.ALWAYS)
        val typed = MemoryEntity(content = "Allergic to cats", category = MemoryCategory.FACT, source = MemorySource.TYPED, sharing = MemorySharing.ALWAYS)
        val chatId = db.memoryDao().insertMemory(chat)
        val typedId = db.memoryDao().insertMemory(typed)
        val sent = AiProviderRequest(
            prompt = "x", identity = AiIdentityConfig(), allowProposals = true, allowPersonalContext = true,
            activeMemories = listOf(chat.copy(id = chatId), typed.copy(id = typedId))
        )
        val memories = CloudProposals.changeableMemories(sent)
        assertEquals(listOf(chatId), memories.map { it.id })
        val prompt = AuraPrompt.system(AiIdentityConfig(), sent.activeMemories, proposalsEnabled = true)
        assertTrue(prompt.contains("[memory id $chatId] [PREFERENCE]"))
        assertFalse(prompt.contains("[memory id $typedId]"))

        assertTrue(card("propose_delete_item", JSONObject().put("kind", "memory").put("item_id", typedId).put("item_name", "Allergic to cats"), memories) is CloudProposals.Result.Dropped)
        // Too short a start of the text doesn't count as naming it.
        assertTrue(card("propose_delete_item", JSONObject().put("kind", "memory").put("item_id", chatId).put("item_name", "Prefers"), memories) is CloudProposals.Result.Dropped)

        val edit = card("propose_edit_memory", JSONObject().put("memory_id", chatId).put("new_text", "Prefers teal for Starai, never purple"), memories)
        assertEquals(listOf("Before: “Prefers teal over purple for Starai”", "After: “Prefers teal for Starai, never purple”"),
            CloudProposals.itemChanges((edit as CloudProposals.Result.Card).action))
        assertEquals(ActionResult.Succeeded, approve(edit).second)
        val edited = db.memoryDao().getMemoryByIdSnapshot(chatId)!!
        assertEquals("Prefers teal for Starai, never purple", edited.content)
        assertEquals(MemorySharing.ALWAYS, edited.sharing)

        val (removeId, removed) = approve(card("propose_delete_item", JSONObject().put("kind", "memory").put("item_id", chatId).put("item_name", "prefers teal for starai"), listOf(edited)))
        assertEquals(ActionResult.Succeeded, removed)
        assertNull(db.memoryDao().getMemoryByIdSnapshot(chatId))
        assertEquals(ActionResult.Succeeded, executor.undoRemoval(removeId))
        assertEquals(edited, db.memoryDao().getMemoryByIdSnapshot(chatId))
    }

    @Test fun programsCanBeRemovedAndRestored() = runBlocking {
        val id = db.programDao().insert(ProgramEntity(title = "Tip calc", html = "<p>tips</p>", previousHtml = "<p>old</p>"))
        val (actionId, result) = approve(card("propose_delete_item", JSONObject().put("kind", "program").put("item_id", id).put("item_name", "tip calc")))
        assertEquals(ActionResult.Succeeded, result)
        assertNull(db.programDao().getById(id))
        assertEquals(ActionResult.Succeeded, executor.undoRemoval(actionId))
        val back = db.programDao().getById(id)!!
        assertEquals("<p>tips</p>", back.html)
        assertEquals("<p>old</p>", back.previousHtml)
        assertTrue(card("propose_delete_item", JSONObject().put("kind", "project").put("item_id", 1).put("item_name", "x")) is CloudProposals.Result.Dropped)
    }
}
