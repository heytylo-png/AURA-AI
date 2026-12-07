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
data class StaraiState(val task: SimTask? = null, val event: SimEvent? = null, val movedTo: Station? = null) {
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

    /** Which way she is from the camera's view, or null when she's in view. Judged by her marker's centre. */
    fun directionTo(blueprint: Blueprint, starai: StaraiState, frame: CameraFrame): Direction? {
        val anchor = blueprint.zone(starai.station).staraiAnchor ?: return null
        val x = anchor.x
        val y = anchor.y - blueprint.staraiHeightFrac / 2f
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
