package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.actions.ActionExecutor
import com.example.actions.ActionResult
import com.example.ai.AuraPrompt
import com.example.ai.CloudProposals
import com.example.ai.CloudTodo
import com.example.ai.CloudTodos
import com.example.ai.ToolCall
import com.example.data.local.AppDatabase
import com.example.data.model.ActionStatus
import com.example.data.model.ActionType
import com.example.data.model.AiIdentityConfig
import com.example.data.model.TaskActionEntity
import com.example.data.model.TodoEntity
import com.example.data.model.TodoRules
import kotlinx.coroutines.runBlocking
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

/** Issue #78: Starai can propose finishing or changing an open to-do; nothing changes until approval. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TodoChangesTest {

    private lateinit var db: AppDatabase
    private lateinit var executor: ActionExecutor

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        executor = ActionExecutor(db, clock = { 5_000L })
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun todo(title: String = "Merge PR #74", due: Long? = 20_791, notes: String = "after CI"): TodoEntity {
        val id = db.todoDao().insert(TodoEntity(title = title, notes = notes, dueEpochDay = due, createdAt = 1L))
        return db.todoDao().getById(id)!!
    }

    private fun shared(vararg todos: TodoEntity) = CloudTodos.from(todos.toList())

    private fun propose(name: String, input: JSONObject, sharedTodos: List<CloudTodo>) =
        CloudProposals.toAction(ToolCall(name, input.toString()), emptyList(), now = 2L, sharedTodos = sharedTodos)

    private fun card(result: CloudProposals.Result) = (result as CloudProposals.Result.Card).action

    private fun complete(t: TodoEntity, title: String = t.title) =
        JSONObject().put("todo_id", t.id).put("todo_title", title).put("reason", "You said you merged it.")

    @Test fun `the shared to-do list carries ids, so Starai can point at one`() = runBlocking {
        val t = todo()
        val list = shared(t)
        assertEquals(t.id, list.single().id)
        val prompt = AuraPrompt.system(AiIdentityConfig(), proposalsEnabled = true, openTodos = list)
        assertTrue(prompt, prompt.contains("- [id ${t.id}] Merge PR #74 (due ${TodoRules.formatDue(20_791)})"))
        assertTrue(prompt.contains("propose_complete_todo"))
        assertTrue(prompt.contains("never say a to-do was finished or changed before the user approves"))
        // Without a shared list, Starai isn't offered these.
        assertFalse(AuraPrompt.system(AiIdentityConfig(), proposalsEnabled = true).contains("propose_complete_todo"))
    }

    @Test fun `finishing a to-do waits for approval, then marks it done`() = runBlocking {
        val t = todo()
        val action = card(propose("propose_complete_todo", complete(t), shared(t)))
        assertEquals(ActionType.COMPLETE_TODO, action.actionType)
        assertEquals("Merge PR #74", action.description)
        val id = db.taskActionDao().insertAction(action)
        assertFalse("nothing changes before approval", db.todoDao().getById(t.id)!!.done)

        assertEquals(ActionResult.Succeeded, executor.execute(id))
        val done = db.todoDao().getById(t.id)!!
        assertTrue(done.done)
        assertEquals(5_000L, done.doneAt)
        assertEquals(ActionStatus.APPROVED_EXECUTED, db.taskActionDao().getActionById(id)!!.status)
    }

    @Test fun `a change shows before and after, and approving applies only those fields`() = runBlocking {
        val t = todo()
        val input = JSONObject().put("todo_id", t.id).put("todo_title", "merge pr #74")
            .put("new_title", "Merge PR #77").put("new_due_date", "2026-12-06").put("reason", "You said it moved.")
        val action = card(propose("propose_edit_todo", input, shared(t)))
        assertEquals(ActionType.EDIT_TODO, action.actionType)
        assertEquals(
            listOf("Title: “Merge PR #74” → “Merge PR #77”", "Due date: 2026-12-04 → 2026-12-06"),
            CloudProposals.todoChanges(action)
        )
        val id = db.taskActionDao().insertAction(action)
        assertEquals(ActionResult.Succeeded, executor.execute(id))
        val changed = db.todoDao().getById(t.id)!!
        assertEquals("Merge PR #77", changed.title)
        assertEquals(TodoRules.parseDue("2026-12-06"), changed.dueEpochDay)
        assertEquals("after CI", changed.notes)
        assertFalse(changed.done)

        // Clearing a date and replacing notes, on another to-do.
        val other = todo(title = "Buy soil")
        val clear = card(propose("propose_edit_todo", JSONObject().put("todo_id", other.id).put("todo_title", "Buy soil")
            .put("clear_due_date", true).put("new_notes", "").put("reason", "r"), shared(other)))
        assertEquals(listOf("Due date: 2026-12-04 → none", "Notes: removed"), CloudProposals.todoChanges(clear))
        assertEquals(ActionResult.Succeeded, executor.execute(db.taskActionDao().insertAction(clear)))
        assertNull(db.todoDao().getById(other.id)!!.dueEpochDay)
        assertEquals("", db.todoDao().getById(other.id)!!.notes)
    }

    @Test fun `dismissing leaves the to-do untouched`() = runBlocking {
        val t = todo()
        val id = db.taskActionDao().insertAction(card(propose("propose_complete_todo", complete(t), shared(t))))
        assertEquals(1, db.taskActionDao().dismissIfProposed(id))
        assertEquals(ActionResult.NotPending, executor.execute(id))
        assertEquals(t, db.todoDao().getById(t.id))
    }

    @Test fun `a missing, finished, deleted or renamed to-do fails with a reason and nothing changes`() = runBlocking {
        suspend fun approveAfter(change: suspend (TodoEntity) -> Unit): Pair<ActionResult, TaskActionEntity?> {
            val t = todo()
            val id = db.taskActionDao().insertAction(card(propose("propose_complete_todo", complete(t), shared(t))))
            change(t)
            return executor.execute(id) to db.taskActionDao().getActionById(id)
        }
        // Removed for good: first to Recently deleted, then deleted forever (the only way the app removes one).
        val gone = approveAfter { db.todoDao().update(it.copy(deletedAt = 3L)); db.todoDao().deleteForever(it.id) }
        assertTrue((gone.first as ActionResult.Failed).reason.contains("no longer exists"))
        assertEquals(ActionStatus.FAILED, gone.second!!.status)

        val finished = approveAfter { db.todoDao().update(it.copy(done = true, doneAt = 3L)) }
        assertTrue((finished.first as ActionResult.Failed).reason.contains("already finished or deleted"))

        val deleted = approveAfter { db.todoDao().update(it.copy(deletedAt = 3L)) }
        assertTrue((deleted.first as ActionResult.Failed).reason.contains("already finished or deleted"))

        lateinit var renamedTodo: TodoEntity
        val renamed = approveAfter { renamedTodo = it.copy(title = "Something else"); db.todoDao().update(renamedTodo) }
        assertTrue((renamed.first as ActionResult.Failed).reason.contains("changed since"))
        assertEquals(renamedTodo, db.todoDao().getById(renamedTodo.id))
        assertFalse(db.todoDao().getById(renamedTodo.id)!!.done)
    }

    @Test fun `proposals for to-dos Starai wasn't shown, or that don't add up, never become cards`() = runBlocking {
        val t = todo()
        val other = todo(title = "Buy soil")
        fun dropped(name: String, input: JSONObject, list: List<CloudTodo> = shared(t)) =
            propose(name, input, list) as? CloudProposals.Result.Dropped
        assertNotNull("id not in the shared list", dropped("propose_complete_todo", complete(other)))
        assertNotNull("nothing shared", dropped("propose_complete_todo", complete(t), emptyList()))
        assertNotNull("id and title don't match", dropped("propose_complete_todo", complete(t, title = "Buy soil")))
        assertNotNull("no id", dropped("propose_complete_todo", JSONObject().put("todo_title", t.title).put("reason", "r")))
        val edit = JSONObject().put("todo_id", t.id).put("todo_title", t.title).put("reason", "r")
        assertNotNull("no change", dropped("propose_edit_todo", JSONObject(edit.toString())))
        assertNotNull("bad date", dropped("propose_edit_todo", JSONObject(edit.toString()).put("new_due_date", "2026-02-30")))
        assertNotNull("set and clear", dropped("propose_edit_todo", JSONObject(edit.toString()).put("new_due_date", "2026-12-06").put("clear_due_date", true)))
        assertNotNull("empty title", dropped("propose_edit_todo", JSONObject(edit.toString()).put("new_title", " ")))
        assertNotNull("notes too long", dropped("propose_edit_todo", JSONObject(edit.toString()).put("new_notes", "n".repeat(TodoRules.MAX_NOTES + 1))))
        assertTrue(ActionExecutor.isSupported(ActionType.COMPLETE_TODO) && ActionExecutor.isSupported(ActionType.EDIT_TODO))
    }
}
