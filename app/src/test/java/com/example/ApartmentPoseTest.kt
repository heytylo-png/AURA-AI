package com.example

import android.app.Application
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import com.example.apartment.ApartmentBlueprint
import com.example.apartment.ApartmentRules
import com.example.apartment.Facing
import com.example.apartment.FurnitureLayout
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
        assertEquals(setOf("standing", "walking", "sitting", "painting", "sad", "done", "flustered", "fist_pump", "listening", "reading", "pinning", "sitting_back"), b.poses.keys)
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
                val anchor = when {
                    sad -> RoomPoint((zone.footAnchor ?: zone.seatAnchor)!!.x, b.floorLineY)
                    sp.frame.id == "sitting" || sp.frame.id == "sitting_back" -> (zone.seatAnchor ?: zone.footAnchor)!!
                    else -> (zone.footAnchor ?: zone.seatAnchor)!!
                }
                assertEquals("${s.id}/${sp.pose.id}", anchor.x, sp.feet.x, 0.0001f)
                assertEquals("${s.id}/${sp.pose.id}", anchor.y + sp.frame.offset.y * sp.figureHeight, sp.feet.y, 0.0001f)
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
        assertEquals(b.zone(Station.EASEL).footAnchor!!.x - f.anchor.x * w, sp.rect.x, 0.0001f)
        assertEquals(0.82f - f.anchor.y * h, sp.rect.y, 0.0001f)
    }

    @Test fun `at the couch she stands on the seat spot`() {
        val couch = b.zone(Station.COUCH)
        val sp = ApartmentRules.sprite(b, Station.COUCH, Pose.IDLE)!!
        assertEquals(couch.seatAnchor, RoomPoint(sp.feet.x, sp.feet.y))
    }

    @Test fun `couch - her shoes end around the couch feet, not down in the floor strip`() {
        val sp = ApartmentRules.sprite(b, Station.COUCH, Pose.IDLE)!!
        assertEquals("sitting", sp.frame.id)
        val couchFeet = FurnitureLayout.COUCH.anchorInRoom.y
        assertEquals("shoes at the couch feet line", couchFeet, sp.rect.bottom, 0.015f)
        assertTrue("hips are on the cushion, inside the couch", sp.feet.x in FurnitureLayout.COUCH.rect(b.aspectRatio).x..FurnitureLayout.COUCH.rect(b.aspectRatio).right)
    }

    @Test fun `workstation - the sitting picture sits in the chair, with its own seat spot`() {
        val zone = b.zone(Station.WORKSTATION)
        val seat = assertNotNullAnd(zone.seatAnchor)
        val chair = FurnitureLayout.CHAIR_BACK.rect(b.aspectRatio)
        val sit = ApartmentRules.sprite(b, Station.WORKSTATION, Pose.WORKING)!!
        assertEquals("sitting_back", sit.frame.id)
        assertEquals("over the chair, left to right", seat.x, sit.feet.x, 0.0001f)
        assertTrue("hips are over the chair", seat.x in chair.x..chair.right)
        // The bust is lifted a little so its shoulders show above the chair back (see the next test).
        assertTrue("lifted from the seat spot", sit.feet.y < seat.y)
        // Standing there (e.g. the Standing test button) still uses the foot spot on the floor.
        val stand = ApartmentRules.sprite(b, Station.WORKSTATION, Pose.STANDING)!!
        assertEquals(zone.footAnchor, RoomPoint(stand.feet.x, stand.feet.y))
    }

    @Test fun `corkboard - the note she pins lands on the board, not off to the side`() {
        val sp = ApartmentRules.sprite(b, Station.CORKBOARD, Pose.IDLE)!!
        assertEquals("pinning", sp.frame.id)
        // The pin and note in the picture, as fractions of it (measured on the cut-out).
        val pinX = sp.rect.x + 0.923f * sp.rect.w
        val pinY = sp.rect.y + 0.245f * sp.rect.h
        val board = FurnitureLayout.CORKBOARD.rect(b.aspectRatio)
        assertTrue("pin x $pinX inside the board ${board.x}..${board.right}", pinX in board.x..board.right)
        assertTrue("pin y $pinY inside the board ${board.y}..${board.bottom}", pinY in board.y..board.bottom)
        assertTrue("pin is in the lower half of the board, within her reach", pinY > board.centerY)
        assertTrue("she is not far off the floor", sp.rect.bottom <= b.floorLineY)
        assertTrue("she's still standing near the floor", sp.rect.bottom >= b.floorLineY - 0.07f)
    }

    @Test fun `easel - every state shows the painting chibi, except the result and mood pictures`() {
        fun artAt(state: StaraiState) = ApartmentRules.spriteFor(b, state)!!.frame.id
        val painting = SimTask.IMAGE
        assertEquals("idle at the easel", "painting", artAt(ApartmentRules.moveTo(Station.EASEL)))
        assertEquals("image started (pose motivated)", "painting", artAt(ApartmentRules.simulate(painting, SimEvent.STARTED).copy(movedTo = null)))
        assertEquals("image started", Pose.MOTIVATED, ApartmentRules.poseFor(ApartmentRules.simulate(painting, SimEvent.STARTED)))
        assertEquals("research started, moved to the easel", "painting", artAt(ApartmentRules.simulate(SimTask.RESEARCH, SimEvent.STARTED).copy(movedTo = Station.EASEL)))
        assertEquals("chat started, moved to the easel", "painting", artAt(ApartmentRules.simulate(SimTask.CHAT, SimEvent.STARTED).copy(movedTo = Station.EASEL)))
        // Results keep their own pictures, as at every station.
        assertEquals("done", artAt(ApartmentRules.simulate(painting, SimEvent.COMPLETED)))
        assertEquals("sad", artAt(ApartmentRules.simulate(painting, SimEvent.FAILED)))
    }

    @Test fun `corkboard - her feet are on the floor line`() {
        val sp = ApartmentRules.sprite(b, Station.CORKBOARD, Pose.IDLE)!!
        assertEquals("pinning", sp.frame.id)
        assertEquals(0f, sp.frame.offset.y, 0.0001f)
        assertEquals("feet on the floor line", b.floorLineY, sp.rect.bottom, 0.003f)
    }

    @Test fun `desk - the back-view bust shows above the chair back, and the chair hides its cut-off bottom`() {
        val sp = ApartmentRules.sprite(b, Station.WORKSTATION, Pose.WORKING)!!
        assertEquals("sitting_back", sp.frame.id)
        val chair = FurnitureLayout.CHAIR_BACK.rect(b.aspectRatio)
        val desk = FurnitureLayout.DESK.rect(b.aspectRatio)
        val monitorTop = desk.y + 0.014f * desk.h
        // The top of the chair back is a little below the top of its picture (rounded corners).
        val chairTop = chair.y + 0.03f * chair.h
        assertTrue("skull top below the monitor's top edge", sp.rect.y + 0.098f * sp.rect.h >= monitorTop)
        assertTrue("shoulders (collar top, 0.76 of the picture) show above the chair back", sp.rect.y + 0.76f * sp.rect.h < chairTop)
        assertTrue("cut-off bottom edge is below the chair back's top", sp.rect.bottom > chairTop + 0.005f)
        assertTrue("cut-off bottom edge is above the bottom of the chair's backrest", sp.rect.bottom < chair.y + 0.6f * chair.h)
        // Sideways: the bottom edge (0.08 to 0.91 of the picture's width) fits inside the chair back (its middle 92%).
        val left = sp.rect.x + 0.08f * sp.rect.w
        val right = sp.rect.x + 0.91f * sp.rect.w
        assertTrue("bottom edge left $left", left >= chair.x + 0.04f * chair.w)
        assertTrue("bottom edge right $right", right <= chair.right - 0.04f * chair.w)
    }

    @Test fun `side-view art is mirrored to face the station's way, with its nudge mirrored too`() {
        val sideways = b.copy(poses = b.poses.mapValues { (_, f) -> f.copy(faces = Facing.RIGHT, offset = RoomPoint(0.1f, 0f)) })
        val left = ApartmentRules.sprite(sideways, Station.BOOKSHELF, Pose.IDLE)!! // bookshelf faces left
        val right = ApartmentRules.sprite(sideways, Station.EASEL, Pose.IDLE)!!
        assertTrue(left.mirrored)
        assertFalse(right.mirrored)
        val nudge = 0.1f * b.staraiHeightFrac / b.aspectRatio
        assertEquals(b.zone(Station.BOOKSHELF).footAnchor!!.x - nudge, left.feet.x, 0.0001f)
        assertEquals(b.zone(Station.EASEL).footAnchor!!.x + nudge, right.feet.x, 0.0001f)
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
        assertEquals("sitting_back", art(Pose.WORKING, Station.WORKSTATION, false))
        assertEquals("sitting_back", art(Pose.IDLE, Station.WORKSTATION, false))
        assertEquals("sitting_back", art(Pose.SITTING, Station.WORKSTATION, false))
        assertEquals("sitting", art(Pose.SITTING, Station.COUCH, false))
        assertEquals("pinning", art(Pose.THINKING, Station.CORKBOARD, false))
        assertEquals("pinning", art(Pose.IDLE, Station.CORKBOARD, false))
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
            if (s != Station.EASEL) assertEquals("fist_pump", art(Pose.MOTIVATED, s, false))
            // The Fist pump test button is a mood, so it shows the fist pump even at the easel.
            assertEquals("fist_pump", ApartmentRules.artFor(Pose.MOTIVATED, s, false, moodPicked = true))
            assertEquals("standing", art(Pose.STANDING, s, false))
            if (s != Station.WORKSTATION) assertEquals("sitting", art(Pose.SITTING, s, false))
            assertEquals("painting", art(Pose.PAINTING, s, false))
            assertEquals("listening", art(Pose.LISTENING, s, false))
            assertEquals("reading", art(Pose.READING, s, false))
            assertEquals("pinning", art(Pose.PINNING, s, false))
            // Moving between stations: walking.
            for (p in Pose.entries) assertEquals("walking", art(p, s, true))
        }
        // The mood test row shows all eleven chibi pictures.
        assertEquals(
            setOf("standing", "walking", "sitting", "painting", "sad", "done", "flustered", "fist_pump", "listening", "reading", "pinning"),
            Pose.MOODS.map { it.art }.toSet()
        )
        assertEquals(11, Pose.MOODS.size)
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
