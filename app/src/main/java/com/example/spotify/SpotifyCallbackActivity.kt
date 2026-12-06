package com.example.spotify

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.example.MainActivity

/**
 * Receives Spotify's sign-in redirect (aura-spotify://callback) and hands it to Aura's main screen,
 * closing the sign-in page. The answer is only accepted if it matches the sign-in Aura started.
 */
class SpotifyCallbackActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = intent?.data
        if (data != null && data.scheme == SpotifyAuth.SCHEME) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .setData(data)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }
        finish()
    }
}
