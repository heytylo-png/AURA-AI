package com.example

import android.app.Application
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import com.example.apartment.PaintingAnimation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaintingAnimationTest {
    @Test fun `face sets match the current painting phase`() {
        assertEquals(0, PaintingAnimation.index(0, false, 0))
        assertEquals(1, PaintingAnimation.index(0, true, 2))
        assertEquals(2, PaintingAnimation.index(0, false, 1))
        assertEquals(3, PaintingAnimation.index(0, false, 2))
        assertEquals(4, PaintingAnimation.index(1, false, 0))
        assertEquals(5, PaintingAnimation.index(1, true, 2))
        assertEquals(6, PaintingAnimation.index(1, false, 1))
        assertEquals(7, PaintingAnimation.index(1, false, 2))
        for (mouth in 0..2) for (blink in listOf(false, true)) {
            assertEquals(8, PaintingAnimation.index(2, blink, mouth))
            assertEquals(9, PaintingAnimation.index(3, blink, mouth))
        }
    }
    @Test fun `all art is square transparent and has identical lower body`() {
        val app: Application = ApplicationProvider.getApplicationContext()
        var reference: IntArray? = null
        assertEquals(10, PaintingAnimation.art.distinct().size)
        for (id in PaintingAnimation.art) {
            val bmp = app.resources.openRawResource(id).use { BitmapFactory.decodeStream(it) }
            assertEquals(1024, bmp.width)
            assertEquals(1024, bmp.height)
            assertEquals(0, bmp.getPixel(0, 0) ushr 24)
            val lower = IntArray(1024 * 384)
            bmp.getPixels(lower, 0, 1024, 0, 640, 1024, 384)
            if (reference == null) reference = lower
            else assertTrue(reference.contentEquals(lower))
            bmp.recycle()
        }
    }
}
