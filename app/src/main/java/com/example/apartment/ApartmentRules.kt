package com.example.apartment

/** The six places in the room you can tap. [id] matches the blueprint's zone id. */
enum class Station(val id: String, val label: String, val purpose: String) {
    BOOKSHELF("bookshelf", "Bookshelf", "Memory and Notebook"),
    CORKBOARD("corkboard", "Corkboard", "To-dos and reminders"),
    COUCH("couch", "Couch", "Chat"),
    TURNTABLE("turntable", "Turntable", "Music"),
    WORKSTATION("workstation", "Workstation", "Projects and research"),
    EASEL("easel", "Easel", "Pictures");

    companion object {
        fun of(id: String?): Station? = entries.firstOrNull { it.id == id }
    }
}

/** An existing screen a station opens. Opening a screen never starts anything by itself. */
enum class Destination(val label: String) {
    CHAT("Chat"),
    TASKS("Tasks"),
    MEMORY("Memory"),
    PROJECTS("Projects"),
    SPOTIFY_SETTINGS("Spotify settings"),
    LIBRARY("picture library")
}

/**
 * How the camera is being driven.
 * - [OVERVIEW]: the whole room, a map for choosing a place.
 * - [MANUAL]: looking at a place you picked. Starai keeps doing whatever she's doing.
 * - [FOLLOW]: looking at wherever Starai is, and gliding after her when her task moves her.
 * Manual and Follow both use Focus framing (zoom adapted to each place).
 */
enum class CameraMode(val key: String, val label: String) {
    OVERVIEW("overview", "Overview"),
    MANUAL("manual", "Looking around"),
    FOLLOW("follow", "Following Starai");

    companion object {
        fun of(key: String?): CameraMode? = entries.firstOrNull { it.key == key }
    }
}

/** The camera's mode, and the place picked for [CameraMode.MANUAL]. Never part of Starai's state. */
data class CameraState(val mode: CameraMode = CameraMode.OVERVIEW, val manualStation: Station? = null) {
    /** The place the camera frames for Starai standing at [staraiStation]; null in Overview. */
    fun framedStation(staraiStation: Station): Station? = when (mode) {
        CameraMode.OVERVIEW -> null
        CameraMode.MANUAL -> manualStation
        CameraMode.FOLLOW -> staraiStation
    }

    companion object {
        val OVERVIEW = CameraState()
        fun manual(station: Station) = CameraState(CameraMode.MANUAL, station)
        val FOLLOW = CameraState(CameraMode.FOLLOW)
    }
}

/** What a tap on a station does. */
sealed interface TapResult {
    /** The camera changes (to Manual on that station); nothing opens. */
    data class Look(val camera: CameraState) : TapResult
    /** The camera was already framing this station: open its screen. */
    data class Open(val destination: Destination) : TapResult
}

/** A pretend task for the test buttons, so poses can be checked before real task events are connected. */
enum class SimTask(val label: String, val doing: String, val station: Station) {
    CHAT("Chat", "Chatting", Station.COUCH),
    RESEARCH("Research", "Researching", Station.WORKSTATION),
    IMAGE("Image", "Making a picture", Station.EASEL),
    MEMORY("Memory", "Looking through memories", Station.BOOKSHELF),
    TODOS("To-dos", "Checking to-dos", Station.CORKBOARD),
    MUSIC("Music", "Playing music", Station.TURNTABLE)
}

enum class SimEvent { STARTED, COMPLETED, FAILED }

/**
 * Starai's (pretend, for now) state: nothing, or one task and what last happened to it. [movedTo] is a test
 * button that just moves her to a place without a task, so Follow can be tried.
 */
data class StaraiState(
    val task: SimTask? = null,
    val event: SimEvent? = null,
    val movedTo: Station? = null,
    /** A pose picked with the test buttons, shown instead of the task's pose; cleared by any other test press. */
    val mood: Pose? = null
) {
    /** Where she is: at the task's station (she stays there after it finishes or fails), else the couch. */
    val station: Station get() = movedTo ?: task?.station ?: Station.COUCH

    /** Plain, factual text for the state pill. A failure always says Failed. */
    val text: String get() = when {
        movedTo != null -> "Standing by the ${movedTo.label.lowercase()}"
        task == null || event == null -> "Relaxing on the couch"
        event == SimEvent.STARTED -> "${task.doing}…"
        event == SimEvent.COMPLETED -> "${task.label} done"
        else -> "${task.label} failed"
    }
}

/** Which way to look to find Starai when she's outside the camera's view. */
enum class Direction(val arrow: String, val words: String) {
    LEFT("←", "to the left"), RIGHT("→", "to the right"), UP("↑", "above"), DOWN("↓", "below")
}

/** The apartment's rules, kept free of the screen so they're unit-tested directly. */
object ApartmentRules {
    /** The existing screen each station opens. */
    fun destinationFor(station: Station): Destination = when (station) {
        Station.COUCH -> Destination.CHAT
        Station.CORKBOARD -> Destination.TASKS
        Station.BOOKSHELF -> Destination.MEMORY
        Station.WORKSTATION -> Destination.PROJECTS
        Station.TURNTABLE -> Destination.SPOTIFY_SETTINGS
        Station.EASEL -> Destination.LIBRARY
    }

    /** The bottom-bar tab for [destination], or null when it isn't a tab. Matches MainScreen's numbering. */
    fun tabFor(destination: Destination): Int? = when (destination) {
        Destination.CHAT -> 1
        Destination.PROJECTS -> 2
        Destination.TASKS -> 3
        Destination.MEMORY -> 4
        Destination.SPOTIFY_SETTINGS, Destination.LIBRARY -> null
    }

    /**
     * Two-step tap: tapping the station the camera is already framing opens its screen (in Manual or
     * Follow). Tapping any other station looks at it, which switches to Manual, so Follow stops until you
     * choose it again. Starai's task is never touched.
     */
    fun onTap(station: Station, camera: CameraState, staraiStation: Station): TapResult =
        if (station == camera.framedStation(staraiStation)) TapResult.Open(destinationFor(station))
        else TapResult.Look(CameraState.manual(station))

    /** Applies a test-button press. The camera is not part of this; only Follow reacts to where she is. */
    fun simulate(task: SimTask, event: SimEvent): StaraiState = StaraiState(task, event)

    /** Test button: moves her to [station] with no task. */
    fun moveTo(station: Station): StaraiState = StaraiState(movedTo = station)

    /**
     * Whether the "Starai is over there" chip shows: only when she is outside what the camera is showing.
     * [frame] is where the camera is heading (not a mid-glide position), so the chip doesn't flicker.
     */
    fun indicatorVisible(blueprint: Blueprint, starai: StaraiState, frame: CameraFrame): Boolean =
        directionTo(blueprint, starai, frame) != null

    /** Which way she is from the camera's view, or null when she's in view. Judged by the middle of her figure. */
    fun directionTo(blueprint: Blueprint, starai: StaraiState, frame: CameraFrame): Direction? {
        val center = sprite(blueprint, starai.station, poseFor(starai))?.center
            ?: blueprint.zone(starai.station).staraiAnchor?.let { RoomPoint(it.x, it.y - blueprint.staraiHeightFrac / 2f) }
            ?: return null
        val x = center.x
        val y = center.y
        val right = frame.left + frame.span
        val bottom = frame.top + frame.span
        return when {
            x < frame.left -> Direction.LEFT
            x > right -> Direction.RIGHT
            y < frame.top -> Direction.UP
            y > bottom -> Direction.DOWN
            else -> null
        }
    }

    /**
     * Her pose for [starai]: a test-button mood wins; otherwise what her task is doing. Failures always show
     * the error pose, never a success one.
     */
    fun poseFor(starai: StaraiState): Pose = starai.mood ?: when {
        starai.task == null || starai.event == null -> Pose.IDLE
        starai.event == SimEvent.COMPLETED -> Pose.COMPLETE
        starai.event == SimEvent.FAILED -> Pose.ERROR
        else -> when (starai.task) {
            SimTask.CHAT, SimTask.TODOS -> Pose.THINKING
            SimTask.MEMORY -> Pose.STUDYING
            SimTask.IMAGE -> Pose.MOTIVATED
            SimTask.RESEARCH, SimTask.MUSIC -> Pose.WORKING
        }
    }

    /** The chibi pictures in the blueprint's "starai_poses" table (Build 05). */
    object ChibiArt {
        const val STANDING = "standing"
        const val WALKING = "walking"
        const val SITTING = "sitting"
        const val PAINTING = "painting"
        const val SAD = "sad"
        const val LISTENING = "listening"
        const val READING = "reading"
        const val PINNING = "pinning"
        const val SITTING_BACK = "sitting_back"
    }

    /**
     * Which chibi picture she shows for [pose] at [station].
     * - Moving (cross-fading) between stations: walking.
     * - A mood or result with its own picture wins: done, sad, flustered/sulking, fist pump, and the
     *   test-button moods standing, walking, sitting, painting, listening, reading and pinning.
     * - Otherwise (idle, thinking, working, studying) the station decides: sitting on the couch,
     *   painting at the easel, the chibi sitting picture at the workstation, listening (humming) at the
     *   turntable, reading at the bookshelf, pinning a note at the corkboard.
     */
    fun artFor(pose: Pose, station: Station, moving: Boolean = false, moodPicked: Boolean = false): String {
        if (moving || pose == Pose.WALKING) return ChibiArt.WALKING
        // Build 07: an image task (the "motivated" fist pump) at the easel shows her painting, not celebrating.
        // Pressing the Fist pump test button is a mood and still shows the fist pump.
        if (pose == Pose.MOTIVATED && station == Station.EASEL && !moodPicked) return ChibiArt.PAINTING
        // Build 07: at the desk the "Sitting" picture is the back view (in the chair, facing the monitor).
        if (pose == Pose.SITTING && station == Station.WORKSTATION) return ChibiArt.SITTING_BACK
        return when (pose) {
            Pose.IDLE, Pose.THINKING, Pose.WORKING, Pose.STUDYING -> when (station) {
                Station.COUCH -> ChibiArt.SITTING
                Station.WORKSTATION -> ChibiArt.SITTING_BACK
                Station.EASEL -> ChibiArt.PAINTING
                Station.TURNTABLE -> ChibiArt.LISTENING
                Station.BOOKSHELF -> ChibiArt.READING
                Station.CORKBOARD -> ChibiArt.PINNING
                else -> ChibiArt.STANDING
            }
            else -> pose.art
        }
    }

    /**
     * Where her sprite is drawn, in room fractions: her station's foot (or seat) point, the station's size
     * and facing, and the pose image's own frame (feet point, height correction, nudge). The sad picture
     * (sitting on the floor) always sits on the floor line, even at the couch. Null when the blueprint
     * lacks something; [placementProblems] reports that.
     */
    fun sprite(blueprint: Blueprint, station: Station, pose: Pose, moving: Boolean = false, moodPicked: Boolean = false): SpritePlacement? {
        val zone = blueprint.zone(station.id) ?: return null
        val place = zone.placement ?: return null
        val frame = blueprint.poses[artFor(pose, station, moving, moodPicked)] ?: return null
        // The sitting pictures go on the station's seat (couch cushion, desk chair); every other picture
        // stands on its foot spot, or on the seat when the station has no foot spot (the couch).
        val anchor = when (frame.id) {
            ChibiArt.SAD -> RoomPoint((zone.footAnchor ?: zone.seatAnchor ?: return null).x, blueprint.floorLineY)
            ChibiArt.SITTING, ChibiArt.SITTING_BACK -> zone.seatAnchor ?: zone.footAnchor ?: return null
            else -> zone.footAnchor ?: zone.seatAnchor ?: return null
        }
        if (frame.widthPx <= 0 || frame.heightPx <= 0) return null
        val figureH = blueprint.staraiHeightFrac * place.scale
        val imageH = figureH * frame.scale
        val imageW = imageH * frame.widthPx / frame.heightPx / blueprint.aspectRatio
        val mirrored = frame.faces != Facing.FRONT && place.facing != Facing.FRONT &&
            frame.faces != null && place.facing != null && frame.faces != place.facing
        val ax = if (mirrored) 1f - frame.anchor.x else frame.anchor.x
        val nudgeX = (if (mirrored) -frame.offset.x else frame.offset.x) * figureH / blueprint.aspectRatio
        val feet = RoomPoint(anchor.x + nudgeX, anchor.y + frame.offset.y * figureH)
        val rect = RoomRect(feet.x - ax * imageW, feet.y - frame.anchor.y * imageH, imageW, imageH)
        return SpritePlacement(pose, station, frame, rect, feet, figureH, mirrored)
    }

    /** Everything wrong with Starai's placement data; empty when it's usable. Part of the blueprint check. */
    /** Like [sprite], for Starai's current state: a mood picked with the test buttons keeps its own picture. */
    fun spriteFor(blueprint: Blueprint, starai: StaraiState, moving: Boolean = false): SpritePlacement? =
        sprite(blueprint, starai.station, poseFor(starai), moving, moodPicked = starai.mood != null)

    fun placementProblems(b: Blueprint): List<String> {
        val out = mutableListOf<String>()
        val furthest = b.layers.indexOf("fg_overlays").takeIf { it >= 0 } ?: b.layers.size
        for (z in b.zones.filter { it.interactive }) {
            val p = z.placement
            if (p == null) { out += "${z.id}: no starai placement"; continue }
            if (!(p.scale in 0.25f..3f)) out += "${z.id}: starai scale must be between 0.25 and 3"
            if (p.facing == null || p.facing == Facing.FRONT) out += "${z.id}: starai facing must be left or right"
            val layer = b.layers.indexOf(p.drawAfterLayer)
            if (layer < 0) out += "${z.id}: draw_after_layer \"${p.drawAfterLayer}\" isn't a layer"
            else if (layer >= furthest) out += "${z.id}: draw_after_layer must be behind the foreground overlays"
        }
        for (art in Pose.entries.map { it.art }.distinct()) {
            val f = b.poses[art]
            if (f == null) { out += "pose $art: no entry in starai_poses"; continue }
            if (f.image.isBlank() || f.image !in PoseArt.drawables) out += "pose $art: image \"${f.image}\" isn't a bundled pose image"
            if (f.widthPx <= 0 || f.heightPx <= 0) out += "pose $art: size_px is missing"
            if (!(f.anchor.x in 0f..1f) || !(f.anchor.y in 0f..1f)) out += "pose $art: anchor must be inside the image (0 to 1)"
            if (!(f.scale in 0.5f..3f)) out += "pose $art: scale must be between 0.5 and 3"
            if (!(kotlin.math.abs(f.offset.x) <= 0.5f) || !(kotlin.math.abs(f.offset.y) <= 0.5f)) out += "pose $art: offset must be within half a figure height"
            if (f.faces == null) out += "pose $art: faces must be front, left or right"
        }
        if (out.isEmpty()) {
            for (s in Station.entries) for (pose in Pose.entries) {
                val r = sprite(b, s, pose)?.rect ?: continue
                if (r.y < -0.001f || r.bottom > 1.001f || r.x < -0.05f || r.right > 1.05f) {
                    out += "pose ${pose.id} at ${s.id} doesn't fit in the room"
                }
            }
        }
        return out
    }

    /** The chip's text, e.g. "Starai · Workstation · Researching…". */
    fun indicatorText(starai: StaraiState): String = "Starai · ${starai.station.label} · ${starai.text}"
}

/** Time-of-day bands from the blueprint (device local time), for the static tint. */
enum class TimeBand(val label: String) {
    MORNING("Morning"), DAY("Day"), EVENING("Evening"), NIGHT("Night");

    companion object {
        fun of(hour: Int): TimeBand = when (hour) {
            in 6..10 -> MORNING
            in 11..16 -> DAY
            in 17..20 -> EVENING
            else -> NIGHT
        }
    }
}
