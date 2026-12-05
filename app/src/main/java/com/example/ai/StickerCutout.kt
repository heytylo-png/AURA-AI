package com.example.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

/**
 * Cuts out a sticker drawn on a flat green background (for image models that can't make transparent
 * ones): green pixels become transparent, and green fringe on the edges is toned down.
 */
object StickerCutout {

    /** Turns [png] (the sticker on green) into a PNG with a transparent background. */
    fun cut(png: ByteArray): ByteArray {
        val source = BitmapFactory.decodeByteArray(png, 0, png.size) ?: throw IllegalArgumentException("not an image")
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        source.recycle()
        val out = Bitmap.createBitmap(cutPixels(pixels, w, h), w, h, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { stream ->
            out.compress(Bitmap.CompressFormat.PNG, 100, stream)
            out.recycle()
            stream.toByteArray()
        }
    }

    /** The cut-out on ARGB pixels: pure work, so it's tested directly. */
    fun cutPixels(pixels: IntArray, w: Int, h: Int): IntArray {
        val out = pixels.copyOf()
        val clear = BooleanArray(out.size)
        for (i in out.indices) {
            if (keyAmount(out[i]) >= 1f) {
                out[i] = 0
                clear[i] = true
            }
        }
        // Edge pixels next to the background: fade the ones that are partly green, and take the green cast off.
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (clear[i] || !nextToClear(clear, x, y, w, h)) continue
            val c = out[i]
            val r = (c shr 16) and 0xff
            val g = (c shr 8) and 0xff
            val b = c and 0xff
            val a = (c ushr 24) and 0xff
            val amount = keyAmount(c)
            val alpha = (a * (1f - amount)).toInt().coerceIn(0, 255)
            val despilled = minOf(g, maxOf(r, b))
            out[i] = (alpha shl 24) or (r shl 16) or (despilled shl 8) or b
        }
        return out
    }

    /** How much a pixel looks like the green background: 0 = not at all, 1 = it is the background. */
    internal fun keyAmount(c: Int): Float {
        val r = (c shr 16) and 0xff
        val g = (c shr 8) and 0xff
        val b = c and 0xff
        val lead = g - maxOf(r, b)
        if (g < 90 || lead <= 30) return 0f
        if (g >= 150 && lead >= 90) return 1f
        return ((lead - 30) / 60f).coerceIn(0f, 0.99f)
    }

    private fun nextToClear(clear: BooleanArray, x: Int, y: Int, w: Int, h: Int): Boolean =
        (x > 0 && clear[y * w + x - 1]) || (x < w - 1 && clear[y * w + x + 1]) ||
            (y > 0 && clear[(y - 1) * w + x]) || (y < h - 1 && clear[(y + 1) * w + x])
}
