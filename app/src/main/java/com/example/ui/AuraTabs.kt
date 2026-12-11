package com.example.ui

/**
 * The app's screens, by index in [com.example.viewmodel.AuraViewModel.selectedTab].
 * Star (her home) is first; the bottom bar shows Star, Chat and More. Everything else opens from More.
 */
object AuraTabs {
    const val STAR = 0
    const val CHAT = 1
    const val PROJECTS = 2
    const val TASKS = 3
    const val MEMORY = 4
    const val IDENTITY = 5
    const val APARTMENT = 6
    const val DASHBOARD = 7
    const val MORE = 8
    const val CLOSET = 9

    /** Screens opened from More: Back returns to More rather than straight home. */
    val OPENED_FROM_MORE = setOf(PROJECTS, TASKS, MEMORY, IDENTITY, APARTMENT, DASHBOARD, CLOSET)

    /** Where Back goes from [tab]; null when Back should leave the app (already home). */
    fun backFrom(tab: Int): Int? = when (tab) {
        STAR -> null
        in OPENED_FROM_MORE -> MORE
        else -> STAR
    }

    /** Whether the More button shows as selected: anything that isn't Star or Chat. */
    fun moreSelected(tab: Int): Boolean = tab != STAR && tab != CHAT
}
