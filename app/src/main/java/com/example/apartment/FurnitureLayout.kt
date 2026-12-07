package com.example.apartment

import androidx.annotation.DrawableRes
import com.example.R

/** Where a furniture piece is drawn, back to front. Starai's standing sprite goes after [FURNITURE]. */
enum class FurnitureLayer { WALL, FURNITURE, SEATED, FRONT }

/**
 * One furniture picture and where it stands in the room.
 *
 * Room numbers are fractions of the room: x of its width, y and heights of its height (the floor line is
 * at y = 0.82). The piece is placed by its [anchor] (a point inside the picture, as fractions of the
 * picture) landing on [base] (a point in the room). Floor pieces are anchored at their feet; wall pieces
 * at the bottom edge of their frame.
 */
data class FurniturePiece(
    val id: String,
    @DrawableRes val art: Int,
    /** The picture's size in pixels; only its shape matters. A test checks it against the file. */
    val widthPx: Int,
    val heightPx: Int,
    /** The station it belongs to; null for the window (decoration, no touch area). */
    val station: Station?,
    val layer: FurnitureLayer,
    /** Height in the room, as a fraction of the room's height. The main size knob. */
    val height: Float,
    /** The room point its anchor sits on. */
    val base: RoomPoint,
    /** The point inside the picture that sits on [base], e.g. (0.5, 1.0) = bottom-centre. */
    val anchor: RoomPoint = RoomPoint(0.5f, 1f),
    /** A small extra nudge in room fractions (x right, y down), for tuning without moving [base]. */
    val offset: RoomPoint = RoomPoint(0f, 0f)
) {
    /** Where the whole picture goes, in room fractions, for a room [roomAspect] wide per unit of height. */
    fun rect(roomAspect: Float = 2f): RoomRect {
        val w = height * widthPx / heightPx / roomAspect
        val x = base.x + offset.x - anchor.x * w
        val y = base.y + offset.y - anchor.y * height
        return RoomRect(x, y, w, height)
    }

    /** The anchor point after the nudge: what the anchors overlay marks. */
    val anchorInRoom: RoomPoint get() = RoomPoint(base.x + offset.x, base.y + offset.y)
}

/**
 * THE place to tune the apartment's furniture: every size, anchor and nudge is here.
 *
 * These are first guesses (the art brief wasn't available). To make something bigger, raise its
 * height; to move it, change base (or offset for a small nudge). Rebuild and check on the phone; the
 * Settings switch "Show apartment anchors" marks each piece's anchor (orange) and box.
 * Station touch areas and camera frames stay in the blueprint JSON and are not changed by these numbers.
 */
object FurnitureLayout {
    /** Wall meets floor here (same as the blueprint's floor_line_y). */
    const val FLOOR = 0.82f

    /** Floor pieces, left to right. Anchored at their feet on the floor line (the couch and chair stand a little forward). */
    val BOOKSHELF = FurniturePiece(
        "bookshelf", R.drawable.apartment_furniture_bookshelf, 568, 1024, Station.BOOKSHELF, FurnitureLayer.FURNITURE,
        height = 0.60f, base = RoomPoint(0.11f, FLOOR)
    )
    val COUCH = FurniturePiece(
        "couch", R.drawable.apartment_furniture_couch, 1024, 655, Station.COUCH, FurnitureLayer.FURNITURE,
        height = 0.24f, base = RoomPoint(0.42f, 0.83f)
    )
    val TURNTABLE = FurniturePiece(
        "turntable", R.drawable.apartment_furniture_turntable, 802, 947, Station.TURNTABLE, FurnitureLayer.FURNITURE,
        height = 0.27f, base = RoomPoint(0.645f, FLOOR)
    )
    /** The desk with monitor and lamp. Its own front-facing chair was cut out of the picture; [CHAIR_BACK] replaces it. */
    val DESK = FurniturePiece(
        "workstation", R.drawable.apartment_furniture_desk, 1013, 737, Station.WORKSTATION, FurnitureLayer.FURNITURE,
        height = 0.27f, base = RoomPoint(0.80f, FLOOR)
    )
    /**
     * The easel and its paint stool. Anchored at the easel's legs (about 28% from the picture's left),
     * not the middle of the picture: the stool sticks out to the right.
     */
    val EASEL = FurniturePiece(
        "easel", R.drawable.apartment_furniture_easel, 676, 1024, Station.EASEL, FurnitureLayer.FURNITURE,
        height = 0.36f, base = RoomPoint(0.912f, FLOOR), anchor = RoomPoint(0.28f, 1f)
    )

    /** Wall pieces, anchored at the bottom edge of their frame on the wall. */
    val CORKBOARD = FurniturePiece(
        "corkboard", R.drawable.apartment_furniture_corkboard, 1024, 662, Station.CORKBOARD, FurnitureLayer.WALL,
        height = 0.25f, base = RoomPoint(0.31f, 0.40f)
    )
    /** Decoration only: no touch area. Its glass gets the static time-of-day tint ([WINDOW_GLASS]). */
    val WINDOW = FurniturePiece(
        "window", R.drawable.apartment_furniture_window, 964, 787, null, FurnitureLayer.WALL,
        height = 0.34f, base = RoomPoint(0.535f, 0.44f)
    )

    /** The workstation chair seen from behind, drawn in front of the desk and over Starai when she sits there. */
    val CHAIR_BACK = FurniturePiece(
        "chair_back", R.drawable.apartment_furniture_chair_back, 586, 1024, Station.WORKSTATION, FurnitureLayer.FRONT,
        height = 0.175f, base = RoomPoint(0.795f, 0.851f)
    )
    /**
     * Starai seated at the desk, seen from behind; shown instead of her standing sprite at the workstation.
     * Anchored at the bottom-centre of the picture; the chair back hides her lower half.
     */
    val STARAI_SITTING = FurniturePiece(
        "starai_sitting", R.drawable.apartment_starai_sitting_back, 702, 977, Station.WORKSTATION, FurnitureLayer.SEATED,
        height = 0.085f, base = RoomPoint(0.795f, 0.698f)
    )

    /** The window's glass inside its picture (fractions of the picture), tinted by time of day. */
    val WINDOW_GLASS = RoomRect(0.21f, 0.13f, 0.58f, 0.72f)

    /** Everything, in drawing order (back to front within each layer). */
    val PIECES: List<FurniturePiece> = listOf(CORKBOARD, WINDOW, BOOKSHELF, COUCH, TURNTABLE, DESK, EASEL, CHAIR_BACK)

    fun piecesIn(layer: FurnitureLayer): List<FurniturePiece> = PIECES.filter { it.layer == layer }

    /** Whether Starai is drawn seated (from behind) at [station] instead of standing. */
    fun seatedAt(station: Station): Boolean = station == STARAI_SITTING.station

    /** Everything wrong with the layout; empty when it's usable. Unit-tested. */
    fun problems(roomAspect: Float = 2f): List<String> {
        val out = mutableListOf<String>()
        for (p in PIECES + STARAI_SITTING) {
            val r = p.rect(roomAspect)
            if (!(p.height > 0.02f && p.height <= 0.9f)) out += "${p.id}: height must be between 0.02 and 0.9"
            if (!(p.anchor.x in 0f..1f && p.anchor.y in 0f..1f)) out += "${p.id}: anchor must be inside the picture"
            if (p.widthPx <= 0 || p.heightPx <= 0) out += "${p.id}: picture size missing"
            if (r.x < -0.01f || r.y < -0.01f || r.right > 1.01f || r.bottom > 1.01f) out += "${p.id}: goes outside the room"
        }
        for (s in Station.entries) if (PIECES.none { it.station == s && it.layer != FurnitureLayer.FRONT }) out += "${s.id}: no furniture"
        if (PIECES.map { it.id }.toSet().size != PIECES.size) out += "two pieces share an id"
        if (WINDOW.station != null) out += "the window must stay decoration (no station)"
        return out
    }
}
