package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.apartment.ApartmentBlueprint
import com.example.apartment.ApartmentCamera
import com.example.apartment.ApartmentRules
import com.example.apartment.CameraFrame
import com.example.apartment.Destination
import com.example.apartment.FurnitureLayer
import com.example.apartment.FurnitureLayout
import com.example.apartment.RoomPoint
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
            Station.TURNTABLE to 2f, Station.WORKSTATION to 2f, Station.EASEL to 1f / 0.55f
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
            // While focused, a touch area is never smaller than 48dp, unless the edge of the view cuts it off.
            for ((name, r) in ApartmentCamera.hotspots(b, f, viewW, viewH, 48f)) {
                val cutX = r.left <= 0.01f || r.right >= viewW - 0.01f
                val cutY = r.top <= 0.01f || r.bottom >= viewH - 0.01f
                assertTrue("${s.id}/${name.id} ${r.width}dp wide", r.width >= 48f || cutX)
                assertTrue("${s.id}/${name.id} ${r.height}dp tall", r.height >= 48f || cutY)
            }
        }
        assertEquals(ApartmentCamera.OVERVIEW, ApartmentCamera.frameFor(b, null))
    }

    private fun allFrames(): Map<String, CameraFrame> =
        mapOf("overview" to ApartmentCamera.OVERVIEW) + Station.entries.associate { "focus on ${it.id}" to ApartmentCamera.frameFor(b, it) }

    private fun overlapArea(a: ScreenRect, c: ScreenRect): Float {
        val w = minOf(a.right, c.right) - maxOf(a.left, c.left)
        val h = minOf(a.bottom, c.bottom) - maxOf(a.top, c.top)
        return if (w > 0f && h > 0f) w * h else 0f
    }

    @Test fun `no two touch areas overlap in the overview or in any zoomed view`() {
        for ((name, f) in allFrames()) {
            val spots = ApartmentCamera.hotspots(b, f, viewW, viewH, 48f).toList()
            for (i in spots.indices) for (j in i + 1 until spots.size) {
                val (s1, r1) = spots[i]
                val (s2, r2) = spots[j]
                assertEquals("$name: ${s1.id} and ${s2.id} overlap", 0f, overlapArea(r1, r2), 1f)
            }
        }
    }

    @Test fun `a station only half in view keeps its own visible part and does not spread over its neighbours`() {
        // Looking at the workstation, the couch is cut off at the left edge; its box must stay at the edge.
        val f = ApartmentCamera.frameFor(b, Station.WORKSTATION)
        val spots = ApartmentCamera.hotspots(b, f, viewW, viewH, 48f)
        val couch = spots.getValue(Station.COUCH)
        val couchHit = b.zone(Station.COUCH).hitRect!!
        assertTrue("couch box ends where its hit rect ends: ${couch.right}", couch.right <= ApartmentCamera.toScreenX(couchHit.right, f, viewW) + 0.01f)
        // Looking at the turntable, the easel is cut off at the right edge and must not reach the desk.
        val g = ApartmentCamera.frameFor(b, Station.TURNTABLE)
        val easel = ApartmentCamera.hotspots(b, g, viewW, viewH, 48f).getValue(Station.EASEL)
        val deskHit = b.zone(Station.WORKSTATION).hitRect!!
        assertTrue("easel box starts after the desk's hit rect", easel.left >= ApartmentCamera.toScreenX(deskHit.right, g, viewW) - 0.01f)
    }

    @Test fun `tapping the middle of a station finds that station in every view where it is in view`() {
        for ((name, f) in allFrames()) {
            val spots = ApartmentCamera.hotspots(b, f, viewW, viewH, 48f)
            for (s in Station.entries) {
                val z = b.zone(s)
                // Three points per station: the middle of its touch area, the middle of its art, and the
                // middle of the picture drawn for it in the room.
                val points = listOf(z.hitRect!!.let { RoomPoint(it.centerX, it.centerY) }, RoomPoint(z.rect.centerX, z.rect.centerY)) +
                    FurnitureLayout.PIECES.filter { it.station == s && it.layer != FurnitureLayer.FRONT }
                        .map { p -> p.rect(b.aspectRatio).let { RoomPoint(it.centerX, it.centerY) } }
                for (p in points) {
                    val x = ApartmentCamera.toScreenX(p.x, f, viewW)
                    val y = ApartmentCamera.toScreenY(p.y, f, viewH)
                    if (x < 1f || x > viewW - 1f || y < 1f || y > viewH - 1f) continue
                    assertEquals("$name: tap at room ($p) for ${s.id}", s, ApartmentCamera.hitTest(x, y, spots))
                }
            }
        }
    }

    @Test fun `turntable middle opens the turntable, not the couch, in every view that shows it`() {
        for ((name, f) in allFrames()) {
            val spots = ApartmentCamera.hotspots(b, f, viewW, viewH, 48f)
            val t = FurnitureLayout.TURNTABLE.rect(b.aspectRatio)
            val x = ApartmentCamera.toScreenX(t.centerX, f, viewW)
            val y = ApartmentCamera.toScreenY(t.centerY, f, viewH)
            if (x in 1f..(viewW - 1f) && y in 1f..(viewH - 1f)) assertEquals(name, Station.TURNTABLE, ApartmentCamera.hitTest(x, y, spots))
        }
    }

    @Test fun `where touch areas do overlap, the nearest centre wins, for every pair of neighbours`() {
        val order = listOf(Station.COUCH, Station.TURNTABLE, Station.WORKSTATION, Station.EASEL)
        for (i in 0 until order.size - 1) {
            val a = ScreenRect(0f, 0f, 100f, 100f)
            val c = ScreenRect(80f, 0f, 100f, 100f)
            val spots = mapOf(order[i] to a, order[i + 1] to c)
            assertEquals(order[i], ApartmentCamera.hitTest(85f, 50f, spots))
            assertEquals(order[i + 1], ApartmentCamera.hitTest(95f, 50f, spots))
        }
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
