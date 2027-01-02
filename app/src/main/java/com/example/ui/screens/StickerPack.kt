package com.example.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/** A private copy, never a group attachment. No storage grants or backup. */
internal class StickerPack(context: Context) {
    private val app = context.applicationContext
    private val target = AtomicFile(File(app.noBackupFilesDir, "group-stickers.png"))
    private val prefs = app.getSharedPreferences("group_sticker_options", Context.MODE_PRIVATE)
    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) { prefs.edit().putBoolean("enabled", value).apply() }

    private fun readLimited(input: InputStream): ByteArray {
        val bytes = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val n = input.read(chunk)
            if (n == -1) break
            require(n > 0 && bytes.size() + n <= 5 * 1024 * 1024)
            bytes.write(chunk, 0, n)
        }
        return bytes.toByteArray()
    }

    private fun decode(data: ByteArray): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        require(bounds.outMimeType == "image/png" && bounds.outWidth == 1254 && bounds.outHeight == 1254)
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(data, 0, data.size))
        require(bitmap.hasAlpha() && bitmap.getPixel(0, 0) ushr 24 == 0)
        return bitmap
    }

    suspend fun load(): Bitmap? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            try { decode(target.openRead().use { readLimited(it) }) } catch (_: Exception) { null }
        }
    }

    suspend fun importPng(uri: Uri): Bitmap = withContext(Dispatchers.IO) {
        val bitmap = decode(requireNotNull(app.contentResolver.openInputStream(uri)).use { readLimited(it) })
        synchronized(lock) {
            val out = target.startWrite()
            try {
                // Re-encode only decoded pixels; discard unrelated source metadata.
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                target.finishWrite(out)
            } catch (failure: Exception) {
                target.failWrite(out)
                throw failure
            }
            enabled = true
        }
        bitmap
    }

    suspend fun remove() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            enabled = false
            target.delete()
            check(!target.baseFile.exists())
        }
    }

    private companion object { val lock = Any() }
}
