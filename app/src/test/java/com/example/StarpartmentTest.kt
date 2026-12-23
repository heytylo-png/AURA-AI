package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.apartment.ApartmentPack
import com.example.apartment.ApartmentPrefs
import com.example.apartment.NovaRelay
import com.example.apartment.RoomBrowser
import com.example.apartment.RoomDestination
import com.example.auth.RelayTokenSource
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StarpartmentTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val auth = object : RelayTokenSource {
        override fun accessId() = "test-user"
        override suspend fun idToken(forceRefresh: Boolean) = "test-token"
    }

    @Test fun invalidRoomCannotReplaceAnExistingFile() {
        val dir = File(app.cacheDir, "pack-test").apply { mkdirs() }
        val dest = File(dir, "installed").apply { writeText("prior") }
        try {
            assertTrue(runCatching { ApartmentPack.install("<script/>".byteInputStream(), dest) }.isFailure)
            assertEquals("prior", dest.readText())
            assertEquals(1, dir.listFiles()!!.size)
            assertTrue(runCatching { ApartmentPack.open(dest).close() }.isFailure)
            assertEquals(app.noBackupFilesDir, ApartmentPack.file(app).parentFile)
        } finally { dir.deleteRecursively() }
    }

    @Test fun chatRequiresSeparateOptInAndLocalRoomBlocksExternalAccess() {
        val storage = app.getSharedPreferences("starpartment_local", 0)
        storage.edit().clear().commit()
        try {
            val prefs = ApartmentPrefs(app)
            assertFalse(prefs.novaEnabled)
            prefs.novaEnabled = true
            assertTrue(ApartmentPrefs(app).novaEnabled)
            assertTrue(RoomBrowser.CSP.contains("connect-src 'none'"))
            assertTrue(RoomBrowser.CSP.contains("default-src 'none'"))
            val host = app.assets.open("apartment/host.js").bufferedReader().use { it.readText() }
            assertTrue(host.contains("NovaChat.connect"))
            assertFalse(host.contains("Bearer"))
        } finally { storage.edit().clear().commit() }
    }

    @Test fun navigationOnlyAcceptsExactDestinations() {
        assertEquals(RoomDestination.MORE, RoomDestination.parse("more"))
        assertEquals(RoomDestination.STAR_CHAT, RoomDestination.parse("starChat"))
        assertEquals(RoomDestination.SETTINGS, RoomDestination.parse("settings"))
        assertEquals(RoomDestination.CLASSIC, RoomDestination.parse("classic"))
        for (bad in listOf(null, "", "Settings", "more ", "classic?open=1", "https://example.com", """{"prompt":"Hi"}""")) {
            assertNull(RoomDestination.parse(bad))
        }
    }

    @Test fun roomStyleAndControlsAreLoadedBeforeTheHostReadinessCheck() {
        fun read(name: String) = app.assets.open("apartment/$name").bufferedReader().use { it.readText() }
        val script = RoomBrowser.hostScript(app.assets, reduceMotion = true)
        assertTrue(script.startsWith("window.auraReduceMotion = true;"))
        val style = script.indexOf(JSONObject.quote(read("room.css")))
        val controls = script.indexOf(read("room.js"))
        assertTrue(style >= 0 && controls > style)
        assertTrue(script.endsWith(read("host.js")))
        assertTrue(script.contains("aura.navigation.v1"))
        assertTrue(script.contains("apartmentBack"))
    }

    @Test fun novaSendsOnlyTheCurrentTurnAndWhitelistedFields() = runBlocking<Unit> {
        val server = MockWebServer()
        server.start()
        try {
            val nova = NovaRelay(server.url("/").toString(), auth)
            val message = JSONObject("""{"prompt":"Hi","history":"private","state":{"room":"Living room","events":["private"],"music":true}}""")
            server.enqueue(MockResponse().setBody("""{"text":"Hi there","style":"fake","audio":"bad"}"""))
            val reply = nova.ask(message)
            assertEquals("Hi there", reply.getString("text"))
            assertEquals("soft", reply.getString("style"))
            assertFalse(reply.has("audio"))
            val sent = server.takeRequest()
            assertEquals("/v1/nova", sent.path)
            assertEquals("Bearer test-token", sent.getHeader("Authorization"))
            val data = sent.body.readUtf8()
            assertFalse(data.contains("private"))
            assertTrue(JSONObject(data).getJSONObject("state").getBoolean("music"))
            server.enqueue(MockResponse().setResponseCode(503).setBody("private"))
            val error = nova.ask(message).getString("error")
            assertFalse(error.contains("private"))
            assertTrue(nova.ask(message.put("prompt", "x".repeat(601))).has("error"))
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }
}
