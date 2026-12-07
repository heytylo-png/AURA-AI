package com.example

import android.app.Application
import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.example.apartment.ApartmentBlueprint
import com.example.apartment.ApartmentCamera
import com.example.apartment.ApartmentMotion
import com.example.apartment.ApartmentPrefs
import com.example.apartment.ApartmentRules
import com.example.apartment.ApartmentViewModel
import com.example.apartment.CameraMode
import com.example.apartment.CameraState
import com.example.apartment.Destination
import com.example.apartment.Direction
import com.example.apartment.SimEvent
import com.example.apartment.SimTask
import com.example.apartment.StaraiState
import com.example.apartment.Station
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Starai's apartment Build 02: camera modes, Follow, the "where is she" chip, and the motion switch. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ApartmentModesTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val b = ApartmentBlueprint.load(app)

    @Before fun freshPrefs() {
        app.getSharedPreferences(ApartmentPrefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun `what each mode frames`() {
        assertNull(CameraState.OVERVIEW.framedStation(Station.EASEL))
        assertEquals(Station.BOOKSHELF, CameraState.manual(Station.BOOKSHELF).framedStation(Station.EASEL))
        assertEquals(Station.EASEL, CameraState.FOLLOW.framedStation(Station.EASEL))
    }

    @Test fun `mode changes through the view model`() {
        val vm = ApartmentViewModel(app)
        assertEquals("first launch is Overview", CameraState.OVERVIEW, vm.camera.value)
        assertNull(vm.tap(Station.COUCH))
        assertEquals(CameraState.manual(Station.COUCH), vm.camera.value)
        vm.follow()
        assertEquals(CameraMode.FOLLOW, vm.camera.value.mode)
        // In Follow, tapping another place switches to Manual there.
        assertNull(vm.tap(Station.TURNTABLE))
        assertEquals(CameraState.manual(Station.TURNTABLE), vm.camera.value)
        // Choosing Follow again re-centres on her (at the couch).
        vm.follow()
        assertEquals(Station.COUCH, vm.camera.value.framedStation(vm.starai.value.station))
        // In Follow, tapping the place she's at (the one in view) opens its screen.
        assertEquals(Destination.CHAT, vm.tap(Station.COUCH))
        vm.overview()
        assertEquals(CameraMode.OVERVIEW, vm.camera.value.mode)
    }

    @Test fun `Follow goes to her station when her task changes, Manual and Overview stay put`() {
        val vm = ApartmentViewModel(app)
        vm.follow()
        vm.simulate(SimTask.RESEARCH, SimEvent.STARTED)
        assertEquals(Station.WORKSTATION, vm.camera.value.framedStation(vm.starai.value.station))
        vm.simulate(SimTask.IMAGE, SimEvent.FAILED)
        assertEquals(Station.EASEL, vm.camera.value.framedStation(vm.starai.value.station))
        vm.moveStarai(Station.CORKBOARD)
        assertEquals(Station.CORKBOARD, vm.camera.value.framedStation(vm.starai.value.station))

        vm.look(Station.BOOKSHELF)
        vm.simulate(SimTask.MUSIC, SimEvent.STARTED)
        assertEquals(Station.BOOKSHELF, vm.camera.value.framedStation(vm.starai.value.station))
        vm.overview()
        vm.moveStarai(Station.EASEL)
        assertNull(vm.camera.value.framedStation(vm.starai.value.station))
    }

    @Test fun `moving the camera never changes her task`() {
        val vm = ApartmentViewModel(app)
        vm.simulate(SimTask.RESEARCH, SimEvent.STARTED)
        val before = vm.starai.value
        for (s in Station.entries) { vm.look(s); vm.tap(s) }
        vm.follow(); vm.overview(); vm.follow()
        assertEquals(before, vm.starai.value)
        assertEquals("Researching…", vm.starai.value.text)
    }

    @Test fun `the chip shows only when she is outside the view, with the way to look`() {
        val atCouch = StaraiState()
        val atEasel = ApartmentRules.moveTo(Station.EASEL)
        val atBookshelf = ApartmentRules.moveTo(Station.BOOKSHELF)
        // Overview shows the whole room: never a chip.
        for (s in listOf(atCouch, atEasel, atBookshelf)) assertFalse(ApartmentRules.indicatorVisible(b, s, ApartmentCamera.OVERVIEW))
        // Following her: she is always in view.
        for (station in Station.entries) {
            val s = ApartmentRules.moveTo(station)
            assertFalse(station.id, ApartmentRules.indicatorVisible(b, s, ApartmentCamera.frameFor(b, station)))
        }
        val bookshelfView = ApartmentCamera.frameFor(b, Station.BOOKSHELF)
        assertEquals(Direction.RIGHT, ApartmentRules.directionTo(b, atEasel, bookshelfView))
        assertTrue(ApartmentRules.indicatorVisible(b, atEasel, bookshelfView))
        assertEquals(Direction.LEFT, ApartmentRules.directionTo(b, atBookshelf, ApartmentCamera.frameFor(b, Station.EASEL)))
        assertEquals("Starai · Easel · Standing by the easel", ApartmentRules.indicatorText(atEasel))
        val failed = ApartmentRules.simulate(SimTask.RESEARCH, SimEvent.FAILED)
        assertEquals("Starai · Workstation · Research failed", ApartmentRules.indicatorText(failed))
    }

    @Test fun `the motion switch is off for Reduce motion or Android's Remove animations, on otherwise`() {
        assertTrue(ApartmentMotion.of(reduceMotion = false, systemAnimationsOff = false).enabled)
        assertFalse(ApartmentMotion.of(reduceMotion = true, systemAnimationsOff = false).enabled)
        assertFalse(ApartmentMotion.of(reduceMotion = false, systemAnimationsOff = true).enabled)
        assertFalse(ApartmentMotion(false).ambient)
        assertTrue(ApartmentMotion(false).camera<Float>() is androidx.compose.animation.core.SnapSpec)
        assertTrue(ApartmentMotion(false).fade<Float>() is androidx.compose.animation.core.SnapSpec)
        assertTrue(ApartmentMotion(true).camera<Float>() is androidx.compose.animation.core.TweenSpec)

        val prefs = ApartmentPrefs(app)
        assertTrue(prefs.motion().enabled)
        prefs.reduceMotion = true
        assertFalse(prefs.motion().enabled)
        prefs.reduceMotion = false
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        assertFalse(prefs.motion().enabled)
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        assertTrue(prefs.motion().enabled)
    }

    @Test fun `mode and station are saved, and the first test build's saved station comes back as Manual`() {
        val prefs = ApartmentPrefs(app)
        assertEquals(CameraState.OVERVIEW, prefs.camera)
        prefs.camera = CameraState.FOLLOW
        assertEquals(CameraMode.FOLLOW, ApartmentViewModel(app).camera.value.mode)
        prefs.camera = CameraState.manual(Station.TURNTABLE)
        assertEquals(CameraState.manual(Station.TURNTABLE), ApartmentViewModel(app).camera.value)
        app.getSharedPreferences(ApartmentPrefs.FILE, Context.MODE_PRIVATE).edit().clear()
            .putString(ApartmentPrefs.KEY_CAMERA_STATION, "easel").commit()
        assertEquals(CameraState.manual(Station.EASEL), prefs.camera)
    }
}
