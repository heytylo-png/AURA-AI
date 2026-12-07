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

/** Starai's poses. Several share one stand-in image until their own art exists. */
enum class Pose(val id: String, val label: String, val art: String) {
    IDLE("idle", "Idle", "idle"),
    THINKING("thinking", "Thinking", "thinking"),
    WORKING("working", "Working", "working"),
    COMPLETE("complete", "Done", "complete"),
    ERROR("error", "Error", "error"),
    /** Stand-in: the excited / cheer image. */
    MOTIVATED("motivated", "Motivated", "excited"),
    /** Stand-in: the thinking image. */
    STUDYING("studying", "Studying", "thinking"),
    /** Stand-in: the annoyed image. */
    SULKING("sulking", "Sulking", "annoyed"),
    /** Stand-in: the annoyed image. */
    FLUSTERED("flustered", "Flustered", "annoyed");

    companion object {
        /** The extra moods the test buttons can show (the others come from tasks). */
        val MOODS = listOf(MOTIVATED, STUDYING, SULKING, FLUSTERED)
    }
}

/**
 * The bundled pose images, by file name. Referenced through R so resource shrinking keeps them.
 * Only canon art: short messy black hair to the jaw, one ahoge, tan skin, amber eyes, star earrings,
 * sailor uniform with a red bow.
 */
object PoseArt {
    val drawables: Map<String, Int> = mapOf(
        "apartment_starai_idle" to R.drawable.apartment_starai_idle,
        "apartment_starai_thinking" to R.drawable.apartment_starai_thinking,
        "apartment_starai_working" to R.drawable.apartment_starai_working,
        "apartment_starai_complete" to R.drawable.apartment_starai_complete,
        "apartment_starai_error" to R.drawable.apartment_starai_error,
        "apartment_starai_excited" to R.drawable.apartment_starai_excited,
        "apartment_starai_annoyed" to R.drawable.apartment_starai_annoyed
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
