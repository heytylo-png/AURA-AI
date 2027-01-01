package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.ui.MainScreen
import com.example.ui.theme.AuraTheme
import com.example.viewmodel.AuraViewModel

class MainActivity : ComponentActivity() {

    private val auraViewModel: AuraViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        openRequestedTab(intent)
        handleSpotifyRedirect(intent)
        enableEdgeToEdge()

        setContent {
            AuraTheme(darkTheme = true) {
                MainScreen(viewModel = auraViewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        com.example.ui.screens.BackgroundInitiative.visible(this)
    }

    override fun onStop() {
        super.onStop()
        com.example.ui.screens.BackgroundInitiative.hidden(this, !isChangingConfigurations)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openRequestedTab(intent)
        handleSpotifyRedirect(intent)
    }

    /** Spotify's sign-in answer, handed over by [com.example.spotify.SpotifyCallbackActivity]. */
    private fun handleSpotifyRedirect(intent: android.content.Intent?) {
        val data = intent?.data ?: return
        if (data.scheme != com.example.spotify.SpotifyAuth.SCHEME) return
        intent.data = null
        auraViewModel.finishSpotifySignIn(data.toString())
    }

    /** A tapped reminder opens the Tasks tab. Only known tabs are accepted. */
    private fun openRequestedTab(intent: android.content.Intent?) {
        val tab = intent?.getIntExtra(com.example.reminders.Reminders.EXTRA_OPEN_TAB, -1) ?: -1
        if (tab == com.example.reminders.Reminders.TASKS_TAB) auraViewModel.setSelectedTab(tab)
    }
}
