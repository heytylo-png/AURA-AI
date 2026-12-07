package com.example.ui.apartment

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.draw.clipToBounds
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
    var activeId by rememberSaveable { mutableStateOf("couch") }
    var follow by rememberSaveable { mutableStateOf(false) }
    val active = blueprint.stations.first { it.id == activeId }
    val motion = prefs.cameraMotion
    val selected = blueprint.stations.firstOrNull { it.id == selectedId }
        ?: blueprint.stations.first { it.id == "couch" }
    fun focus(id: String) { selectedId = id; prefs.station = id }
    fun select(id: String) { follow = false; focus(id) }
    fun previewStation(id: String) { activeId = id; if (follow) focus(id) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("apartment_screen"), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Starai Apartment", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onOpenFeature("couch") }, modifier = Modifier.testTag("apartment_chat")) { Text("Chat") }
                    TextButton(onClick = onClose, modifier = Modifier.testTag("apartment_close")) { Text("Close") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text("Build 02 · camera preview", style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                ApartmentScene(blueprint, selected.id, active.id, RoomRect(0f, 0f, 1f, 1f), true, ::select)
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Selected: " + selected.label, modifier = Modifier.testTag("apartment_selected"))
                    Text("Starai: " + active.label + " · camera preview", style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("apartment_active_station"))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (follow) "Follow" else "Manual", modifier = Modifier.weight(1f).testTag("apartment_camera_mode"))
                        TextButton(onClick = { follow = !follow; if (follow) focus(active.id) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("apartment_follow")) {
                            Text(if (follow) "Manual view" else "Follow Starai")
                        }
                    }
                    Button(onClick = { onOpenFeature(selected.id) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .testTag("apartment_open_feature")) { Text("Open " + selected.feature) }
                    ApartmentFocus(blueprint, selected, active.id, motion)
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
                    if (selected.id == "easel") Text("Opens Chat. Write an image request there; nothing is sent automatically.")
                    if (selected.id == "turntable") Text("Opens Settings, including Spotify for drives. Music does not start automatically.")
                    TextButton(onClick = { developer = !developer }, modifier = Modifier.heightIn(min = 48.dp)
                        .testTag("apartment_developer")) { Text(if (developer) "Hide developer panel" else "Developer panel") }
                    if (developer) {
                        Text("Camera preview only: choose Starai’s active station to test Follow. No tasks are run.")
                        blueprint.stations.forEach { zone ->
                            TextButton(onClick = { previewStation(zone.id) }, modifier = Modifier.heightIn(min = 48.dp)
                                .testTag("apartment_preview_" + zone.id)) { Text("Preview at " + zone.label) }
                        }
                        Text("Room ratio: 2:1 · floor Y: " + blueprint.floorY)
                        Text("Selected station: " + selected.id)
                        Text("Camera motion: " + if (motion) "On" else "Off")
                        TextButton(onClick = { previewStation("couch"); select("couch") }) { Text("Reset preview") }
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun ApartmentFocus(room: ApartmentBlueprint, selected: ApartmentZone, active: String, motion: Boolean) {
    val target = ApartmentCamera.frame(room, selected, 1.5f)
    val spec = if (motion) tween<Float>(durationMillis = 300) else snap<Float>()
    val x by animateFloatAsState(target.x, animationSpec = spec)
    val y by animateFloatAsState(target.y, animationSpec = spec)
    val w by animateFloatAsState(target.w, animationSpec = spec)
    val h by animateFloatAsState(target.h, animationSpec = spec)
    ApartmentScene(room, selected.id, active, RoomRect(x, y, w, h), false) {}
}

@Composable
private fun ApartmentScene(blueprint: ApartmentBlueprint, selected: String, active: String, crop: RoomRect,
    overview: Boolean, onSelect: (String) -> Unit) {
    // Render both views from the same room coordinates. The map alone has hit targets.
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(if (overview) blueprint.aspect else 1.5f)
        .clipToBounds().testTag(if (overview) "apartment_room" else "apartment_focus")) {
        val w = maxWidth.value
        val h = maxHeight.value
        val worldW = minOf(w / crop.w, h / crop.h * blueprint.aspect)
        val worldH = worldW / blueprint.aspect
        val originX = (w - worldW * crop.w) / 2 - crop.x * worldW
        val originY = (h - worldH * crop.h) / 2 - crop.y * worldH
        val colors = mapOf("bookshelf" to Color(0xFF88664D), "corkboard" to Color(0xFFB78B60),
            "couch" to Color(0xFFAC8391), "turntable" to Color(0xFF8E7158),
            "workstation" to Color(0xFF657181), "easel" to Color(0xFFC4AE93), "window" to Color(0xFF334B66))
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color(0xFF51404A))
            val ww = worldW.dp.toPx()
            val wh = worldH.dp.toPx()
            val ox = originX.dp.toPx()
            val oy = originY.dp.toPx()
            drawRect(Color(0xFF80634D), topLeft = Offset(ox, oy + wh * blueprint.floorY),
                size = Size(ww, wh * (1f - blueprint.floorY)))
            blueprint.zones.forEach { zone ->
                val r = zone.rect
                val pos = Offset(ox + r.x * ww, oy + r.y * wh)
                val dimensions = Size(r.w * ww, r.h * wh)
                drawRect(colors.getValue(zone.id), topLeft = pos, size = dimensions)
                if (zone.id == "window") {
                    drawLine(Color(0xFFB69D88), pos + Offset(dimensions.width / 2, 0f),
                        pos + Offset(dimensions.width / 2, dimensions.height), strokeWidth = 2.dp.toPx())
                    drawLine(Color(0xFFB69D88), pos + Offset(0f, dimensions.height / 2),
                        pos + Offset(dimensions.width, dimensions.height / 2), strokeWidth = 2.dp.toPx())
                }
                if (overview && zone.id == selected) drawRect(Color(0xFFFFDA99), topLeft = pos, size = dimensions,
                    style = Stroke(2.dp.toPx()))
            }
        }
        val station = blueprint.stations.first { it.id == active }
        val sprite = minOf(worldW * .19f, worldH * .48f)
        Image(painterResource(R.drawable.starai_content), contentDescription = "Starai placeholder at " + station.label,
            modifier = Modifier.offset((originX + station.anchorX * worldW - sprite / 2).dp,
                (originY + station.anchorY * worldH - sprite).dp)
                .size(sprite.dp).testTag(if (overview) "apartment_starai" else "apartment_focus_starai"))
        if (overview) blueprint.touchTargets(w, h).forEach { (id, r) ->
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
            Text("Animate apartment camera changes. Turn off for instant transitions.", style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = motion, onCheckedChange = { motion = it; prefs.cameraMotion = it },
            modifier = Modifier.testTag("apartment_camera_motion"))
    }
}
