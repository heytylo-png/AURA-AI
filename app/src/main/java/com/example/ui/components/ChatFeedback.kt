package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.theme.StarAmber
import com.example.viewmodel.ChatMemoryCue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch

/** Only the text field's own edit callback calls edited. Avoid keeping a copy of the draft. */
internal class TypingPulse(private val scope: CoroutineScope) {
    private var timeout: Job? = null
    var active by mutableStateOf(false)
        private set

    fun edited(hasText: Boolean) {
        if (!hasText) return stop()
        timeout?.cancel()
        active = true
        timeout = scope.launch {
            delay(1600)
            active = false
        }
    }

    fun stop() {
        timeout?.cancel()
        timeout = null
        active = false
    }
}

@Composable
internal fun HeaderMascot(mood: StaraiMood, typing: Boolean) {
    // Let explicit reactions and thinking keep their original gesture.
    val attentive = typing && (mood == StaraiMood.CONTENT || mood == StaraiMood.SLEEPY)
    val amount by animateFloatAsState(if (attentive) 1f else 0f, tween(180), label = "attentive")
    Box(Modifier.size(44.dp)) {
        StaraiMascot(
            mood = if (attentive) StaraiMood.CONTENT else mood,
            modifier = Modifier.graphicsLayer {
                translationY = 1.5.dp.toPx() * amount
                rotationZ = 5f * amount
            }
        )
        if (attentive) {
            Canvas(Modifier.align(Alignment.BottomEnd).size(14.dp).testTag("typing_spark")) {
                val r = size.minDimension * 0.13f
                for (i in 0..2) drawCircle(StarAmber, r, Offset(r + i * r * 2.8f, center.y))
            }
        }
    }
}

// Saves and sends can arrive in either order for an auto-approved proposal.
// Separate timers give the save priority without a later send cancelling it.
@Composable
internal fun memoryLabel(events: Flow<ChatMemoryCue>, sessionId: Long?): String? {
    var count by remember(sessionId) { mutableIntStateOf(0) }
    var saved by remember(sessionId) { mutableStateOf(false) }
    LaunchedEffect(events, sessionId) {
        val here = events.filter { it.sessionId == sessionId }
        launch {
            here.filterIsInstance<ChatMemoryCue.Sent>().collectLatest {
                count = it.count
                delay(2600)
                count = 0
            }
        }
        here.filterIsInstance<ChatMemoryCue.Saved>().collectLatest {
            saved = true
            delay(2600)
            saved = false
        }
    }
    return when {
        saved -> "Memory saved"
        count == 1 -> "1 memory sent"
        count > 1 -> "$count memories sent"
        else -> null
    }
}
