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
 * The room: a plain wall and floor, then the v0.1 furniture pictures (sizes and anchors in
 * [FurnitureLayout]) and Starai, in the blueprint's layer order, then the static time-of-day tint.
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

        val aspect = blueprint.aspectRatio

        // 2-4. Wall pieces (cork board, window). The window's glass keeps the static time-of-day tint.
        for (piece in FurnitureLayout.piecesIn(FurnitureLayer.WALL)) Piece(piece, aspect, roomW, roomH)
        WindowTint(band, aspect, roomW, roomH)

        // 5-6. Furniture and Starai. Standing, she goes just after her station's draw_after_layer. At the
        // workstation she sits instead: desk, then her (from behind), then the chair back over her.
        val herLayer = blueprint.zone(starai.station.id)?.placement?.drawAfterLayer
        val inFrontOfFurniture = blueprint.layers.indexOf(herLayer) >= blueprint.layers.indexOf("furniture_back")
        if (!inFrontOfFurniture) StaraiSprite(blueprint, starai, roomW, roomH)
        for (piece in FurnitureLayout.piecesIn(FurnitureLayer.FURNITURE)) Piece(piece, aspect, roomW, roomH)
        SeatedStarai(starai, aspect, roomW, roomH)
        for (piece in FurnitureLayout.piecesIn(FurnitureLayer.FRONT)) Piece(piece, aspect, roomW, roomH)
        if (inFrontOfFurniture) StaraiSprite(blueprint, starai, roomW, roomH)

        // 7. Static time-of-day tint over everything (the "grade" layer).
        Box(Modifier.fillMaxSize().background(gradeColor(band)))

        // Test only (Settings switch): foot and seat marks, and her sprite's box and feet point.
        if (showAnchors) AnchorsOverlay(blueprint, starai)
    }
}

/** One furniture picture. Drawing only: no touch handling, so taps reach the station touch areas above. */
@Composable
private fun Piece(piece: FurniturePiece, aspect: Float, roomW: Dp, roomH: Dp) {
    Image(
        painter = painterResource(piece.art),
        contentDescription = null,
        contentScale = ContentScale.FillBounds,
        modifier = Modifier.at(piece.rect(aspect), roomW, roomH).testTag("apartment_zone_${piece.id}")
    )
}

/** The time-of-day colour over the window's glass. The art is a night sky, so at night there's no tint. */
@Composable
private fun WindowTint(band: TimeBand, aspect: Float, roomW: Dp, roomH: Dp) {
    if (band == TimeBand.NIGHT) return
    val w = FurnitureLayout.WINDOW.rect(aspect)
    val g = FurnitureLayout.WINDOW_GLASS
    val glass = RoomRect(w.x + g.x * w.w, w.y + g.y * w.h, g.w * w.w, g.h * w.h)
    Box(Modifier.at(glass, roomW, roomH).background(windowColor(band).copy(alpha = 0.55f)).testTag("apartment_window_tint"))
}

/**
 * Starai seated at the desk, from behind, when she's at the workstation. Same cross-fade (or instant swap
 * with reduced motion) as her standing sprite, which shows everywhere else. Drawing only.
 */
@Composable
private fun SeatedStarai(starai: StaraiState, aspect: Float, roomW: Dp, roomH: Dp) {
    val motion = LocalApartmentMotion.current
    Crossfade(
        targetState = SpriteKey(starai.station, ApartmentRules.poseFor(starai)),
        animationSpec = motion.fade(),
        label = "starai seated",
        modifier = Modifier.fillMaxSize()
    ) { key ->
        if (!FurnitureLayout.seatedAt(key.station)) return@Crossfade
        val piece = FurnitureLayout.STARAI_SITTING
        Box(Modifier.fillMaxSize()) {
            Image(
                painter = painterResource(piece.art),
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.at(piece.rect(aspect), roomW, roomH).testTag("apartment_starai_sitting")
            )
        }
    }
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
            if (FurnitureLayout.seatedAt(key.station)) return@Box // drawn seated, between desk and chair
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
        // Furniture: each piece's anchor (orange diamond) and picture box (faint orange).
        val aspect = blueprint.aspectRatio
        for (piece in FurnitureLayout.PIECES) {
            val r = piece.rect(aspect)
            drawRect(FURNITURE_MARK.copy(alpha = 0.45f), Offset(r.x * size.width, r.y * size.height),
                Size(r.w * size.width, r.h * size.height), style = Stroke(line))
            val c = Offset(piece.anchorInRoom.x * size.width, piece.anchorInRoom.y * size.height)
            val d = mark * 1.1f
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(c.x, c.y - d); lineTo(c.x + d, c.y); lineTo(c.x, c.y + d); lineTo(c.x - d, c.y); close()
            }
            drawPath(path, FURNITURE_MARK)
        }
        if (FurnitureLayout.seatedAt(starai.station)) {
            val r = FurnitureLayout.STARAI_SITTING.rect(aspect)
            drawRect(SPRITE_BOX, Offset(r.x * size.width, r.y * size.height), Size(r.w * size.width, r.h * size.height), style = Stroke(line))
            val b = FurnitureLayout.STARAI_SITTING.anchorInRoom
            drawCircle(ANCHOR_FEET, mark * 0.8f, Offset(b.x * size.width, b.y * size.height))
        } else sprite?.let { sp ->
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

/** Places a box at [r] (room fractions) inside a room of [roomW] x [roomH]. */
private fun Modifier.at(r: RoomRect, roomW: Dp, roomH: Dp): Modifier =
    this.offset(x = roomW * r.x, y = roomH * r.y).size(width = roomW * r.w, height = roomH * r.h)


private val WALL = Color(0xFF3B2F45)
private val FLOOR = Color(0xFF5A4636)
private val ANCHOR_FOOT = Color(0xFF7CFFB2)
private val ANCHOR_SEAT = Color(0xFFFFD166)
private val ANCHOR_FEET = Color(0xFFFF4D8D)
private val SPRITE_BOX = Color(0xFF6FD3FF)
private val FURNITURE_MARK = Color(0xFFFF9F1C)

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
