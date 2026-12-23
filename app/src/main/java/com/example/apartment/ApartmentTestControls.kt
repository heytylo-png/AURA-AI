package com.example.apartment

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.auraSwitchColors

/**
 * Pretend task buttons, shown only when "Show apartment test buttons" is on. They change Starai's state
 * text (and where her marker stands) and nothing else: no real task runs and the camera stays put.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ApartmentTestControls(
    state: StaraiState,
    onSimulate: (SimTask, SimEvent) -> Unit,
    onMove: (Station) -> Unit,
    onMood: (Pose) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    var task by remember { mutableStateOf(state.task ?: SimTask.RESEARCH) }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth().testTag("apartment_test_controls")
    ) {
        Column(Modifier.padding(12.dp)) {
            Text("Test buttons (pretend tasks)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
            Text(
                "These only change what the apartment shows. Nothing is sent or made.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SimTask.entries.forEach { t ->
                    FilterChip(
                        selected = t == task, onClick = { task = t }, label = { Text(t.label) },
                        modifier = Modifier.testTag("apartment_sim_task_${t.name.lowercase()}")
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { onSimulate(task, SimEvent.STARTED) }, modifier = Modifier.testTag("apartment_sim_start")) { Text("Start") }
                OutlinedButton(onClick = { onSimulate(task, SimEvent.COMPLETED) }, modifier = Modifier.testTag("apartment_sim_complete")) { Text("Complete") }
                OutlinedButton(onClick = { onSimulate(task, SimEvent.FAILED) }, modifier = Modifier.testTag("apartment_sim_error")) { Text("Error") }
                TextButton(onClick = onReset, modifier = Modifier.testTag("apartment_sim_reset")) { Text("Reset") }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Move her to (for trying Follow):",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Station.entries.forEach { s ->
                    FilterChip(
                        selected = state.station == s, onClick = { onMove(s) }, label = { Text(s.label) },
                        modifier = Modifier.testTag("apartment_sim_move_${s.id}")
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Pose: ${ApartmentRules.poseFor(state).label}. Try a chibi pose:",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("apartment_sim_pose")
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pose.MOODS.forEach { p ->
                    FilterChip(
                        selected = state.mood == p, onClick = { onMood(p) }, label = { Text(p.label) },
                        modifier = Modifier.testTag("apartment_sim_mood_${p.id}")
                    )
                }
            }
        }
    }
}

/** Settings: the apartment's two switches. */
@Composable
fun ApartmentSettingsCard() {
    val context = LocalContext.current
    val prefs = remember { ApartmentPrefs(context) }
    var novaEnabled by remember { mutableStateOf(prefs.novaEnabled) }
    var reduceMotion by remember { mutableStateOf(prefs.reduceMotion) }
    var testButtons by remember { mutableStateOf(prefs.testButtons) }
    var showAnchors by remember { mutableStateOf(prefs.showAnchors) }
    val systemOff = remember { ApartmentPrefs.systemAnimationsOff(context) }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().testTag("apartment_settings_card")
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Starai's apartment", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            SettingSwitch(
                title = "Chat with Nova",
                detail = if (com.example.BuildConfig.AURA_RELAY_URL.isBlank()) "The relay is unavailable in this build. Offline activities still work."
                    else "Only when you tap Send, Aura shares your message and Nova’s current room, activity, held item and music status with OpenAI through your relay. API charges may apply. Star chat stays separate.",
                checked = novaEnabled && com.example.BuildConfig.AURA_RELAY_URL.isNotBlank(),
                onChange = { novaEnabled = it; prefs.novaEnabled = it },
                tag = "apartment_nova_switch",
                enabled = com.example.BuildConfig.AURA_RELAY_URL.isNotBlank()
            )
            Spacer(Modifier.height(12.dp))
            SettingSwitch(
                title = "Reduce apartment motion",
                detail = "The camera jumps straight to a place instead of gliding, with no fades, rain or moving light. " +
                    "The time-of-day colour stays." +
                    if (systemOff) " Android's \"Remove animations\" is on, so motion is already off." else "",
                checked = reduceMotion,
                onChange = { reduceMotion = it; prefs.reduceMotion = it },
                tag = "apartment_reduce_motion_switch"
            )
            Spacer(Modifier.height(12.dp))
            SettingSwitch(
                title = "Show apartment test buttons",
                detail = "Pretend task buttons (start, complete, error, move her) and faint outlines around the places you can tap. " +
                    "For trying the apartment out; nothing is sent or made.",
                checked = testButtons,
                onChange = { testButtons = it; prefs.testButtons = it },
                tag = "apartment_test_buttons_switch"
            )
            Spacer(Modifier.height(12.dp))
            SettingSwitch(
                title = "Show apartment anchors",
                detail = "Marks where Starai stands or sits at each station, and outlines her picture. For checking placement.",
                checked = showAnchors,
                onChange = { showAnchors = it; prefs.showAnchors = it },
                tag = "apartment_anchors_switch"
            )
        }
    }
}

@Composable
private fun SettingSwitch(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit, tag: String, enabled: Boolean = true) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = onChange, colors = auraSwitchColors(), modifier = Modifier.testTag(tag))
    }
}
