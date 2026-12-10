package com.example.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.os.Build
import java.io.File
import java.util.Locale

/**
 * Facts about a saved picture or video, read from the real file (never from its saved description):
 * size, file type, whether it has an alpha channel, and how much of it is see-through. One short line each.
 */
object LibraryImageInfo {
    /** Most pictures one get_library_image_info call checks; the rest are named as skipped. */
    const val MAX_BATCH = 20

    /** Pixels are counted in strips this tall, so a big picture never sits in memory whole. */
    private const val STRIP_ROWS = 256

    /** Counts of fully transparent (alpha 0), fully opaque (255) and in-between pixels. */
    data class AlphaStats(val transparent: Long, val opaque: Long, val semi: Long) {
        /** How many pixels have each alpha value (index 0-255); only the counts above decide equality. */
        val levels = LongArray(256)

        val total get() = transparent + opaque + semi
        operator fun plus(o: AlphaStats) = AlphaStats(transparent + o.transparent, opaque + o.opaque, semi + o.semi).also { sum ->
            for (i in 0..255) sum.levels[i] = levels[i] + o.levels[i]
        }

        /**
         * Lowest, middle and highest alpha among pixels that aren't fully clear (1-255), so "0% opaque"
         * can be told apart as "just under 255" or "half see-through". Null when none are counted.
         */
        fun describeSpread(): String? {
            val n = (1..255).sumOf { levels[it] }
            if (n == 0L) return null
            val min = (1..255).first { levels[it] > 0 }
            val max = (255 downTo 1).first { levels[it] > 0 }
            var seen = 0L
            val median = (1..255).first { seen += levels[it]; seen * 2 >= n }
            return "alpha of non-clear pixels (0-255): min $min, median $median, max $max"
        }

        fun describe(): String {
            if (total == 0L) return "no pixels counted"
            return "transparent ${pct(transparent)}, opaque ${pct(opaque)}, semi-transparent ${pct(semi)}"
        }

        private fun pct(n: Long): String {
            val p = n * 100.0 / total
            // Never round a few pixels down to 0% or nearly all of them up to 100%: halos are a few pixels.
            return when {
                n == 0L -> "0%"
                n == total -> "100%"
                p < 0.1 -> "<0.1%"
                p > 99.9 -> ">99.9%"
                else -> String.format(Locale.US, "%.1f%%", p)
            }
        }
    }

    fun alphaStats(pixels: IntArray, count: Int = pixels.size): AlphaStats {
        var t = 0L
        var o = 0L
        var s = 0L
        val levels = LongArray(256)
        for (i in 0 until count) {
            val alpha = pixels[i] ushr 24
            levels[alpha]++
            when (alpha) {
                0 -> t++
                255 -> o++
                else -> s++
            }
        }
        return AlphaStats(t, o, s).also { levels.copyInto(it.levels) }
    }

    /** The file type from its first bytes, not its name. */
    fun fileType(head: ByteArray): String = when {
        head.startsWith(0x89, 'P'.code, 'N'.code, 'G'.code) -> "PNG"
        head.startsWith(0xFF, 0xD8, 0xFF) -> "JPEG"
        head.size >= 12 && head.startsWith('R'.code, 'I'.code, 'F'.code, 'F'.code) &&
            String(head, 8, 4, Charsets.US_ASCII) == "WEBP" -> "WebP"
        head.startsWith('G'.code, 'I'.code, 'F'.code) -> "GIF"
        head.size >= 12 && String(head, 4, 4, Charsets.US_ASCII) == "ftyp" -> "MP4/MOV"
        head.startsWith(0x1A, 0x45, 0xDF, 0xA3) -> "WebM"
        else -> "unknown type"
    }

    /**
     * Whether a PNG stores transparency: colour type 4 or 6 (grey or colour with alpha), or a tRNS chunk.
     * Null when [bytes] isn't a PNG.
     */
    fun pngHasAlphaChannel(bytes: ByteArray): Boolean? {
        if (fileType(bytes) != "PNG" || bytes.size < 33) return null
        val colourType = bytes[25].toInt() and 0xFF
        if (colourType == 4 || colourType == 6) return true
        var at = 8
        while (at + 8 <= bytes.size) {
            val length = ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
                ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)
            val type = String(bytes, at + 4, 4, Charsets.US_ASCII)
            if (type == "tRNS") return true
            if (type == "IDAT" || type == "IEND" || length < 0) return false
            at += 12 + length
        }
        return false
    }

    private fun ByteArray.startsWith(vararg values: Int) =
        size >= values.size && values.indices.all { (this[it].toInt() and 0xFF) == values[it] }

    private fun size(bytes: Long): String = when {
        bytes >= 1_048_576 -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
        bytes >= 1024 -> "${bytes / 1024} KB"
        else -> "$bytes B"
    }

    /** The facts line for a picture file (everything after the picture's id and name). */
    fun forPicture(file: File): String {
        val head = file.inputStream().use { input ->
            // Enough for the PNG header chunks before the pixel data in almost every file.
            val buffer = ByteArray(64 * 1024)
            val n = input.read(buffer).coerceAtLeast(0)
            buffer.copyOf(n)
        }
        val type = fileType(head)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "That image couldn't be read." }
        val w = bounds.outWidth
        val h = bounds.outHeight
        val parts = mutableListOf("$type, $w x $h px, ${size(file.length())}")

        val declaredAlpha = when (type) {
            "PNG" -> pngHasAlphaChannel(head)
            "JPEG" -> false
            else -> null
        }
        if (declaredAlpha == false) {
            parts += "alpha channel: no" + if (type == "JPEG") " (JPEG can't store one)" else ""
            parts += "all pixels opaque; dark or black areas are filled, not transparent"
            return parts.joinToString(" | ")
        }
        val (stats, sampled) = countAlpha(file, w, h)
        parts += "alpha channel: " + when (declaredAlpha) {
            true -> "yes"
            else -> if (stats.transparent + stats.semi > 0) "yes" else "none found"
        }
        parts += stats.describe() + if (sampled) " (estimated from a smaller copy)" else ""
        if (stats.transparent + stats.semi > 0) stats.describeSpread()?.let { parts += it }
        if (stats.transparent == 0L && stats.semi == 0L) parts += "no see-through pixels; dark areas are filled"
        return parts.joinToString(" | ")
    }

    /** Alpha counts over every pixel, in strips; falls back to a smaller copy if strips can't be read. */
    private fun countAlpha(file: File, w: Int, h: Int): Pair<AlphaStats, Boolean> {
        runCatching { return countInStrips(file, w, h) to false }
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPremultiplied = false
            var sample = 1
            while ((w.toLong() / (sample * 2)) * (h / (sample * 2)) >= 4_000_000L) sample *= 2
            inSampleSize = sample
        }
        val bitmap = BitmapFactory.decodeFile(file.path, options) ?: error("That image couldn't be read.")
        try {
            return countBitmap(bitmap) to (options.inSampleSize > 1)
        } finally {
            bitmap.recycle()
        }
    }

    private fun countInStrips(file: File, w: Int, h: Int): AlphaStats {
        val decoder = if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(file.path)
        else @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(file.path, false)
        requireNotNull(decoder)
        try {
            val options = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inPremultiplied = false
            }
            var total = AlphaStats(0, 0, 0)
            var top = 0
            while (top < h) {
                val bottom = minOf(h, top + STRIP_ROWS)
                val strip = decoder.decodeRegion(Rect(0, top, w, bottom), options) ?: error("Couldn't read part of the image.")
                try {
                    check(strip.width == w && strip.height == bottom - top) { "Strip came back resized." }
                    total += countBitmap(strip)
                } finally {
                    strip.recycle()
                }
                top = bottom
            }
            return total
        } finally {
            decoder.recycle()
        }
    }

    private fun countBitmap(bitmap: Bitmap): AlphaStats {
        if (!bitmap.hasAlpha()) return (bitmap.width.toLong() * bitmap.height).let { n -> AlphaStats(0, n, 0).also { it.levels[255] = n } }
        val row = IntArray(bitmap.width)
        var total = AlphaStats(0, 0, 0)
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            total += alphaStats(row)
        }
        return total
    }

    /** The facts line for a saved video. */
    fun forVideo(file: File): String {
        val head = ByteArray(16).also { buffer -> file.inputStream().use { it.read(buffer) } }
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.path)
            fun meta(key: Int) = retriever.extractMetadata(key)
            val w = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val h = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            val rotation = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val durationMs = meta(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            val (dw, dh) = if (rotation % 180 != 0) h to w else w to h
            return listOfNotNull(
                "video (${fileType(head)})" + (if (dw != null && dh != null) ", $dw x $dh px" else "") + ", ${size(file.length())}",
                durationMs?.let { String.format(Locale.US, "duration %.2f s", it / 1000.0) },
                "no alpha channel (video frames are opaque)"
            ).joinToString(" | ")
        } finally {
            runCatching { retriever.release() }
        }
    }
}
