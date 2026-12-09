package com.example

import com.example.ai.PhoneLibraryImageView
import com.example.data.model.ChatImages
import com.example.data.model.MediaFolderEntity
import com.example.data.model.SavedMediaEntity
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LibraryImageViewTest {
    private val folders = listOf(MediaFolderEntity(id = 8, name = "Starai anim - sitting"))
    private val items = (1L..50L).map {
        SavedMediaEntity(id = it, fileName = "fixture", kind = "image",
            label = if (it == 1L || it == 50L) "awkward" else "frame $it", folderId = if (it == 50L) 8L else null)
    }

    @Test fun lookupHasNoListingCapAndDisambiguatesAcrossFolders() {
        fun find(input: JSONObject) = PhoneLibraryImageView.matches(items, folders, input).map { it.id }
        assertEquals(50, find(JSONObject()).size)
        assertEquals(listOf(1L, 50L), find(JSONObject().put("name", "Awkward")))
        assertEquals(listOf(50L), find(JSONObject().put("name", "awkward").put("folder", "Starai anim - sitting")))
        assertEquals(listOf(1L), find(JSONObject().put("name", "awkward").put("folder", "Unsorted")))
        assertEquals(listOf(47L), find(JSONObject().put("picture_id", 47)))
    }

    @Test fun highDetailSizingDoesNotEnlargeOrCrop() {
        assertEquals(512 to 512, ChatImages.viewSize(512, 512))
        assertEquals(2576 to 1288, ChatImages.viewSize(6000, 3000))
        val (w, h) = ChatImages.viewSize(4000, 4000)
        assertEquals(w, h)
        assertTrue(w * h <= 3_755_000)
    }
}
