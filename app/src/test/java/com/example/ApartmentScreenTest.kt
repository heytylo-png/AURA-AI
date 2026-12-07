package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
        rule.onNodeWithTag("dashboard_apartment_card").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(6, viewModel.selectedTab.value)
        return viewModel
    }

    @Test fun `the Dashboard card opens the apartment, which draws the room, Starai and a Chat button`() {
        open()
        rule.onNodeWithTag("apartment_viewport").assertIsDisplayed()
        rule.onNodeWithTag("apartment_starai_marker").assertExists()
        rule.onNodeWithTag("apartment_state").assertTextEquals("Relaxing on the couch")
        rule.onNodeWithTag("apartment_overview_button").assertIsNotEnabled()
        for (s in Station.entries) rule.onNodeWithTag("apartment_hotspot_${s.id}").assertExists()
        // Test buttons are off unless switched on in Settings.
        rule.onNodeWithTag("apartment_test_controls").assertDoesNotExist()
        capture("apartment_overview")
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
        assertNull(ApartmentPrefs(app).cameraStation)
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
