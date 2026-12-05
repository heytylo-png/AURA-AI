package com.example

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.example.ai.RelayMedia
import com.example.ai.StickerCutout
import com.example.auth.RelayTokenSource
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

/** Stickers from image models without transparency come on green; the app cuts the green out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StickerCutoutTest {
    private val green = Color.rgb(0, 255, 0)
    private val white = Color.rgb(255, 255, 255)
    private val pink = Color.rgb(240, 120, 170)
    private val skin = Color.rgb(250, 220, 200)

    @Test fun `the green background, even in gaps inside the subject, becomes transparent and the subject stays`() {
        // 5x3: green border, a white outline, pink and skin inside, and a green gap (like inside heart-hands).
        val pixels = intArrayOf(
            green, green, green, green, green,
            green, white, pink, green, skin,
            green, green, green, green, green,
        )
        val out = StickerCutout.cutPixels(pixels, 5, 3)
        for (i in listOf(0, 1, 2, 3, 4, 5, 8, 10, 14)) assertEquals("pixel $i", 0, Color.alpha(out[i]))
        assertEquals(white, out[6])
        assertEquals(pink, out[7])
        assertEquals(skin, out[9])
    }

    @Test fun `a green-tinged edge pixel is softened and loses its green cast, other colors are untouched`() {
        val fringe = Color.rgb(120, 200, 110) // half green, half outline
        val out = StickerCutout.cutPixels(intArrayOf(green, fringe, white), 3, 1)
        assertEquals(0, Color.alpha(out[0]))
        val edge = out[1]
        assertTrue("partly see-through", Color.alpha(edge) in 1..254)
        assertTrue("green cast removed", Color.green(edge) <= maxOf(Color.red(edge), Color.blue(edge)))
        assertEquals(white, out[2])
        // Ordinary colors, even greenish ones a subject might have, are left alone.
        for (c in listOf(Color.rgb(90, 140, 90), Color.rgb(30, 60, 200), Color.BLACK, pink)) {
            assertEquals(c, StickerCutout.cutPixels(intArrayOf(c), 1, 1)[0])
        }
    }

    @Test fun `a PNG on green comes back as a PNG with transparent corners`() {
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(green)
        for (x in 3..4) for (y in 3..4) bitmap.setPixel(x, y, pink)
        val png = ByteArrayOutputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it); it.toByteArray() }
        val cut = StickerCutout.cut(png)
        assertTrue(cut.take(4) == listOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()))
        val back = BitmapFactory.decodeByteArray(cut, 0, cut.size)
        assertEquals(0, Color.alpha(back.getPixel(0, 0)))
        assertEquals(0, Color.alpha(back.getPixel(7, 7)))
        assertEquals(pink, back.getPixel(3, 3))
    }

    @Test fun `a sticker the relay marks as keyed arrives cut out, while a transparent one is kept as it is`() = runBlocking<Unit> {
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(green)
        bitmap.setPixel(1, 1, pink)
        val png = ByteArrayOutputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it); it.toByteArray() }
        val b64 = android.util.Base64.encodeToString(png, android.util.Base64.NO_WRAP)
        val server = MockWebServer()
        server.start()
        try {
            val tokens = object : RelayTokenSource {
                override fun accessId(): String = "uid"
                override suspend fun idToken(forceRefresh: Boolean): String = "token"
            }
            val media = RelayMedia(server.url("/").toString(), tokens)
            server.enqueue(MockResponse().setBody(JSONObject().put("image", b64).put("mediaType", "image/png").put("keyColor", "00ff00").toString()))
            val keyed = media.generateImage("Starai making heart-hands", "square", sticker = true).getOrThrow()
            assertTrue(keyed.png)
            val cut = BitmapFactory.decodeByteArray(keyed.bytes, 0, keyed.bytes.size)
            assertEquals(0, Color.alpha(cut.getPixel(0, 0)))
            assertEquals(pink, cut.getPixel(1, 1))

            server.enqueue(MockResponse().setBody(JSONObject().put("image", b64).put("mediaType", "image/png").toString()))
            val plain = media.generateImage("x", "square", sticker = true).getOrThrow()
            assertTrue(plain.bytes.contentEquals(png))
        } finally {
            server.shutdown()
        }
    }
}
