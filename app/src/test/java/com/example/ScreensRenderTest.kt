package com.example

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertTextEquals
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.AiModelUsed
import com.example.data.model.ChatMessageEntity
import com.example.data.model.ChatSessionEntity
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryEntity
import com.example.data.model.MilestoneEntity
import com.example.data.model.ProjectEntity
import com.example.data.model.Sender
import com.example.data.model.TodoEntity
import com.example.ui.MainScreen
import com.example.ui.theme.AuraTheme
import com.example.viewmodel.AuraViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Draws every main screen with some realistic data, on a phone-sized display, the way the app
 * would. A screen that crashes while being laid out or drawn fails the test. Each screen is also
 * saved as a picture under app/build/reports/screenshots/ (CI keeps them with every run), so a
 * change can be looked at without installing it.
 *
 * It does not compare against saved pictures: it catches screens that break, not ones that
 * merely look different.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensRenderTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    // Let database reads started by the last screen shown (e.g. Chat after a drive ends) finish before
    // the database is closed, the same way the apartment tests do; closing under them failed on main.
    @After fun close() {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 1_000) {
            Thread.sleep(20)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        rule.waitForIdle()
        AppDatabase.closeDatabase()
    }

    private val screens = listOf(
        com.example.ui.AuraTabs.STAR to "star",
        com.example.ui.AuraTabs.CHAT to "chat",
        com.example.ui.AuraTabs.PROJECTS to "projects",
        com.example.ui.AuraTabs.TASKS to "tasks",
        com.example.ui.AuraTabs.MEMORY to "memory",
        com.example.ui.AuraTabs.DASHBOARD to "dashboard",
        com.example.ui.AuraTabs.MORE to "more",
        com.example.ui.AuraTabs.CLOSET to "closet"
    )

    private fun seed(app: Application) = runBlocking {
        val db = AppDatabase.getInstance(app)
        db.memoryDao().insertMemory(MemoryEntity(content = "Likes green tea", category = MemoryCategory.PREFERENCE))
        db.todoDao().insert(TodoEntity(title = "Pay rent", dueEpochDay = 20_500))
        db.todoDao().insert(TodoEntity(title = "Order seeds"))
        val project = db.projectDao().insertProject(ProjectEntity(title = "Garden", description = "Raised beds for spring", category = "General"))
        db.projectDao().insertMilestone(MilestoneEntity(projectId = project, title = "Buy soil", isCompleted = true))
        db.projectDao().insertMilestone(MilestoneEntity(projectId = project, title = "Build beds", isCompleted = false))
        val chat = db.chatSessionDao().insertSession(ChatSessionEntity(title = "Planting"))
        db.chatMessageDao().insertMessage(ChatMessageEntity(sender = Sender.USER, text = "What should I plant first?", sessionId = chat))
        db.chatMessageDao().insertMessage(
            ChatMessageEntity(
                sender = Sender.AI, text = "Start with **peas** and lettuce:\n\n- hardy\n- quick",
                modelUsed = AiModelUsed.CLOUD, sessionId = chat
            )
        )
    }

    private fun capture(name: String) {
        rule.waitForIdle()
        lateinit var picture: Bitmap
        rule.runOnUiThread {
            val view = rule.activity.window.decorView
            picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(picture))
        }
        val dir = File("build/reports/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }

        // Something was really drawn: a blank or single-colour picture means the screen didn't render.
        val colours = hashSetOf<Int>()
        var y = 0
        while (y < picture.height) {
            var x = 0
            while (x < picture.width) { colours += picture.getPixel(x, y); x += 7 }
            y += 7
        }
        assertTrue("$name drew only ${colours.size} colours", colours.size > 20)
    }

    @Test fun groupStickerSheetIsOptionalAndReplayNeverSends() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pack = com.example.ui.screens.StickerPack(app)
        val thread = com.example.ui.screens.GroupThread(app)
        val sample = File(app.cacheDir, "synthetic-group-art.png")
        val uri = android.net.Uri.fromFile(sample)
        runBlocking { pack.remove() }
        thread.clear()
        thread.members(listOf("Star", "Nova", "Grok"))
        try {
            // The real sheet is not present in source, test resources, screenshots or APK.
            val bitmap = Bitmap.createBitmap(1254,1254,Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = android.graphics.Paint()
            val colors = intArrayOf(0xFF8E63BF.toInt(),0xFFD2943A.toInt(),0xFFD26683.toInt())
            for (i in 0..8) {
                val x = 209f + i%3 * 418
                val y = 203f + i/3 * 418
                paint.color = colors[i%3]
                canvas.drawCircle(x,y,123f,paint)
                paint.color = android.graphics.Color.WHITE
                canvas.drawCircle(x-37f,y,15f,paint)
                canvas.drawCircle(x+37f,y,15f,paint)
            }
            sample.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
            runBlocking { pack.importPng(uri) }
            assertTrue(pack.enabled)
            sample.writeText("not artwork")
            assertTrue(runCatching { runBlocking { pack.importPng(uri) } }.isFailure)
            assertEquals(1254,runBlocking { pack.load() }?.width)
            val lines = listOf(
                com.example.ui.screens.RoomLine("Nova","Ready? *high five*",sentAt = 103L),
                com.example.ui.screens.RoomLine("Star","Right here! *high five*",sentAt = 104L))
            thread.save(lines)
            val model = AuraViewModel(app)
            rule.setContent { AuraTheme(darkTheme = true) { com.example.ui.screens.GroupChat(model) {} } }
            rule.waitUntil(timeoutMillis = 8000) {
                rule.onAllNodesWithTag("duet_shortcut").fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText("Right here!").assertExists()
            rule.onNodeWithTag("duet_104", useUnmergedTree = true).performClick()
            rule.waitForIdle()
            capture("group_duets")
            rule.onNodeWithTag("duet_shortcut").performClick()
            rule.onNodeWithTag("duet_next").performScrollTo().performClick()
            rule.onNodeWithTag("duet_try").performScrollTo().performClick()
            rule.waitForIdle()
            assertEquals(lines,thread.read())
            rule.onNodeWithTag("group_options").performClick()
            rule.onNodeWithTag("duet_settings").performScrollTo().performClick()
            rule.onNodeWithTag("duet_switch").performScrollTo().performClick()
            rule.onNodeWithText("Done").performClick()
            rule.waitForIdle()
            assertFalse(pack.enabled)
            rule.onNodeWithText(lines.last().words).assertExists()
            assertEquals(lines,thread.read())
        } finally {
            runBlocking { pack.remove() }
            thread.clear()
            sample.delete()
        }
    }

    @Test fun groupReactionsPreserveOtherPeopleWhenChangedAndRemoved() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val thread = com.example.ui.screens.GroupThread(app)
        thread.clear()
        thread.members(listOf("Star", "Nova", "Grok"))
        val sent = 1800000000000L
        val last = com.example.ui.screens.RoomLine("Grok", "The dog has a better parking record.",
            sentAt = sent, memberReactions = mapOf("Nova" to "💜", "Star" to "🙄"))
        val messages = listOf(
            com.example.ui.screens.RoomLine("User", "Who left the car in the garden?", sentAt = sent - 90000),
            com.example.ui.screens.RoomLine("Star", "In my defense, the gate was open.", sentAt = sent - 60000),
            com.example.ui.screens.RoomLine("Nova", "The gate is on the other side 😂", sentAt = sent - 30000),
            last)
        thread.save(messages)
        assertEquals(messages, thread.read())
        val model = AuraViewModel(app)
        rule.setContent { AuraTheme(darkTheme = true) { com.example.ui.screens.GroupChat(model) {} } }
        fun react(emoji: String) {
            rule.onNodeWithText(last.words).performClick()
            rule.onNodeWithTag("react_$emoji").performScrollTo().performClick()
            rule.waitForIdle()
            assertEquals(messages.size, thread.read().size)
            assertEquals(last.copy(reaction = thread.read().last().reaction), thread.read().last())
        }
        react("💜")
        assertEquals("💜", thread.read().last().reaction)
        rule.onNodeWithText("💜 You · Nova").assertExists()
        capture("group_reactions")
        react("😂")
        assertEquals("😂", thread.read().last().reaction)
        react("😂")
        assertEquals(messages, thread.read())
        thread.clear()
    }

    @Test fun groupRoomOpensFromStarAndRestoresOnlyGroupMessages() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val thread = com.example.ui.screens.GroupThread(app)
        thread.clear()
        thread.members(listOf("Star", "Nova", "Claude"))
        thread.note("Claude", "old guest")
        assertEquals(listOf("Star", "Nova"), thread.readMembers())
        assertEquals("", thread.note("Grok"))
        thread.save(listOf(com.example.ui.screens.RoomLine("Claude", "Old reply")))
        assertEquals("Claude", thread.read().single().speaker)
        thread.clear()
        val model = AuraViewModel(app)
        rule.setContent { AuraTheme(darkTheme = true) { MainScreen(viewModel = model) } }
        rule.runOnUiThread { model.setSelectedTab(com.example.ui.AuraTabs.STAR) }
        rule.onNodeWithTag("star_group_chat").performClick()
        rule.onNodeWithTag("group_room").assertExists()
        capture("group_empty")
        rule.onNodeWithTag("group_back").performClick()
        assertFalse(thread.shareTiming)
        thread.leftAt(1000L)
        assertEquals("5m", thread.returnGap(301000L))
        assertNull(thread.returnGap(301000L))
        val sent = 1800000000000L
        val messages = listOf(
            com.example.ui.screens.RoomLine("User", "Who moved the music box?", sentAt = sent - 86400000L),
            com.example.ui.screens.RoomLine("Star", "Nova. Obviously.", sentAt = sent),
            com.example.ui.screens.RoomLine("Nova", "I moved it six inches.", sentAt = sent + 60000L),
            com.example.ui.screens.RoomLine("Star", "Six inches from where I put it.", sentAt = sent + 120000L)
        )
        app.getSharedPreferences("group_chat_v1", android.content.Context.MODE_PRIVATE).edit()
            .putString("messages", """[["Star","Earlier chat"]]""").apply()
        assertEquals("Earlier chat", thread.read().single().words)
        thread.save(messages)
        assertEquals(messages, thread.read())
        rule.onNodeWithTag("star_group_chat").performClick()
        rule.onNodeWithText("Nova. Obviously.").performClick()
        rule.onNodeWithText("😂").performClick()
        assertEquals("😂", thread.read()[1].reaction)
        rule.onNodeWithTag("group_members").performClick()
        rule.onNodeWithTag("include_Grok").performClick()
        rule.onNodeWithText("Done").performClick()
        assertTrue("Grok" in thread.readMembers())
        rule.onNodeWithText("I moved it six inches.").performClick()
        rule.onNodeWithText("Reply to this message").performClick()
        rule.onNodeWithContentDescription("Cancel reply").performClick()
        rule.onNodeWithText("I moved it six inches.").performClick()
        rule.onNodeWithText("Revisit later").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(thread.read()[2].revisit)
        assertEquals(sent, thread.read()[1].sentAt)
        capture("group_timing")
        rule.onNodeWithTag("revisit_2").performClick()
        rule.waitForIdle()
        assertEquals(4, thread.read().size)
        thread.note("Star", "A note for Star")
        assertTrue(thread.note("Nova").isBlank())
        capture("group_chat")
        rule.onNodeWithTag("group_options").performClick()
        rule.onNodeWithTag("edit_group_name").performScrollTo().performClick()
        rule.onNodeWithTag("group_nickname").performSemanticsAction(SemanticsActions.SetText) {
            it(AnnotatedString("Alex"))
        }
        capture("group_name")
        rule.onNodeWithText("Save name").performClick()
        rule.waitForIdle()
        assertEquals("Alex", thread.nickname)
        rule.onNodeWithText("Done").performClick()
        rule.onNodeWithTag("group_options").performClick()
        rule.onNodeWithTag("open_floor").performScrollTo().performClick()
        rule.waitForIdle()
        assertFalse(thread.openFloor)
        rule.onNodeWithTag("open_floor").performClick()
        rule.waitForIdle()
        assertTrue(thread.openFloor)
        rule.onNodeWithTag("share_timing").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(thread.shareTiming)
        capture("group_settings")
        rule.onNodeWithTag("initiative_options").performScrollTo().performClick()
        rule.onNodeWithTag("initiative_switch").performClick()
        capture("initiative")
        rule.onNodeWithTag("background_switch").performClick()
        rule.waitForIdle()
        capture("background_initiative")
        rule.onNodeWithTag("background_switch").performClick()
        rule.onNodeWithTag("initiative_save").performClick()
        rule.waitForIdle()
        val auto = com.example.ui.screens.InitiativeStore(app)
        assertTrue(auto.read().enabled)
        assertFalse(auto.read().background)
        val savedInitiative = auto.read()
        auto.save(savedInitiative.copy(background = true, notifyReply = true))
        assertTrue(auto.read().background && auto.read().notifyReply)
        auto.save(auto.read().copy(enabled = false))
        assertFalse(auto.read().background || auto.read().notifyReply)
        auto.save(savedInitiative)
        rule.onNodeWithText("Done").performClick()
        rule.onNodeWithTag("initiative_status").assertExists()
        capture("initiative_status")
        rule.onNodeWithTag("initiative_status").performClick()
        rule.onNodeWithText("Cancel").performClick()
        val noon = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 12) }
        assertTrue(auto.reserve("Star", false, noon))
        val reopened = com.example.ui.screens.InitiativeStore(app)
        assertFalse(reopened.reserve("Nova", false, noon))
        reopened.userSpoke()
        assertTrue(reopened.reserve("Nova", false, noon))
        assertEquals(2, reopened.used(noon))
        noon.add(java.util.Calendar.DAY_OF_YEAR, 1)
        assertEquals(0, reopened.used(noon))
        val example = com.example.ui.screens.RoomLine("User", "I prefer warm colors for the Caldera artwork.")
        thread.consider(com.example.ui.screens.RoomLine("User", "We left off at the tower."), com.example.ui.screens.GroupMembers.all)
        repeat(2) { thread.consider(example, com.example.ui.screens.GroupMembers.all) }
        assertEquals(2, thread.suggestions().size)
        assertTrue(thread.memories("Star").isEmpty())
        rule.onNodeWithTag("group_memories").performScrollTo().performClick()
        rule.onNodeWithText("Alex: I prefer warm colors for the Caldera artwork.").assertExists()
        capture("group_suggestions")
        rule.onNodeWithText("Next draft").performScrollTo().performClick()
        rule.onNodeWithText("Alex: We left off at the tower.").assertExists()
        rule.onNodeWithText("Dismiss").performScrollTo().performClick()
        rule.onNodeWithText("Review").performScrollTo().performClick()
        rule.onNodeWithText("Save memory").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(thread.suggestions().isEmpty())
        assertTrue(thread.memories("Star").single().contains("Caldera"))
        assertTrue(thread.memories("Everyone").isEmpty())
        rule.onNodeWithText("Everyone").performScrollTo().performClick()
        rule.onNodeWithText("Add memory").performScrollTo().performClick()
        rule.onNodeWithTag("memory_text").performSemanticsAction(SemanticsActions.SetText) {
            it(AnnotatedString("Nova moved the music box six inches."))
        }
        rule.onNodeWithText("Save memory").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf("Nova moved the music box six inches."), com.example.ui.screens.GroupThread(app).memories("Everyone"))
        rule.onNodeWithText("Pause recall").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(thread.memories("Everyone").isEmpty())
        assertTrue(com.example.ui.screens.GroupThread(app).journal("Everyone").single().paused)
        rule.onNodeWithTag("journal_search").performSemanticsAction(SemanticsActions.SetText) {
            it(AnnotatedString("missing"))
        }
        rule.onNodeWithText("No matching memories.").assertExists()
        rule.onNodeWithTag("journal_search").performSemanticsAction(SemanticsActions.SetText) {
            it(AnnotatedString("music"))
        }
        rule.onNodeWithText("Resume recall").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, thread.memories("Everyone").size)
        capture("group_memories")
        rule.onNodeWithText("Edit").performScrollTo().performClick()
        rule.onNodeWithTag("memory_text").performSemanticsAction(SemanticsActions.SetText) {
            it(AnnotatedString("The music box is on the shelf."))
        }
        rule.onNodeWithText("Save memory").performScrollTo().performClick()
        rule.onNodeWithText("The music box is on the shelf.").assertExists()
        rule.onNodeWithText("Forget").performScrollTo().performClick()
        rule.onNodeWithText("Forget memory").performClick()
        rule.waitForIdle()
        assertTrue(thread.memories("Everyone").isEmpty())
        assertEquals("A note for Star", thread.note("Star"))
        thread.saveMemories("Nova", listOf("Shelf"))
        rule.onNodeWithText("Done").performClick()
        rule.onNodeWithText("Clear group history").performScrollTo().performClick()
        rule.onNodeWithText("Clear").performClick()
        rule.waitForIdle()
        assertTrue(thread.read().isEmpty())
        assertTrue(thread.note("Star").isEmpty())
        assertTrue(thread.memories("Nova").isEmpty())
        assertTrue(thread.memories("Star").isEmpty())
        assertTrue(thread.suggestions().isEmpty())
        assertFalse(auto.read().enabled)
    }

    @Test fun callVoiceControlsOpenWithoutRunningACloudTurn() {
        val model = AuraViewModel(ApplicationProvider.getApplicationContext<Application>())
        rule.setContent { AuraTheme(darkTheme = true) { com.example.ui.screens.GroupTalk(model) {} } }
        rule.onNodeWithTag("call_grok").performClick()
        rule.onNodeWithText("Star · Nova · Grok").assertExists()
        capture("group_call")
        rule.onNodeWithTag("call_voices").performScrollTo().performClick()
        rule.onNodeWithText("Group voices").assertExists()
        capture("group_voices")
        rule.onNodeWithText("Done").performClick()
        rule.onNodeWithTag("call_voices").assertExists()
    }

    @Test fun everyMainScreenDraws() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        seed(app)
        val viewModel = AuraViewModel(app)
        rule.setContent { AuraTheme(darkTheme = true) { MainScreen(viewModel = viewModel) } }

        screens.forEach { (tab, name) ->
            rule.runOnUiThread { viewModel.setSelectedTab(tab) }
            rule.onNodeWithTag("bottom_nav_bar").assertExists()
            if (name == "chat") rule.onNodeWithTag("start_drive_button").assertDoesNotExist()
            capture(name)
        }
        rule.runOnUiThread { viewModel.setShowSettings(true) }
        capture("settings")
    }

    @Test fun handsFreeTalkMutesAndSwitchesToPushToTalk() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        app.getSharedPreferences("aura_drive", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        seed(app)
        val viewModel = AuraViewModel(app)
        rule.setContent { AuraTheme(darkTheme = true) { MainScreen(viewModel = viewModel) } }
        rule.runOnUiThread { viewModel.startTalk() }
        rule.waitUntil(5_000) { viewModel.driveMode.value }
        rule.onNodeWithTag("talk_screen").assertExists()
        capture("talk")

        rule.onNodeWithTag("drive_mute").performClick()
        rule.waitForIdle()
        assertTrue(viewModel.driveMuted.value)
        rule.onNodeWithTag("drive_status").assertTextEquals("Muted")
        // Muting is remembered for later drives.
        assertTrue(app.getSharedPreferences("aura_drive", android.content.Context.MODE_PRIVATE).getBoolean("muted", false))
        capture("talk_muted")

        rule.runOnUiThread { viewModel.setDrivePushToTalk(true) }
        rule.waitForIdle()
        rule.onNodeWithTag("drive_push_to_talk").assertExists()
        rule.onNodeWithTag("drive_status").assertTextEquals("Hold to talk")

        rule.onNodeWithTag("end_drive").assertExists()
        // End the drive and wait for its summary work, so the database isn't closed under it.
        var ending: kotlinx.coroutines.Job? = null
        rule.runOnUiThread { ending = viewModel.endDrive() }
        // The summary reads the database on a background thread and finishes on the main thread, which
        // the test runs on: keep the main looper turning while real time passes (runBlocking would deadlock).
        val t0 = System.currentTimeMillis()
        while (ending?.isCompleted == false && System.currentTimeMillis() - t0 < 30_000) {
            Thread.sleep(20)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        assertTrue("end-of-drive work finished", ending?.isCompleted ?: true)
        rule.waitForIdle()
        assertTrue(!viewModel.driveMode.value)
        assertEquals(com.example.ui.AuraTabs.STAR, viewModel.selectedTab.value)
    }
}
