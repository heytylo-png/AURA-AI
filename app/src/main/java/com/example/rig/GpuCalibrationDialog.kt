package com.example.rig

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.Locale
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

internal fun copyRigReport(context: Context, label: String, report: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, report))
}

internal fun thermalStatus(context: Context): Int =
    if (Build.VERSION.SDK_INT >= 29) {
        context.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: -1
    } else -1

/** Separate real window surface; no changes to Star's normal renderer or motion. */
@Composable
internal fun GpuCalibrationDialog(requestWidth: Int, requestHeight: Int, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var report by remember { mutableStateOf<String?>(null) }
    var phase by remember { mutableStateOf("Preparing GL workload…") }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) onDismiss()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("GPU timer load test") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (report == null) {
                    Text("Requested surface ${requestWidth}×${requestHeight}. Keep this open while the GPU measures 1, 4, 16, then 1 blended fullscreen draws per frame. The test has a 60-second rendering timeout.")
                    Text(phase)
                    AndroidView(
                        factory = { ctx ->
                            GLSurfaceView(ctx).apply {
                                setEGLContextClientVersion(3)
                                setEGLConfigChooser(8, 8, 8, 8, 0, 0)
                                holder.setFixedSize(requestWidth, requestHeight)
                                setRenderer(GpuCalibrationRenderer(ctx, requestWidth, requestHeight, { phase = it }, { report = it }))
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(160.dp),
                    )
                } else {
                    Text(report.orEmpty())
                }
            }
        },
        confirmButton = {
            if (report != null) TextButton(onClick = {
                copyRigReport(context, "Starai GPU load test", report.orEmpty())
            }) { Text("Copy report") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (report == null) "Cancel" else "Close") } },
    )
}

internal object GpuSweepPlan {
    val passes = intArrayOf(1, 4, 16, 1)
    const val WARMUP = 60
    const val MEASURE = 180
    const val PHASE_FRAMES = WARMUP + MEASURE
    val totalFrames get() = passes.size * PHASE_FRAMES
    /** Warmup and draining frames are not part of the measured sample windows. */
    fun measuredPhase(frame: Long): Int? {
        if (frame < 0 || frame >= totalFrames || frame % PHASE_FRAMES < WARMUP) return null
        return (frame / PHASE_FRAMES).toInt()
    }
}

private class GpuCalibrationRenderer(
    private val context: Context,
    private val requestedWidth: Int,
    private val requestedHeight: Int,
    private val onPhase: (String) -> Unit,
    private val onReport: (String) -> Unit,
) : GLSurfaceView.Renderer {
    private val main = Handler(Looper.getMainLooper())
    private var pool: GpuQueryPool? = null
    private var program = 0
    private var vao = 0
    private var passUniform = -1
    private var width = 0
    private var height = 0
    private var frame = 0L
    private var drain = 0
    private var started = false
    private var finished = false
    private var startMs = 0L
    private var thermalStart = -1
    private var thermalMax = -1
    private var gpu = "unavailable"
    private val sampleCounts = IntArray(GpuSweepPlan.passes.size)
    private val samples = Array(GpuSweepPlan.passes.size) { LongArray(GpuSweepPlan.MEASURE) }
    private val consume: (Long, Long) -> Unit = { id, ns ->
        GpuSweepPlan.measuredPhase(id)?.let { index ->
            if (sampleCounts[index] < GpuSweepPlan.MEASURE) {
                samples[index][sampleCounts[index]++] = ns
            }
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        if (finished) return
        if (started) {
            // Prior EGL context was lost. Its GL objects are no longer ours to delete.
            pool = null; program = 0; vao = 0
            finish("Incomplete — EGL context changed")
            return
        }
        started = true
        startMs = SystemClock.elapsedRealtime()
        thermalStart = thermalStatus(context)
        thermalMax = thermalStart
        gpu = "${GLES30.glGetString(GLES30.GL_VENDOR)} / ${GLES30.glGetString(GLES30.GL_RENDERER)}"
        try {
            if (thermalStart >= 3) { finish("Stopped — device thermal status is severe or higher"); return }
            // Probe/create in the fresh context before any draw setup.
            pool = NativeGpuQueryBackend.open()?.let { GpuQueryPool(it) }
            if (pool == null) { finish("Unsupported — no usable GPU timer extension"); return }
            program = makeProgram()
            passUniform = GLES30.glGetUniformLocation(program, "uPass")
            check(passUniform >= 0) { "missing pass uniform" }
            val ids = IntArray(1)
            GLES30.glGenVertexArrays(1, ids, 0)
            vao = ids[0]
            check(vao != 0) { "VAO creation failed" }
            GLES30.glBindVertexArray(vao)
            GLES30.glUseProgram(program)
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glDisable(GLES30.GL_DEPTH_TEST)
            GLES30.glDisable(GLES30.GL_CULL_FACE)
            GLES30.glClearColor(0.08f, 0.08f, 0.12f, 1f)
            check(GLES30.glGetError() == GLES30.GL_NO_ERROR) { "calibration GL setup error" }
        } catch (e: RuntimeException) {
            finish("Incomplete — ${e.message ?: "GL setup failed"}")
        }
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        if (finished) return
        if (width != 0 && (w != width || h != height)) {
            finish("Incomplete — surface size changed")
            return
        }
        width = w; height = h
        GLES30.glViewport(0, 0, w, h)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (finished || width <= 0 || height <= 0) return
        val p = pool ?: return
        try {
            if (SystemClock.elapsedRealtime() - startMs >= 60_000) {
                finish("Incomplete — 60-second time limit")
                return
            }
            if (frame % 60L == 0L) {
                thermalMax = maxOf(thermalMax, thermalStatus(context))
                if (thermalMax >= 3) {
                    finish("Stopped — device thermal status is severe or higher")
                    return
                }
            }
            p.poll(consume)
            if (frame >= GpuSweepPlan.totalFrames) {
                // Swap a cheap clear while waiting for already-issued queries. Never wait on a result.
                if (sampleCounts.all { it == GpuSweepPlan.MEASURE } || drain++ >= 60) {
                    finish("Sweep completed — results are provisional")
                    return
                }
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
                return
            }
            val phase = (frame / GpuSweepPlan.PHASE_FRAMES).toInt()
            val count = GpuSweepPlan.passes[phase]
            if (frame % GpuSweepPlan.PHASE_FRAMES == 0L) {
                main.post { onPhase("Phase ${phase + 1}/4: $count draws per frame") }
            }
            val timed = p.begin(frame)
            try {
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
                repeat(count) { index ->
                    GLES30.glUniform1f(passUniform, index.toFloat())
                    GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
                }
            } finally {
                if (timed) p.end()
            }
            frame++
        } catch (e: RuntimeException) {
            finish("Incomplete — ${e.message ?: "GPU timing failed"}")
        }
    }

    private fun finish(reason: String) {
        if (finished) return
        finished = true
        val dropped = pool?.dropped ?: 0L
        val invalid = pool?.invalidated ?: 0L
        runCatching { pool?.close() }
        pool = null
        if (program != 0) GLES30.glDeleteProgram(program)
        if (vao != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
        program = 0; vao = 0
        val endThermal = thermalStatus(context)
        thermalMax = maxOf(thermalMax, endThermal)
        val report = buildString {
            appendLine("Starai GPU load sweep v2")
            appendLine(reason)
            appendLine("${Build.MODEL}, Android ${Build.VERSION.SDK_INT}; $gpu")
            appendLine("Requested ${requestedWidth}x$requestedHeight; actual surface ${width}x$height; blended full-screen draws; clear included")
            appendLine("Thermal start/max/end: $thermalStart/$thermalMax/$endThermal (-1 unavailable)")
            appendLine("Dropped: $dropped; invalidated: $invalid (including warmup)")
            for (i in sampleCounts.indices) {
                val n = sampleCounts[i]
                val sorted = samples[i].copyOf(n).sortedArray()
                val stats = if (n == 0) "no valid samples" else {
                    fun ms(q: Double) = sorted[((n - 1) * q).toInt()] / 1e6
                    String.format(Locale.US, "p50 %.3f / p95 %.3f / p99 %.3f ms", ms(0.5), ms(0.95), ms(0.99))
                }
                appendLine("${GpuSweepPlan.passes[i]} draws (phase ${i + 1}): $n/${GpuSweepPlan.MEASURE} valid; $stats")
            }
            append("Not a device approval: compare scaling, repeated 1-draw phase and independent GPU evidence.")
        }
        // GLSurfaceView owns EGL and releases the context on detachment; completed runs explicitly
        // release our query pool/program/VAO above. A cancelled run is discarded.
        main.post { onReport(report) }
    }

    private fun makeProgram(): Int {
        fun shader(type: Int, source: String): Int {
            val id = GLES30.glCreateShader(type)
            check(id != 0) { "shader creation failed" }
            GLES30.glShaderSource(id, source)
            GLES30.glCompileShader(id)
            val status = IntArray(1)
            GLES30.glGetShaderiv(id, GLES30.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                val log = GLES30.glGetShaderInfoLog(id)
                GLES30.glDeleteShader(id)
                error("calibration shader compile: $log")
            }
            return id
        }
        val vs = shader(GLES30.GL_VERTEX_SHADER, """#version 300 es
            out vec2 vUV;
            void main() {
                vec2 p = vec2(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0);
                gl_Position = vec4(p, 0.0, 1.0);
                vUV = p * 0.5 + 0.5;
            }
        """.trimIndent())
        try {
            val fs = shader(GLES30.GL_FRAGMENT_SHADER, """#version 300 es
                precision highp float;
                in vec2 vUV;
                uniform float uPass;
                out vec4 color;
                void main() {
                    vec3 rgb = 0.5 + 0.5 * sin(vec3(vUV.x, vUV.y, vUV.x + vUV.y) * 41.0 + uPass * 0.43);
                    color = vec4(rgb, 0.35);
                }
            """.trimIndent())
            try {
                val id = GLES30.glCreateProgram()
                check(id != 0) { "program creation failed" }
                GLES30.glAttachShader(id, vs)
                GLES30.glAttachShader(id, fs)
                GLES30.glLinkProgram(id)
                val status = IntArray(1)
                GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, status, 0)
                if (status[0] == 0) {
                    val log = GLES30.glGetProgramInfoLog(id)
                    GLES30.glDeleteProgram(id)
                    error("calibration program link: $log")
                }
                return id
            } finally { GLES30.glDeleteShader(fs) }
        } finally { GLES30.glDeleteShader(vs) }
    }
}
