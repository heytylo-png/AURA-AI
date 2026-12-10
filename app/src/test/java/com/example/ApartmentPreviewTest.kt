package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.example.apartment.ApartmentPrefs
import com.example.apartment.ApartmentViewModel
import com.example.apartment.Pose
import com.example.apartment.SimEvent
import com.example.apartment.SimTask
import com.example.apartment.Station
import com.example.data.local.AppDatabase
import com.example.ui.MainScreen
import com.example.ui.theme.AuraTheme
import com.example.viewmodel.AuraViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Picture previews of the apartment (written to build/reports/screenshots). They only take pictures:
 * a clean set of the room and its close-ups, and a set with every touch area outlined in its own colour.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ApartmentPreviewTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private var lastViewModel: AuraViewModel? = null

    @Before fun freshPrefs() {
        app.getSharedPreferences(ApartmentPrefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun close() {
        rule.runOnUiThread { lastViewModel?.setSelectedTab(0) }
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 1_000) {
            Thread.sleep(20)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        rule.waitForIdle()
        AppDatabase.closeDatabase()
    }

    private fun open(): ApartmentViewModel {
        ApartmentPrefs(app).reduceMotion = true
        val viewModel = AuraViewModel(app).also { lastViewModel = it }
        rule.setContent { AuraTheme(darkTheme = true) { MainScreen(viewModel = viewModel) } }
        rule.runOnUiThread { viewModel.setSelectedTab(com.example.ui.AuraTabs.DASHBOARD) }
        rule.waitForIdle()
        rule.onNodeWithTag("dashboard_apartment_card").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(6, viewModel.selectedTab.value)
        return ViewModelProvider(rule.activity, ApartmentViewModel.Factory)[ApartmentViewModel::class.java]
    }

    private fun apartment(block: ApartmentViewModel.() -> Unit, vm: ApartmentViewModel) {
        rule.runOnUiThread { vm.block() }
        rule.waitForIdle()
    }

    private fun shots(prefix: String) {
        val vm = open()
        apartment({ resetSimulation(); overview() }, vm)
        shot("${prefix}_overview")
        apartment({ look(Station.COUCH) }, vm)
        shot("${prefix}_couch")
        apartment({ simulate(SimTask.RESEARCH, SimEvent.STARTED); look(Station.WORKSTATION) }, vm)
        shot("${prefix}_workstation")
        apartment({ moveStarai(Station.TURNTABLE); look(Station.TURNTABLE) }, vm)
        shot("${prefix}_turntable")
        apartment({ moveStarai(Station.BOOKSHELF); look(Station.BOOKSHELF) }, vm)
        shot("${prefix}_bookshelf")
        apartment({ simulate(SimTask.IMAGE, SimEvent.STARTED); look(Station.EASEL) }, vm)
        shot("${prefix}_easel")
        apartment({ moveStarai(Station.CORKBOARD); look(Station.CORKBOARD) }, vm)
        shot("${prefix}_corkboard")
        // The whole room with Starai at each of the six spots (one pose per spot).
        apartment({ overview() }, vm)
        for (s in Station.entries) {
            apartment({ moveStarai(s) }, vm)
            shot("${prefix}_overview_at_${s.id}")
        }
        apartment({ showMood(Pose.STANDING) }, vm)
    }

    @Test fun `preview8 - clean pictures`() = shots("preview8")

    @Test fun `preview8 - touch areas outlined`() {
        ApartmentPrefs(app).testButtons = true
        shots("preview8_hit")
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        val bounds = rule.onNodeWithTag("apartment_viewport").fetchSemanticsNode().boundsInRoot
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
}
