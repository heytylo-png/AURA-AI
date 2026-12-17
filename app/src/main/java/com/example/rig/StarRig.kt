package com.example.rig

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.voice.VoiceEnvelope
import com.example.voice.VoiceManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How much Star moves: the owner's choice (Settings), and the phone's "Remove animations". */
class StarMotionPrefs private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("star_motion", Context.MODE_PRIVATE)
    private val _motion = MutableStateFlow(prefs.getString(KEY_MOTION, FULL) ?: FULL)
    val motion: StateFlow<String> = _motion.asStateFlow()
    private val _showStats = MutableStateFlow(prefs.getBoolean(KEY_STATS, false))
    val showStats: StateFlow<Boolean> = _showStats.asStateFlow()
    private val _gpuTimers = MutableStateFlow(prefs.getBoolean("gpu_timers", false))
    val gpuTimers: StateFlow<Boolean> = _gpuTimers.asStateFlow()
    private val _deterministicProfile = MutableStateFlow(prefs.getBoolean("deterministic_profile", false))
    val deterministicProfile: StateFlow<Boolean> = _deterministicProfile.asStateFlow()
    private val _lastIdleProfile = MutableStateFlow<String?>(null)
    val lastIdleProfile: StateFlow<String?> = _lastIdleProfile.asStateFlow()
    internal fun publishIdleProfile(report: String) { _lastIdleProfile.value = report }
    private val _lastAvatarSize = MutableStateFlow<Pair<Int, Int>?>(null)
    internal val lastAvatarSize: StateFlow<Pair<Int, Int>?> = _lastAvatarSize.asStateFlow()
    internal fun recordAvatarSize(w: Int, h: Int) {
        if (w > 0 && h > 0) _lastAvatarSize.value = w to h
    }
    fun setDeterministicProfile(on: Boolean) {
        prefs.edit().putBoolean("deterministic_profile", on).apply()
        _deterministicProfile.value = on
    }

    fun setGpuTimers(on: Boolean) {
        prefs.edit().putBoolean("gpu_timers", on).apply()
        _gpuTimers.value = on
    }

    fun setMotion(value: String) {
        require(value in listOf(FULL, GENTLE, STILL))
        prefs.edit().putString(KEY_MOTION, value).apply()
        _motion.value = value
    }

    fun setShowStats(on: Boolean) {
        prefs.edit().putBoolean(KEY_STATS, on).apply()
        _showStats.value = on
    }

    companion object {
        const val FULL = "full"
        const val GENTLE = "gentle"
        const val STILL = "still"
        private const val KEY_MOTION = "motion"
        private const val KEY_STATS = "show_stats"
        @Volatile private var instance: StarMotionPrefs? = null

        fun get(context: Context): StarMotionPrefs =
            instance ?: synchronized(this) { instance ?: StarMotionPrefs(context.applicationContext).also { instance = it } }

        /** The rig's motion level: Still -> off; Gentle, or the phone's animations removed -> reduced; else full. */
        fun level(choice: String, systemAnimationsOff: Boolean) = when {
            choice == STILL -> "off"
            choice == GENTLE || systemAnimationsOff -> "reduced"
            else -> "full"
        }

        fun systemAnimationsOff(context: Context): Boolean = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

/** Robolectric (unit tests) has no GPU: there she is her rest-pose picture. */
private val noGpu = Build.FINGERPRINT == "robolectric"

/**
 * Starai, animated, in [outfit] (a folder under assets/rig/outfits/). She breathes, blinks, her hair and
 * accessories move, and while [utterance] is set her mouth speaks it (following the voice's loudness once
 * known). Shown as her rest pose until the first animated frame, and wherever the rig can't run.
 */
@Composable
fun StarRig(
    outfit: String,
    modifier: Modifier = Modifier,
    utterance: VoiceManager.Utterance? = null,
    preset: String? = null,
    contentDescription: String? = null,
) {
    val context = LocalContext.current
    val prefs = remember { StarMotionPrefs.get(context) }
    val choice by prefs.motion.collectAsState()
    val showStats by prefs.showStats.collectAsState()
    val level = StarMotionPrefs.level(choice, StarMotionPrefs.systemAnimationsOff(context))
    val view = remember { RigAssets.shared(context.assets).view }
    var live by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(noGpu) }
    var stats by remember { mutableStateOf<RigStats?>(null) }
    var rigView by remember { mutableStateOf<StarRigView?>(null) }
    val rest = remember(outfit) { restPose(context, outfit) }

    Box(
        modifier
            .aspectRatio((view[2] - view[0]).toFloat() / (view[3] - view[1]))
            .semantics { if (contentDescription != null) this.contentDescription = contentDescription }
    ) {
        if (!failed) {
            AndroidView(
                factory = { ctx ->
                    StarRigView(ctx).apply {
                        onFirstFrame = { live = true }
                        onFailed = { failed = true }
                        onStats = { stats = it }
                        rigView = this
                    }
                },
                update = { v ->
                    v.setOutfit(outfit)
                    v.setMotionLevel(level)
                    if (preset != null) v.setPreset(preset)
                },
                onRelease = { v -> v.release(); rigView = null },
                modifier = Modifier.fillMaxSize(),
            )
        }
        val restAlpha by animateFloatAsState(if (live && !failed) 0f else 1f, tween(250), label = "rest")
        if (restAlpha > 0f && rest != null) {
            Image(rest, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().alpha(restAlpha))
        }
        val s = stats
        if (showStats && s != null && !failed) {
            Text(
                "%.0f fps · draw %.1f/%.1f ms · p95 %.1f ms · late %d\n%dx%d · %s · %s".format(
                    s.fps, s.drawMsAvg, s.drawMsMax, s.intervalMsP95, s.late, s.widthPx, s.heightPx, s.outfit, s.level,
                ),
                color = Color.White, fontSize = 10.sp, lineHeight = 12.sp,
                modifier = Modifier.align(Alignment.TopStart)
                    .background(Color(0x99000000), RoundedCornerShape(6.dp)).padding(4.dp).testTag("star_rig_stats"),
            )
        }
    }

    // her mouth: the text at once, then the real voice level when it arrives
    val v = rigView
    LaunchedEffect(v, utterance?.id, utterance?.envelope) {
        if (v == null) return@LaunchedEffect
        val u = utterance
        when {
            u == null -> v.stopSpeaking()
            u.envelope != null -> v.speak(u.text, u.envelope.level, VoiceEnvelope.RATE_HZ, u.clock)
            else -> v.speak(u.text)
        }
    }
    DisposableEffect(Unit) { onDispose { rigView = null } }
}

private fun restPose(context: Context, outfit: String): ImageBitmap? = runCatching {
    context.assets.open("${RigAssets.ROOT}/outfits/$outfit/rest.webp").use { BitmapFactory.decodeStream(it)!!.asImageBitmap() }
}.getOrNull()
