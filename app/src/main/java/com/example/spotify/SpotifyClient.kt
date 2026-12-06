package com.example.spotify

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** A Spotify track as Aura uses it. */
data class SpotifyTrack(val uri: String, val name: String, val artists: List<String>) {
    val label: String get() = "$name — ${artists.joinToString(", ")}"
}

/** How starting the opener went. Only [Played] is silent; the others become one quiet note after the drive. */
sealed interface PlayResult {
    data object Played : PlayResult
    /** No Spotify device is open; Aura can open Spotify on this phone and try once more. */
    data class NoDevice(val trackUri: String) : PlayResult
    data object PremiumRequired : PlayResult
    data class Failed(val message: String) : PlayResult
}

class SpotifyNotConnected : IllegalStateException("Spotify isn't connected. Connect it in Settings, then approve again.")

/**
 * The few Spotify Web API calls Aura makes: search, start playback, and the shared playlist.
 * Tokens refresh on their own; a refused refresh signs Spotify out.
 */
class SpotifyClient(
    private val store: SpotifyStore,
    private val http: OkHttpClient = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build(),
    private val accountsBase: String = "https://accounts.spotify.com",
    private val apiBase: String = "https://api.spotify.com",
    private val clock: () -> Long = System::currentTimeMillis
) {
    companion object {
        const val PLAYLIST_NAME = "Starai x tylo"
        const val OPENER_TITLE = "9"
        const val OPENER_ARTIST = "Dean Blunt"
        private val JSON = "application/json".toMediaType()
    }

    private class Response(val code: Int, val body: String) {
        val ok get() = code in 200..299
        fun json(): JSONObject = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
        /** Spotify's reason string, e.g. PREMIUM_REQUIRED or NO_ACTIVE_DEVICE. */
        val reason: String get() = json().optJSONObject("error")?.optString("reason").orEmpty()
    }

    private suspend fun send(request: Request): Response = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { Response(it.code, it.body.string()) }
    }

    // ---- Sign-in ----

    /** Finishes sign-in with the code from Spotify's redirect. */
    suspend fun exchange(code: String) {
        val verifier = store.pendingVerifier ?: throw IllegalStateException("That Spotify sign-in expired. Try Connect again.")
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code").add("code", code)
            .add("redirect_uri", SpotifyAuth.REDIRECT_URI).add("client_id", store.clientId)
            .add("code_verifier", verifier).build()
        val r = send(Request.Builder().url("$accountsBase/api/token").post(form).build())
        store.pendingVerifier = null
        store.pendingState = null
        if (!r.ok) throw IllegalStateException("Spotify refused the sign-in (${r.json().optString("error_description").ifBlank { "HTTP ${r.code}" }}).")
        saveTokens(r.json())
    }

    private fun saveTokens(json: JSONObject) {
        val access = json.optString("access_token")
        check(access.isNotBlank()) { "Spotify didn't send a token." }
        store.accessToken = access
        json.optString("refresh_token").takeIf { it.isNotBlank() }?.let { store.refreshToken = it }
        store.expiresAt = clock() + json.optLong("expires_in", 3600) * 1000
    }

    /** A valid access token, refreshed when it's about to expire. */
    private suspend fun token(forceRefresh: Boolean = false): String {
        val refresh = store.refreshToken ?: throw SpotifyNotConnected()
        val current = store.accessToken
        if (!forceRefresh && current != null && store.expiresAt - 60_000 > clock()) return current
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token").add("refresh_token", refresh).add("client_id", store.clientId).build()
        val r = send(Request.Builder().url("$accountsBase/api/token").post(form).build())
        if (r.code == 400 || r.code == 401) {
            store.signOut()
            throw SpotifyNotConnected()
        }
        if (!r.ok) throw IllegalStateException("Spotify didn't answer (HTTP ${r.code}).")
        saveTokens(r.json())
        return store.accessToken!!
    }

    /** One API call; on 401 the token is refreshed and the call made once more. */
    private suspend fun api(method: String, path: String, body: RequestBody? = null): Response {
        val url = if (path.startsWith("http")) path else "$apiBase$path"
        fun build(t: String) = Request.Builder().url(url).header("Authorization", "Bearer $t").method(method, body).build()
        val first = send(build(token()))
        if (first.code != 401) return first
        return send(build(token(forceRefresh = true)))
    }

    // ---- Search ----

    suspend fun search(title: String, artist: String?): SpotifyTrack? {
        val queries = listOfNotNull(
            if (!artist.isNullOrBlank()) "track:${title.trim()} artist:${artist.trim()}" else null,
            listOfNotNull(title.trim(), artist?.trim()).joinToString(" ")
        )
        for (q in queries) {
            val url = "$apiBase/v1/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", q).addQueryParameter("type", "track").addQueryParameter("limit", "10").build()
            val r = api("GET", url.toString())
            if (!r.ok) throw IllegalStateException("Spotify search failed (HTTP ${r.code}).")
            val tracks = SpotifyMatch.tracks(r.json())
            SpotifyMatch.best(tracks, title, artist)?.let { return it }
        }
        return null
    }

    // ---- Playback ----

    /** Starts the drive's opener song on the active (or first available) Spotify device. */
    suspend fun playOpener(): PlayResult = runCatching {
        val uri = store.openerTrackUri ?: search(OPENER_TITLE, OPENER_ARTIST)?.uri?.also { store.openerTrackUri = it }
            ?: return PlayResult.Failed("Spotify couldn't find “$OPENER_TITLE” by $OPENER_ARTIST.")
        play(uri)
    }.getOrElse { PlayResult.Failed(it.message ?: "Spotify didn't answer.") }

    suspend fun play(trackUri: String): PlayResult {
        val devices = api("GET", "/v1/me/player/devices")
        if (devices.code == 403) return PlayResult.PremiumRequired
        val device = SpotifyMatch.device(devices.json().optJSONArray("devices") ?: JSONArray())
            ?: return PlayResult.NoDevice(trackUri)
        val url = "$apiBase/v1/me/player/play".toHttpUrl().newBuilder().addQueryParameter("device_id", device).build()
        val body = JSONObject().put("uris", JSONArray().put(trackUri)).toString().toRequestBody(JSON)
        val r = api("PUT", url.toString(), body)
        return when {
            r.ok -> PlayResult.Played
            r.code == 403 || r.reason == "PREMIUM_REQUIRED" -> PlayResult.PremiumRequired
            r.code == 404 -> PlayResult.NoDevice(trackUri)
            else -> PlayResult.Failed("Spotify couldn't start playing (HTTP ${r.code}).")
        }
    }

    // ---- Shared playlist ----

    /** The shared playlist's ID: the remembered one, the user's playlist with that name, or a new one. */
    suspend fun ensurePlaylist(): String {
        store.playlistId?.let { return it }
        var next: String? = "$apiBase/v1/me/playlists?limit=50"
        var pages = 0
        while (next != null && pages < 10) {
            val r = api("GET", next)
            if (!r.ok) throw IllegalStateException("Couldn't read your Spotify playlists (HTTP ${r.code}).")
            val json = r.json()
            SpotifyMatch.playlistNamed(json.optJSONArray("items") ?: JSONArray(), PLAYLIST_NAME)?.let {
                store.playlistId = it
                return it
            }
            next = json.optString("next").takeIf { it.isNotBlank() && it != "null" }
            pages++
        }
        val body = JSONObject().put("name", PLAYLIST_NAME).put("public", false)
            .put("description", "Songs picked together on drives, made by Aura.").toString()
        var r = api("POST", "/v1/me/playlists", body.toRequestBody(JSON))
        if (!r.ok && r.code != 401 && r.code != 429) {
            // Older API: playlists are created under the user's ID.
            val me = api("GET", "/v1/me")
            val id = me.json().optString("id")
            if (me.ok && id.isNotBlank()) r = api("POST", "/v1/users/${java.net.URLEncoder.encode(id, "UTF-8")}/playlists", body.toRequestBody(JSON))
        }
        if (!r.ok) throw IllegalStateException("Couldn't make the playlist “$PLAYLIST_NAME” (HTTP ${r.code}).")
        val id = r.json().optString("id").takeIf { it.isNotBlank() } ?: throw IllegalStateException("Spotify didn't return the new playlist.")
        store.playlistId = id
        return id
    }

    /** Finds the song and adds it to the shared playlist. Returns what was added. */
    suspend fun addSong(title: String, artist: String?): SpotifyTrack {
        val track = search(title, artist) ?: throw IllegalStateException(
            "Spotify couldn't find “$title”${artist?.takeIf { it.isNotBlank() }?.let { " by $it" } ?: ""}, so nothing was added."
        )
        var playlist = ensurePlaylist()
        var r = addTo(playlist, track.uri)
        if (r.code == 404) {
            // The playlist was deleted: make (or find) it again once.
            store.playlistId = null
            playlist = ensurePlaylist()
            r = addTo(playlist, track.uri)
        }
        if (!r.ok) throw IllegalStateException("Spotify didn't add the song (HTTP ${r.code}).")
        return track
    }

    private suspend fun addTo(playlist: String, uri: String): Response {
        val body = JSONObject().put("uris", JSONArray().put(uri)).toString()
        val r = api("POST", "/v1/playlists/$playlist/items", body.toRequestBody(JSON))
        if (r.code != 404 && r.code != 405) return r
        return api("POST", "/v1/playlists/$playlist/tracks", body.toRequestBody(JSON))
    }
}

/** Picking from Spotify's answers; pure, so it's tested without a network. */
object SpotifyMatch {
    fun tracks(searchJson: JSONObject): List<SpotifyTrack> {
        val items = searchJson.optJSONObject("tracks")?.optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).mapNotNull { i ->
            val t = items.optJSONObject(i) ?: return@mapNotNull null
            val uri = t.optString("uri").takeIf { it.startsWith("spotify:track:") } ?: return@mapNotNull null
            val artists = t.optJSONArray("artists")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name") } }.orEmpty()
            SpotifyTrack(uri, t.optString("name"), artists)
        }
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), "").trim()

    /** An exact title and artist match first, then the artist, then Spotify's first result. */
    fun best(tracks: List<SpotifyTrack>, title: String, artist: String?): SpotifyTrack? {
        if (tracks.isEmpty()) return null
        val a = artist?.let(::norm).orEmpty()
        fun artistOk(t: SpotifyTrack) = a.isEmpty() || t.artists.any { norm(it) == a || norm(it).contains(a) }
        return tracks.firstOrNull { norm(it.name) == norm(title) && artistOk(it) }
            ?: tracks.firstOrNull { artistOk(it) }
            ?: if (a.isEmpty()) tracks.first() else null
    }

    /** The active device, else a phone, else any device that isn't restricted. */
    fun device(devices: JSONArray): String? {
        val list = (0 until devices.length()).mapNotNull { devices.optJSONObject(it) }
            .filter { !it.optBoolean("is_restricted") && it.optString("id").isNotBlank() }
        return (list.firstOrNull { it.optBoolean("is_active") }
            ?: list.firstOrNull { it.optString("type").equals("Smartphone", true) }
            ?: list.firstOrNull())?.optString("id")
    }

    fun playlistNamed(items: JSONArray, name: String): String? =
        (0 until items.length()).mapNotNull { items.optJSONObject(it) }
            .firstOrNull { it.optString("name").trim().equals(name, ignoreCase = true) }?.optString("id")?.takeIf { it.isNotBlank() }
}
