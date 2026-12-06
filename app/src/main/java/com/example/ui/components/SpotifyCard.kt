package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.spotify.SpotifyAuth
import com.example.spotify.SpotifyClient
import com.example.ui.theme.auraSwitchColors
import com.example.viewmodel.AuraViewModel

/** Settings: connect Spotify for drive mode (the opener song and the shared playlist). */
@Composable
fun SpotifyCard(viewModel: AuraViewModel) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val connected by viewModel.spotifyConnected.collectAsState()
    val savedId by viewModel.spotifyClientId.collectAsState()
    val playOpener by viewModel.spotifyPlayOpener.collectAsState()
    val message by viewModel.spotifyMessage.collectAsState()
    var idText by remember(savedId) { mutableStateOf(savedId) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().testTag("spotify_card")
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Spotify for drives", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(
                if (connected) "Connected. Drives start with “${SpotifyClient.OPENER_TITLE}” by ${SpotifyClient.OPENER_ARTIST}, " +
                    "and songs you approve go to the playlist “${SpotifyClient.PLAYLIST_NAME}”. Starting songs needs Spotify Premium."
                else "Make a free app at developer.spotify.com (Dashboard → Create app, Web API), add the redirect URI below, " +
                    "then paste its Client ID here and connect. No password or secret is stored; the sign-in stays on this phone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!connected) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Redirect URI: ${SpotifyAuth.REDIRECT_URI}", fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { clipboard.setText(AnnotatedString(SpotifyAuth.REDIRECT_URI)) }) { Text("Copy") }
                }
                OutlinedTextField(
                    value = idText,
                    onValueChange = { idText = it.trim().take(64) },
                    label = { Text("Client ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("spotify_client_id")
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        viewModel.setSpotifyClientId(idText)
                        viewModel.spotifySignInUrl()?.let { url ->
                            if (!InAppBrowser.open(context, url)) viewModel.voiceNotice("No browser on this phone could open Spotify's sign-in.")
                        }
                    },
                    modifier = Modifier.testTag("spotify_connect")
                ) { Text("Connect Spotify") }
            } else {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("Play the opener when a drive starts", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Switch(checked = playOpener, onCheckedChange = viewModel::setSpotifyPlayOpener, colors = auraSwitchColors())
                }
                Spacer(Modifier.height(4.dp))
                Row {
                    OutlinedButton(onClick = viewModel::disconnectSpotify) { Text("Disconnect") }
                    Spacer(Modifier.width(8.dp))
                }
            }
            message?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
