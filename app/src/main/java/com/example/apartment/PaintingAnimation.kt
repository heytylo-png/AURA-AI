package com.example.apartment

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.example.R
import kotlinx.coroutines.delay
import kotlin.random.Random

/** Ten shared-frame sprites; phase 0 base, 1 reach, 2 sweep, 3 dip. */
internal object PaintingAnimation {
    val art = listOf(
        R.drawable.apartment_chibi_painting,
        R.drawable.apartment_chibi_painting_base_blink,
        R.drawable.apartment_chibi_painting_base_o,
        R.drawable.apartment_chibi_painting_base_wide,
        R.drawable.apartment_chibi_painting_reach,
        R.drawable.apartment_chibi_painting_reach_blink,
        R.drawable.apartment_chibi_painting_reach_o,
        R.drawable.apartment_chibi_painting_reach_wide,
        R.drawable.apartment_chibi_painting_sweep,
        R.drawable.apartment_chibi_painting_dip
    )

    fun index(phase: Int, blink: Boolean, mouth: Int): Int = when (phase) {
        2 -> 8
        3 -> 9
        else -> (if (phase == 1) 4 else 0) + when {
            blink -> 1
            mouth == 1 -> 2
            mouth == 2 -> 3
            else -> 0
        }
    }
}

/** Frame swaps never affect the sprite rect, camera, or task state. */
@Composable
internal fun PaintingSprite(active: Boolean, motionEnabled: Boolean, speaking: Boolean, modifier: Modifier) {
    val enabled = active && motionEnabled
    var phase by remember(enabled) { mutableIntStateOf(0) }
    var blink by remember(enabled) { mutableStateOf(false) }
    var mouth by remember(enabled, speaking) { mutableIntStateOf(0) }

    LaunchedEffect(enabled) {
        if (!enabled) return@LaunchedEffect
        while (true) {
            delay(Random.nextLong(400L, 701L))
            phase = (phase + 1) % 4
        }
    }
    LaunchedEffect(enabled) {
        if (!enabled) return@LaunchedEffect
        while (true) {
            delay(Random.nextLong(3000L, 6001L))
            blink = true
            delay(120L)
            blink = false
        }
    }
    LaunchedEffect(enabled, speaking) {
        if (!enabled || !speaking) return@LaunchedEffect
        while (true) {
            mouth = (mouth + Random.nextInt(1, 3)) % 3
            delay(Random.nextLong(90L, 151L))
        }
    }
    // Fixed call order keeps painters cached while this pose is composed. No decoding on every tick.
    val painters = PaintingAnimation.art.map { painterResource(it) }
    val frame = if (enabled) PaintingAnimation.index(phase, blink, if (speaking) mouth else 0) else 0
    Image(painter = painters[frame], contentDescription = null,
        contentScale = ContentScale.FillBounds, modifier = modifier)
}
