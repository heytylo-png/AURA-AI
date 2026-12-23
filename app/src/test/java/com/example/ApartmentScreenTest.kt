package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import com.example.apartment.ApartmentBlueprint
import com.example.apartment.ApartmentRules
import com.example.apartment.CameraState
import com.example.apartment.Pose
import androidx.test.core.app.ApplicationProvider
import com.example.apartment.ApartmentPrefs
import com.example.apartment.Station
import com.example.data.local.AppDatabase
import com.example.ui.MainScreen
import com.example.ui.theme.AuraTheme
import com.example.viewmodel.AuraViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Starai's apartment v0.1 shell on a 360dp-wide phone: it draws, taps look then open, and choices are kept. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ApartmentScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before fun freshPrefs() {
        app.getSharedPreferences(ApartmentPrefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun close() {
        // Leave the Dashboard showing and let database reads started by other tabs (e.g. Chat) finish
        // before the database is closed, so none of them runs into a closed database.
        rule.runOnUiThread { lastViewModel?.setSelectedTab(0) }
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 1_000) {
            Thread.sleep(20)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        rule.waitForIdle()
        AppDatabase.closeDatabase()
    }

    private var lastViewModel: AuraViewModel? = null

    private fun open(): AuraViewModel {
        val viewModel = AuraViewModel(app).also { lastViewModel = it }
        rule.setContent { AuraTheme(darkTheme = true) { MainScreen(viewModel = viewModel) } }
        rule.runOnUiThread { viewModel.setSelectedTab(com.example.ui.AuraTabs.DASHBOARD) }
        rule.waitForIdle()
        rule.onNodeWithTag("dashboard_apartment_card").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(6, viewModel.selectedTab.value)
        return viewModel
    }

    @Test fun `the Dashboard card opens the apartment, which draws the room, Starai and a Chat button`() {
        open()
        rule.onNodeWithTag("apartment_import").assertIsDisplayed()
        rule.onNodeWithTag("bottom_nav_bar").assertIsDisplayed()
        rule.onNodeWithTag("apartment_viewport").assertIsDisplayed()
        rule.onNodeWithTag("apartment_starai_marker").assertExists()
        rule.onNodeWithTag("apartment_state").assertTextEquals("Relaxing on the couch")
        rule.onNodeWithTag("apartment_overview_button").assertIsSelected()
        rule.onNodeWithTag("apartment_follow_button").assertIsNotSelected()
        rule.onNodeWithTag("apartment_starai_chip").assertDoesNotExist()
        for (s in Station.entries) rule.onNodeWithTag("apartment_hotspot_${s.id}").assertExists()
        // Test buttons are off unless switched on in Settings.
        rule.onNodeWithTag("apartment_test_controls").assertDoesNotExist()
        capture("apartment_overview")
    }

    @Test fun `dual preview selects Nova and keeps Star chat unchanged`() {
        val viewModel = open()
        rule.onNodeWithTag("apartment_dual_toggle").performScrollTo().performClick()
        rule.onNodeWithTag("apartment_character_nova").performScrollTo().performClick()
        rule.onNodeWithTag("apartment_character_nova").assertIsSelected()
        rule.onNodeWithTag("apartment_dual_move_easel").performScrollTo().performClick()
        rule.onNodeWithTag("apartment_dual_locations").assertTextEquals("Star: Couch  •  Nova: Easel")
        rule.onNodeWithTag("apartment_dual_test_route").performScrollTo().performClick()
        rule.onNodeWithTag("apartment_dual_receipts").assertTextEquals("Routing test receipts: 1")
        rule.onNodeWithTag("apartment_character_star").performScrollTo().performClick()
        rule.onNodeWithTag("apartment_dual_receipts").assertTextEquals("Routing test receipts: 0")
        rule.onNodeWithTag("apartment_chat_button").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, viewModel.selectedTab.value)
    }

    @Test fun `first tap looks at a station, the second opens its screen, and the camera choice is kept`() {
        val viewModel = open()
        rule.onNodeWithTag("apartment_hotspot_couch").performClick()
        rule.waitForIdle()
        assertEquals("camera moved, screen did not change", 6, viewModel.selectedTab.value)
        assertEquals(Station.COUCH, ApartmentPrefs(app).cameraStation)
        capture("apartment_couch")
        rule.onNodeWithTag("apartment_hotspot_couch").performClick()
        rule.waitForIdle()
        assertEquals(1, viewModel.selectedTab.value)
    }

    @Test fun `Overview zooms back out, and the chat button works from any view`() {
        val viewModel = open()
        rule.onNodeWithTag("apartment_hotspot_workstation").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("apartment_overview_button").performClick()
        rule.waitForIdle()
        assertEquals(com.example.apartment.CameraMode.OVERVIEW, ApartmentPrefs(app).camera.mode)
        rule.onNodeWithTag("apartment_hotspot_easel").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("apartment_chat_button").performClick()
        rule.waitForIdle()
        assertEquals(1, viewModel.selectedTab.value)
    }

    @Test fun `the turntable opens Settings at the Spotify card and the easel opens the library`() {
        val viewModel = open()
        rule.onNodeWithTag("apartment_hotspot_turntable").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("apartment_hotspot_turntable").performClick()
        rule.waitForIdle()
        assertTrue(viewModel.showSettings.value)
        rule.onNodeWithTag("settings_spotify").assertExists()
        rule.onNodeWithTag("apartment_settings_card").assertExists()
        rule.runOnUiThread { viewModel.setShowSettings(false) }
        rule.waitForIdle()
        // Back from Settings lands in the apartment again, still looking at the turntable.
        assertEquals(6, viewModel.selectedTab.value)
        // The easel is out of view in the turntable close-up now (the furniture is bigger), so go back out first.
        rule.onNodeWithTag("apartment_overview_button").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("apartment_hotspot_easel").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("apartment_hotspot_easel").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("media_library").assertExists()
    }

    @Test fun `with test buttons on, a pretend task changes her state but not the camera`() {
        ApartmentPrefs(app).testButtons = true
        ApartmentPrefs(app).reduceMotion = true
        open()
        rule.onNodeWithTag("apartment_hotspot_couch").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("apartment_sim_task_research").performScrollTo().performClick()
        rule.onNodeWithTag("apartment_sim_start").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("apartment_state").assertTextEquals("Researching…")
        assertEquals("the camera stays where you put it", Station.COUCH, ApartmentPrefs(app).cameraStation)
        rule.onNodeWithTag("apartment_sim_error").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("apartment_state").assertTextEquals("Research failed")
        capture("apartment_test_buttons")
    }

    @Test fun `Follow glides after her, a tap switches to Manual, and the chip finds her without moving the camera back`() {
        ApartmentPrefs(app).testButtons = true
        ApartmentPrefs(app).reduceMotion = true
        open()
        rule.onNodeWithTag("apartment_follow_button").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("apartment_camera_mode").assertTextEquals("Camera: Following Starai · reduced motion")
        // Following her at the couch: she's in view, no chip.
        rule.onNodeWithTag("apartment_starai_chip").assertDoesNotExist()
        // She moves to the workstation: Follow goes with her; still no chip.
        rule.onNodeWithTag("apartment_sim_move_workstation").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(com.example.apartment.CameraMode.FOLLOW, ApartmentPrefs(app).camera.mode)
        rule.onNodeWithTag("apartment_starai_chip").assertDoesNotExist()
        capture("apartment_follow_workstation")
        // From Overview, tapping the bookshelf looks there (Manual).
        rule.onNodeWithTag("apartment_overview_button").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("apartment_hotspot_bookshelf").performClick()
        rule.waitForIdle()
        assertEquals(com.example.apartment.CameraState.manual(Station.BOOKSHELF), ApartmentPrefs(app).camera)
        rule.onNodeWithTag("apartment_state").assertTextEquals("Standing by the workstation")
        // She is off to the right now, so the chip shows where she is.
        rule.onNodeWithTag("apartment_starai_chip_text", useUnmergedTree = true).assertTextEquals("Starai · Workstation · Standing by the workstation")
        capture("apartment_manual_chip")
        // A new task elsewhere doesn't move the Manual camera.
        rule.onNodeWithTag("apartment_sim_task_image").performScrollTo().performClick()
        rule.onNodeWithTag("apartment_sim_start").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(com.example.apartment.CameraState.manual(Station.BOOKSHELF), ApartmentPrefs(app).camera)
        rule.onNodeWithTag("apartment_starai_chip_text", useUnmergedTree = true).assertTextEquals("Starai · Easel · Making a picture…")
        // Tapping the chip looks at her station (Manual), it doesn't start following.
        rule.onNodeWithTag("apartment_starai_chip").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(com.example.apartment.CameraState.manual(Station.EASEL), ApartmentPrefs(app).camera)
        rule.onNodeWithTag("apartment_starai_chip").assertDoesNotExist()
        rule.onNodeWithTag("apartment_state").assertTextEquals("Making a picture…")
    }

    @Test fun `the camera mode is remembered`() {
        ApartmentPrefs(app).camera = com.example.apartment.CameraState.FOLLOW
        open()
        rule.onNodeWithTag("apartment_follow_button").assertIsSelected()
        rule.onNodeWithTag("apartment_chat_button").assertExists()
    }

    @Test fun `the two Settings switches are saved`() {
        val viewModel = AuraViewModel(app).also { lastViewModel = it }
        rule.setContent { AuraTheme(darkTheme = true) { MainScreen(viewModel = viewModel) } }
        rule.runOnUiThread { viewModel.setShowSettings(true) }
        rule.waitForIdle()
        assertFalse(ApartmentPrefs(app).reduceMotion)
        assertFalse(ApartmentPrefs(app).testButtons)
        rule.onNodeWithTag("apartment_reduce_motion_switch").performScrollTo().performClick()
        rule.onNodeWithTag("apartment_test_buttons_switch").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(ApartmentPrefs(app).reduceMotion)
        assertTrue(ApartmentPrefs(app).testButtons)
        assertTrue(ApartmentPrefs(app).motionOff())
    }

    // ---- Build 03: Starai in the room ----

    private fun spriteCount(pose: Pose) =
        rule.onAllNodesWithTag("apartment_starai_sprite_${pose.id}", useUnmergedTree = true).fetchSemanticsNodes().size

    /** Taps the viewport at room point ([x], [y]) while the camera shows the whole room. */
    private fun tapRoom(x: Float, y: Float) {
        rule.onNodeWithTag("apartment_viewport").performTouchInput { click(Offset(width * x, height * y)) }
        rule.waitForIdle()
    }

    @Test fun `her sprite stands at her station, takes no taps, and taps on her reach the station underneath`() {
        ApartmentPrefs(app).testButtons = true
        ApartmentPrefs(app).reduceMotion = true
        val viewModel = open()
        val b = ApartmentBlueprint.load(app)
        assertEquals(1, spriteCount(Pose.IDLE))
        val node = rule.onNodeWithTag("apartment_starai_sprite_idle", useUnmergedTree = true).fetchSemanticsNode()
        assertFalse("the sprite isn't a button", node.config.contains(SemanticsActions.OnClick))
        assertFalse("the sprite isn't announced on its own", node.config.contains(SemanticsProperties.ContentDescription))

        // A tap on her at the couch looks at the couch (Manual), like a tap on the couch itself.
        val couch = ApartmentRules.sprite(b, Station.COUCH, Pose.IDLE)!!.center
        tapRoom(couch.x, couch.y)
        assertEquals(CameraState.manual(Station.COUCH), ApartmentPrefs(app).camera)
        assertEquals(6, viewModel.selectedTab.value)

        // Move her to the easel; back in Overview, a tap on her, and an edge tap just outside the easel's
        // box, both reach the easel.
        rule.onNodeWithTag("apartment_sim_move_easel").performScrollTo().performClick()
        rule.onNodeWithTag("apartment_overview_button").performScrollTo().performClick()
        rule.waitForIdle()
        val easel = ApartmentRules.sprite(b, Station.EASEL, Pose.IDLE)!!.center
        tapRoom(easel.x, easel.y)
        assertEquals(CameraState.manual(Station.EASEL), ApartmentPrefs(app).camera)
        rule.onNodeWithTag("apartment_overview_button").performScrollTo().performClick()
        rule.waitForIdle()
        tapRoom(0.875f, 0.4f)
        assertEquals(CameraState.manual(Station.EASEL), ApartmentPrefs(app).camera)
        capture("apartment_starai_easel")
    }

    @Test fun `a pose change cross-fades in 300 ms and never moves the camera`() {
        ApartmentPrefs(app).testButtons = true
        open()
        rule.onNodeWithTag("apartment_sim_task_music").performScrollTo().performClick()
        rule.onNodeWithTag("apartment_sim_start").performScrollTo()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("apartment_sim_start").performClick()
        rule.mainClock.advanceTimeBy(150)
        assertEquals("both poses show mid-fade", 1, spriteCount(Pose.IDLE))
        assertEquals(1, spriteCount(Pose.WORKING))
        rule.mainClock.advanceTimeBy(400)
        assertEquals(0, spriteCount(Pose.IDLE))
        assertEquals(1, spriteCount(Pose.WORKING))
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals("the camera stays in Overview", CameraState.OVERVIEW, ApartmentPrefs(app).camera)
        rule.onNodeWithTag("apartment_overview_button").assertIsSelected()
        rule.onNodeWithTag("apartment_sim_pose").assertTextEquals("Pose: Working. Try a chibi pose:")
        rule.onNodeWithTag("apartment_sim_mood_flustered").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, spriteCount(Pose.FLUSTERED))
        rule.onNodeWithTag("apartment_state").assertTextEquals("Playing music…")
        assertEquals(CameraState.OVERVIEW, ApartmentPrefs(app).camera)
    }

    @Test fun `moving to the desk she cross-fades through the walking chibi, then shows the sitting chibi`() {
        ApartmentPrefs(app).testButtons = true
        open()
        rule.onNodeWithTag("apartment_sim_task_research").performScrollTo().performClick()
        rule.onNodeWithTag("apartment_sim_start").performScrollTo()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("apartment_sim_start").performClick()
        rule.mainClock.advanceTimeBy(150)
        assertEquals("at the couch, fading out", 1, spriteCount(Pose.IDLE))
        assertEquals("walking chibi while moving to the desk", 1, spriteCount(Pose.WORKING))
        rule.mainClock.advanceTimeBy(400)
        assertEquals(0, spriteCount(Pose.IDLE))
        assertEquals("chibi sitting picture at the desk", 1, spriteCount(Pose.WORKING))
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(CameraState.OVERVIEW, ApartmentPrefs(app).camera)
        // Taps on her (chibi sitting at the desk) still reach the workstation.
        val r = ApartmentRules.sprite(ApartmentBlueprint.load(app), Station.WORKSTATION, Pose.WORKING)!!.rect
        tapRoom(r.centerX, r.centerY)
        assertEquals(CameraState.manual(Station.WORKSTATION), ApartmentPrefs(app).camera)
    }

    @Test fun `furniture pictures take no taps and aren't announced, and the window has no touch area`() {
        open()
        for (id in Station.entries.map { it.id } + "window" + "chair_back") {
            val n = rule.onNodeWithTag("apartment_zone_$id", useUnmergedTree = true).fetchSemanticsNode()
            assertFalse(id, n.config.contains(SemanticsActions.OnClick))
            assertFalse(id, n.config.contains(SemanticsProperties.ContentDescription))
        }
        rule.onNodeWithTag("apartment_hotspot_window").assertDoesNotExist()
        // A tap in the middle of each piece reaches its station; a tap on the window's glass does nothing.
        for (p in com.example.apartment.FurnitureLayout.PIECES.filter { it.station != null && it.id != "chair_back" }) {
            rule.onNodeWithTag("apartment_overview_button").performScrollTo().performClick()
            rule.waitForIdle()
            val r = p.rect()
            tapRoom(r.centerX, r.centerY)
            assertEquals(p.id, CameraState.manual(p.station!!), ApartmentPrefs(app).camera)
        }
        rule.onNodeWithTag("apartment_overview_button").performScrollTo().performClick()
        rule.waitForIdle()
        val w = com.example.apartment.FurnitureLayout.WINDOW.rect()
        tapRoom(w.centerX, w.centerY)
        assertEquals("a tap on the window does nothing", com.example.apartment.CameraMode.OVERVIEW, ApartmentPrefs(app).camera.mode)
    }

    @Test fun `with reduced motion a pose swaps at once`() {
        ApartmentPrefs(app).testButtons = true
        ApartmentPrefs(app).reduceMotion = true
        open()
        rule.onNodeWithTag("apartment_sim_task_image").performScrollTo().performClick()
        rule.onNodeWithTag("apartment_sim_start").performScrollTo()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("apartment_sim_start").performClick()
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        assertEquals(0, spriteCount(Pose.IDLE))
        assertEquals(1, spriteCount(Pose.MOTIVATED))
        rule.mainClock.autoAdvance = true
    }

    @Test fun `the anchors switch is off by default, saved, and draws the marks`() {
        open()
        rule.onNodeWithTag("apartment_anchors", useUnmergedTree = true).assertDoesNotExist()
        rule.runOnUiThread { lastViewModel!!.setShowSettings(true) }
        rule.waitForIdle()
        assertFalse(ApartmentPrefs(app).showAnchors)
        rule.onNodeWithTag("apartment_anchors_switch").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(ApartmentPrefs(app).showAnchors)
        rule.runOnUiThread { lastViewModel!!.setShowSettings(false) }
        rule.waitForIdle()
        // Reopen the apartment so it reads the switch.
        rule.runOnUiThread { lastViewModel!!.setSelectedTab(com.example.ui.AuraTabs.DASHBOARD) }
        rule.waitForIdle()
        rule.onNodeWithTag("dashboard_apartment_card").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("apartment_anchors", useUnmergedTree = true).assertExists()
        capture("apartment_anchors")
    }

    // ---- Build 04: furniture art ----

    @Test fun `preview - room in Overview and the workstation close-up with the chibi`() {
        ApartmentPrefs(app).testButtons = true
        ApartmentPrefs(app).reduceMotion = true
        open()
        rule.onNodeWithTag("apartment_zone_window", useUnmergedTree = true).assertExists()
        for (s in Station.entries) rule.onNodeWithTag("apartment_zone_${s.id}", useUnmergedTree = true).assertExists()
        captureNode("apartment_viewport", "preview_overview")
        rule.onNodeWithTag("apartment_sim_task_research").performScrollTo().performClick()
        rule.onNodeWithTag("apartment_sim_start").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("the chibi sitting picture at the desk", 1, spriteCount(Pose.WORKING))
        rule.onNodeWithTag("apartment_hotspot_workstation").performScrollTo().performClick()
        rule.waitForIdle()
        captureNode("apartment_viewport", "preview_workstation")
    }

    private fun captureNode(tag: String, name: String) {
        rule.waitForIdle()
        val bounds = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        lateinit var picture: Bitmap
        rule.runOnUiThread {
            val view = rule.activity.window.decorView
            val full = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(full))
            picture = Bitmap.createBitmap(full, bounds.left.toInt(), bounds.top.toInt(), bounds.width.toInt(), bounds.height.toInt())
        }
        val dir = File("build/reports/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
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
    }
}
