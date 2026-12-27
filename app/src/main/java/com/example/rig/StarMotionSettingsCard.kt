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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.TextButton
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
    val systemOff = remember { StarMotionPrefs.systemAnimationsOff(context) }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().testTag("star_motion_card"),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Star's animation", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            var preview by remember { mutableStateOf(false) }
            TextButton(onClick = { preview = true }, modifier = Modifier.testTag("open_motion_preview")) {
                Text("Preview animations")
            }
            if (preview) MotionPreview(choice == StarMotionPrefs.FULL && !systemOff) { preview = false }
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
        }
    }
}

/** Local rig only. Preview choices never write to the wardrobe or start a voice session. */
@Composable
private fun MotionPreview(full: Boolean, close: () -> Unit) {
    var coat by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(listOf<StarAttention>()) }
    var run by remember { mutableStateOf(0) }
    var pose by remember { mutableStateOf(StarAttention.IDLE) }
    LaunchedEffect(run) {
        pose = StarAttention.IDLE
        if (selected.isEmpty()) return@LaunchedEffect
        kotlinx.coroutines.delay(140)
        val preview = ReplyFace(0L, 0L, selected.first(), 0L, selected)
        selected.forEachIndexed { i, item ->
            pose = item
            kotlinx.coroutines.delay(if (selected.size == 1) 2350L else preview.duration(i))
        }
        pose = StarAttention.IDLE
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = close) {
        Card(Modifier.fillMaxWidth().fillMaxHeight(0.9f).testTag("motion_preview")) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Animation preview", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = close) { Text("Done") }
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    StarRig(if (coat) "painter_coat" else "cardigan",
                        modifier = Modifier.fillMaxHeight().testTag("preview_star"),
                        utterance = if (pose == StarAttention.SPEAKING)
                            com.example.voice.VoiceManager.Utterance(run.toLong(), "Hello. This is a silent preview.")
                            else null,
                        attention = pose, readingPosition = if (pose == StarAttention.TYPING) 4 else -1)
                }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Text(if (full) "Now playing · " + pose.name.lowercase()
                         else "Motion is limited. Use Full with phone animations enabled to see all gestures.",
                         style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        TextButton(onClick = { coat = !coat }) { Text(if (coat) "Use cardigan" else "Use coat") }
                        TextButton(onClick = {
                            selected = listOf(StarAttention.SKEPTICAL, StarAttention.SHAKE, StarAttention.AMUSED)
                            run++
                        }, modifier = Modifier.testTag("preview_sequence")) { Text("Play sequence") }
                    }
                    val items = listOf(StarAttention.NOD, StarAttention.SHAKE, StarAttention.SHRUG,
                        StarAttention.AMUSED, StarAttention.SKEPTICAL, StarAttention.CURIOUS,
                        StarAttention.CONCERNED, StarAttention.THINKING, StarAttention.TYPING,
                        StarAttention.LISTENING, StarAttention.REPLYING, StarAttention.SPEAKING)
                    for (row in items.chunked(3)) {
                        Row(Modifier.fillMaxWidth()) {
                            for (item in row) {
                                TextButton(
                                    onClick = { selected = listOf(item); run++ },
                                    modifier = Modifier.weight(1f).testTag("preview_" + item.name.lowercase()),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp)
                                ) {
                                    Text(if (item == StarAttention.AMUSED) "Smirk"
                                        else item.name.lowercase().replaceFirstChar { it.uppercase() },
                                        style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
