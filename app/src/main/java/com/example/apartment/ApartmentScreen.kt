package com.example.apartment

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.theme.auraBackground
import com.example.viewmodel.AuraViewModel
import com.example.voice.VoiceState
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.clickable

/**
 * Starai's apartment (v0.1 shell): a side-view room, placeholder boxes for now. It only shows state and
 * opens existing screens; nothing here starts a task. Chat is always one tap away.
 */
@Composable
fun ApartmentScreen(viewModel: AuraViewModel, apartment: ApartmentViewModel = viewModel(factory = ApartmentViewModel.Factory)) {
    val context = LocalContext.current
    // Read each time the screen opens, so a change in Settings applies when you come back.
    val prefs = remember { ApartmentPrefs(context) }
    val motion = remember { prefs.motion() }
    val testButtons = remember { prefs.testButtons }
    val showAnchors = remember { prefs.showAnchors }
    val band = remember { TimeBand.of(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) }

    val camera by apartment.camera.collectAsState()
    val starai by apartment.starai.collectAsState()
    val dual by apartment.dual.collectAsState()
    val voiceState by viewModel.voiceState.collectAsState()
    val framed = camera.framedStation(starai.station)
    var libraryOpen by remember { mutableStateOf(false) }

    fun open(destination: Destination) {
        val tab = ApartmentRules.tabFor(destination)
        when {
            tab != null -> viewModel.setSelectedTab(tab)
            destination == Destination.SPOTIFY_SETTINGS -> viewModel.openSettingsAt(AuraViewModel.SETTINGS_SPOTIFY)
            destination == Destination.LIBRARY -> libraryOpen = true
        }
    }

    CompositionLocalProvider(LocalApartmentMotion provides motion) {
    Column(
        Modifier.fillMaxSize().auraBackground().verticalScroll(rememberScrollState()).testTag("apartment_screen")
    ) {
        Text(
            "Starai's apartment",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)
        )
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Camera: ${camera.mode.label}" + if (!motion.enabled) " · reduced motion" else "",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).testTag("apartment_camera_mode")
            )
            FilterChip(
                selected = camera.mode == CameraMode.OVERVIEW,
                onClick = { apartment.overview() },
                label = { Text("Overview") },
                leadingIcon = { Icon(Icons.Default.ZoomOutMap, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("apartment_overview_button")
            )
            Spacer(Modifier.width(6.dp))
            FilterChip(
                selected = camera.mode == CameraMode.FOLLOW,
                onClick = { apartment.follow() },
                label = { Text("Follow") },
                leadingIcon = { Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("apartment_follow_button")
            )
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
            framed = framed,
            starai = starai,
            band = band,
            speaking = voiceState == VoiceState.SPEAKING,
            novaStation = dual?.nova,
            showOutlines = testButtons,
            showAnchors = showAnchors,
            onTap = { station -> apartment.tap(station)?.let(::open) },
            onFindStarai = { apartment.look(starai.station) }
        )

        Text(
            text = hintFor(camera.mode, framed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("apartment_hint")
        )

        StateStrip(starai, onChat = { viewModel.setSelectedTab(1) })

        DualApartmentPanel(dual, onEnable = apartment::setDualPreview,
            onSelect = apartment::selectCharacter, onMove = apartment::moveSelected,
            onLocate = apartment::look, onTestRoute = apartment::testCharacterRoute)

        if (testButtons && dual == null) {
            ApartmentTestControls(
                state = starai,
                onSimulate = apartment::simulate,
                onMove = apartment::moveStarai,
                onMood = apartment::showMood,
                onReset = apartment::resetSimulation,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
        Spacer(Modifier.size(16.dp))
    }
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

/** Test only (test buttons on): each station's touch area gets its own outline colour, so neighbours can be told apart. */
private fun outlineColor(station: Station): Color = when (station) {
    Station.BOOKSHELF -> Color(0xFFFF5A5A)
    Station.CORKBOARD -> Color(0xFFFFB84D)
    Station.COUCH -> Color(0xFF5AE08A)
    Station.TURNTABLE -> Color(0xFF4DC3FF)
    Station.WORKSTATION -> Color(0xFFB07CFF)
    Station.EASEL -> Color(0xFFFF6FD0)
}.copy(alpha = 0.9f)

private fun hintFor(mode: CameraMode, framed: Station?): String = when {
    mode == CameraMode.OVERVIEW || framed == null -> "Overview: tap a place in the room to look closer."
    mode == CameraMode.FOLLOW -> "Following Starai: the camera goes wherever she goes. It's on the ${framed.label.lowercase()}; " +
        "tap it again to open ${ApartmentRules.destinationFor(framed).label}, or tap another place to look around."
    else -> "Looking at the ${framed.label.lowercase()} (${framed.purpose.lowercase()}). Tap it again to open " +
        "${ApartmentRules.destinationFor(framed).label}. Moving the camera doesn't change what Starai is doing."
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
    framed: Station?,
    starai: StaraiState,
    band: TimeBand,
    speaking: Boolean,
    novaStation: Station?,
    showOutlines: Boolean,
    showAnchors: Boolean,
    onTap: (Station) -> Unit,
    onFindStarai: () -> Unit
) {
    val motion = LocalApartmentMotion.current
    BoxWithConstraints(
        Modifier.fillMaxWidth().aspectRatio(blueprint.aspectRatio).clipToBounds().background(Color.Black).testTag("apartment_viewport")
    ) {
        val viewW = maxWidth.value
        val viewH = maxHeight.value
        val target = remember(blueprint, framed) { ApartmentCamera.frameFor(blueprint, framed) }
        val zoom = remember { Animatable(target.zoom) }
        val cx = remember { Animatable(target.centerX) }
        val cy = remember { Animatable(target.centerY) }
        LaunchedEffect(target, motion) {
            // A new target interrupts a move in progress and carries on from where the camera is.
            // With motion off the spec is an instant cut.
            launch { zoom.animateTo(target.zoom, motion.camera()) }
            launch { cx.animateTo(target.centerX, motion.camera()) }
            launch { cy.animateTo(target.centerY, motion.camera()) }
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
            PlaceholderRoom(blueprint, starai, band, showAnchors = showAnchors, speaking = speaking)
            novaStation?.let { station ->
                blueprint.zone(station).staraiAnchor?.let { anchor ->
                    Box(
                        Modifier.offset((viewW * anchor.x - 14f).dp, (viewH * anchor.y - 34f).dp)
                            .size(28.dp).background(Color(0xFF6551A6), CircleShape)
                            .semantics { contentDescription = "Nova preview marker at " + station.label }
                            .testTag("apartment_nova_marker"),
                        contentAlignment = Alignment.Center
                    ) { Text("N", color = Color.White, style = MaterialTheme.typography.labelMedium) }
                }
            }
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
                        if (framed == station) "Opens ${ApartmentRules.destinationFor(station).label}."
                        else "Look closer."
                    )
                }
                Box(
                    Modifier.offset(r.left.dp, r.top.dp).size(r.width.dp, r.height.dp)
                        .then(if (showOutlines) Modifier.border(2.dp, outlineColor(station), RoundedCornerShape(4.dp)) else Modifier)
                        .semantics {
                            role = Role.Button
                            contentDescription = description
                            onClick { currentOnTap(station); true }
                        }
                        .testTag("apartment_hotspot_${station.id}")
                )
            }
        }

        // Where Starai is when she's outside the view. Judged on where the camera is heading, so it
        // doesn't flicker mid-glide. Tapping it looks at her (Manual); nothing returns on its own.
        val direction = ApartmentRules.directionTo(blueprint, starai, target)
        val chipAlign = when (direction) {
            Direction.LEFT -> Alignment.TopStart
            Direction.RIGHT, null -> Alignment.TopEnd
            Direction.UP -> Alignment.TopCenter
            Direction.DOWN -> Alignment.BottomCenter
        }
        AnimatedVisibility(
            visible = direction != null,
            enter = fadeIn(motion.fade()),
            exit = fadeOut(motion.fade()),
            modifier = Modifier.align(chipAlign).padding(6.dp)
        ) {
            val d = direction ?: Direction.RIGHT
            Surface(
                color = Color(0xE6201A26),
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .clickable(onClickLabel = "Look at Starai") { onFindStarai() }
                    .semantics { contentDescription = "Starai is ${d.words}: ${starai.station.label}, ${starai.text}. Look at her." }
                    .testTag("apartment_starai_chip")
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (d == Direction.LEFT) Text(d.arrow + " ", color = Color.White)
                    Box(Modifier.size(8.dp).background(Color(0xFFE0457B), CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        ApartmentRules.indicatorText(starai),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 270.dp).testTag("apartment_starai_chip_text")
                    )
                    if (d != Direction.LEFT) Text(" " + d.arrow, color = Color.White)
                }
            }
        }
    }
}
