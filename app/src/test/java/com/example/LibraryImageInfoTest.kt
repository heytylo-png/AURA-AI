package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.LibraryImageInfo
import com.example.ai.PhoneLibraryImageView
import com.example.data.local.AppDatabase
import com.example.data.model.MediaLibrary
import com.example.data.model.SavedMediaEntity
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.UUID

/** get_library_image_info reads sizes and transparency from the real files, one line each. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryImageInfoTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()

    @After fun close() = db.close()

    private fun save(bitmap: Bitmap, png: Boolean): String {
        val name = "lib_${UUID.randomUUID()}." + if (png) "png" else "jpg"
        File(MediaLibrary.dir(context), name).outputStream().use {
            bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, it)
        }
        return name
    }

    /** 40 x 30: left half fully transparent, one column semi-transparent, the rest opaque black. */
    private fun sprite(): Bitmap = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).apply {
        for (x in 0 until 40) for (y in 0 until 30) setPixel(x, y, when {
            x < 20 -> Color.TRANSPARENT
            x == 20 -> Color.argb(128, 0, 0, 0)
            else -> Color.BLACK
        })
    }

    @Test fun countsAndFileTypes() {
        val stats = LibraryImageInfo.alphaStats(intArrayOf(0x00FFFFFF, 0xFF000000.toInt(), 0x80000000.toInt(), 0xFF112233.toInt()))
        assertEquals(LibraryImageInfo.AlphaStats(1, 2, 1), stats)
        assertEquals("transparent 25.0%, opaque 50.0%, semi-transparent 25.0%", stats.describe())
        // A handful of halo pixels never rounds away to 0%.
        assertEquals("transparent 0%, opaque >99.9%, semi-transparent <0.1%", LibraryImageInfo.AlphaStats(0, 100_000, 3).describe())
        assertEquals("JPEG", LibraryImageInfo.fileType(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0)))
        assertEquals("WebP", LibraryImageInfo.fileType("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)))
    }

    @Test fun transparentPngIsToldApartFromBlackFill() {
        val png = File(MediaLibrary.dir(context), save(sprite(), png = true))
        val line = LibraryImageInfo.forPicture(png)
        assertTrue(line, line.startsWith("PNG, 40 x 30 px"))
        assertTrue(line, "alpha channel: yes" in line)
        assertTrue(line, "transparent 50.0%, opaque 47.5%, semi-transparent 2.5%" in line)
        assertEquals(true, LibraryImageInfo.pngHasAlphaChannel(png.readBytes()))
        // 30 edge pixels at alpha 128, 570 solid at 255.
        assertTrue(line, "alpha of non-clear pixels (0-255): min 128, median 255, max 255" in line)

        val jpg = File(MediaLibrary.dir(context), save(sprite(), png = false))
        val jpgLine = LibraryImageInfo.forPicture(jpg)
        assertTrue(jpgLine, jpgLine.startsWith("JPEG, 40 x 30 px"))
        assertTrue(jpgLine, "alpha channel: no (JPEG can't store one)" in jpgLine)
        assertTrue(jpgLine, "black areas are filled, not transparent" in jpgLine)

        val opaque = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        val opaqueLine = LibraryImageInfo.forPicture(File(MediaLibrary.dir(context), save(opaque, png = true)))
        assertFalse(opaqueLine, "transparent 1" in opaqueLine)
        assertTrue(opaqueLine, "dark" in opaqueLine)
        assertFalse(opaqueLine, "alpha of non-clear" in opaqueLine)
    }

    @Test fun alphaSpreadSeparatesNearlyOpaqueFromHalfClear() {
        // Like the stickers: nothing at exactly 255, most pixels just under it.
        val nearly = LibraryImageInfo.alphaStats(IntArray(10) { if (it < 3) 0 else (if (it == 3) 40 else 252) shl 24 })
        assertEquals("alpha of non-clear pixels (0-255): min 40, median 252, max 252", nearly.describeSpread())
        val sum = nearly + LibraryImageInfo.alphaStats(intArrayOf(254 shl 24, 254 shl 24, 254 shl 24, 254 shl 24, 254 shl 24, 254 shl 24, 254 shl 24, 254 shl 24))
        assertEquals("alpha of non-clear pixels (0-255): min 40, median 254, max 254", sum.describeSpread())
        assertEquals(null, LibraryImageInfo.alphaStats(intArrayOf(0, 0)).describeSpread())
    }

    @Test fun lookupMatchesLikeViewAndCapsTheBatch() = runBlocking {
        val dao = db.savedMediaDao()
        val file = save(sprite(), png = true)
        val easel = dao.insert(SavedMediaEntity(fileName = file, kind = MediaLibrary.KIND_IMAGE, label = "easel frame 3"))
        dao.insert(SavedMediaEntity(fileName = file, kind = MediaLibrary.KIND_IMAGE, label = "easel frame 4"))
        val tool = PhoneLibraryImageView(context, dao) { true }
        fun text(input: JSONObject) = runBlocking { tool.info(input) }.content.getJSONObject(0).getString("text")

        val one = text(JSONObject().put("picture_id", easel))
        assertTrue(one, one.startsWith("[picture id $easel] easel frame 3 | folder: Unsorted | PNG, 40 x 30 px"))
        assertEquals(1, one.lines().size)

        val partial = text(JSONObject().put("name", "easel"))
        assertTrue(partial, partial.startsWith("Several entries match \"easel\"; ask again by picture_id:"))
        assertTrue(partial, "easel frame 4" in partial)

        val many = JSONArray().apply { repeat(LibraryImageInfo.MAX_BATCH + 3) { put(JSONObject().put("picture_id", easel)) } }
        val capped = text(JSONObject().put("pictures", many))
        assertEquals(LibraryImageInfo.MAX_BATCH + 1, capped.lines().size)
        assertTrue(capped, capped.lines().last().startsWith("Only the first 20 of 23 were checked"))

        val missing = runBlocking { tool.info(JSONObject().put("name", "nothing like it")) }
        assertTrue(missing.isError)
    }
}
