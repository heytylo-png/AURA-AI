package com.example.ai

import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Base64
import com.example.data.local.SavedMediaDao
import com.example.data.model.ChatImages
import com.example.data.model.LibraryFolders
import com.example.data.model.MediaFolderEntity
import com.example.data.model.MediaLibrary
import com.example.data.model.SavedMediaEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Called only with the user's explicit read-only library consent. */
fun interface LibraryImageView {
    suspend fun view(input: JSONObject?): LibraryViewResult

    /** get_library_image_info: facts read from the files, no pixels sent. */
    suspend fun info(input: JSONObject?): LibraryViewResult =
        LibraryViewResult.error("Picture facts aren't available in this version of the app.")

    companion object {
        const val VIEW_TOOL = "view_library_image"
        const val INFO_TOOL = "get_library_image_info"
    }
}

data class LibraryViewResult(val content: JSONArray, val isError: Boolean = false) {
    companion object {
        fun text(message: String) = JSONObject().put("type", "text").put("text", message)
        fun error(message: String) = LibraryViewResult(JSONArray().put(text(message)), true)
    }
}

/** Looks up only rows in the saved library, never arbitrary phone paths. */
class PhoneLibraryImageView(
    private val context: Context,
    private val dao: SavedMediaDao,
    private val allowed: () -> Boolean
) : LibraryImageView {
    override suspend fun view(input: JSONObject?): LibraryViewResult = withContext(Dispatchers.IO) {
        if (!allowed()) throw CancellationException("Library image sharing was turned off.")
        if (input == null) return@withContext LibraryViewResult.error("Invalid picture selector; pass a picture ID or name.")
        val batch = input.optJSONArray("pictures")
        val selections = if (batch == null) listOf(input) else (0 until batch.length()).map { batch.optJSONObject(it) }
        if (selections.isEmpty()) return@withContext LibraryViewResult.error("No pictures were requested.")
        val items = dao.getAll()
        val folders = dao.getFolders()
        val output = JSONArray()
        var succeeded = false
        for (selector in selections) {
            currentCoroutineContext().ensureActive()
            if (!allowed()) throw CancellationException("Library image sharing was turned off.")
            if (selector == null) {
                output.put(LibraryViewResult.text("Invalid picture selector. No pixels were seen."))
                continue
            }
            val matches = matches(items, folders, selector)
            val exact = selector.has("picture_id") || selector.optString("name").trim().isNotEmpty()
            val namedExactly = selector.has("picture_id") || matches.singleOrNull()?.label?.equals(selector.optString("name").trim(), ignoreCase = true) == true
            if (matches.isEmpty()) {
                output.put(LibraryViewResult.text("No saved picture matched this selector. No pixels were seen."))
                continue
            }
            if (!exact || !namedExactly || matches.size != 1) {
                output.put(LibraryViewResult.text("Matching library entries (metadata only, no pixels). Select by picture_id:\n" +
                    matches.joinToString("\n") { describe(it, folders) }))
                succeeded = true
                continue
            }
            val item = matches.single()
            try {
                val file = MediaLibrary.file(context, item.fileName) ?: error("File is missing.")
                val frameMs = selector.optLong("frame_ms", 0L)
                val viewed = if (MediaLibrary.isVideoName(item.fileName)) viewVideo(file, frameMs) else ChatImages.prepareForViewing(file)
                if (!allowed()) throw CancellationException("Library image sharing was turned off.")
                output.put(LibraryViewResult.text("Actual pixels: " + describe(item, folders) +
                    " | sent dimensions " + viewed.width + " x " + viewed.height +
                    if (MediaLibrary.isVideoName(item.fileName)) " | still near " + frameMs + " ms" else " | uncropped, resized if needed"))
                output.put(JSONObject().put("type", "image").put("source", JSONObject()
                    .put("type", "base64").put("media_type", ClaudeRelayProvider.imageType(viewed.bytes))
                    .put("data", Base64.encodeToString(viewed.bytes, Base64.NO_WRAP))))
                succeeded = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                output.put(LibraryViewResult.text(describe(item, folders) + ": couldn't read the image or requested video frame. No pixels were seen."))
            }
        }
        if (!allowed()) throw CancellationException("Library image sharing was turned off.")
        LibraryViewResult(output, !succeeded)
    }

    override suspend fun info(input: JSONObject?): LibraryViewResult = withContext(Dispatchers.IO) {
        if (!allowed()) throw CancellationException("Library image sharing was turned off.")
        if (input == null) return@withContext LibraryViewResult.error("Invalid picture selector; pass a picture ID or name.")
        val batch = input.optJSONArray("pictures")
        val all = if (batch == null) listOf(input) else (0 until batch.length()).map { batch.optJSONObject(it) }
        if (all.isEmpty()) return@withContext LibraryViewResult.error("No pictures were requested.")
        val selections = all.take(LibraryImageInfo.MAX_BATCH)
        val items = dao.getAll()
        val folders = dao.getFolders()
        val lines = mutableListOf<String>()
        var succeeded = false
        for (selector in selections) {
            currentCoroutineContext().ensureActive()
            if (!allowed()) throw CancellationException("Library image sharing was turned off.")
            if (selector == null) {
                lines += "Invalid picture selector."
                continue
            }
            val matches = matches(items, folders, selector)
            val exact = selector.has("picture_id") || selector.optString("name").trim().isNotEmpty()
            val namedExactly = selector.has("picture_id") || matches.singleOrNull()?.label?.equals(selector.optString("name").trim(), ignoreCase = true) == true
            if (matches.isEmpty()) {
                lines += "No saved picture matched " + selectorText(selector) + "."
                continue
            }
            if (!exact || !namedExactly || matches.size != 1) {
                lines += "Several entries match " + selectorText(selector) + "; ask again by picture_id:\n" +
                    matches.joinToString("\n") { "  " + describe(it, folders) }
                succeeded = true
                continue
            }
            val item = matches.single()
            lines += describe(item, folders) + " | " + try {
                val file = MediaLibrary.file(context, item.fileName) ?: error("missing")
                (if (MediaLibrary.isVideoName(item.fileName)) LibraryImageInfo.forVideo(file) else LibraryImageInfo.forPicture(file))
                    .also { succeeded = true }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "couldn't read the file on the phone"
            }
        }
        if (all.size > selections.size) {
            lines += "Only the first ${LibraryImageInfo.MAX_BATCH} of ${all.size} were checked (limit ${LibraryImageInfo.MAX_BATCH} per call); " +
                "${all.size - selections.size} not checked. Call again for the rest."
        }
        if (!allowed()) throw CancellationException("Library image sharing was turned off.")
        LibraryViewResult(JSONArray().put(LibraryViewResult.text(lines.joinToString("\n"))), !succeeded)
    }

    companion object {
        private fun selectorText(selector: JSONObject): String = listOfNotNull(
            selector.optLong("picture_id", -1).takeIf { selector.has("picture_id") }?.let { "picture id $it" },
            selector.optString("name").trim().takeIf { it.isNotEmpty() }?.let { "\"$it\"" },
            selector.optString("folder").trim().takeIf { it.isNotEmpty() }?.let { "in folder $it" }
        ).joinToString(" ").ifEmpty { "this selector" }

        private fun folderName(item: SavedMediaEntity, folders: List<MediaFolderEntity>) =
            folders.firstOrNull { it.id == item.folderId }?.name ?: LibraryFolders.UNSORTED

        private fun describe(item: SavedMediaEntity, folders: List<MediaFolderEntity>) =
            "[picture id ${item.id}] ${item.label.ifBlank { "(unnamed)" }} | folder: ${folderName(item, folders)}"

        internal fun matches(items: List<SavedMediaEntity>, folders: List<MediaFolderEntity>, selector: JSONObject): List<SavedMediaEntity> {
            val folder = selector.optString("folder").trim()
            val pool = items.filter { folder.isEmpty() || folderName(it, folders).equals(folder, ignoreCase = true) }
            if (selector.has("picture_id")) {
                val id = selector.optLong("picture_id", -1)
                return pool.filter { it.id == id }
            }
            val name = selector.optString("name").trim()
            if (name.isEmpty()) return pool
            val exact = pool.filter { it.label.equals(name, ignoreCase = true) }
            return exact.ifEmpty { pool.filter { it.label.contains(name, ignoreCase = true) } }
        }

        private fun viewVideo(file: File, frameMs: Long): ChatImages.Viewed {
            require(frameMs >= 0L && frameMs <= Long.MAX_VALUE / 1000)
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.path)
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                require(duration == null || duration <= 0 || frameMs < duration) { "Frame time is outside this video." }
                val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val (uw, uh) = if (rotation % 180 != 0) h to w else w to h
                val frame = if (Build.VERSION.SDK_INT >= 27 && uw > 0 && uh > 0) {
                    val (tw, th) = ChatImages.viewSize(uw, uh)
                    retriever.getScaledFrameAtTime(frameMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST, tw, th)
                } else retriever.getFrameAtTime(frameMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                requireNotNull(frame) { "Couldn't decode the requested frame." }
                try {
                    return ChatImages.prepareViewedBitmap(frame)
                } finally {
                    frame.recycle()
                }
            } finally {
                runCatching { retriever.release() }
            }
        }
    }
}
