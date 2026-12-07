package com.example.apartment

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The placeholder room: one labelled coloured box per zone, drawn in the blueprint's layer order
 * (back wall and floor, window, wall items, furniture, Starai, light tint). Real art replaces these later.
 * Only Starai's pose change animates (a cross-fade, off with reduced motion); the camera moves the whole
 * room from outside.
 */
@Composable
fun PlaceholderRoom(
    blueprint: Blueprint,
    starai: StaraiState,
    band: TimeBand,
    modifier: Modifier = Modifier,
    showAnchors: Boolean = false
) {
    BoxWithConstraints(modifier.fillMaxSize().testTag("apartment_room")) {
        val roomW = maxWidth
        val roomH = maxHeight

        // 1. Back wall and floor.
        Box(Modifier.fillMaxSize().background(WALL))
        Box(Modifier.at(RoomRect(0f, blueprint.floorLineY, 1f, 1f - blueprint.floorLineY), roomW, roomH).background(FLOOR))

        // 2-3. Window: a static time-of-day colour (no rain in this version) and its frame.
        blueprint.window?.let { w ->
            Box(
                Modifier.at(w.rect, roomW, roomH).background(windowColor(band)).border(1.dp, FRAME).testTag("apartment_zone_window"),
                contentAlignment = Alignment.Center
            ) { Label("Window\n${band.label}") }
        }

        // 4-6. Wall items, furniture and Starai. She goes just after her station's draw_after_layer.
        val herLayer = blueprint.zone(starai.station.id)?.placement?.drawAfterLayer
        val inFrontOfFurniture = blueprint.layers.indexOf(herLayer) >= blueprint.layers.indexOf("furniture_back")
        for (station in WALL_ITEMS) StationBox(blueprint, station, roomW, roomH)
        if (!inFrontOfFurniture) StaraiSprite(blueprint, starai, roomW, roomH)
        for (station in FURNITURE) StationBox(blueprint, station, roomW, roomH)
        if (inFrontOfFurniture) StaraiSprite(blueprint, starai, roomW, roomH)

        // 7. Static time-of-day tint over everything (the "grade" layer).
        Box(Modifier.fillMaxSize().background(gradeColor(band)))

        // Test only (Settings switch): foot and seat marks, and her sprite's box and feet point.
        if (showAnchors) AnchorsOverlay(blueprint, starai)
    }
}

@Composable
private fun StationBox(blueprint: Blueprint, station: Station, roomW: Dp, roomH: Dp) {
    val zone = blueprint.zone(station.id) ?: return
    Box(
        Modifier.at(zone.rect, roomW, roomH)
            .background(colorFor(station), RoundedCornerShape(2.dp))
            .border(0.5.dp, Color.Black.copy(alpha = 0.35f), RoundedCornerShape(2.dp))
            .testTag("apartment_zone_${station.id}")
            .padding(top = 2.dp, start = if (station == Station.COUCH) 4.dp else 0.dp),
        // Labels sit at the top (the couch's at its left end), so Starai doesn't cover them.
        contentAlignment = if (station == Station.COUCH) Alignment.TopStart else Alignment.TopCenter
    ) { Label(station.label) }
}

/**
 * Starai's sprite at her station, in the pose for her state. A change of pose or station cross-fades
 * (300 ms), or swaps at once when motion is off. Drawing only: no touch handling and no semantics, so taps
 * fall through to the station touch areas above, and nothing here moves the camera.
 */
@Composable
private fun StaraiSprite(blueprint: Blueprint, starai: StaraiState, roomW: Dp, roomH: Dp) {
    val motion = LocalApartmentMotion.current
    val target = SpriteKey(starai.station, ApartmentRules.poseFor(starai))
    Crossfade(
        targetState = target,
        animationSpec = motion.fade(),
        label = "starai pose",
        modifier = Modifier.fillMaxSize().testTag("apartment_starai_marker")
    ) { key ->
        Box(Modifier.fillMaxSize()) {
            val sprite = ApartmentRules.sprite(blueprint, key.station, key.pose) ?: return@Box
            val art = PoseArt.drawable(sprite.frame) ?: return@Box
            Image(
                painter = painterResource(art),
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.at(sprite.rect, roomW, roomH)
                    .graphicsLayer { scaleX = if (sprite.mirrored) -1f else 1f }
                    .testTag("apartment_starai_sprite_${key.pose.id}")
            )
        }
    }
}

private data class SpriteKey(val station: Station, val pose: Pose)

@Composable
private fun AnchorsOverlay(blueprint: Blueprint, starai: StaraiState) {
    val sprite = ApartmentRules.sprite(blueprint, starai.station, ApartmentRules.poseFor(starai))
    Canvas(Modifier.fillMaxSize().testTag("apartment_anchors")) {
        val mark = 3.dp.toPx()
        val line = 1.dp.toPx()
        for (s in Station.entries) {
            val zone = blueprint.zone(s.id) ?: continue
            zone.footAnchor?.let { a ->
                val c = Offset(a.x * size.width, a.y * size.height)
                drawLine(ANCHOR_FOOT, c - Offset(mark, 0f), c + Offset(mark, 0f), line)
                drawLine(ANCHOR_FOOT, c - Offset(0f, mark), c + Offset(0f, mark), line)
            }
            zone.seatAnchor?.let { a ->
                val c = Offset(a.x * size.width, a.y * size.height)
                drawRect(ANCHOR_SEAT, c - Offset(mark, mark), Size(mark * 2, mark * 2), style = Stroke(line))
            }
        }
        sprite?.let { sp ->
            val r = sp.rect
            drawRect(
                SPRITE_BOX, Offset(r.x * size.width, r.y * size.height), Size(r.w * size.width, r.h * size.height),
                style = Stroke(line)
            )
            val top = (sp.feet.y - sp.figureHeight) * size.height
            drawLine(SPRITE_BOX.copy(alpha = 0.6f), Offset(r.x * size.width, top), Offset(r.right * size.width, top), line)
            drawCircle(ANCHOR_FEET, mark * 0.8f, Offset(sp.feet.x * size.width, sp.feet.y * size.height))
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, fontSize = 6.sp, lineHeight = 7.sp, color = Color.White, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
}

/** Places a box at [r] (room fractions) inside a room of [roomW] x [roomH]. */
private fun Modifier.at(r: RoomRect, roomW: Dp, roomH: Dp): Modifier =
    this.offset(x = roomW * r.x, y = roomH * r.y).size(width = roomW * r.w, height = roomH * r.h)

private val WALL_ITEMS = listOf(Station.CORKBOARD)
private val FURNITURE = listOf(Station.BOOKSHELF, Station.COUCH, Station.TURNTABLE, Station.WORKSTATION, Station.EASEL)

private val WALL = Color(0xFF3B2F45)
private val FLOOR = Color(0xFF5A4636)
private val FRAME = Color(0xFFD9C7A8)
private val ANCHOR_FOOT = Color(0xFF7CFFB2)
private val ANCHOR_SEAT = Color(0xFFFFD166)
private val ANCHOR_FEET = Color(0xFFFF4D8D)
private val SPRITE_BOX = Color(0xFF6FD3FF)

private fun colorFor(station: Station): Color = when (station) {
    Station.BOOKSHELF -> Color(0xFF7A5230)
    Station.CORKBOARD -> Color(0xFFB08550)
    Station.COUCH -> Color(0xFF3F6E8C)
    Station.TURNTABLE -> Color(0xFF6B4C8A)
    Station.WORKSTATION -> Color(0xFF3E7D62)
    Station.EASEL -> Color(0xFF9C5A3C)
}

private fun windowColor(band: TimeBand): Color = when (band) {
    TimeBand.MORNING -> Color(0xFFF2C38B)
    TimeBand.DAY -> Color(0xFF8EC3E6)
    TimeBand.EVENING -> Color(0xFFD9785A)
    TimeBand.NIGHT -> Color(0xFF1E2A4A)
}

private fun gradeColor(band: TimeBand): Color = when (band) {
    TimeBand.MORNING -> Color(0x14FFC27A)
    TimeBand.DAY -> Color(0x00000000)
    TimeBand.EVENING -> Color(0x1FFF7A40)
    TimeBand.NIGHT -> Color(0x330A1030)
}
