package com.example

import android.app.Application
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import com.example.apartment.ApartmentBlueprint
import com.example.apartment.ApartmentRules
import com.example.apartment.Facing
import com.example.apartment.Pose
import com.example.apartment.PoseArt
import com.example.apartment.RoomPoint
import com.example.apartment.SimEvent
import com.example.apartment.SimTask
import com.example.apartment.StaraiState
import com.example.apartment.Station
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Starai's apartment Build 03: where she stands, the per-pose frame table, poses for states, and the checks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ApartmentPoseTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val b = ApartmentBlueprint.load(app)
    private val json: String = app.assets.open(ApartmentBlueprint.ASSET).bufferedReader().use { it.readText() }

    @Test fun `every station says where and how she is drawn, and the bundled table passes every check`() {
        assertTrue(ApartmentRules.placementProblems(b).toString(), ApartmentRules.placementProblems(b).isEmpty())
        for (s in Station.entries) {
            val p = assertNotNullAnd(b.zone(s).placement)
            assertTrue(s.id, p.facing == Facing.LEFT || p.facing == Facing.RIGHT)
            assertEquals(s.id, "furniture_back", p.drawAfterLayer)
            assertEquals(s.id, 1f, p.scale, 0.0001f)
        }
        assertEquals(setOf("standing", "walking", "sitting", "painting", "sad", "done", "flustered", "fist_pump", "listening", "reading"), b.poses.keys)
    }

    @Test fun `each pose image is bundled, matches its table size, and has her feet at the table's anchor`() {
        for ((art, f) in b.poses) {
            val id = assertNotNullAnd(PoseArt.drawable(f))
            val bmp = app.resources.openRawResource(id).use { BitmapFactory.decodeStream(it) }
            assertEquals(art, f.widthPx, bmp.width)
            assertEquals(art, f.heightPx, bmp.height)
            // Something opaque (her feet) just above the anchor, and nothing much below it.
            val ax = (f.anchor.x * bmp.width).toInt()
            val ay = (f.anchor.y * bmp.height).toInt().coerceAtMost(bmp.height - 1)
            // Wide stances (done, fist pump) have a gap between the shoes right at the anchor, so look either side.
            val reach = (bmp.width * 0.35f).toInt()
            val above = ((ax - reach).coerceAtLeast(0)..(ax + reach).coerceAtMost(bmp.width - 1))
                .any { x -> (ay - 12 until ay).any { y -> (bmp.getPixel(x, y) ushr 24) > 128 } }
            assertTrue("$art: no feet just above the anchor", above)
            // The sitting picture is anchored at the seat under her hips, so her legs and shoes are below it.
            if (art == "sitting") continue
            val below = (0 until bmp.width).count { x -> (ay + 2 until bmp.height).any { y -> (bmp.getPixel(x, y) ushr 24) > 128 } }
            assertTrue("$art: art below the anchor ($below columns)", below == 0)
        }
    }

    @Test fun `every pose stands on its station's spot, except the sad pose which sits on the floor`() {
        for (s in Station.entries) {
            val zone = b.zone(s)
            val sprites = Pose.entries.map { assertNotNullAnd(ApartmentRules.sprite(b, s, it)) }
            for (sp in sprites) {
                val sad = sp.frame.id == "sad"
                val anchor = if (sad) RoomPoint((zone.footAnchor ?: zone.seatAnchor)!!.x, b.floorLineY) else zone.staraiAnchor!!
                assertEquals("${s.id}/${sp.pose.id}", anchor.x, sp.feet.x, 0.0001f)
                assertEquals("${s.id}/${sp.pose.id}", anchor.y, sp.feet.y, 0.0001f)
                assertEquals(b.staraiHeightFrac, sp.figureHeight, 0.0001f)
                assertFalse("front art is never mirrored", sp.mirrored)
                assertTrue(sp.rect.insideRoom(0.05f))
            }
            // The table really does correct them: the image boxes aren't all the same.
            assertTrue(sprites.map { it.rect }.distinct().size > 1)
        }
    }

    @Test fun `the maths for one pose`() {
        val f = b.poses.getValue("flustered")
        val sp = ApartmentRules.sprite(b, Station.EASEL, Pose.SULKING)!!
        val h = b.staraiHeightFrac * f.scale
        val w = h * f.widthPx / f.heightPx / b.aspectRatio
        assertEquals(h, sp.rect.h, 0.0001f)
        assertEquals(w, sp.rect.w, 0.0001f)
        assertEquals(0.91f - f.anchor.x * w, sp.rect.x, 0.0001f)
        assertEquals(0.82f - f.anchor.y * h, sp.rect.y, 0.0001f)
    }

    @Test fun `at the couch she stands on the seat spot`() {
        val couch = b.zone(Station.COUCH)
        val sp = ApartmentRules.sprite(b, Station.COUCH, Pose.IDLE)!!
        assertEquals(couch.seatAnchor, RoomPoint(sp.feet.x, sp.feet.y))
    }

    @Test fun `side-view art is mirrored to face the station's way, with its nudge mirrored too`() {
        val sideways = b.copy(poses = b.poses.mapValues { (_, f) -> f.copy(faces = Facing.RIGHT, offset = RoomPoint(0.1f, 0f)) })
        val left = ApartmentRules.sprite(sideways, Station.BOOKSHELF, Pose.IDLE)!! // bookshelf faces left
        val right = ApartmentRules.sprite(sideways, Station.EASEL, Pose.IDLE)!!
        assertTrue(left.mirrored)
        assertFalse(right.mirrored)
        val nudge = 0.1f * b.staraiHeightFrac / b.aspectRatio
        assertEquals(0.13f - nudge, left.feet.x, 0.0001f)
        assertEquals(0.91f + nudge, right.feet.x, 0.0001f)
        assertEquals(left.feet.x - (1f - left.frame.anchor.x) * left.rect.w, left.rect.x, 0.0001f)
    }

    @Test fun `states and moods pick poses, and a failure is never shown as a success`() {
        assertEquals(Pose.IDLE, ApartmentRules.poseFor(StaraiState()))
        assertEquals(Pose.IDLE, ApartmentRules.poseFor(ApartmentRules.moveTo(Station.EASEL)))
        assertEquals(Pose.THINKING, ApartmentRules.poseFor(ApartmentRules.simulate(SimTask.CHAT, SimEvent.STARTED)))
        assertEquals(Pose.WORKING, ApartmentRules.poseFor(ApartmentRules.simulate(SimTask.RESEARCH, SimEvent.STARTED)))
        assertEquals(Pose.MOTIVATED, ApartmentRules.poseFor(ApartmentRules.simulate(SimTask.IMAGE, SimEvent.STARTED)))
        assertEquals(Pose.STUDYING, ApartmentRules.poseFor(ApartmentRules.simulate(SimTask.MEMORY, SimEvent.STARTED)))
        for (t in SimTask.entries) {
            assertEquals(Pose.COMPLETE, ApartmentRules.poseFor(ApartmentRules.simulate(t, SimEvent.COMPLETED)))
            assertEquals(Pose.ERROR, ApartmentRules.poseFor(ApartmentRules.simulate(t, SimEvent.FAILED)))
        }
        assertEquals(Pose.SULKING, ApartmentRules.poseFor(StaraiState(mood = Pose.SULKING)))
        // The chibi pictures each pose uses on its own.
        assertEquals("fist_pump", Pose.MOTIVATED.art)
        assertEquals("standing", Pose.STUDYING.art)
        assertEquals("flustered", Pose.SULKING.art)
        assertEquals("flustered", Pose.FLUSTERED.art)
    }

    @Test fun `the station picks the chibi picture, moods win, and moving uses walking`() {
        fun art(p: Pose, s: Station, m: Boolean) = ApartmentRules.artFor(p, s, m)
        // Idle, thinking, working, studying: by station.
        assertEquals("sitting", art(Pose.IDLE, Station.COUCH, false))
        assertEquals("painting", art(Pose.IDLE, Station.EASEL, false))
        assertEquals("sitting", art(Pose.WORKING, Station.WORKSTATION, false))
        assertEquals("standing", art(Pose.THINKING, Station.CORKBOARD, false))
        assertEquals("reading", art(Pose.STUDYING, Station.BOOKSHELF, false))
        assertEquals("reading", art(Pose.IDLE, Station.BOOKSHELF, false))
        assertEquals("listening", art(Pose.WORKING, Station.TURNTABLE, false))
        assertEquals("listening", art(Pose.IDLE, Station.TURNTABLE, false))
        // Moods and results keep their own picture at every station.
        for (s in Station.entries) {
            assertEquals("done", art(Pose.COMPLETE, s, false))
            assertEquals("sad", art(Pose.ERROR, s, false))
            assertEquals("flustered", art(Pose.SULKING, s, false))
            assertEquals("flustered", art(Pose.FLUSTERED, s, false))
            assertEquals("fist_pump", art(Pose.MOTIVATED, s, false))
            assertEquals("standing", art(Pose.STANDING, s, false))
            assertEquals("sitting", art(Pose.SITTING, s, false))
            assertEquals("painting", art(Pose.PAINTING, s, false))
            assertEquals("listening", art(Pose.LISTENING, s, false))
            assertEquals("reading", art(Pose.READING, s, false))
            // Moving between stations: walking.
            for (p in Pose.entries) assertEquals("walking", art(p, s, true))
        }
        // The mood test row shows all ten chibi pictures.
        assertEquals(
            setOf("standing", "walking", "sitting", "painting", "sad", "done", "flustered", "fist_pump", "listening", "reading"),
            Pose.MOODS.map { it.art }.toSet()
        )
        assertEquals(10, Pose.MOODS.size)
    }

    @Test fun `a pose change never moves her or the camera's target`() {
        val s = ApartmentRules.simulate(SimTask.RESEARCH, SimEvent.STARTED)
        assertEquals(Station.WORKSTATION, s.copy(mood = Pose.FLUSTERED).station)
        assertEquals(s.text, s.copy(mood = Pose.FLUSTERED).text)
    }

    @Test fun `broken placement data is caught with a readable reason`() {
        expectProblem(json.replace("\"facing\": \"left\"", "\"facing\": \"up\""), "facing must be left or right")
        expectProblem(json.replace("\"draw_after_layer\": \"furniture_back\"}", "\"draw_after_layer\": \"sofa\"}"), "isn't a layer")
        expectProblem(json.replaceFirst("\"draw_after_layer\": \"furniture_back\"", "\"draw_after_layer\": \"grade\""), "behind the foreground")
        expectProblem(json.replaceFirst("\"scale\": 1.0, \"facing\"", "\"scale\": 9.0, \"facing\""), "scale must be between 0.25 and 3")
        expectProblem(json.replace("\"flustered\": {", "\"grumpy\": {"), "pose flustered: no entry")
        expectProblem(json.replace("\"image\": \"apartment_chibi_standing\"", "\"image\": \"starai_content\""), "isn't a bundled pose image")
        expectProblem(json.replace(Regex("\"anchor\": \\[[0-9.]+, ([0-9.]+)\\]"), "\"anchor\": [1.4, $1]"), "anchor must be inside the image")
        expectProblem(json.replace("\"offset\": [0.0, 0.0]", "\"offset\": [0.0, 0.9]"), "offset must be within")
        expectProblem(json.replace("\"faces\": \"front\"", "\"faces\": \"sideways\""), "faces must be")
        expectProblem(json.replace(Regex("\"starai\": \\{[^}]*\\},"), ""), "no starai placement")
        // Too big to fit: scale 3 at the bookshelf pokes out of the top of the room.
        expectProblem(json.replaceFirst("\"scale\": 1.0, \"facing\"", "\"scale\": 3.0, \"facing\""), "doesn't fit in the room")
    }

    private fun expectProblem(text: String, words: String) {
        assertTrue("the edit didn't change the JSON for \"$words\"", text != json)
        val e = runCatching { ApartmentBlueprint.parse(text) }.exceptionOrNull()
        assertTrue("expected a problem mentioning \"$words\", got $e", e is IllegalArgumentException && e.message.orEmpty().contains(words))
    }

    private fun <T> assertNotNullAnd(value: T?): T { assertNotNull(value); return value!! }

}
