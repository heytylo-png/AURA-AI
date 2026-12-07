package com.example.apartment

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The apartment's single motion switch. Everything in the apartment that moves must read [enabled]:
 * the camera today, and the cross-fade, rain and animated lighting when they arrive. When it's off,
 * things change instantly; the static time-of-day tint is not motion and always stays.
 */
data class ApartmentMotion(val enabled: Boolean) {
    /** Camera glide, or an instant cut when motion is off. */
    fun <T> camera(): FiniteAnimationSpec<T> = if (enabled) tween(CAMERA_MS, easing = FastOutSlowInEasing) else snap()

    /** A fade (cross-fades, the status chip appearing), or an instant swap when motion is off. */
    fun <T> fade(): FiniteAnimationSpec<T> = if (enabled) tween(FADE_MS) else snap()

    /** Rain loop and animated lighting: run only when this is true. Not built yet. */
    val ambient: Boolean get() = enabled

    companion object {
        const val CAMERA_MS = ApartmentCamera.MOVE_MS
        /** From the blueprint's movement.crossfade_ms. */
        const val FADE_MS = 300

        /** Off when the "Reduce apartment motion" switch is on or Android's "Remove animations" is on. */
        fun of(reduceMotion: Boolean, systemAnimationsOff: Boolean) = ApartmentMotion(!reduceMotion && !systemAnimationsOff)
    }
}

/** The motion switch for everything drawn inside the apartment screen. */
val LocalApartmentMotion = staticCompositionLocalOf { ApartmentMotion(enabled = true) }
