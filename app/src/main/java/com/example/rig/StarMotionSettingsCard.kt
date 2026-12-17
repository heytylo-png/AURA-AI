package com.example.rig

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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Settings: how much Star moves on her home screen and in talk mode, and an optional frame-rate readout. */
@Composable
fun StarMotionSettingsCard() {
    val context = LocalContext.current
    val prefs = remember { StarMotionPrefs.get(context) }
    val choice by prefs.motion.collectAsState()
    val showStats by prefs.showStats.collectAsState()
    val gpuTimers by prefs.gpuTimers.collectAsState()
    val deterministicProfile by prefs.deterministicProfile.collectAsState()
    val lastIdleProfile by prefs.lastIdleProfile.collectAsState()
    val lastAvatarSize by prefs.lastAvatarSize.collectAsState()
    var calibrationSize by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    calibrationSize?.let { (w, h) -> GpuCalibrationDialog(w, h) { calibrationSize = null } }
    val systemOff = remember { StarMotionPrefs.systemAnimationsOff(context) }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().testTag("star_motion_card"),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Star's animation", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(
                "On her home screen and in talk mode she breathes, blinks, talks, and her hair and accessories move. " +
                    "Gentle keeps it small and calm; Still holds her in place." +
                    if (systemOff) " Your phone's animations are off, so Full plays as Gentle." else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((key, label) in listOf(StarMotionPrefs.FULL to "Full", StarMotionPrefs.GENTLE to "Gentle", StarMotionPrefs.STILL to "Still")) {
                    FilterChip(
                        selected = choice == key,
                        onClick = { prefs.setMotion(key) },
                        label = { Text(label) },
                        modifier = Modifier.testTag("star_motion_$key"),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Show frame rate", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "A small readout on her: frames a second and drawing time, for checking she runs smoothly on this phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = showStats, onCheckedChange = prefs::setShowStats, modifier = Modifier.testTag("star_motion_stats"))
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Experimental GPU timing", style = MaterialTheme.typography.bodyMedium)
                    Text("For profiling only. Applies when the avatar view is reopened; keep off for normal use.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = gpuTimers, onCheckedChange = prefs::setGpuTimers, modifier = Modifier.testTag("star_gpu_timers"))
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Repeatable profiling motion", style = MaterialTheme.typography.bodyMedium)
                    Text("Fixed animation seed and step. Reopen the avatar with Full or Gentle motion, and leave it visible for about 65 seconds to capture idle pacing. Keep off for normal use.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = deterministicProfile, onCheckedChange = prefs::setDeterministicProfile, modifier = Modifier.testTag("star_deterministic_profile"))
            }
            TextButton(onClick = { calibrationSize = 512 to 512 }) { Text("Run GPU timer load test (512×512)") }
            TextButton(enabled = lastAvatarSize != null, onClick = { calibrationSize = lastAvatarSize }) {
                val size = lastAvatarSize
                Text(if (size == null) "Avatar-size sweep (open Star first)"
                    else "Run avatar-size GPU load test (${size.first}×${size.second})")
            }
            lastIdleProfile?.let { report ->
                Text(report.lineSequence().take(4).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { copyRigReport(context, "Starai idle pacing", report) }) { Text("Copy last idle pacing report") }
            }
        }
    }
}
