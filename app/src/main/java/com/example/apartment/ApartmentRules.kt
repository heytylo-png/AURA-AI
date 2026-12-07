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

/** What a tap on a station does. */
sealed interface TapResult {
    /** The camera moves to the station; nothing opens. */
    data class Focus(val station: Station) : TapResult
    /** The camera was already on this station: open its screen. */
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

/** Starai's (pretend, for now) state: nothing, or one task and what last happened to it. */
data class StaraiState(val task: SimTask? = null, val event: SimEvent? = null) {
    /** Where she is: at the task's station (she stays there after it finishes or fails), else the couch. */
    val station: Station get() = task?.station ?: Station.COUCH

    /** Plain, factual text for the state pill. A failure always says Failed. */
    val text: String get() = when {
        task == null || event == null -> "Relaxing on the couch"
        event == SimEvent.STARTED -> "${task.doing}…"
        event == SimEvent.COMPLETED -> "${task.label} done"
        else -> "${task.label} failed"
    }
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
     * Two-step tap: the first tap on a station looks at it, a tap on the station the camera is already
     * looking at opens its screen. [focused] is null in Overview.
     */
    fun onTap(station: Station, focused: Station?): TapResult =
        if (station == focused) TapResult.Open(destinationFor(station)) else TapResult.Focus(station)

    /** Applies a test-button press. The camera is not part of this: her state never moves the camera here. */
    fun simulate(task: SimTask, event: SimEvent): StaraiState = StaraiState(task, event)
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
