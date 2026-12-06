package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.actions.ActionExecutor
import com.example.actions.ActionResult
import com.example.ai.CloudHistory
import com.example.ai.CloudProposals
import com.example.ai.ToolCall
import com.example.data.local.AppDatabase
import com.example.data.model.ActionStatus
import com.example.data.model.ActionType
import com.example.spotify.PlayResult
import com.example.spotify.SpotifyAuth
import com.example.spotify.SpotifyClient
import com.example.spotify.SpotifyMatch
import com.example.spotify.SpotifyNotConnected
import com.example.spotify.SpotifyStore
import com.example.spotify.SpotifyTrack
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Spotify for drives: PKCE sign-in, the opener, the shared playlist, and song suggestions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SpotifyTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store = SpotifyStore(app).apply { signOut(); openerTrackUri = null; clientId = "0123456789abcdef0123456789abcdef" }
    private val server = MockWebServer().apply { start() }
    private var now = 1_800_000_000_000L
    private val requests = mutableListOf<String>()

    @After fun close() = server.shutdown()

    private fun client() = SpotifyClient(store, accountsBase = server.url("/").toString().trimEnd('/'), apiBase = server.url("/").toString().trimEnd('/'), clock = { now })

    private fun json(code: Int, body: Any = "") = MockResponse().setResponseCode(code).setBody(body.toString())

    private fun serve(handler: (method: String, path: String, body: String) -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: ""
                val body = request.body.readUtf8()
                synchronized(requests) { requests += "${request.method} $path" }
                return handler(request.method ?: "", path, body)
            }
        }
    }

    private fun signedIn() {
        store.accessToken = "token-a"
        store.refreshToken = "refresh-a"
        store.expiresAt = now + 3_600_000
    }

    private fun track(uri: String, name: String, vararg artists: String) = JSONObject().put("uri", uri).put("name", name)
        .put("artists", JSONArray().apply { artists.forEach { put(JSONObject().put("name", it)) } })

    private fun search(vararg tracks: JSONObject) = JSONObject().put("tracks", JSONObject().put("items", JSONArray(tracks.toList())))

    @Test fun pkceMatchesTheStandardExampleAndTheSignInPageAsksForTheRightThings() {
        // RFC 7636, appendix B.
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", SpotifyAuth.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        val v = SpotifyAuth.randomToken()
        assertTrue(v.length in 43..128 && v.matches(Regex("[A-Za-z0-9_-]+")))
        val url = SpotifyAuth.authorizeUrl(" 0123456789abcdef0123456789abcdef ", "ch", "st")
        assertTrue(url.startsWith("https://accounts.spotify.com/authorize?"))
        assertTrue(url.contains("client_id=0123456789abcdef0123456789abcdef&"))
        assertTrue(url.contains("code_challenge_method=S256") && url.contains("code_challenge=ch") && url.contains("state=st"))
        assertTrue(url.contains("redirect_uri=aura-spotify%3A%2F%2Fcallback"))
        assertTrue(url.contains("scope=user-modify-playback-state%20user-read-playback-state%20playlist-modify-private"))
        assertFalse(url.contains("secret"))
        assertTrue(SpotifyAuth.validClientId("0123456789ABCDEF0123456789abcdef"))
        assertFalse(SpotifyAuth.validClientId("not-an-id"))
    }

    @Test fun theRedirectIsOnlyAcceptedForTheSignInStartedHere() {
        assertEquals(SpotifyAuth.Callback.Code("abc"), SpotifyAuth.parseCallback("aura-spotify://callback?code=abc&state=s1", "s1"))
        assertTrue(SpotifyAuth.parseCallback("aura-spotify://callback?code=abc&state=other", "s1") is SpotifyAuth.Callback.Failed)
        assertTrue(SpotifyAuth.parseCallback("aura-spotify://callback?code=abc&state=s1", null) is SpotifyAuth.Callback.Failed)
        assertTrue(SpotifyAuth.parseCallback("https://evil.example/callback?code=abc&state=s1", "s1") is SpotifyAuth.Callback.Failed)
        val denied = SpotifyAuth.parseCallback("aura-spotify://callback?error=access_denied&state=s1", "s1")
        assertEquals("Spotify sign-in was cancelled.", (denied as SpotifyAuth.Callback.Failed).message)
    }

    @Test fun signInStoresTokensAndTheyRefreshOnTheirOwn() = runBlocking {
        store.pendingVerifier = "verifier-1"
        store.pendingState = "st"
        var refreshBody = ""
        serve { _, path, body ->
            when {
                path == "/api/token" && body.contains("grant_type=authorization_code") -> {
                    assertTrue(body.contains("code_verifier=verifier-1") && body.contains("code=c1") && !body.contains("secret"))
                    json(200, JSONObject().put("access_token", "token-1").put("refresh_token", "refresh-1").put("expires_in", 3600))
                }
                path == "/api/token" -> { refreshBody = body; json(200, JSONObject().put("access_token", "token-2").put("expires_in", 3600)) }
                path.startsWith("/v1/search") -> json(200, search(track("spotify:track:9", "9", "Dean Blunt")))
                else -> json(404)
            }
        }
        val c = client()
        c.exchange("c1")
        assertEquals(listOf("token-1", "refresh-1"), listOf(store.accessToken, store.refreshToken))
        assertNull(store.pendingVerifier)
        assertTrue(store.connected)
        now += 3_600_000 // expired
        assertEquals("spotify:track:9", c.search("9", "Dean Blunt")?.uri)
        assertTrue(refreshBody.contains("grant_type=refresh_token") && refreshBody.contains("refresh_token=refresh-1"))
        assertEquals("token-2", store.accessToken)
        assertEquals("refresh-1", store.refreshToken) // kept when Spotify doesn't send a new one
    }

    @Test fun aRefusedRefreshSignsOut() = runBlocking {
        signedIn()
        store.expiresAt = 0
        serve { _, _, _ -> json(400, JSONObject().put("error", "invalid_grant")) }
        val e = runCatching { client().search("x", null) }.exceptionOrNull()
        assertTrue(e is SpotifyNotConnected)
        assertFalse(store.connected)
    }

    @Test fun theOpenerIsFoundOncePlayedOnTheActiveDeviceAndFailuresAreGentle() = runBlocking {
        signedIn()
        var playStatus = 204
        var devices = JSONArray().put(JSONObject().put("id", "tv").put("type", "TV")).put(JSONObject().put("id", "car").put("is_active", true))
        serve { method, path, body ->
            when {
                path.startsWith("/v1/search") -> json(200, search(track("spotify:track:other", "9 Lives", "Someone"), track("spotify:track:nine", "9", "Dean Blunt")))
                path == "/v1/me/player/devices" -> json(200, JSONObject().put("devices", devices))
                method == "PUT" && path.startsWith("/v1/me/player/play") -> {
                    assertEquals("/v1/me/player/play?device_id=car", path)
                    assertEquals("spotify:track:nine", JSONObject(body).getJSONArray("uris").getString(0))
                    json(playStatus, if (playStatus == 403) JSONObject().put("error", JSONObject().put("reason", "PREMIUM_REQUIRED")) else "")
                }
                else -> json(404)
            }
        }
        val c = client()
        assertEquals(PlayResult.Played, c.playOpener())
        assertEquals("spotify:track:nine", store.openerTrackUri)
        assertEquals(1, requests.count { it.startsWith("GET /v1/search") })
        c.playOpener()
        assertEquals("searched only once", 1, requests.count { it.startsWith("GET /v1/search") })

        playStatus = 403
        assertEquals(PlayResult.PremiumRequired, c.playOpener())
        devices = JSONArray()
        assertEquals(PlayResult.NoDevice("spotify:track:nine"), c.playOpener())
    }

    @Test fun theSharedPlaylistIsReusedOrMade() = runBlocking {
        signedIn()
        var existing = true
        var created: JSONObject? = null
        serve { method, path, body ->
            when {
                path.startsWith("/v1/me/playlists") && method == "GET" -> json(200, JSONObject().put("next", JSONObject.NULL).put("items", JSONArray().apply {
                    put(JSONObject().put("id", "p0").put("name", "Road"))
                    if (existing) put(JSONObject().put("id", "p1").put("name", "starai x TYLO"))
                }))
                path == "/v1/me/playlists" && method == "POST" -> { created = JSONObject(body); json(201, JSONObject().put("id", "new1")) }
                else -> json(404)
            }
        }
        assertEquals("p1", client().ensurePlaylist())
        assertEquals("p1", store.playlistId)
        store.playlistId = null
        existing = false
        assertEquals("new1", client().ensurePlaylist())
        assertEquals(SpotifyClient.PLAYLIST_NAME, created!!.getString("name"))
        assertEquals(false, created!!.getBoolean("public"))
    }

    @Test fun anApprovedSongIsFoundAndAddedWithTheOlderEndpointAsAFallback() = runBlocking {
        signedIn()
        store.playlistId = "p1"
        serve { method, path, body ->
            when {
                path.startsWith("/v1/search") -> json(200, search(track("spotify:track:s1", "Nights", "Frank Ocean")))
                method == "POST" && path == "/v1/playlists/p1/items" -> json(404)
                method == "POST" && path == "/v1/playlists/p1/tracks" -> {
                    assertEquals("spotify:track:s1", JSONObject(body).getJSONArray("uris").getString(0)); json(201, JSONObject().put("snapshot_id", "x"))
                }
                else -> json(404)
            }
        }
        assertEquals("Nights — Frank Ocean", client().addSong("Nights", "Frank Ocean").label)
    }

    @Test fun matchingPrefersTitleAndArtist() {
        val tracks = listOf(SpotifyTrack("spotify:track:a", "9 (Remix)", listOf("Dean Blunt")), SpotifyTrack("spotify:track:b", "9", listOf("Dean Blunt")))
        assertEquals("spotify:track:b", SpotifyMatch.best(tracks, "9", "dean blunt")?.uri)
        assertEquals("spotify:track:a", SpotifyMatch.best(tracks.take(1), "9", "Dean Blunt")?.uri)
        assertNull(SpotifyMatch.best(tracks, "9", "Someone Else"))
        assertEquals("spotify:track:a", SpotifyMatch.best(tracks, "Nope", null)?.uri)
        val devices = JSONArray().put(JSONObject().put("id", "r").put("is_restricted", true).put("is_active", true))
            .put(JSONObject().put("id", "pc").put("type", "Computer")).put(JSONObject().put("id", "ph").put("type", "Smartphone"))
        assertEquals("ph", SpotifyMatch.device(devices))
        assertNull(SpotifyMatch.device(JSONArray()))
    }

    private fun songCall(vararg pairs: Pair<String, Any>) =
        ToolCall("propose_song", JSONObject().apply { pairs.forEach { (k, v) -> put(k, v) }; put("reason", "fits the night") }.toString())

    @Test fun songSuggestionsWaitAndOnlyApprovedOnesAreAdded() = runBlocking {
        val db = AppDatabase.createInMemory(app)
        try {
            assertTrue(CloudProposals.toAction(songCall("title" to " ", "artist" to "X"), emptyList()) is CloudProposals.Result.Dropped)
            val card = (CloudProposals.toAction(songCall("title" to "Nights ", "artist" to " Frank  Ocean"), emptyList()) as CloudProposals.Result.Card).action
            assertEquals(ActionType.ADD_SONG, card.actionType)
            assertEquals(ActionStatus.PROPOSED, card.status)
            assertEquals("Nights — Frank Ocean", card.description)

            val added = mutableListOf<Pair<String, String>>()
            val executor = ActionExecutor(db, addSong = { t, a -> added += t to a })
            val id = db.taskActionDao().insertAction(card)
            assertTrue(added.isEmpty())
            assertEquals(ActionResult.Succeeded, executor.execute(id))
            assertEquals(listOf("Nights" to "Frank Ocean"), added)
            val done = db.taskActionDao().getActionById(id)!!
            assertEquals(ActionStatus.APPROVED_EXECUTED, done.status)
            assertTrue(CloudHistory.outcomeNote(done).contains("added to the playlist"))

            // Not found or not connected: the card fails honestly.
            val failing = ActionExecutor(db, addSong = { _, _ -> throw SpotifyNotConnected() })
            val id2 = db.taskActionDao().insertAction(card.copy(id = 0))
            val r = failing.execute(id2)
            assertTrue(r is ActionResult.Failed && r.reason.contains("Spotify isn't connected"))
            assertEquals(ActionStatus.FAILED, db.taskActionDao().getActionById(id2)!!.status)
        } finally {
            db.close()
        }
    }
}
