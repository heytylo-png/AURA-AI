package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.actions.ActionExecutor
import com.example.actions.ActionResult
import com.example.ai.CloudHistory
import com.example.ai.CloudProjects
import com.example.ai.CloudProposals
import com.example.ai.ToolCall
import com.example.data.local.AppDatabase
import com.example.data.model.ActionType
import com.example.data.model.FullAccess
import com.example.data.model.ItemRemoval
import com.example.data.model.MilestoneEntity
import com.example.data.model.ProgramEntity
import com.example.data.model.ProjectArtifactEntity
import com.example.data.model.ProjectEntity
import com.example.data.model.TodoEntity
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

/** Issue #103: Starai can propose renaming or removing projects and milestones she was shown by id. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProjectChangesTest {

    private lateinit var db: AppDatabase
    private lateinit var executor: ActionExecutor
    private var now = 5_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        executor = ActionExecutor(db, clock = { now })
    }

    @After
    fun tearDown() {
        db.close()
    }

    private val projects get() = db.projectDao()

    /** A project with two milestones, a note, a to-do and a program. Returns (project id, first milestone id). */
    private suspend fun seed(): Pair<Long, Long> {
        val id = projects.insertProject(ProjectEntity(title = "Starai rig", description = "Puppet work", createdAt = 1L))
        val m1 = projects.insertMilestone(MilestoneEntity(projectId = id, title = "Mouth shapes"))
        projects.insertMilestone(MilestoneEntity(projectId = id, title = "Blink timing", isCompleted = true))
        projects.insertArtifact(ProjectArtifactEntity(projectId = id, title = "Rig notes", content = "Use 12 visemes", createdAt = 2L))
        db.todoDao().insert(TodoEntity(title = "Export layers", projectId = id, createdAt = 1L))
        db.programDao().insert(ProgramEntity(title = "Viseme tester", html = "<p>hi</p>", projectId = id, createdAt = 1L, updatedAt = 1L))
        return id to m1
    }

    private suspend fun shown() = CloudProjects.overview(
        projects.getAllProjectsSnapshot(),
        projects.getAllProjectsSnapshot().flatMap { projects.getMilestonesForProjectList(it.id) },
        db.todoDao().getOpen()
    )

    private suspend fun card(tool: String, input: JSONObject): CloudProposals.Result =
        CloudProposals.toAction(ToolCall(tool, input.put("reason", "asked").toString()), projects.getAllProjectsSnapshot(), now = now, shownProjects = shown())

    private suspend fun approve(result: CloudProposals.Result): Pair<Long, ActionResult> {
        val action = (result as CloudProposals.Result.Card).action
        val id = db.taskActionDao().insertAction(action)
        return id to executor.execute(id)
    }

    @Test fun renamesAProjectAndItsDescriptionWithABeforeAndAfter() = runBlocking {
        val (id, _) = seed()
        val result = card("propose_edit_project", JSONObject().put("project_id", id).put("project_title", "starai rig")
            .put("new_title", "Starai puppet").put("new_description", "Live2D-style rig"))
        val action = (result as CloudProposals.Result.Card).action
        assertEquals(ActionType.EDIT_PROJECT, action.actionType)
        assertEquals(
            listOf("Name: “Starai rig” → “Starai puppet”", "Description: “Puppet work” → “Live2D-style rig”"),
            CloudProposals.itemChanges(action)
        )
        assertTrue(FullAccess.appliesWithoutCard(ActionType.EDIT_PROJECT))
        assertEquals(ActionResult.Succeeded, approve(result).second)
        val after = projects.getProjectById(id)!!
        assertEquals("Starai puppet", after.title)
        assertEquals("Live2D-style rig", after.description)
        assertEquals(2, projects.getMilestonesForProjectList(id).size)
    }

    @Test fun renamesAMilestoneAndRefusesOneRenamedMeanwhile() = runBlocking {
        val (id, m1) = seed()
        val result = card("propose_edit_milestone", JSONObject().put("milestone_id", m1).put("milestone_title", "Mouth shapes").put("new_title", "Visemes"))
        val action = (result as CloudProposals.Result.Card).action
        assertEquals(listOf("In “Starai rig”", "Name: “Mouth shapes” → “Visemes”"), CloudProposals.itemChanges(action))
        assertEquals(id, action.associatedProjectId)

        // The user renames it themselves before approving: nothing changes.
        projects.updateMilestone(projects.getMilestoneById(m1)!!.copy(title = "Lip sync"))
        val (_, stale) = approve(result)
        assertTrue(stale is ActionResult.Failed)
        assertEquals("Lip sync", projects.getMilestoneById(m1)!!.title)

        val fresh = card("propose_edit_milestone", JSONObject().put("milestone_id", m1).put("milestone_title", "Lip sync").put("new_title", "Visemes"))
        assertEquals(ActionResult.Succeeded, approve(fresh).second)
        assertEquals("Visemes", projects.getMilestoneById(m1)!!.title)
    }

    @Test fun onlyListedProjectsAndMilestonesWithMatchingNamesBecomeCards() = runBlocking {
        val (id, m1) = seed()
        fun dropped(r: CloudProposals.Result) = assertTrue(r.toString(), r is CloudProposals.Result.Dropped)
        dropped(card("propose_edit_project", JSONObject().put("project_id", id).put("project_title", "Other").put("new_title", "X")))
        dropped(card("propose_edit_project", JSONObject().put("project_id", 999).put("project_title", "Starai rig").put("new_title", "X")))
        dropped(card("propose_edit_project", JSONObject().put("project_id", id).put("project_title", "Starai rig")))
        dropped(card("propose_edit_project", JSONObject().put("project_id", id).put("project_title", "Starai rig").put("new_title", "x".repeat(81))))
        dropped(card("propose_edit_milestone", JSONObject().put("milestone_id", m1).put("milestone_title", "Blink timing").put("new_title", "X")))
        dropped(card("propose_delete_item", JSONObject().put("kind", "project").put("item_id", id).put("item_name", "Starai")))
        dropped(card("propose_delete_item", JSONObject().put("kind", "milestone").put("item_id", m1).put("item_name", "Blink timing")))
        // Without Full access no project list is sent, so nothing can be targeted.
        val noList = CloudProposals.toAction(
            ToolCall("propose_edit_project", JSONObject().put("project_id", id).put("project_title", "Starai rig").put("new_title", "X").put("reason", "r").toString()),
            projects.getAllProjectsSnapshot()
        )
        dropped(noList)
    }

    @Test fun removedProjectComesBackWithEverythingOnUndo() = runBlocking {
        val (id, _) = seed()
        val result = card("propose_delete_item", JSONObject().put("kind", "project").put("item_id", id).put("item_name", "Starai rig"))
        val action = (result as CloudProposals.Result.Card).action
        assertEquals(ActionType.DELETE_PROJECT, action.actionType)
        assertFalse(FullAccess.appliesWithoutCard(ActionType.DELETE_PROJECT))
        assertTrue(CloudProposals.removalWarning(action)!!.contains("to-dos and programs stay"))

        val (actionId, removed) = approve(result)
        assertEquals(ActionResult.Succeeded, removed)
        assertNull(projects.getProjectById(id))
        assertTrue(projects.getMilestonesForProjectList(id).isEmpty())
        assertTrue(projects.getArtifactsForProjectList(id).isEmpty())
        assertNull(db.todoDao().getOpen().single().projectId)
        assertTrue(db.programDao().idsInProject(id).isEmpty())
        var card = db.taskActionDao().getActionById(actionId)!!
        assertEquals(id, ItemRemoval.pendingProject(card, now))
        assertTrue(CloudHistory.outcomeNote(card).contains("approved it and it was removed"))

        now += 10_000
        assertEquals(ActionResult.Succeeded, executor.undoRemoval(actionId))
        val back = projects.getProjectById(id)!!
        assertEquals("Starai rig", back.title)
        assertEquals(listOf("Mouth shapes", "Blink timing"), projects.getMilestonesForProjectList(id).sortedBy { it.id }.map { it.title })
        assertTrue(projects.getMilestonesForProjectList(id).single { it.title == "Blink timing" }.isCompleted)
        assertEquals("Use 12 visemes", projects.getArtifactsForProjectList(id).single().content)
        assertEquals(id, db.todoDao().getOpen().single().projectId)
        assertEquals(1, db.programDao().idsInProject(id).size)
        card = db.taskActionDao().getActionById(actionId)!!
        assertNull(ItemRemoval.pendingProject(card, now))
        assertTrue(CloudHistory.outcomeNote(card).contains("then undid it"))
    }

    @Test fun undoNeverOverwritesAProjectThatTookItsPlace() = runBlocking {
        val (id, _) = seed()
        val (actionId, _) = approve(card("propose_delete_item", JSONObject().put("kind", "project").put("item_id", id).put("item_name", "Starai rig")))
        projects.insertProject(ProjectEntity(id = id, title = "Something new", description = ""))
        assertTrue(executor.undoRemoval(actionId) is ActionResult.Failed)
        assertEquals("Something new", projects.getProjectById(id)!!.title)
    }

    @Test fun removedMilestoneComesBackOnlyWhileItsProjectExists() = runBlocking {
        val (id, m1) = seed()
        val result = card("propose_delete_item", JSONObject().put("kind", "milestone").put("item_id", m1).put("item_name", "mouth shapes"))
        val action = (result as CloudProposals.Result.Card).action
        assertEquals(listOf("In “Starai rig”"), CloudProposals.itemChanges(action))
        val (actionId, removed) = approve(result)
        assertEquals(ActionResult.Succeeded, removed)
        assertNull(projects.getMilestoneById(m1))
        assertEquals(ActionResult.Succeeded, executor.undoRemoval(actionId))
        assertEquals("Mouth shapes", projects.getMilestoneById(m1)!!.title)

        val (second, _) = approve(card("propose_delete_item", JSONObject().put("kind", "milestone").put("item_id", m1).put("item_name", "Mouth shapes")))
        projects.deleteProjectById(id)
        assertTrue(executor.undoRemoval(second) is ActionResult.Failed)
        assertNotNull(db.taskActionDao().getActionById(second))
    }
}
