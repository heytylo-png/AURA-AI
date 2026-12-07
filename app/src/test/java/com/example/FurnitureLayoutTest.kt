package com.example

import android.app.Application
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import com.example.apartment.ApartmentBlueprint
import com.example.apartment.ApartmentCamera
import com.example.apartment.FurnitureLayer
import com.example.apartment.FurnitureLayout
import com.example.apartment.RoomPoint
import com.example.apartment.Station
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Starai's apartment Build 04: the furniture pictures, their anchors and sizes, and their layering. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FurnitureLayoutTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val b = ApartmentBlueprint.load(app)
    private val all = FurnitureLayout.PIECES + FurnitureLayout.STARAI_SITTING

    @Test fun `the layout passes its checks and every station has furniture`() {
        assertTrue(FurnitureLayout.problems(b.aspectRatio).toString(), FurnitureLayout.problems(b.aspectRatio).isEmpty())
        assertNull("the window stays decoration", FurnitureLayout.WINDOW.station)
    }

    @Test fun `each picture is bundled, matches its size in the layout, has a transparent background and no pink fringe`() {
        for (p in all) {
            val bmp = app.resources.openRawResource(p.art).use { BitmapFactory.decodeStream(it) }
            assertEquals(p.id, p.widthPx, bmp.width)
            assertEquals(p.id, p.heightPx, bmp.height)
            assertTrue("${p.id} longest side", maxOf(bmp.width, bmp.height) <= 1024)
            var transparent = 0
            var pink = 0
            for (y in 0 until bmp.height step 2) for (x in 0 until bmp.width step 2) {
                val c = bmp.getPixel(x, y)
                val a = c ushr 24
                val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val bl = c and 0xFF
                if (a == 0) transparent++
                // A visible, semi-transparent edge pixel that is clearly magenta: left-over key colour. (Fainter
                // pixels aren't checked: Android stores colours premultiplied, so their colour is just rounding.)
                if (a in 40..250 && r > 170 && bl > 170 && g < 90) pink++
            }
            assertTrue("${p.id}: no transparent background", transparent > 0)
            assertTrue("${p.id}: $pink pink fringe pixels", pink < 5)
        }
    }

    @Test fun `pieces stand on their anchors - floor pieces on the floor, wall pieces on the wall`() {
        for (p in FurnitureLayout.PIECES) {
            val r = p.rect(b.aspectRatio)
            val a = p.anchorInRoom
            assertEquals(p.id, a.y, r.y + p.anchor.y * r.h, 0.0001f)
            assertEquals(p.id, a.x, r.x + p.anchor.x * r.w, 0.0001f)
            if (p.layer == FurnitureLayer.WALL) assertTrue("${p.id} hangs on the wall", r.bottom < FurnitureLayout.FLOOR - 0.2f)
            else assertTrue("${p.id} stands on the floor", a.y >= FurnitureLayout.FLOOR - 0.001f && a.y <= 0.9f)
        }
    }

    @Test fun `the easel is anchored at its legs, left of the picture's middle, because of the stool`() {
        val e = FurnitureLayout.EASEL
        assertTrue(e.anchor.x < 0.4f)
        val r = e.rect(b.aspectRatio)
        assertTrue("the stool stays in the room", r.right <= 1f)
        assertTrue("the easel's legs are left of the picture's middle", e.anchorInRoom.x < r.centerX)
    }

    @Test fun `the camera still frames each piece, and each piece overlaps its station's touch area`() {
        for (p in FurnitureLayout.PIECES.filter { it.station != null && it.layer != FurnitureLayer.FRONT }) {
            val s = p.station!!
            val r = p.rect(b.aspectRatio)
            val f = ApartmentCamera.frameFor(b, s)
            assertTrue("${p.id} centre in its camera frame", r.centerX in f.left..(f.left + f.span) && r.centerY in f.top..(f.top + f.span))
            val hit = b.zone(s).hitRect!!
            assertTrue("${p.id} overlaps its touch area", r.overlaps(hit))
        }
    }

    @Test fun `at the workstation she sits between the desk and the chair back, and the chair hides her lower half`() {
        val order = FurnitureLayer.entries
        assertTrue(order.indexOf(FurnitureLayout.DESK.layer) < order.indexOf(FurnitureLayout.STARAI_SITTING.layer))
        assertTrue(order.indexOf(FurnitureLayout.STARAI_SITTING.layer) < order.indexOf(FurnitureLayout.CHAIR_BACK.layer))
        assertTrue(FurnitureLayout.seatedAt(Station.WORKSTATION))
        for (s in Station.entries - Station.WORKSTATION) assertTrue(!FurnitureLayout.seatedAt(s))
        val her = FurnitureLayout.STARAI_SITTING.rect(b.aspectRatio)
        val chair = FurnitureLayout.CHAIR_BACK.rect(b.aspectRatio)
        assertTrue("her head shows above the chair", her.y < chair.y)
        assertTrue("her lower half is behind the chair", her.bottom > chair.y && her.bottom < chair.bottom)
        assertTrue("she's narrower than the chair", her.x >= chair.x && her.right <= chair.right)
        assertTrue("the chair stands in front of the desk", FurnitureLayout.CHAIR_BACK.anchorInRoom.y > FurnitureLayout.DESK.anchorInRoom.y)
    }

    @Test fun `a nudge moves a piece without changing its base`() {
        val moved = FurnitureLayout.COUCH.copy(offset = RoomPoint(0.01f, -0.02f))
        assertEquals(FurnitureLayout.COUCH.rect().x + 0.01f, moved.rect().x, 0.0001f)
        assertEquals(FurnitureLayout.COUCH.rect().y - 0.02f, moved.rect().y, 0.0001f)
        assertEquals(FurnitureLayout.COUCH.base, moved.base)
    }
}
