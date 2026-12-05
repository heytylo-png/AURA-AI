package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.actions.ActionExecutor
import com.example.actions.ActionResult
import com.example.ai.AuraPrompt
import com.example.ai.CloudProposals
import com.example.ai.ToolCall
import com.example.data.local.AppDatabase
import com.example.data.local.folderIdFor
import com.example.data.model.AiIdentityConfig
import com.example.data.model.LibraryFolders
import com.example.data.model.MediaFolderEntity
import com.example.data.model.MediaLibrary
import com.example.data.model.SavedMediaEntity
import com.example.ui.components.LibraryGroups
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Library folders: made and reused by name, chosen on Starai's save card, and never in the way of references. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LibraryFoldersTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db = AppDatabase.createInMemory(app)
    private val dao = db.savedMediaDao()
    private val picture = "img_11111111-2222-3333-4444-555555555555.png"

    @After fun close() = db.close()

    private fun propose(folder: String?) = CloudProposals.toAction(
        ToolCall(
            "propose_save_picture",
            JSONObject().put("label", "happy starai").put("reference", true).apply { if (folder != null) put("folder", folder) }.toString()
        ),
        emptyList(), newestPicture = picture
    )

    private fun lib(n: Int) = "lib_00000000-0000-0000-0000-00000000000$n.png"

    @Test fun folderNamesAreCheckedAndCleaned() {
        val existing = listOf(MediaFolderEntity(id = 1, name = "Starai stickers"))
        assertEquals("Starai stickers", LibraryFolders.clean("  Starai   stickers "))
        assertNotNull(LibraryFolders.problem("starai STICKERS", existing))
        assertNull(LibraryFolders.problem("starai STICKERS", existing, exceptId = 1))
        assertNotNull(LibraryFolders.problem("", existing))
        assertNotNull(LibraryFolders.problem("unsorted", existing))
        assertNotNull(LibraryFolders.problem("x".repeat(LibraryFolders.MAX_NAME + 1), existing))
        assertNull(LibraryFolders.problem("Dogs", existing))
    }

    @Test fun folderIsFoundIgnoringCaseOrMade() = runBlocking {
        assertNull(dao.folderIdFor(null))
        assertNull(dao.folderIdFor("   "))
        val id = dao.folderIdFor("Starai stickers")!!
        assertEquals(id, dao.folderIdFor("  starai   STICKERS "))
        assertEquals(1, dao.getFolders().size)
    }

    @Test fun saveCardCarriesAnEditableFolder() {
        val card = (propose("Starai stickers") as CloudProposals.Result.Card).action
        assertEquals("Starai stickers", CloudProposals.folderOf(card))
        assertEquals("Moods", CloudProposals.folderOf(CloudProposals.withFolder(card, " Moods ")!!))
        assertEquals("", CloudProposals.folderOf(CloudProposals.withFolder(card, "")!!))
        assertNull(CloudProposals.withFolder(card, "Unsorted"))
        assertNull(CloudProposals.withFolder(card, "x".repeat(LibraryFolders.MAX_NAME + 1)))
        // No folder given: saved unsorted, as before.
        assertEquals("", CloudProposals.folderOf((propose(null) as CloudProposals.Result.Card).action))
        assertTrue(propose("x".repeat(LibraryFolders.MAX_NAME + 1)) is CloudProposals.Result.Dropped)
    }

    @Test fun approvingSavesIntoTheFolderAndReusesIt() = runBlocking {
        var n = 0
        val executor = ActionExecutor(db, copyToLibrary = { lib(++n) })
        val first = db.taskActionDao().insertAction((propose("Starai stickers") as CloudProposals.Result.Card).action)
        val second = db.taskActionDao().insertAction((propose("starai stickers") as CloudProposals.Result.Card).action)
        val unsorted = db.taskActionDao().insertAction((propose(null) as CloudProposals.Result.Card).action)
        assertEquals(ActionResult.Succeeded, executor.execute(first))
        assertEquals(ActionResult.Succeeded, executor.execute(second))
        assertEquals(ActionResult.Succeeded, executor.execute(unsorted))
        val folder = dao.getFolders().single()
        assertEquals("Starai stickers", folder.name)
        val saved = dao.getAll()
        assertEquals(2, saved.count { it.folderId == folder.id })
        assertEquals(1, saved.count { it.folderId == null })
    }

    @Test fun referencesAreFoundInAnyFolder() = runBlocking {
        val folder = dao.folderIdFor("Starai stickers")
        dao.insert(SavedMediaEntity(fileName = lib(1), kind = MediaLibrary.KIND_STICKER, label = "happy starai", isReference = true, description = "teal fur", folderId = folder))
        dao.insert(SavedMediaEntity(fileName = lib(2), kind = MediaLibrary.KIND_IMAGE, label = "my dog", isReference = true))
        val found = MediaLibrary.referencesIn("draw happy starai with my dog", dao.getReferences())
        assertEquals(setOf("happy starai", "my dog"), found.map { it.label }.toSet())
        assertEquals("teal fur", found.first { it.label == "happy starai" }.description)
    }

    @Test fun deletingAFolderKeepsItsItemsUnlessAskedAndMovingWorks() = runBlocking {
        val a = dao.folderIdFor("A")!!
        val b = dao.folderIdFor("B")!!
        val one = dao.insert(SavedMediaEntity(fileName = lib(1), kind = MediaLibrary.KIND_IMAGE, folderId = a))
        dao.insert(SavedMediaEntity(fileName = lib(2), kind = MediaLibrary.KIND_IMAGE, folderId = b))
        dao.moveToFolder(one, dao.folderIdFor("C"))
        assertEquals("C", dao.getFolders().first { it.id == dao.getById(one)!!.folderId }.name)
        dao.moveToFolder(one, null)
        assertNull(dao.getById(one)!!.folderId)

        // Keep items: they go to Unsorted.
        dao.moveToFolder(one, a)
        dao.unsortFolder(a); dao.deleteFolder(a)
        assertEquals(2, dao.getAll().size)
        assertNull(dao.getById(one)!!.folderId)
        // Delete with items (the user confirmed it).
        dao.deleteItemsInFolder(b); dao.deleteFolder(b)
        assertEquals(1, dao.getAll().size)
        assertEquals(listOf("C"), dao.observeFolders().first().map { it.name })
    }

    @Test fun libraryGroupsFoldersThenUnsorted() {
        val f1 = MediaFolderEntity(id = 1, name = "b stickers")
        val f2 = MediaFolderEntity(id = 2, name = "A pets")
        val items = listOf(
            SavedMediaEntity(id = 1, fileName = lib(1), kind = MediaLibrary.KIND_IMAGE, folderId = 1),
            SavedMediaEntity(id = 2, fileName = lib(2), kind = MediaLibrary.KIND_IMAGE),
            SavedMediaEntity(id = 3, fileName = lib(3), kind = MediaLibrary.KIND_IMAGE, folderId = 99)
        )
        // No folders yet: the library looks exactly as before.
        val flat = LibraryGroups.of(items, emptyList(), showEmpty = true).single()
        assertEquals(false, flat.header)
        val groups = LibraryGroups.of(items, listOf(f1, f2), showEmpty = true)
        assertEquals(listOf("A pets", "b stickers", LibraryFolders.UNSORTED), groups.map { it.name })
        assertEquals(listOf(2L, 3L), groups.last().items.map { it.id })
        // Picking hides empty folders.
        assertEquals(listOf("b stickers", LibraryFolders.UNSORTED), LibraryGroups.of(items, listOf(f1, f2), showEmpty = false).map { it.name })
    }

    @Test fun relayAndPromptKnowAboutFolders() {
        val relay = listOf(File("relay/src/index.js"), File("../relay/src/index.js")).first { it.exists() }.readText()
        assertTrue(relay.contains("folder: {"))
        assertTrue(AuraPrompt.system(AiIdentityConfig(), savePicture = true).contains("The library has folders"))
    }
}
