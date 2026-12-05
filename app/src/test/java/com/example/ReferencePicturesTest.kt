package com.example

import com.example.ai.MediaPrompts
import com.example.ai.RelayMedia
import com.example.auth.RelayTokenSource
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Saved reference pictures go to the image model with a picture request (issue #92, part 2). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReferencePicturesTest {
    private object Tokens : RelayTokenSource {
        override fun accessId() = "uid"
        override suspend fun idToken(forceRefresh: Boolean) = "token"
    }
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2)

    @Test fun editSendsReferencesAndShape() = runBlocking<Unit> {
        val server = MockWebServer()
        server.start()
        try {
            val media = RelayMedia(server.url("/").toString(), Tokens)
            server.enqueue(MockResponse().setBody("""{"image":"AQID","mediaType":"image/png"}"""))
            media.editImage("starai waving", png, sticker = true, references = listOf(jpeg, jpeg, jpeg, jpeg), shape = "portrait").getOrThrow()
            val body = JSONObject(server.takeRequest().body.readUtf8())
            assertEquals(3, body.getJSONArray("references").length())
            assertEquals("image/jpeg", body.getJSONArray("references").getJSONObject(0).getString("imageType"))
            assertEquals("portrait", body.getString("shape"))
            assertTrue(body.getBoolean("sticker"))

            server.enqueue(MockResponse().setBody("""{"image":"AQID","mediaType":"image/jpeg"}"""))
            media.editImage("a cat", jpeg).getOrThrow()
            val plain = JSONObject(server.takeRequest().body.readUtf8())
            assertFalse(plain.has("references"))
            assertFalse(plain.has("shape"))
        } finally {
            server.shutdown()
        }
    }

    @Test fun noteNamesTheReferences() {
        assertTrue(MediaPrompts.referenceNote(listOf("starai"), editing = false).contains("\"starai\""))
        assertTrue(MediaPrompts.referenceNote(listOf("starai", "momo"), editing = true).startsWith("The first picture is the one to change"))
    }
}
