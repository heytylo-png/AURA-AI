package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.apartment.ApartmentBlueprint
import com.example.apartment.ApartmentCamera
import com.example.apartment.ApartmentRules
import com.example.apartment.CameraFrame
import com.example.apartment.Destination
import com.example.apartment.RoomRect
import com.example.apartment.ScreenRect
import com.example.apartment.SimEvent
import com.example.apartment.SimTask
import com.example.apartment.StaraiState
import com.example.apartment.Station
import com.example.apartment.TapResult
import com.example.apartment.TimeBand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Starai's apartment v0.1: camera framing, touch areas, and what a tap does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ApartmentCameraTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val b = ApartmentBlueprint.load(app)
    private val viewW = 360f
    private val viewH = 180f

    @Test fun `overview touch areas are at least 48dp, inside the screen, and a tap in the middle of each finds it`() {
        val hotspots = ApartmentCamera.hotspots(b, ApartmentCamera.OVERVIEW, viewW, viewH, 48f)
        assertEquals(6, hotspots.size)
        for ((s, r) in hotspots) {
            assertTrue("${s.id} ${r.width}dp wide", r.width >= 48f)
            assertTrue("${s.id} ${r.height}dp tall", r.height >= 48f)
            assertTrue("${s.id} inside the screen: $r", r.left >= 0f && r.top >= 0f && r.right <= viewW + 0.01f && r.bottom <= viewH + 0.01f)
            assertEquals(s, ApartmentCamera.hitTest(r.centerX, r.centerY, hotspots))
        }
        // The window is decoration: a tap on it hits nothing.
        val w = b.window!!.rect
        assertNull(ApartmentCamera.hitTest(w.centerX * viewW, w.centerY * viewH, hotspots))
    }

    @Test fun `a small touch area grows to 48dp around its centre`() {
        val r = ApartmentCamera.hotspot(RoomRect(0.5f, 0.5f, 0.05f, 0.05f), ApartmentCamera.OVERVIEW, viewW, viewH, 48f)
        assertEquals(48f, r.width, 0.001f)
        assertEquals(48f, r.height, 0.001f)
        assertEquals(0.525f * viewW, r.centerX, 0.001f)
        // At the right edge it is nudged back inside instead of hanging off the screen.
        val edge = ApartmentCamera.hotspot(RoomRect(0.97f, 0.5f, 0.03f, 0.05f), ApartmentCamera.OVERVIEW, viewW, viewH, 48f)
        assertEquals(viewW, edge.right, 0.001f)
    }

    @Test fun `when touch areas overlap, the one whose centre is nearest wins`() {
        // They share x 60..100; the centres are at x 50 and x 110, so the split is at x 80.
        val spots = mapOf(
            Station.WORKSTATION to ScreenRect(0f, 0f, 100f, 100f),
            Station.EASEL to ScreenRect(60f, 0f, 100f, 100f)
        )
        assertEquals(Station.WORKSTATION, ApartmentCamera.hitTest(70f, 50f, spots))
        assertEquals(Station.EASEL, ApartmentCamera.hitTest(95f, 50f, spots))
        assertNull(ApartmentCamera.hitTest(200f, 50f, spots))
    }

    @Test fun `focus zoom is adaptive per station, between 1x and the maximum, and never shows outside the room`() {
        val expected = mapOf(
            Station.BOOKSHELF to 1f / 0.6f, Station.CORKBOARD to 1f / 0.76f, Station.COUCH to 1f / 0.56f,
            Station.TURNTABLE to 2f, Station.WORKSTATION to 2f, Station.EASEL to 2f
        )
        for (s in Station.entries) {
            val f = ApartmentCamera.frameFor(b, s)
            assertEquals(s.id, expected.getValue(s), f.zoom, 0.001f)
            assertTrue(s.id, f.zoom in ApartmentCamera.MIN_ZOOM..ApartmentCamera.MAX_ZOOM)
            assertInsideRoom(s.id, f)
            // The station's art and Starai's spot are both in view.
            val z = b.zone(s)
            assertTrue("${s.id} art centre in view", z.rect.centerX in f.left..(f.left + f.span))
            val a = z.staraiAnchor!!
            assertTrue("${s.id} Starai in view", a.x in f.left..(f.left + f.span) && a.y in f.top..(f.top + f.span))
            // While focused, the touch areas still never shrink below 48dp.
            for ((name, r) in ApartmentCamera.hotspots(b, f, viewW, viewH, 48f)) {
                assertTrue("${s.id}/${name.id}", r.width >= 48f && r.height >= 48f)
            }
        }
        assertEquals(ApartmentCamera.OVERVIEW, ApartmentCamera.frameFor(b, null))
    }

    @Test fun `extreme frames are clamped to the room and the zoom limits`() {
        assertInsideRoom("tiny corner", ApartmentCamera.frameFor(RoomRect(0.98f, 0.98f, 0.02f, 0.02f)))
        assertEquals(ApartmentCamera.MAX_ZOOM, ApartmentCamera.frameFor(RoomRect(0.4f, 0.4f, 0.01f, 0.01f)).zoom, 0.001f)
        assertEquals(1f, ApartmentCamera.frameFor(RoomRect(0f, 0f, 1f, 1f)).zoom, 0.001f)
        assertInsideRoom("off to the left", ApartmentCamera.clamp(CameraFrame(2f, -1f, 0.5f)))
    }

    @Test fun `screen positions follow the camera`() {
        val f = ApartmentCamera.frameFor(b, Station.COUCH)
        // The left edge of the view is at screen x 0, and the room scales by the zoom.
        assertEquals(0f, ApartmentCamera.toScreenX(f.left, f, viewW), 0.001f)
        assertEquals(viewW, ApartmentCamera.toScreenX(f.left + f.span, f, viewW), 0.01f)
    }

    @Test fun `first tap looks, second tap on the same station opens its existing screen`() {
        val overview = com.example.apartment.CameraState.OVERVIEW
        val couch = com.example.apartment.CameraState.manual(Station.COUCH)
        assertEquals(TapResult.Look(couch), ApartmentRules.onTap(Station.COUCH, overview, Station.COUCH))
        assertEquals(TapResult.Look(com.example.apartment.CameraState.manual(Station.EASEL)), ApartmentRules.onTap(Station.EASEL, couch, Station.COUCH))
        assertEquals(TapResult.Open(Destination.CHAT), ApartmentRules.onTap(Station.COUCH, couch, Station.COUCH))
        val tabs = mapOf(
            Station.COUCH to 1, Station.WORKSTATION to 2, Station.CORKBOARD to 3, Station.BOOKSHELF to 4,
            Station.TURNTABLE to null, Station.EASEL to null
        )
        for ((s, tab) in tabs) assertEquals(s.id, tab, ApartmentRules.tabFor(ApartmentRules.destinationFor(s)))
        assertEquals(Destination.SPOTIFY_SETTINGS, ApartmentRules.destinationFor(Station.TURNTABLE))
        assertEquals(Destination.LIBRARY, ApartmentRules.destinationFor(Station.EASEL))
    }

    @Test fun `pretend tasks put Starai at their station, she stays after finishing, and a failure says Failed`() {
        assertEquals(Station.COUCH, StaraiState().station)
        assertEquals("Relaxing on the couch", StaraiState().text)
        val started = ApartmentRules.simulate(SimTask.RESEARCH, SimEvent.STARTED)
        assertEquals(Station.WORKSTATION, started.station)
        assertEquals("Researching…", started.text)
        assertEquals(Station.WORKSTATION, ApartmentRules.simulate(SimTask.RESEARCH, SimEvent.COMPLETED).station)
        val failed = ApartmentRules.simulate(SimTask.IMAGE, SimEvent.FAILED)
        assertEquals(Station.EASEL, failed.station)
        assertEquals("Image failed", failed.text)
    }

    @Test fun `time of day bands match the blueprint`() {
        assertEquals(TimeBand.NIGHT, TimeBand.of(5))
        assertEquals(TimeBand.MORNING, TimeBand.of(6))
        assertEquals(TimeBand.DAY, TimeBand.of(11))
        assertEquals(TimeBand.EVENING, TimeBand.of(17))
        assertEquals(TimeBand.NIGHT, TimeBand.of(21))
    }

    private fun assertInsideRoom(name: String, f: CameraFrame) {
        val e = 0.0001f
        assertTrue("$name left ${f.left}", f.left >= -e)
        assertTrue("$name top ${f.top}", f.top >= -e)
        assertTrue("$name right ${f.left + f.span}", f.left + f.span <= 1f + e)
        assertTrue("$name bottom ${f.top + f.span}", f.top + f.span <= 1f + e)
    }
}
