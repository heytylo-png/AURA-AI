package com.example.data.model

import android.graphics.Bitmap
import kotlin.math.abs

/** On-device preview scoring only. A visual difference is not an action label. */
internal object VideoMotion {
    private const val SIDE = 64
    private const val TILE = 8
    private const val MIN_CHANGE = 7
    data class Pick(val time: Long, val score: Int, val replace: Long? = null)

    fun preview(bitmap: Bitmap): IntArray {
        val small = Bitmap.createScaledBitmap(bitmap, SIDE, SIDE, true)
        val pixels = IntArray(SIDE * SIDE)
        try {
            small.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        } finally {
            if (small !== bitmap) small.recycle()
        }
        for (i in pixels.indices) {
            val rgb = pixels[i]
            pixels[i] = (77 * ((rgb shr 16) and 255) + 150 * ((rgb shr 8) and 255) + 29 * (rgb and 255)) shr 8
        }
        return pixels
    }

    // Remove a global brightness shift and favor localized changes over camera motion.
    // A small hand or face should not need to change the entire picture.
    fun change(a: IntArray, b: IntArray): Int {
        val shift = (a.sum() - b.sum()) / a.size
        val tiles = IntArray((SIDE / TILE) * (SIDE / TILE))
        for (i in a.indices) {
            val delta = (abs(a[i] - b[i] - shift) - 10).coerceAtLeast(0)
            tiles[i / SIDE / TILE * (SIDE / TILE) + i % SIDE / TILE] += delta
        }
        val local = tiles.maxOrNull()!! / (TILE * TILE)
        return local - tiles.sum() / (2 * a.size)
    }

    // Cover the clip in passes so a slow decoder doesn't spend every probe at the start.
    fun probes(times: List<Long>): List<Pair<Long, Long>> {
        val gaps = times.zipWithNext().filter { (a, b) -> b - a >= 300 }
        return listOf(0, 2, 1, 3).flatMap { pass -> gaps.filterIndexed { i, _ -> i % 4 == pass } }.take(24)
    }

    fun candidate(left: Long, right: Long, a: IntArray, middle: IntArray, b: IntArray,
                  previous: IntArray?, next: IntArray?): Pick? {
        // A hard cut already represented by either neighbor needs no extra image.
        val score = minOf(change(a, middle), change(middle, b))
        if (score < MIN_CHANGE) return null
        // At capacity only trade an interior sample from a run of nearly identical
        // previews, and only after its replacement has been successfully decoded.
        val replace = when {
            change(a, b) >= 3 -> null
            previous != null && change(previous, a) < 3 -> left
            next != null && change(b, next) < 3 -> right
            else -> null
        }
        return Pick(left + (right - left) / 2, score, replace)
    }

    fun select(candidates: List<Pick>, slots: Int, speech: List<Long>): List<Pick> {
        val result = mutableListOf<Pick>()
        val allowance = if (slots == 0) 2 else minOf(3, slots - minOf(speech.size, (slots + 1) / 2))
        for (pick in candidates.sortedByDescending { it.score }) {
            if (result.size >= allowance) break
            if (slots == 0 && pick.replace == null) continue
            if (result.any { abs(it.time - pick.time) < 600 || (slots == 0 && abs(it.replace!! - pick.replace!!) < 2000) }) continue
            result += if (slots == 0) pick else pick.copy(replace = null)
        }
        return result
    }
}
