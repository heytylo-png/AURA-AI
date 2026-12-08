package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.apartment.ApartmentBlueprint
import com.example.apartment.RoomPoint
import com.example.apartment.RoomRect
import com.example.apartment.Station
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Starai's apartment v0.1: the bundled blueprint reads and passes every check. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ApartmentBlueprintTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val json: String = app.assets.open(ApartmentBlueprint.ASSET).bufferedReader().use { it.readText() }

    @Test fun `the bundled blueprint reads, with six stations and a decorative window`() {
        val b = ApartmentBlueprint.load(app)
        assertEquals("Starai Apartment v0.1.1 blueprint", b.name)
        assertEquals(2.0f, b.aspectRatio, 0.0001f)
        assertEquals(0.82f, b.floorLineY, 0.0001f)
        assertEquals(48f, b.tapTargetMinDp, 0.0001f)
        assertEquals(Station.entries.map { it.id }.toSet(), b.zones.filter { it.interactive }.map { it.id }.toSet())
        val window = assertNotNullAnd(b.window)
        assertTrue("the window is decoration only", !window.interactive)
        assertTrue(ApartmentBlueprint.problems(b).toString(), ApartmentBlueprint.problems(b).isEmpty())
        assertEquals("wall_floor", b.layers.first())
    }

    @Test fun `every station has a touch area, a camera frame and somewhere for Starai`() {
        val b = ApartmentBlueprint.load(app)
        for (s in Station.entries) {
            val z = b.zone(s)
            assertNotNull(s.id, z.hitRect)
            assertNotNull(s.id, z.focusRect)
            assertNotNull(s.id, z.staraiAnchor)
        }
        // The couch and the desk chair have a seat for her; every station but the couch has a spot on the floor line.
        assertEquals(RoomPoint(0.303f, 0.74f), b.zone(Station.COUCH).seatAnchor)
        assertEquals(RoomPoint(0.704f, 0.7225f), b.zone(Station.WORKSTATION).seatAnchor)
        for (s in Station.entries - Station.COUCH) assertEquals(s.id, 0.82f, b.zone(s).footAnchor!!.y, 0.0001f)
    }

    @Test fun `in the 360 by 180 dp overview every touch area is at least 48dp each way without growing`() {
        val b = ApartmentBlueprint.load(app)
        for (s in Station.entries) {
            val hit = b.zone(s).hitRect!!
            assertTrue("${s.id} is ${hit.w * 360}dp wide", hit.w * 360f >= 48f - 0.01f)
            assertTrue("${s.id} is ${hit.h * 180}dp tall", hit.h * 180f >= 48f - 0.01f)
        }
    }

    @Test fun `broken JSON gives a readable reason instead of a crash`() {
        expectProblem("{ \"room\": ", "isn't valid JSON")
        expectProblem("{}", "no \"room\"")
    }

    @Test fun `a missing station, overlapping touch areas or a rect outside the room are caught`() {
        expectProblem(json.replace("\"id\": \"easel\"", "\"id\": \"plant\""), "interactive zones must be exactly")
        // Grow the couch's touch area into the turntable's.
        expectProblem(json.replace("\"hit_rect\": [0.185, 0.5, 0.255, 0.346]", "\"hit_rect\": [0.185, 0.5, 0.4, 0.346]"), "overlap")
        expectProblem(json.replace("\"focus_rect\": [0.0, 0.28, 0.6, 0.6]", "\"focus_rect\": [0.6, 0.28, 0.6, 0.6]"), "focus_rect is outside the room")
    }

    @Test fun `rect helpers`() {
        val a = RoomRect(0.1f, 0.1f, 0.2f, 0.2f)
        assertTrue(a.overlaps(RoomRect(0.2f, 0.2f, 0.2f, 0.2f)))
        assertTrue("touching edges don't overlap", !a.overlaps(RoomRect(0.3f, 0.1f, 0.2f, 0.2f)))
        assertTrue(!RoomRect(0.9f, 0f, 0.2f, 0.1f).insideRoom())
    }

    private fun expectProblem(json: String, words: String) {
        try {
            ApartmentBlueprint.parse(json)
            fail("expected a problem mentioning \"$words\"")
        } catch (e: IllegalArgumentException) {
            assertTrue("\"${e.message}\" should mention \"$words\"", e.message.orEmpty().contains(words))
        }
    }

    private fun <T> assertNotNullAnd(value: T?): T { assertNotNull(value); return value!! }
}
