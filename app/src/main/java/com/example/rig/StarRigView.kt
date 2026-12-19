package com.example.rig

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.TextureView
import java.util.concurrent.Executors
import kotlin.random.Random

/** Frame timing over the last second, for the on-screen readout and the performance test. */
data class RigStats(
    val fps: Float,
    /** Legacy elapsed frame latency including EGL swap (ms), average and worst; not CPU time. */
    val drawMsAvg: Float,
    val drawMsMax: Float,
    /** time between frames (ms), 95th percentile */
    val intervalMsP95: Float,
    /** frames that came more than 1.5 vsyncs after the one before */
    val late: Int,
    val widthPx: Int,
    val heightPx: Int,
    val outfit: String,
    val level: String,
)

/**
 * Starai, animated. A TextureView (so the app can lay text and buttons over her, and she can sit on any
 * background) drawn by its own GL thread at the display's frame rate.
 *
 * Everything that touches the motion or GL runs on that thread; the setters below only post to it.
 * Switching outfit loads the new art off-thread, hands the motion over ([RigEngine.continueFrom]) and
 * cross-fades. When the view isn't visible (or its surface goes), the thread stops drawing; the motion
 * then skips ahead rather than replaying the time it missed.
 */
class StarRigView(context: Context) : TextureView(context), TextureView.SurfaceTextureListener {
    private val shared = RigAssets.shared(context.assets)
    private val assets = context.assets
    private val main = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor { r -> Thread(r, "StarRig-load") }
    private val thread = HandlerThread("StarRig").apply { start() }
    private val gl = Handler(thread.looper)

    /** Called on the main thread once the first animated frame is on screen (hide the placeholder then). */
    var onFirstFrame: (() -> Unit)? = null
    /** Called on the main thread if this phone can't run the rig (no OpenGL ES 3.0, or a GL error). */
    var onFailed: ((String) -> Unit)? = null
    /** Called on the main thread once a second while drawing. */
    var onStats: ((RigStats) -> Unit)? = null

    // ---- GL-thread state ----
    private var egl: Egl? = null
    private var renderer: RigGlRenderer? = null
    // Latched at view creation; a new view is required to change profiling mode.
    private val gpuTimingRequested = StarMotionPrefs.get(context).gpuTimers.value
    private val profileClock = if (StarMotionPrefs.get(context).deterministicProfile.value) RigProfilingClock() else null
    private var gpuQueries: GpuQueryPool? = null
    private var gpuSampleCount = 0L
    private var gpuDroppedClosed = 0L
    private var gpuInvalidatedClosed = 0L
    private val motionPrefs = StarMotionPrefs.get(context)
    private var idleCapture: RigIdleCapture? = null
    private var idleCaptureDone = false
    private var idleCaptureRejected = false
    private val gpuSample: (Long, Long) -> Unit = { frame, ns ->
        gpuSampleCount++
        idleCapture?.recordGpuSample(frame, ns)
        if (android.os.Build.VERSION.SDK_INT >= 29 && android.os.Trace.isEnabled()) {
            android.os.Trace.beginSection("Starai.gpu.result")
            try {
                android.os.Trace.setCounter("Starai.gpu.frame_time_ns", frame)
                android.os.Trace.setCounter("Starai.gpu.elapsed_ns", ns)
            } finally { android.os.Trace.endSection() }
        }
    }
    private var surfaceW = 0
    private var surfaceH = 0
    private var running = false
    private var startNanos = 0L
    private var pausedAtNanos = 0L

    private class Slot(val outfit: String, val gl: RigGlOutfit, val engine: RigEngine)

    private var current: Slot? = null
    private var leaving: Slot? = null
    private var fadeStart = 0.0
    private val fadeSeconds = 0.6
    private var wantOutfit: String? = null
    private var loading: String? = null
    private var preset = shared.defaultPreset
    private var level = "full"
    private var firstFrameSent = false
    private var failed = false
    private val rng = profileClock?.newRandom() ?: Random(SystemClock.elapsedRealtimeNanos())

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    // ---- what the app sets (any thread) ----

    fun setOutfit(outfit: String) = gl.post {
        if (wantOutfit == outfit) return@post
        if (wantOutfit != null) rejectIdleCapture("outfit changed")
        wantOutfit = outfit
        loadIfNeeded()
    }

    fun setPreset(name: String) = gl.post {
        if (idleCapture != null && preset != name) rejectIdleCapture("preset changed")
        preset = name
        current?.engine?.setPreset(name)
    }

    /** "full", "reduced" or "off" (still: she rests, no hair or accessory motion, no blinks or breathing). */
    fun setMotionLevel(name: String) = gl.post {
        if (idleCapture != null && level != name) rejectIdleCapture("motion level changed")
        level = name
        current?.engine?.setLevel(name)
    }

    /** She speaks [line]; with a voice level it drives her mouth, with a playback clock it stays on the audio. */
    fun speak(line: String, voiceLevel: FloatArray? = null, rateHz: Double = 0.0, clock: (() -> Double?)? = null) = gl.post {
        rejectIdleCapture("speech started")
        current?.engine?.speak(line, voiceLevel, rateHz, clock)
    }

    fun stopSpeaking() = gl.post { current?.engine?.stopSpeaking() }

    /** Frees the GL thread; the view can't be used afterwards. */
    fun release() {
        gl.post {
            stopLoop()
            tearDown()
            thread.quitSafely()
        }
        loader.shutdown()
    }

    // ---- surface ----

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, w: Int, h: Int) {
        motionPrefs.recordAvatarSize(w, h)
        gl.post {
            surfaceW = w; surfaceH = h
            if (failed) return@post
            try {
                egl = Egl(surface)
                // Probe/create on the fresh context before any renderer GL calls; these
                // setup checks may consume GL error state. Hot-path timing never does.
                if (gpuTimingRequested) {
                    gpuQueries = try {
                        NativeGpuQueryBackend.open()?.let { GpuQueryPool(it) }
                    } catch (e: RuntimeException) {
                        Log.w(TAG, "GPU timer pool unavailable", e); null
                    }
                    Log.i(TAG, "GPU timers requested; active=${gpuQueries != null}")
                }
                renderer = RigGlRenderer()
                if (profileClock != null) Log.i(TAG, "Repeatable profiling: seed=${RigProfilingClock.SEED} stepHz=${RigProfilingClock.STEP_HZ} frame=${profileClock.frameIndex}")
                current?.let { s -> reupload(s) }
                loadIfNeeded()
                startLoop()
            } catch (e: Throwable) {
                fail(e)
            }
        }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, w: Int, h: Int) {
        motionPrefs.recordAvatarSize(w, h)
        gl.post { surfaceW = w; surfaceH = h; drewRest = false }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        // wait for the GL thread to let go of the surface before it is destroyed
        val done = java.util.concurrent.CountDownLatch(1)
        gl.post {
            stopLoop()
            tearDown()
            done.countDown()
        }
        done.await(2, java.util.concurrent.TimeUnit.SECONDS)
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        gl.post { if (isVisible) startLoop() else stopLoop() }
    }

    // ---- GL thread ----

    private var art: Map<String, RigArt> = emptyMap()     // decoded art kept for re-uploading after a surface loss

    private fun loadIfNeeded() {
        val want = wantOutfit ?: return
        if (current?.outfit == want || loading == want) return
        loading = want
        val cached = art[want]
        if (cached != null) {
            gl.post { install(want, cached) }
            return
        }
        loader.execute {
            val a = try {
                RigArt.load(assets, want)
            } catch (e: Throwable) {
                gl.post { fail(e) }
                return@execute
            }
            gl.post {
                art = art + (want to a)
                install(want, a)
            }
        }
    }

    private fun install(outfit: String, a: RigArt) {
        loading = null
        if (wantOutfit != outfit) {               // changed again while loading
            loadIfNeeded(); return
        }
        if (renderer == null) return              // no surface yet: installed when it comes
        val glOutfit = try { RigGlOutfit(a) } catch (e: Throwable) { fail(e); return }
        val engine = RigEngine(shared, a.pose, live = true, rng = rng, preset = preset, level = level)
        val old = current
        if (old != null) {
            engine.continueFrom(old.engine)
            leaving?.gl?.release()
            leaving = old
            fadeStart = now()
        }
        current = Slot(outfit, glOutfit, engine)
        // keep only the two outfits that can be on screen at once
        art.keys.filter { it != outfit && it != old?.outfit }.forEach { k -> art[k]?.recycle() }
        art = art.filterKeys { it == outfit || it == old?.outfit }
    }

    private fun reupload(s: Slot) {
        val a = art[s.outfit] ?: return
        current = Slot(s.outfit, RigGlOutfit(a), s.engine)
    }

    private fun now() = profileClock?.seconds ?: (SystemClock.elapsedRealtimeNanos() - startNanos) / 1e9

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            Choreographer.getInstance().postFrameCallback(this)
            drawFrame(frameTimeNanos)
        }
    }

    private fun startLoop() {
        if (running || egl == null || failed) return
        running = true
        if (startNanos == 0L) startNanos = SystemClock.elapsedRealtimeNanos()
        if (pausedAtNanos != 0L) pausedAtNanos = 0L   // the engine skips the gap itself
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun stopLoop() {
        if (!running) return
        if (idleCapture != null) rejectIdleCapture("avatar hidden or surface lost")
        running = false
        pausedAtNanos = SystemClock.elapsedRealtimeNanos()
        Choreographer.getInstance().removeFrameCallback(frame)
    }

    private fun closeGpuQueries() {
        val pool = gpuQueries ?: return
        gpuQueries = null
        gpuDroppedClosed += pool.dropped
        gpuInvalidatedClosed += pool.invalidated
        Log.i(TAG, "GPU timer dropped=${pool.dropped} invalidated=${pool.invalidated}")
        try { pool.close() } catch (e: RuntimeException) { Log.w(TAG, "GPU timer cleanup failed", e) }
    }

    private inline fun gpuOperation(block: (GpuQueryPool) -> Unit) {
        val pool = gpuQueries ?: return
        try { block(pool) } catch (e: RuntimeException) {
            Log.w(TAG, "GPU timing disabled after error", e)
            closeGpuQueries()
        }
    }

    private fun tearDown() {
        closeGpuQueries()
        current?.gl?.release()
        leaving?.gl?.release()
        leaving = null
        renderer?.release()
        renderer = null
        egl?.release()
        egl = null
        firstFrameSent = false
        drewRest = false
        lastDrawNanos = 0L
    }

    // stats
    private var statFrames = 0
    private var statDrawSum = 0.0
    private var statDrawMax = 0.0
    private val intervals = ArrayList<Float>(240)
    private var lastFrameNanos = 0L
    private var lastDrawNanos = 0L
    /** a frame of her fully at rest is on screen: no need to draw the same one again */
    private var drewRest = false
    private var statStart = 0L
    private var late = 0

    // Keep tracing around the existing backend as well as the future experimental one.
    // Trace sections are balanced even on early exits or failed GL calls.
    private enum class TraceStage(val label: String) {
        FRAME("Starai.frame.callback"),
        MOTION_CURRENT("Starai.motion.current"),
        MOTION_OUTGOING("Starai.motion.outgoing"),
        DRAW_LAYERS("Starai.draw.layers"),
        DRAW_CROSSFADE("Starai.draw.crossfade"),
        PRESENTATION("Starai.presentation"),
        SWAP("Starai.swap");

        val cpuCounter = "$label.cpu_ns"
        val elapsedCounter = "$label.elapsed_ns"
    }

    private inline fun <T> traceStage(stage: TraceStage, crossinline block: () -> T): T {
        // API 29 adds public trace enablement and counters. Older devices retain slices only.
        val counters = android.os.Build.VERSION.SDK_INT >= 29
        if (counters && !android.os.Trace.isEnabled()) return block()
        android.os.Trace.beginSection(stage.label)
        val startWall = if (counters) SystemClock.elapsedRealtimeNanos() else 0L
        val startCpu = if (counters) android.os.Debug.threadCpuTimeNanos() else -1L
        try {
            return block()
        } finally {
            val endCpu = if (counters) android.os.Debug.threadCpuTimeNanos() else -1L
            val endWall = if (counters) SystemClock.elapsedRealtimeNanos() else 0L
            android.os.Trace.endSection()
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                android.os.Trace.setCounter(stage.elapsedCounter, endWall - startWall)
                // -1 means unsupported, not zero CPU cost.
                android.os.Trace.setCounter(stage.cpuCounter,
                    if (startCpu >= 0L && endCpu >= startCpu) endCpu - startCpu else -1L)
            }
        }
    }

    private fun drawFrame(frameTimeNanos: Long) = traceStage(TraceStage.FRAME) {
        drawFrameMeasured(frameTimeNanos)
    }

    private fun drawFrameMeasured(frameTimeNanos: Long) {
        val e = egl ?: return
        val r = renderer ?: return
        val slot = current ?: return
        gpuOperation { it.poll(gpuSample) }
        // about 60 frames a second whatever the screen's rate (90 Hz screens keep every frame, 120 Hz every other)
        val vsyncNanos = (1e9 / (display?.refreshRate ?: 60f)).toLong()
        if (lastDrawNanos != 0L && frameTimeNanos - lastDrawNanos < 16_666_667L - vsyncNanos / 2) return
        val t0 = SystemClock.elapsedRealtimeNanos()
        try {
            val t = now()
            traceStage(TraceStage.MOTION_CURRENT) { slot.engine.advanceTo(t) }
            val out = leaving
            if (out == null && slot.engine.atRest) {
                if (drewRest) return
                drewRest = true
            } else {
                drewRest = false
            }
            lastDrawNanos = frameTimeNanos
            // CPU motion advance precedes GPU measurement, including outfit transitions.
            if (out != null) traceStage(TraceStage.MOTION_OUTGOING) { out.engine.advanceTo(t) }
            var timed = false
            gpuOperation { timed = it.begin(frameTimeNanos) }
            try {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                GLES30.glViewport(0, 0, surfaceW, surfaceH)
                if (out != null) {
                    val k = ((t - fadeStart) / fadeSeconds).coerceIn(0.0, 1.0)
                    val kk = (k * k * (3 - 2 * k)).toFloat()
                    traceStage(TraceStage.DRAW_CROSSFADE) {
                        r.drawCrossFade(out.gl, out.engine, slot.gl, slot.engine, shared.view, surfaceW, surfaceH, kk)
                    }
                    if (k >= 1.0) {
                        out.gl.release(); leaving = null
                    }
                } else {
                    GLES30.glClearColor(0f, 0f, 0f, 0f)
                    GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
                    traceStage(TraceStage.DRAW_LAYERS) {
                        r.draw(slot.gl, slot.engine, shared.view, surfaceW, surfaceH)
                    }
                }
            } finally {
                if (timed) gpuOperation { it.end() }
            }
            traceStage(TraceStage.PRESENTATION) { e.setPresentationTime(frameTimeNanos) }
            traceStage(TraceStage.SWAP) { e.swap() }
            profileClock?.let { clock ->
                if (android.os.Build.VERSION.SDK_INT >= 29 && android.os.Trace.isEnabled()) {
                    android.os.Trace.beginSection("Starai.profile.submitted")
                    try {
                        android.os.Trace.setCounter("Starai.profile.frame_index", clock.frameIndex)
                        android.os.Trace.setCounter("Starai.profile.frame_time_ns", frameTimeNanos)
                    } finally { android.os.Trace.endSection() }
                }
                clock.advance()
            }
        } catch (ex: Throwable) {
            fail(ex); return
        }
        val drawMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
        recordIdleCapture(slot, frameTimeNanos, drawMs)
        if (!firstFrameSent) {
            firstFrameSent = true
            main.post { onFirstFrame?.invoke() }
        }
        // stats
        val vsyncMs = 1000f / (display?.refreshRate ?: 60f)
        if (lastFrameNanos != 0L) {
            val iv = (frameTimeNanos - lastFrameNanos) / 1e6f
            intervals.add(iv)
            if (iv > vsyncMs * 1.5f) late++
        }
        lastFrameNanos = frameTimeNanos
        statFrames++
        statDrawSum += drawMs
        statDrawMax = maxOf(statDrawMax, drawMs)
        if (statStart == 0L) statStart = frameTimeNanos
        if (frameTimeNanos - statStart >= 1_000_000_000L) {
            val secs = (frameTimeNanos - statStart) / 1e9f
            val sorted = intervals.sorted()
            val p95 = if (sorted.isEmpty()) 0f else sorted[((sorted.size - 1) * 0.95f).toInt()]
            val s = RigStats(statFrames / secs, (statDrawSum / statFrames).toFloat(), statDrawMax.toFloat(), p95, late,
                surfaceW, surfaceH, slot.outfit, level)
            main.post { onStats?.invoke(s) }
            if (gpuTimingRequested && android.os.Build.VERSION.SDK_INT >= 29 && android.os.Trace.isEnabled()) {
                android.os.Trace.setCounter("Starai.gpu.samples", gpuSampleCount)
                android.os.Trace.setCounter("Starai.gpu.dropped", gpuDroppedClosed + (gpuQueries?.dropped ?: 0L))
                android.os.Trace.setCounter("Starai.gpu.invalidated", gpuInvalidatedClosed + (gpuQueries?.invalidated ?: 0L))
                android.os.Trace.setCounter("Starai.gpu.active", if (gpuQueries != null) 1L else 0L)
            }
            idleCapture?.let { it.thermalMax = maxOf(it.thermalMax, thermalStatus(context)) }
            statFrames = 0; statDrawSum = 0.0; statDrawMax = 0.0; intervals.clear(); statStart = frameTimeNanos; late = 0
        }
    }

    private fun rejectIdleCapture(reason: String) {
        if (profileClock == null || idleCaptureDone || idleCaptureRejected) return
        idleCaptureRejected = true
        idleCapture = null
        main.post { motionPrefs.publishIdleProfile("Idle capture incomplete — $reason. Reopen the avatar for a fresh run.") }
    }

    private fun recordIdleCapture(slot: Slot, frameNs: Long, drawMs: Double) {
        val clock = profileClock ?: return
        if (idleCaptureDone || idleCaptureRejected) return
        val index = clock.frameIndex - 1L
        if (index == 0L && level == "off") {
            rejectIdleCapture("Still motion does not produce an idle workload")
            return
        }
        val hz = display?.refreshRate ?: 60f
        if (!hz.isFinite() || hz <= 0f || hz > 500f) {
            rejectIdleCapture("unsupported display cadence")
            return
        }
        val c = idleCapture ?: RigIdleCapture(slot.outfit, preset, level, surfaceW, surfaceH, hz,
            gpuTimingRequested, thermalStatus(context)).also {
            idleCapture = it
            main.post { motionPrefs.publishIdleProfile("Capturing idle pacing — timers requested=$gpuTimingRequested. Leave the avatar visible until finished.") }
        }
        if (c.outfit != slot.outfit || c.preset != preset || c.level != level ||
            c.width != surfaceW || c.height != surfaceH || kotlin.math.abs(c.refreshHz - hz) > 0.1f) {
            rejectIdleCapture("workload or display changed")
            return
        }
        if (c.thermalMax >= 3) {
            rejectIdleCapture("device thermal status is severe or higher")
            return
        }
        if (c.sample(index, frameNs, drawMs)) {
            if (c.needsGpuTail(index, gpuQueries != null)) return
            idleCaptureDone = true
            idleCapture = null
            val report = "${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.SDK_INT}\n" +
                c.report(gpuQueries != null, gpuSampleCount,
                    gpuDroppedClosed + (gpuQueries?.dropped ?: 0L),
                    gpuInvalidatedClosed + (gpuQueries?.invalidated ?: 0L), thermalStatus(context))
            Log.i(TAG, report)
            main.post {
                motionPrefs.publishIdleProfile(report)
                android.widget.Toast.makeText(context, "Idle pacing capture finished. Copy the report in Settings.", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun fail(e: Throwable) {
        Log.w(TAG, "Star's animation can't run here; showing her picture instead", e)
        failed = true
        stopLoop()
        runCatching { tearDown() }
        main.post { onFailed?.invoke(e.message ?: e.javaClass.simpleName) }
    }

    /** EGL on the TextureView's surface: OpenGL ES 3.0, RGBA8 with alpha (she's drawn over the app). */
    private class Egl(surface: SurfaceTexture) {
        val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val context: EGLContext
        val window: EGLSurface
        private var presentationTimeSupported = false

        init {
            val v = IntArray(2)
            check(EGL14.eglInitialize(display, v, 0, v, 1)) { "eglInitialize failed" }
            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val n = IntArray(1)
            check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, n, 0) && n[0] > 0) { "no OpenGL ES 3.0 config" }
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            check(context != EGL14.EGL_NO_CONTEXT) { "no OpenGL ES 3.0 context" }
            window = EGL14.eglCreateWindowSurface(display, configs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
            check(window != EGL14.EGL_NO_SURFACE) { "no window surface" }
            check(EGL14.eglMakeCurrent(display, window, window, context)) { "eglMakeCurrent failed" }
            presentationTimeSupported = EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS)
                ?.split(' ')?.contains("EGL_ANDROID_presentation_time") == true
            Log.i(TAG, "EGL_ANDROID_presentation_time supported=$presentationTimeSupported")
        }

        // Choreographer timestamps use the monotonic clock expected by EGL.
        // This is a producer timestamp, not proof of actual compositor presentation.
        fun setPresentationTime(frameTimeNanos: Long) {
            if (!presentationTimeSupported) return
            if (!EGLExt.eglPresentationTimeANDROID(display, window, frameTimeNanos)) {
                val error = EGL14.eglGetError()
                Log.w(TAG, "Presentation timestamp rejected (EGL error $error); disabling for this context")
                presentationTimeSupported = false
            }
        }

        fun swap() {
            check(EGL14.eglSwapBuffers(display, window)) { "eglSwapBuffers failed: ${EGL14.eglGetError()}" }
        }

        fun release() {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, window)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }
    }

    companion object {
        private const val TAG = "StarRig"
    }
}
