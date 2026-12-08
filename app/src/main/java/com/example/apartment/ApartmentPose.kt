package com.example.apartment

import androidx.annotation.DrawableRes
import com.example.R

/** Which way a pose image (or a station) faces. Front-view art is never mirrored. */
enum class Facing(val key: String) {
    LEFT("left"), RIGHT("right"), FRONT("front");

    companion object {
        fun of(key: String?): Facing? = entries.firstOrNull { it.key == key }
    }
}

/** How Starai is drawn at one station, from the blueprint's "starai" block on the zone. */
data class StationPlacement(
    /** Size at this station, times the blueprint's height_frac_of_room (1 = normal). */
    val scale: Float,
    /** Which way she faces here; mirrors side-view art when it faces the other way. */
    val facing: Facing?,
    /** She is drawn just after this layer (so in front of it, behind the layers after it). */
    val drawAfterLayer: String
)

/**
 * One pose image's frame, from the blueprint's "starai_poses" table. The stand-in images aren't drawn
 * to one fixed frame, so each one says where her feet are and how tall she is inside the picture.
 * Replacing the art later means replacing the files and these numbers only.
 */
data class PoseFrame(
    val id: String,
    /** The drawable's file name (without extension); see [PoseArt]. */
    val image: String,
    val widthPx: Int,
    val heightPx: Int,
    /** Bottom-centre of her feet inside the image, as fractions of the image. */
    val anchor: RoomPoint,
    /** An extra nudge, in figure heights (x to the right, y down). */
    val offset: RoomPoint,
    /** Image height per figure height (above 1 when the picture has space above her head or below her feet). */
    val scale: Float,
    val faces: Facing?
)

/**
 * Starai's poses (chibi stickers only). [art] is the chibi picture she uses when nothing else
 * decides it; see [ApartmentRules.artFor], which also looks at her station (couch: sitting, easel:
 * painting) and at moving between stations (walking).
 */
enum class Pose(val id: String, val label: String, val art: String) {
    IDLE("idle", "Idle", "standing"),
    THINKING("thinking", "Thinking", "standing"),
    WORKING("working", "Working", "standing"),
    COMPLETE("complete", "Done", "done"),
    ERROR("error", "Sad", "sad"),
    MOTIVATED("motivated", "Fist pump", "fist_pump"),
    STUDYING("studying", "Studying", "standing"),
    SULKING("sulking", "Sulking", "flustered"),
    FLUSTERED("flustered", "Flustered", "flustered"),
    /** Test-button moods that show one chibi picture whatever the station. */
    STANDING("standing", "Standing", "standing"),
    WALKING("walking", "Walking", "walking"),
    SITTING("sitting", "Sitting", "sitting"),
    PAINTING("painting", "Painting", "painting"),
    /** Build 06: her own pictures for the turntable, the bookshelf and the corkboard. */
    LISTENING("listening", "Listening", "listening"),
    READING("reading", "Reading", "reading"),
    PINNING("pinning", "Pinning a note", "pinning");

    companion object {
        /** The mood test row: all eleven chibi pictures. */
        val MOODS = listOf(STANDING, WALKING, SITTING, PAINTING, LISTENING, READING, PINNING, ERROR, COMPLETE, FLUSTERED, MOTIVATED)
    }
}

/**
 * The bundled pose images, by file name. Referenced through R so resource shrinking keeps them.
 * Only canon chibi art: short messy black hair to the jaw, one ahoge, tan skin, amber eyes, star earrings,
 * sailor uniform with a red bow.
 */
object PoseArt {
    val drawables: Map<String, Int> = mapOf(
        "apartment_chibi_standing" to R.drawable.apartment_chibi_standing,
        "apartment_chibi_walking" to R.drawable.apartment_chibi_walking,
        "apartment_chibi_sitting" to R.drawable.apartment_chibi_sitting,
        "apartment_chibi_painting" to R.drawable.apartment_chibi_painting,
        "apartment_chibi_sad" to R.drawable.apartment_chibi_sad,
        "apartment_chibi_done" to R.drawable.apartment_chibi_done,
        "apartment_chibi_flustered" to R.drawable.apartment_chibi_flustered,
        "apartment_chibi_fist_pump" to R.drawable.apartment_chibi_fist_pump,
        "apartment_chibi_listening" to R.drawable.apartment_chibi_listening,
        "apartment_chibi_reading" to R.drawable.apartment_chibi_reading,
        "apartment_chibi_pinning" to R.drawable.apartment_chibi_pinning,
        "apartment_chibi_sitting_back" to R.drawable.apartment_chibi_sitting_back
    )

    @DrawableRes fun drawable(frame: PoseFrame): Int? = drawables[frame.image]
}

/** Where her sprite goes in the room (fractions of the room), and whether it's mirrored. */
data class SpritePlacement(
    val pose: Pose,
    val station: Station,
    val frame: PoseFrame,
    /** The whole image's box. */
    val rect: RoomRect,
    /** The foot (or seat) point she stands on, after the pose's nudge. */
    val feet: RoomPoint,
    /** Her figure's height, as a fraction of the room's height. */
    val figureHeight: Float,
    val mirrored: Boolean
) {
    /** The middle of her figure, for "is she in view". */
    val center: RoomPoint get() = RoomPoint(feet.x, feet.y - figureHeight / 2f)
}
