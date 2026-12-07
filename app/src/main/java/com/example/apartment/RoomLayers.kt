package com.example.apartment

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The placeholder room: one labelled coloured box per zone, drawn in the blueprint's layer order
 * (back wall and floor, window, wall items, furniture, Starai, light tint). Real art replaces these later.
 * Nothing here animates; the camera moves the whole room from outside.
 */
@Composable
fun PlaceholderRoom(blueprint: Blueprint, starai: StaraiState, band: TimeBand, modifier: Modifier = Modifier) {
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

        // 4-5. Wall items, then furniture.
        for (station in WALL_ITEMS + FURNITURE) {
            val zone = blueprint.zone(station.id) ?: continue
            Box(
                Modifier.at(zone.rect, roomW, roomH)
                    .background(colorFor(station), RoundedCornerShape(2.dp))
                    .border(0.5.dp, Color.Black.copy(alpha = 0.35f), RoundedCornerShape(2.dp))
                    .testTag("apartment_zone_${station.id}")
                    .padding(top = 2.dp),
                // Labels sit at the top, so Starai's marker doesn't cover them.
                contentAlignment = Alignment.TopCenter
            ) { Label(station.label) }
        }

        // 6. Starai: a marker at her station's anchor (the couch seat when idle), bottom-centre on the anchor.
        val zone = blueprint.zone(starai.station.id)
        zone?.staraiAnchor?.let { a ->
            val w = blueprint.staraiWidthFrac
            val h = blueprint.staraiHeightFrac
            Box(
                Modifier.at(RoomRect(a.x - w / 2f, a.y - h, w, h), roomW, roomH)
                    .background(STARAI.copy(alpha = 0.85f), RoundedCornerShape(50))
                    .border(1.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(50))
                    .testTag("apartment_starai_marker"),
                contentAlignment = Alignment.Center
            ) { Label("Starai") }
        }

        // 7. Static time-of-day tint over everything (the "grade" layer).
        Box(Modifier.fillMaxSize().background(gradeColor(band)))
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
private val STARAI = Color(0xFFE0457B)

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
