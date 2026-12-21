package com.example.apartment

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** A phone-testable interface for the virtual world, with no network or new chat backend. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DualApartmentPanel(
    state: DualApartmentState?,
    onEnable: (Boolean) -> Unit,
    onSelect: (ApartmentCharacter) -> Unit,
    onMove: (Station) -> Unit,
    onLocate: (Station) -> Unit,
    onTestRoute: () -> Unit
) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Starpartment preview", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Switch(checked = state != null, onCheckedChange = onEnable,
                    modifier = Modifier.testTag("apartment_dual_toggle"))
            }
            if (state != null) {
                Text("Offline test · no AI calls", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ApartmentCharacter.entries.forEach { character ->
                        FilterChip(selected = state.selected == character, onClick = { onSelect(character) },
                            label = { Text(character.label) },
                            modifier = Modifier.testTag("apartment_character_" + character.id))
                    }
                }
                Text("Star: " + state.star.label + "  •  Nova: " + state.nova.label,
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("apartment_dual_locations"))
                Text("Move " + state.selected.label, style = MaterialTheme.typography.labelMedium)
                val otherStation = if (state.selected == ApartmentCharacter.STAR) state.nova else state.star
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Station.entries.forEach { station ->
                        FilterChip(selected = state.station(state.selected) == station,
                            enabled = station != otherStation, onClick = { onMove(station) },
                            label = { Text(station.label) },
                            modifier = Modifier.testTag("apartment_dual_move_" + station.id))
                    }
                }
                OutlinedButton(onClick = { onLocate(state.station(state.selected)) }) {
                    Text("Locate " + state.selected.label)
                }
                Text("Routing test receipts: " + state.testCount(state.selected),
                    modifier = Modifier.testTag("apartment_dual_receipts"),
                    style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onTestRoute, modifier = Modifier.testTag("apartment_dual_test_route")) {
                    Text("Test selected character")
                }
                Text("Locations are saved. Test receipts stay in this session; use the existing Chat button for Star.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
