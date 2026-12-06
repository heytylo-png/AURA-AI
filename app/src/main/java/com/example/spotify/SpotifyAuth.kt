package com.example.spotify

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Spotify sign-in with Authorization Code + PKCE: no client secret and no API key in the app. The
 * user makes a free Spotify developer app and pastes its Client ID; the tokens stay on this phone.
 */
object SpotifyAuth {
    const val REDIRECT_URI = "aura-spotify://callback"
    const val SCHEME = "aura-spotify"
    val SCOPES = listOf(
        "user-modify-playback-state", "user-read-playback-state",
        "playlist-modify-private", "playlist-modify-public", "playlist-read-private"
    )

    /** A Spotify Client ID is 32 hex characters. */
    fun validClientId(id: String): Boolean = Regex("^[0-9a-fA-F]{32}$").matches(id.trim())

    /** A random PKCE code verifier (43-128 URL-safe characters) or state value. */
    fun randomToken(bytes: Int = 48, random: SecureRandom = SecureRandom()): String =
        base64Url(ByteArray(bytes).also(random::nextBytes))

    /** The S256 code challenge for [verifier]. */
    fun challenge(verifier: String): String =
        base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    fun authorizeUrl(clientId: String, challenge: String, state: String): String =
        "https://accounts.spotify.com/authorize?" + listOf(
            "response_type" to "code",
            "client_id" to clientId.trim(),
            "scope" to SCOPES.joinToString(" "),
            "redirect_uri" to REDIRECT_URI,
            "code_challenge_method" to "S256",
            "code_challenge" to challenge,
            "state" to state
        ).joinToString("&") { (k, v) -> "$k=${encode(v)}" }

    sealed interface Callback {
        data class Code(val code: String) : Callback
        data class Failed(val message: String) : Callback
    }

    /** Reads the redirect back from Spotify. The state must match the sign-in this phone started. */
    fun parseCallback(uri: String, expectedState: String?): Callback {
        val parsed = runCatching { java.net.URI(uri) }.getOrNull() ?: return Callback.Failed("Spotify sent back an unreadable answer.")
        if (parsed.scheme != SCHEME) return Callback.Failed("That wasn't Spotify's answer.")
        val params = (parsed.rawQuery ?: "").split("&").filter { it.contains("=") }.associate {
            val (k, v) = it.split("=", limit = 2)
            k to java.net.URLDecoder.decode(v, "UTF-8")
        }
        if (expectedState.isNullOrEmpty() || params["state"] != expectedState) {
            return Callback.Failed("That Spotify sign-in wasn't started here or has expired. Try Connect again.")
        }
        params["error"]?.let {
            return Callback.Failed(if (it == "access_denied") "Spotify sign-in was cancelled." else "Spotify sign-in failed ($it).")
        }
        val code = params["code"]?.takeIf { it.isNotBlank() } ?: return Callback.Failed("Spotify didn't send a sign-in code.")
        return Callback.Code(code)
    }

    private fun encode(v: String) = java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20")

    private fun base64Url(bytes: ByteArray): String =
        android.util.Base64.encodeToString(bytes, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
}

/** What Aura keeps about Spotify, on this phone only (app data isn't backed up). */
class SpotifyStore(context: Context) {
    private val prefs = context.getSharedPreferences("aura_spotify", Context.MODE_PRIVATE)

    var clientId: String
        get() = prefs.getString("client_id", "") ?: ""
        set(v) = prefs.edit().putString("client_id", v.trim()).apply()
    var accessToken: String?
        get() = prefs.getString("access_token", null)
        set(v) = prefs.edit().putString("access_token", v).apply()
    var refreshToken: String?
        get() = prefs.getString("refresh_token", null)
        set(v) = prefs.edit().putString("refresh_token", v).apply()
    var expiresAt: Long
        get() = prefs.getLong("expires_at", 0L)
        set(v) = prefs.edit().putLong("expires_at", v).apply()
    var pendingVerifier: String?
        get() = prefs.getString("pending_verifier", null)
        set(v) = prefs.edit().putString("pending_verifier", v).apply()
    var pendingState: String?
        get() = prefs.getString("pending_state", null)
        set(v) = prefs.edit().putString("pending_state", v).apply()
    var openerTrackUri: String?
        get() = prefs.getString("opener_track", null)
        set(v) = prefs.edit().putString("opener_track", v).apply()
    var playlistId: String?
        get() = prefs.getString("playlist_id", null)
        set(v) = prefs.edit().putString("playlist_id", v).apply()
    var playOpener: Boolean
        get() = prefs.getBoolean("play_opener", true)
        set(v) = prefs.edit().putBoolean("play_opener", v).apply()

    val connected: Boolean get() = !refreshToken.isNullOrEmpty()

    fun signOut() {
        prefs.edit().remove("access_token").remove("refresh_token").remove("expires_at")
            .remove("pending_verifier").remove("pending_state").remove("playlist_id").apply()
    }
}
