package com.example.ui.apartment

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.local.ApartmentPrefs

@Composable
fun ApartmentScreen(onClose: () -> Unit, onOpenFeature: (String) -> Unit) {
    val context = LocalContext.current
    val blueprint = remember(context) { ApartmentBlueprint.load(context) }
    val prefs = remember(context) { ApartmentPrefs(context) }
    var selectedId by rememberSaveable { mutableStateOf(prefs.station) }
    var developer by rememberSaveable { mutableStateOf(false) }
    val selected = blueprint.stations.firstOrNull { it.id == selectedId }
        ?: blueprint.stations.first { it.id == "couch" }
    fun select(id: String) { selectedId = id; prefs.station = id }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("apartment_screen"), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Starai Apartment", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose, modifier = Modifier.testTag("apartment_close")) { Text("Close") }
                }
                Text("Build 01 · room blockout", style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                ApartmentScene(blueprint, selected.id, ::select)
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Select a station", style = MaterialTheme.typography.titleMedium)
                    blueprint.stations.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { zone ->
                                OutlinedButton(onClick = { select(zone.id) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("apartment_station_" + zone.id)) {
                                    Text(zone.label + if (zone.id == selected.id) " · selected" else "")
                                }
                            }
                        }
                    }
                    Text("Selected: " + selected.label, modifier = Modifier.testTag("apartment_selected"))
                    Text("Starai: Couch · Idle (prototype)", style = MaterialTheme.typography.bodySmall)
                    if (selected.id == "easel") Text("Opens Chat. Write an image request there; nothing is sent automatically.")
                    if (selected.id == "turntable") Text("Opens Settings, including Spotify for drives. Music does not start automatically.")
                    Button(onClick = { onOpenFeature(selected.id) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .testTag("apartment_open_feature")) { Text("Open " + selected.feature) }
                    OutlinedButton(onClick = { onOpenFeature("couch") }, modifier = Modifier.fillMaxWidth()
                        .heightIn(min = 48.dp).testTag("apartment_chat")) { Text("Open Chat") }
                    TextButton(onClick = { developer = !developer }, modifier = Modifier.heightIn(min = 48.dp)
                        .testTag("apartment_developer")) { Text(if (developer) "Hide developer panel" else "Developer panel") }
                    if (developer) {
                        Text("Preview only: no real AI task events, camera animation or simulated jobs in Build 01.")
                        Text("Room ratio: 2:1 · floor Y: " + blueprint.floorY)
                        Text("Selected station: " + selected.id)
                        TextButton(onClick = { select("couch") }) { Text("Reset selection") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ApartmentScene(blueprint: ApartmentBlueprint, selected: String, onSelect: (String) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(blueprint.aspect).testTag("apartment_room")) {
        val w = maxWidth.value
        val h = maxHeight.value
        val colors = mapOf("bookshelf" to Color(0xFF88664D), "corkboard" to Color(0xFFB78B60),
            "couch" to Color(0xFFAC8391), "turntable" to Color(0xFF8E7158),
            "workstation" to Color(0xFF657181), "easel" to Color(0xFFC4AE93), "window" to Color(0xFF334B66))
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color(0xFF51404A))
            drawRect(Color(0xFF80634D), topLeft = Offset(0f, size.height * blueprint.floorY),
                size = Size(size.width, size.height * (1f - blueprint.floorY)))
            blueprint.zones.forEach { zone ->
                val r = zone.rect
                val pos = Offset(r.x * size.width, r.y * size.height)
                val dimensions = Size(r.w * size.width, r.h * size.height)
                drawRect(colors.getValue(zone.id), topLeft = pos, size = dimensions)
                if (zone.id == "window") {
                    drawLine(Color(0xFFB69D88), pos + Offset(dimensions.width / 2, 0f),
                        pos + Offset(dimensions.width / 2, dimensions.height), strokeWidth = 2.dp.toPx())
                    drawLine(Color(0xFFB69D88), pos + Offset(0f, dimensions.height / 2),
                        pos + Offset(dimensions.width, dimensions.height / 2), strokeWidth = 2.dp.toPx())
                }
                if (zone.id == selected) drawRect(Color(0xFFFFDA99), topLeft = pos, size = dimensions,
                    style = Stroke(2.dp.toPx()))
            }
        }
        val couch = blueprint.stations.first { it.id == "couch" }
        val sprite = minOf(w * .19f, h * .48f)
        Image(painterResource(R.drawable.starai_content), contentDescription = "Starai idle, couch placeholder",
            modifier = Modifier.offset((couch.anchorX * w - sprite / 2).dp, (couch.anchorY * h - sprite).dp)
                .size(sprite.dp).testTag("apartment_starai"))
        blueprint.touchTargets(w, h).forEach { (id, r) ->
            val zone = blueprint.stations.first { it.id == id }
            Box(Modifier.offset(r.x.dp, r.y.dp).size(r.w.dp, r.h.dp)
                .clickable(role = Role.Button, onClickLabel = "Select " + zone.label) { onSelect(id) }
                .semantics { contentDescription = zone.label }
                .testTag("apartment_hotspot_" + id))
        }
    }
}

@Composable
fun ApartmentMotionSetting() {
    val context = LocalContext.current
    val prefs = remember(context) { ApartmentPrefs(context) }
    var motion by remember { mutableStateOf(prefs.cameraMotion) }
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Apartment camera motion")
            Text("Allow animated camera transitions when available.", style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = motion, onCheckedChange = { motion = it; prefs.cameraMotion = it },
            modifier = Modifier.testTag("apartment_camera_motion"))
    }
}
