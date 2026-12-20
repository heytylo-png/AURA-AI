package com.example.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.ActionType

/** Starai's expressions: one chibi sticker each (transparent WebP in res/drawable-nodpi). */
enum class StaraiMood(@DrawableRes val drawable: Int, val description: String) {
    CONTENT(R.drawable.starai_content, "Starai, content"),
    THINKING(R.drawable.starai_thinking, "Starai is thinking"),
    SMUG(R.drawable.starai_smug, "Starai looks pleased with herself"),
    HEART(R.drawable.starai_heart, "Starai is proud of you"),
    CELEBRATE(R.drawable.starai_celebrate, "Starai is celebrating"),
    EXCITED(R.drawable.starai_excited, "Starai is excited"),
    CHEER(R.drawable.starai_cheer, "Starai is cheering"),
    ANNOYED(R.drawable.starai_annoyed, "Starai is annoyed"),
    SLEEPY(R.drawable.starai_sleepy, "Starai is asleep")
}

/** Which expression to show, from what just happened. Pure logic, so it's unit-tested directly. */
object Mascot {
    /** How long a reaction (a "moment") stays before Starai goes back to her default. */
    const val MOMENT_MS = 4_000L

    /** Late at night her default is asleep. */
    val SLEEP_HOURS = setOf(23, 0, 1, 2, 3, 4, 5)

    /**
     * The mood to show: thinking while a reply is being written; otherwise the latest reaction while
     * it lasts; otherwise content, or asleep at night.
     */
    fun moodFor(generating: Boolean, moment: StaraiMood?, hour: Int, kept: StaraiMood? = null): StaraiMood = when {
        generating -> StaraiMood.THINKING
        moment != null -> moment
        // The mood she keeps between replies (see com.example.ai.MoodState), while it's fresh.
        kept != null -> kept
        hour in SLEEP_HOURS -> StaraiMood.SLEEPY
        else -> StaraiMood.CONTENT
    }

    /** The reaction to an approved card. [openTodosLeft]: open to-dos after it (for finishing the last one). */
    fun forApproval(type: ActionType, openTodosLeft: Int): StaraiMood = when (type) {
        ActionType.COMPLETE_TODO -> forTodoDone(openTodosLeft)
        ActionType.CREATE_PROJECT, ActionType.CREATE_PROGRAM, ActionType.PROPOSE_UPGRADE -> StaraiMood.EXCITED
        else -> StaraiMood.SMUG
    }

    /** Finishing a to-do: quiet pride, or a celebration when it was the last open one. */
    fun forTodoDone(openTodosLeft: Int): StaraiMood =
        if (openTodosLeft == 0) StaraiMood.CELEBRATE else StaraiMood.HEART
}

/** Starai's sticker for [mood], crossfading when it changes. */
@Composable
fun StaraiMascot(mood: StaraiMood, modifier: Modifier = Modifier, size: Dp = 44.dp) {
    val lift = remember { androidx.compose.animation.core.Animatable(0f) }
    var previous by remember { androidx.compose.runtime.mutableStateOf(mood) }
    LaunchedEffect(mood) {
        if (previous != mood) {
            previous = mood
            if (mood != StaraiMood.SLEEPY) lift.animateTo(1f, tween(110))
            lift.animateTo(0f, tween(210))
        }
    }
    Crossfade(targetState = mood, animationSpec = tween(200), label = "starai_mood",
        modifier = modifier.graphicsLayer {
            translationY = -2.dp.toPx() * lift.value
            rotationZ = (if (mood == StaraiMood.THINKING) -4f else 3f) * lift.value
        }
    ) { shown ->
        Image(
            painter = painterResource(shown.drawable),
            contentDescription = null,
            modifier = Modifier
                .size(size)
                .semantics { contentDescription = shown.description }
                .testTag("starai_mascot_${shown.name.lowercase()}")
        )
    }
}
