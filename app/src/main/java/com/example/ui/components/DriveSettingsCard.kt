package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.auraSwitchColors
import com.example.viewmodel.AuraViewModel
import com.example.voice.DriveListening

/** Settings for drive mode's mic: how long a pause ends a message, and push-to-talk. */
@Composable
fun DriveSettingsCard(viewModel: AuraViewModel) {
    val silenceMs by viewModel.driveSilenceMs.collectAsState()
    val pushToTalk by viewModel.drivePushToTalk.collectAsState()
    var seconds by remember(silenceMs) { mutableFloatStateOf(silenceMs / 1000f) }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().testTag("drive_settings_card")
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Drive mode", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(
                "Start a drive with the car button in the chat. Mute closes the mic completely until you unmute.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            Text("Pause before sending: ${"%.2f".format(seconds).trimEnd('0').trimEnd('.')} s", style = MaterialTheme.typography.bodySmall)
            Slider(
                value = seconds,
                onValueChange = { seconds = (Math.round(it * 4) / 4f) },
                onValueChangeFinished = { viewModel.setDriveSilenceMs((seconds * 1000).toLong()) },
                valueRange = DriveListening.MIN_SILENCE_MS / 1000f..DriveListening.MAX_SILENCE_MS / 1000f,
                steps = 7,
                modifier = Modifier.testTag("drive_silence_slider")
            )
            Text(
                "Short pauses are joined into one message. One or two words wait twice as long.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Push-to-talk", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                    Text(
                        "Hold the big button to talk; releasing it sends. Also switchable on the drive screen (long-press).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = pushToTalk, onCheckedChange = viewModel::setDrivePushToTalk,
                    colors = auraSwitchColors(), modifier = Modifier.testTag("drive_push_to_talk_switch")
                )
            }
        }
    }
}
