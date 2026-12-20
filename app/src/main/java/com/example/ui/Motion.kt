package com.example.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import com.example.ui.theme.StarAmber

// Entry only. Keeping an outgoing screen composed would keep its effects and microphone alive.
@Composable
internal fun Modifier.tabArrival(tab: Int): Modifier {
    val progress = remember { Animatable(1f) }
    var previous by remember { androidx.compose.runtime.mutableIntStateOf(tab) }
    LaunchedEffect(tab) {
        if (previous != tab) {
            previous = tab
            progress.snapTo(0f)
            progress.animateTo(1f, tween(160))
        }
    }
    return graphicsLayer {
        alpha = 0.82f + 0.18f * progress.value
        translationY = 5.dp.toPx() * (1f - progress.value)
    }
}

// Keep the bar's space until the keyboard actually covers it. Scaffold consumes
// this height and imePadding supplies only the remainder during the IME animation.
@Composable
internal fun Modifier.coverWithKeyboard(): Modifier {
    val ime = WindowInsets.ime
    return layout { measurable, constraints ->
        val bar = measurable.measure(constraints)
        val keyboard = ime.getBottom(this)
        layout(bar.width, if (keyboard >= bar.height) 0 else bar.height) {
            if (keyboard < bar.height) bar.place(0, keyboard)
        }
    }
}

@Composable
internal fun Modifier.listeningHalo(listening: Boolean): Modifier {
    if (!listening) return this
    val pulse = rememberInfiniteTransition(label = "listening")
        .animateFloat(0.11f, 0.24f, infiniteRepeatable(tween(1250), RepeatMode.Reverse), label = "halo")
    return drawBehind {
        val step = 2.dp.toPx()
        for (i in 1..5) {
            val d = step * (i - 0.5f)
            drawRoundRect(
                color = StarAmber.copy(alpha = pulse.value * (6 - i) / 5f),
                topLeft = Offset(-d, -d),
                size = Size(size.width + 2 * d, size.height + 2 * d),
                cornerRadius = CornerRadius(size.height / 2f + d),
                style = Stroke(width = step)
            )
        }
    }
}
