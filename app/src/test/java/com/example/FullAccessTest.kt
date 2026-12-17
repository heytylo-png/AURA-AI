package com.example

import com.example.ai.AuraPrompt
import com.example.ai.CloudMilestone
import com.example.ai.CloudProjectSummary
import com.example.ai.CloudProjects
import com.example.data.model.ActionType
import com.example.data.model.AiIdentityConfig
import com.example.data.model.FullAccess
import com.example.data.model.MilestoneEntity
import com.example.data.model.ProjectEntity
import com.example.data.model.TodoEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullAccessTest {

    @Test fun `removals and drafts still ask, everything else applies straight away`() {
        listOf(ActionType.DELETE_PICTURE, ActionType.DELETE_MEMORY, ActionType.DELETE_PROGRAM, ActionType.PROPOSE_UPGRADE, ActionType.GENERATE_SUMMARY)
            .forEach { assertFalse(it.name, FullAccess.appliesWithoutCard(it)) }
        listOf(ActionType.CREATE_TODO, ActionType.EDIT_TODO, ActionType.COMPLETE_TODO, ActionType.CREATE_PROJECT, ActionType.ADD_MILESTONE,
            ActionType.SAVE_MEMORY, ActionType.EDIT_MEMORY, ActionType.SAVE_PICTURE, ActionType.MOVE_PICTURE, ActionType.ADD_NOTEBOOK_ENTRY)
            .forEach { assertTrue(it.name, FullAccess.appliesWithoutCard(it)) }
    }

    @Test fun `the project overview lists every project by id with its milestones and open to-do count`() {
        val projects = listOf(ProjectEntity(id = 7, title = "Rig", description = ""), ProjectEntity(id = 3, title = "Apartment", description = "secret notes"))
        val milestones = listOf(
            MilestoneEntity(id = 11, projectId = 3, title = "Shell", isCompleted = true),
            MilestoneEntity(id = 12, projectId = 3, title = "Furniture"),
            MilestoneEntity(id = 20, projectId = 7, title = "Expressions")
        )
        val todos = listOf(
            TodoEntity(id = 1, title = "a", projectId = 3), TodoEntity(id = 2, title = "b", projectId = 3, done = true),
            TodoEntity(id = 4, title = "c", projectId = 7)
        )
        val overview = CloudProjects.overview(projects, milestones, todos)
        // Ordered by id, so the cached prompt doesn't change when nothing else does.
        assertEquals(listOf(3L, 7L), overview.map { it.id })
        assertEquals(1, overview[0].openTodos)
        assertEquals(listOf(CloudMilestone(11, "Shell", true), CloudMilestone(12, "Furniture", false)), overview[0].milestones)

        val many = (1..20).map { MilestoneEntity(id = it.toLong(), projectId = 3, title = "m$it") }
        val capped = CloudProjects.overview(projects.take(0) + projects[1], many, emptyList()).single()
        assertEquals(CloudProjects.MAX_OVERVIEW_MILESTONES, capped.milestones.size)
        assertEquals(20 - CloudProjects.MAX_OVERVIEW_MILESTONES, capped.milestonesLeftOut)
    }

    @Test fun `with full access the prompt lists all projects and says changes apply without a card except removals`() {
        val all = listOf(CloudProjectSummary(3, "Apartment", "Planning", 2, listOf(CloudMilestone(11, "Shell", true))))
        val prompt = AuraPrompt.system(AiIdentityConfig(), proposalsEnabled = true, allProjects = all, fullAccess = true)
        assertTrue(prompt, "[project id 3] \"Apartment\" (Planning, 2 open to-dos)" in prompt)
        assertTrue(prompt, "[milestone id 11] [x] Shell" in prompt)
        assertTrue(prompt, "you can see all of the user's projects" in prompt)
        assertTrue(prompt, "applied straight away, with no approval card" in prompt)
        assertTrue(prompt, "Removals (propose_delete_item and any other remove) still wait for the user's OK" in prompt)
        assertFalse(prompt, "you can't see their other projects" in prompt)
        assertFalse(prompt, "You cannot see their other memories, projects or tasks" in prompt)
    }

    @Test fun `without full access nothing changes`() {
        val prompt = AuraPrompt.system(AiIdentityConfig(), proposalsEnabled = true)
        assertFalse(prompt, "Full access" in prompt)
        assertFalse(prompt, "ALL THE USER'S PROJECTS" in prompt)
        assertTrue(prompt, "no project was shared with you" in prompt)
    }
}
