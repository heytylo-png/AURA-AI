package com.example.apartment

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.theme.auraBackground
import com.example.viewmodel.AuraViewModel
import kotlinx.coroutines.launch

/**
 * Starai's apartment (v0.1 shell): a side-view room, placeholder boxes for now. It only shows state and
 * opens existing screens; nothing here starts a task. Chat is always one tap away.
 */
@Composable
fun ApartmentScreen(viewModel: AuraViewModel, apartment: ApartmentViewModel = viewModel(factory = ApartmentViewModel.Factory)) {
    val context = LocalContext.current
    // Read each time the screen opens, so a change in Settings applies when you come back.
    val prefs = remember { ApartmentPrefs(context) }
    val motionOff = remember { prefs.motionOff() }
    val testButtons = remember { prefs.testButtons }
    val band = remember { TimeBand.of(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) }

    val focused by apartment.focused.collectAsState()
    val starai by apartment.starai.collectAsState()
    var libraryOpen by remember { mutableStateOf(false) }

    fun open(destination: Destination) {
        val tab = ApartmentRules.tabFor(destination)
        when {
            tab != null -> viewModel.setSelectedTab(tab)
            destination == Destination.SPOTIFY_SETTINGS -> viewModel.openSettingsAt(AuraViewModel.SETTINGS_SPOTIFY)
            destination == Destination.LIBRARY -> libraryOpen = true
        }
    }

    Column(
        Modifier.fillMaxSize().auraBackground().verticalScroll(rememberScrollState()).testTag("apartment_screen")
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Starai's apartment", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Early test: placeholder boxes",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(
                onClick = { apartment.look(null) },
                enabled = focused != null,
                modifier = Modifier.testTag("apartment_overview_button")
            ) {
                Icon(Icons.Default.ZoomOutMap, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Overview")
            }
        }

        val blueprint = apartment.blueprint.getOrElse { problem ->
            Text(
                "The room couldn't be loaded: ${problem.message}",
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(16.dp).testTag("apartment_broken")
            )
            StateStrip(starai, onChat = { viewModel.setSelectedTab(1) })
            return@Column
        }

        ApartmentViewport(
            blueprint = blueprint,
            focused = focused,
            starai = starai,
            band = band,
            motionOff = motionOff,
            showOutlines = testButtons,
            onTap = { station ->
                when (val r = ApartmentRules.onTap(station, focused)) {
                    is TapResult.Focus -> apartment.look(r.station)
                    is TapResult.Open -> open(r.destination)
                }
            }
        )

        Text(
            text = focused?.let { "Looking at the ${it.label.lowercase()} (${it.purpose.lowercase()}). Tap it again to open " +
                "${ApartmentRules.destinationFor(it).label}. Moving the camera doesn't change what Starai is doing." }
                ?: "Overview: tap a place in the room to look closer.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("apartment_hint")
        )

        StateStrip(starai, onChat = { viewModel.setSelectedTab(1) })

        if (testButtons) {
            ApartmentTestControls(
                state = starai,
                onSimulate = apartment::simulate,
                onReset = apartment::resetSimulation,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
        Spacer(Modifier.size(16.dp))
    }

    if (libraryOpen) {
        val items by viewModel.library.collectAsState()
        val folders by viewModel.libraryFolders.collectAsState()
        // The same library as in the chat header: it only shows what's been saved and makes nothing.
        com.example.ui.components.MediaLibraryScreen(
            items = items,
            onDismiss = { libraryOpen = false },
            onUpdate = viewModel::updateLibraryItem,
            onDelete = viewModel::deleteLibraryItem,
            folders = folders,
            onCreateFolder = viewModel::createLibraryFolder,
            onRenameFolder = viewModel::renameLibraryFolder,
            onDeleteFolder = viewModel::deleteLibraryFolder,
            onMove = viewModel::moveLibraryItem
        )
    }
}

/** Her state in plain words, and the Chat button. Shown in every camera view. */
@Composable
private fun StateStrip(starai: StaraiState, onChat: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).background(Color(0xFFE0457B), CircleShape))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Starai", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(starai.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("apartment_state"))
            }
            Button(onClick = onChat, modifier = Modifier.testTag("apartment_chat_button")) {
                Icon(Icons.Default.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Chat")
            }
        }
    }
}

/**
 * The 2:1 window onto the room. The camera zooms and moves the whole room; the touch areas are worked out
 * from the camera and sit on top, unscaled, so they stay at least 48dp at any zoom.
 */
@Composable
private fun ApartmentViewport(
    blueprint: Blueprint,
    focused: Station?,
    starai: StaraiState,
    band: TimeBand,
    motionOff: Boolean,
    showOutlines: Boolean,
    onTap: (Station) -> Unit
) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().aspectRatio(blueprint.aspectRatio).clipToBounds().background(Color.Black).testTag("apartment_viewport")
    ) {
        val viewW = maxWidth.value
        val viewH = maxHeight.value
        val target = remember(blueprint, focused) { ApartmentCamera.frameFor(blueprint, focused) }
        val zoom = remember { Animatable(target.zoom) }
        val cx = remember { Animatable(target.centerX) }
        val cy = remember { Animatable(target.centerY) }
        LaunchedEffect(target, motionOff) {
            if (motionOff) {
                zoom.snapTo(target.zoom); cx.snapTo(target.centerX); cy.snapTo(target.centerY)
            } else {
                // A new target interrupts a move in progress and carries on from where the camera is.
                val spec = tween<Float>(ApartmentCamera.MOVE_MS, easing = FastOutSlowInEasing)
                launch { zoom.animateTo(target.zoom, spec) }
                launch { cx.animateTo(target.centerX, spec) }
                launch { cy.animateTo(target.centerY, spec) }
            }
        }
        val frame = ApartmentCamera.clamp(CameraFrame(zoom.value, cx.value, cy.value))

        Box(
            Modifier.fillMaxSize().graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = frame.zoom
                scaleY = frame.zoom
                translationX = -frame.left * frame.zoom * size.width
                translationY = -frame.top * frame.zoom * size.height
            }
        ) {
            PlaceholderRoom(blueprint, starai, band)
        }

        val hotspots = ApartmentCamera.hotspots(blueprint, frame, viewW, viewH, blueprint.tapTargetMinDp)
        val currentHotspots by rememberUpdatedState(hotspots)
        val currentOnTap by rememberUpdatedState(onTap)
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures { p ->
                    ApartmentCamera.hitTest(p.x.toDp().value, p.y.toDp().value, currentHotspots)?.let(currentOnTap)
                }
            }
        ) {
            for ((station, r) in hotspots) {
                val here = starai.station == station
                val description = buildString {
                    append("${station.label}: ${station.purpose}. ")
                    if (here) append("Starai is here: ${starai.text}. ")
                    append(
                        if (focused == station) "Opens ${ApartmentRules.destinationFor(station).label}."
                        else "Look closer."
                    )
                }
                Box(
                    Modifier.offset(r.left.dp, r.top.dp).size(r.width.dp, r.height.dp)
                        .then(if (showOutlines) Modifier.border(1.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(4.dp)) else Modifier)
                        .semantics {
                            role = Role.Button
                            contentDescription = description
                            onClick { currentOnTap(station); true }
                        }
                        .testTag("apartment_hotspot_${station.id}")
                )
            }
        }
    }
}
