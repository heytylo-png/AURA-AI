package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.SectionPrefs
import com.example.data.local.folderIdFor
import com.example.data.local.isCollapsed
import com.example.data.model.FolderKind
import com.example.data.model.ItemFolderEntity
import com.example.data.model.ItemFolders
import com.example.data.model.LibraryFolders
import com.example.data.model.ProjectEntity
import com.example.data.model.Sections
import com.example.data.model.TodoEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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

/** Folders for to-dos and projects, and remembered open or closed sections. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ItemFoldersTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db = AppDatabase.createInMemory(app)
    private val folders = db.itemFolderDao()

    @After fun close() = db.close()

    @Test fun foldersAreMadeOncePerKindIgnoringCase() = runBlocking {
        val work = folders.folderIdFor(FolderKind.TODO, "SKYJINN")!!
        assertEquals(work, folders.folderIdFor(FolderKind.TODO, "  skyjinn "))
        assertNull(folders.folderIdFor(FolderKind.TODO, "  "))
        // To-dos and projects have their own folders, so the same name can be used for both.
        val projectFolder = folders.folderIdFor(FolderKind.PROJECT, "Skyjinn")!!
        assertTrue(projectFolder != work)
        assertEquals(listOf("SKYJINN"), folders.get(FolderKind.TODO).map { it.name })
        assertEquals(listOf("Skyjinn"), folders.observe(FolderKind.PROJECT).first().map { it.name })
    }

    @Test fun namesFollowTheLibraryRules() {
        val existing = listOf(ItemFolderEntity(id = 1, kind = FolderKind.TODO, name = "Home"))
        assertNotNull(ItemFolders.problem("home", existing))
        assertNull(ItemFolders.problem("home", existing, exceptId = 1))
        assertNotNull(ItemFolders.problem("Unsorted", existing))
        assertNotNull(ItemFolders.problem("x".repeat(LibraryFolders.MAX_NAME + 1), existing))
        assertNull(ItemFolders.problem("Work", existing))
    }

    @Test fun movingAndRenamingWork() = runBlocking {
        val todo = db.todoDao().insert(TodoEntity(title = "Buy milk"))
        val project = db.projectDao().insertProject(ProjectEntity(title = "Garden", description = "", category = "Home"))
        val a = folders.folderIdFor(FolderKind.TODO, "Errands")!!
        folders.moveTodo(todo, a)
        assertEquals(a, db.todoDao().getById(todo)!!.folderId)
        folders.moveTodo(todo, null)
        assertNull(db.todoDao().getById(todo)!!.folderId)

        val p = folders.folderIdFor(FolderKind.PROJECT, "Home")!!
        folders.moveProject(project, p)
        assertEquals(p, db.projectDao().getProjectById(project)!!.folderId)
        folders.rename(p, "House")
        assertEquals(listOf("House"), folders.get(FolderKind.PROJECT).map { it.name })
    }

    @Test fun deletingAFolderNeverDeletesWhatIsInIt() = runBlocking {
        val todoFolder = folders.folderIdFor(FolderKind.TODO, "Errands")!!
        val projectFolder = folders.folderIdFor(FolderKind.PROJECT, "Errands")!!
        val open = db.todoDao().insert(TodoEntity(title = "Buy milk", folderId = todoFolder))
        val done = db.todoDao().insert(TodoEntity(title = "Post letter", done = true, folderId = todoFolder))
        val binned = db.todoDao().insert(TodoEntity(title = "Old", deletedAt = 1L, folderId = todoFolder))
        val project = db.projectDao().insertProject(ProjectEntity(title = "Garden", description = "", category = "Home", folderId = projectFolder))

        folders.delete(folders.get(FolderKind.TODO).single())
        assertTrue(folders.get(FolderKind.TODO).isEmpty())
        listOf(open, done, binned).forEach { assertNull(db.todoDao().getById(it)!!.folderId) }
        // The project folder with the same name is untouched.
        assertEquals(projectFolder, db.projectDao().getProjectById(project)!!.folderId)

        folders.delete(folders.get(FolderKind.PROJECT).single())
        assertNotNull(db.projectDao().getProjectById(project))
        assertNull(db.projectDao().getProjectById(project)!!.folderId)
    }

    @Test fun groupsAreFoldersAToZThenUnsorted() {
        val b = ItemFolderEntity(id = 1, kind = FolderKind.TODO, name = "b work")
        val a = ItemFolderEntity(id = 2, kind = FolderKind.TODO, name = "A home")
        val todos = listOf(
            TodoEntity(id = 1, title = "one", folderId = 1),
            TodoEntity(id = 2, title = "two"),
            TodoEntity(id = 3, title = "three", folderId = 99)
        )
        // No folders: one group, no header (looks as before).
        val flat = ItemFolders.group(todos, emptyList()) { it.folderId }.single()
        assertNull(flat.folder)
        assertEquals(3, flat.items.size)
        val groups = ItemFolders.group(todos, listOf(b, a)) { it.folderId }
        assertEquals(listOf("A home", "b work", LibraryFolders.UNSORTED), groups.map { it.name })
        assertTrue(groups.first().items.isEmpty())
        assertEquals(listOf(2L, 3L), groups.last().items.map { it.id })
        // Everything filed away: no empty Unsorted group.
        assertEquals(2, ItemFolders.group(todos.take(1), listOf(a, b)) { it.folderId }.size)
        assertEquals("todo-folder-1", groups[1].key(FolderKind.TODO))
        assertEquals("project-folder-unsorted", groups.last().key(FolderKind.PROJECT))
    }

    @Test fun sectionStateIsRememberedWithSensibleDefaults() {
        val prefs = SectionPrefs(app)
        // Done and Recently deleted start closed; the rest start open.
        assertTrue(prefs.isCollapsed(Sections.TODOS_DONE))
        assertTrue(prefs.isCollapsed(Sections.TODOS_DELETED))
        assertFalse(prefs.isCollapsed(Sections.TODOS))
        assertFalse(prefs.isCollapsed(Sections.projectTodos(5)))

        prefs.toggle(Sections.TODOS)
        prefs.toggle(Sections.TODOS_DONE)
        prefs.set(Sections.folder(FolderKind.TODO, 3), true)
        // A fresh instance (the app restarted) reads the same.
        val again = SectionPrefs(app)
        assertTrue(again.isCollapsed(Sections.TODOS))
        assertFalse(again.isCollapsed(Sections.TODOS_DONE))
        assertTrue(again.collapsed.value.isCollapsed("todo-folder-3"))

        again.forget("todo-folder-3")
        assertFalse(SectionPrefs(app).isCollapsed("todo-folder-3"))
    }
}
