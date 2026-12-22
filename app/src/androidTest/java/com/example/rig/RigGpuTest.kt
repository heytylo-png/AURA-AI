package com.example.rig

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES30
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.random.Random

/**
 * The real GPU against the approved frames.
 *
 * rig_golden/ (made in CI by art/starai-rig/tools/app_render_check.py, from the committed art) holds frames
 * render_rig.py drew (the renderer behind every approved preview) and the motion state of each: strongest gust,
 * a fully closed blink, mouth open mid-sentence, for both outfits. This test draws the same states with the app's
 * shaders at full size and compares every pixel. Then it times frames at a phone-screen size.
 */
@RunWith(AndroidJUnit4::class)
class RigGpuTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val testAssets = InstrumentationRegistry.getInstrumentation().context.assets

    /** A fixed motion state from a golden .json. */
    private class Fixed(j: JSONObject) : RigMotion {
        private val angles = j.getJSONObject("angles").let { a ->
            a.keys().asSequence().associateWith { k -> a.getJSONArray(k).let { doubleArrayOf(it.getDouble(0), it.getDouble(1)) } }
        }
        private val states = j.getJSONObject("states").let { s -> s.keys().asSequence().associateWith { s.getString(it) } }
        private val head = j.getJSONArray("head")
        override fun angle(piece: String, part: String) = angles[piece]?.get(if (part == "tip") 1 else 0) ?: 0.0
        override val lift = j.getDouble("lift")
        override val extra = j.getDouble("extra")
        override val roll = j.getDouble("roll")
        override val headX = head.getDouble(0)
        override val headY = head.getDouble(1)
        override val headRoll = head.getDouble(2)
        override fun state(group: String) = states[group] ?: if (group == "eyes") "open" else "closed"
    }

    /** OpenGL ES 3.0 off screen (a 1x1 pbuffer; drawing goes to framebuffers). */
    private fun <T> withGl(block: () -> T): T {
        val d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2)
        EGL14.eglInitialize(d, v, 0, v, 1)
        val cfg = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        EGL14.eglChooseConfig(d, intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE,
        ), 0, cfg, 0, 1, n, 0)
        check(n[0] > 0) { "no OpenGL ES 3.0 on this device" }
        val ctx = EGL14.eglCreateContext(d, cfg[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        val surf = EGL14.eglCreatePbufferSurface(d, cfg[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        EGL14.eglMakeCurrent(d, surf, surf, ctx)
        try {
            Log.i(TAG, "GL: ${GLES30.glGetString(GLES30.GL_RENDERER)} / ${GLES30.glGetString(GLES30.GL_VERSION)}")
            return block()
        } finally {
            EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(d, surf)
            EGL14.eglDestroyContext(d, ctx)
            EGL14.eglTerminate(d)
        }
    }

    private fun framebuffer(w: Int, h: Int): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
        val tex = ids[0]
        GLES30.glGenFramebuffers(1, ids, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, ids[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex, 0)
        check(GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE)
        GLES30.glViewport(0, 0, w, h)
        return ids[0]
    }

    private fun clear() {
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
    }

    @Test
    fun theGpuDrawsTheApprovedFrames() {
        val names = testAssets.list("rig_golden").orEmpty().filter { it.endsWith(".json") }.sorted()
        assertTrue("reference frames missing (CI makes them with app_render_check.py)", names.isNotEmpty())
        val shared = RigAssets.shared(app.assets)
        val report = StringBuilder()
        var failures = 0
        withGl {
            val r = RigGlRenderer()
            val outfits = HashMap<String, RigGlOutfit>()
            for (name in names) {
                val j = JSONObject(testAssets.open("rig_golden/$name").use { it.readBytes().decodeToString() })
                val outfit = j.getString("outfit")
                val o = outfits.getOrPut(outfit) {
                    val art = RigArt.load(app.assets, outfit)
                    RigGlOutfit(art).also { checkClothData(it, art, report) }
                }
                val w = o.pose.canvasW
                val h = o.pose.canvasH
                framebuffer(w, h)
                clear()
                r.draw(o, Fixed(j), intArrayOf(0, 0, w, h), w, h)
                val got = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
                GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, got)
                val want = testAssets.open("rig_golden/${name.removeSuffix(".json")}.png").use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
                        inPremultiplied = false; inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888
                    })!!
                }
                val ref = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
                want.copyPixelsToBuffer(ref)
                // GL rows run bottom-up
                var sum = 0.0
                var over8 = 0
                var over32 = 0
                var worst = 0
                var bx0 = w; var by0 = h; var bx1 = -1; var by1 = -1
                var inCloth = 0
                val samples = ArrayList<String>()
                val cb = o.pose.cloth?.box
                for (y in 0 until h) {
                    val gy = h - 1 - y
                    for (x in 0 until w) {
                        val a = (y * w + x) * 4
                        val b = (gy * w + x) * 4
                        var d = 0
                        for (c in 0..3) d = maxOf(d, abs((ref.get(a + c).toInt() and 255) - (got.get(b + c).toInt() and 255)))
                        sum += d
                        if (d > 8) over8++
                        if (d > 32) {
                            over32++
                            bx0 = minOf(bx0, x); by0 = minOf(by0, y); bx1 = maxOf(bx1, x); by1 = maxOf(by1, y)
                            if (cb != null && x >= cb[0] && x < cb[2] && y >= cb[1] && y < cb[3]) inCloth++
                            if (samples.size < 6 && over32 % 97 == 1) samples.add("($x,$y) want " +
                                (0..3).map { ref.get(a + it).toInt() and 255 } + " got " + (0..3).map { got.get(b + it).toInt() and 255 })
                        }
                        if (d > worst) worst = d
                    }
                }
                val mean = sum / (w * h)
                val ok = mean <= 0.35 && over8 <= w * h / 2000 && over32 <= 60
                if (!ok) failures++
                val line = "%s: mean %.3f, >8: %d px, >32: %d px, max %d %s".format(name, mean, over8, over32, worst, if (ok) "ok" else "FAIL") +
                    if (over32 > 0) " | >32 within ($bx0,$by0)-($bx1,$by1), $inCloth in the cloth box; $samples" else ""
                Log.i(TAG, line)
                report.appendLine(line)
                want.recycle()
            }
            outfits.values.forEach { it.release() }
            r.release()
        }
        println(report)
        assertTrue("GPU frames differ from the approved ones:\n$report", failures == 0)
    }

    /** The cloth data textures hold exactly the exported bytes (read back from the GPU). */
    private fun checkClothData(o: RigGlOutfit, art: RigArt, report: StringBuilder) {
        val c = o.pose.cloth ?: return
        // The shader can fill a one-pixel gap directly from the adjacent mask.
        // Verify that shortcut agrees with the packed run lengths for every row.
        val masks = requireNotNull(art.clothMasks)
        val runs = requireNotNull(art.clothRuns)
        for (region in c.regions.indices) {
            val flag = 1 shl region
            for (y in 0 until c.height) for (x in 0 until c.width) {
                val p = (y * c.width + x) * 4
                if ((masks.get(p).toInt() and flag) == 0) continue
                val q = p + region * c.height * c.width * 4
                if (Integer.numberOfTrailingZeros(masks.get(p).toInt() and 127) == region) {
                    check(masks.get(p + 1) == runs.get(q) && masks.get(p + 2) == runs.get(q + 1) &&
                        masks.get(p + 3) == runs.get(q + 2)) { "Packed run mismatch at ($x,$y)" }
                }
                val high = runs.get(q + 2).toInt() and 255
                val left = (runs.get(q).toInt() and 255) + (high and 15) * 256
                val right = (runs.get(q + 1).toInt() and 255) + (high shr 4) * 256
                val first = x == 0 || (masks.get(p - 4).toInt() and flag) == 0
                val last = x == c.width - 1 || (masks.get(p + 4).toInt() and flag) == 0
                check((left == 1) == first && (right == 1) == last) {
                    "${o.pose.outfit} region $region run disagrees with mask at ($x,$y)"
                }
            }
        }
        for ((name, tex, bytes, h) in listOf(
            Quad("masks", o.clothMask, art.clothMasks!!, c.height),
            Quad("runs", o.clothRuns, art.clothRuns!!, c.height * c.regions.size),
        )) {
            val ids = IntArray(1)
            GLES30.glGenFramebuffers(1, ids, 0)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, ids[0])
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex, 0)
            val back = ByteBuffer.allocateDirect(c.width * h * 4).order(ByteOrder.nativeOrder())
            GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)
            GLES30.glReadPixels(0, 0, c.width, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, back)
            var bad = 0
            var first = -1
            for (i in 0 until c.width * h * 4) if (back.get(i) != bytes.get(i)) { bad++; if (first < 0) first = i }
            val line = "${o.pose.outfit} cloth $name on the GPU: $bad of ${c.width * h * 4} bytes differ" +
                if (first >= 0) " (first at byte $first: row ${first / 4 / c.width}, x ${first / 4 % c.width})" else ""
            Log.i(TAG, line)
            report.appendLine(line)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glDeleteFramebuffers(1, ids, 0)
            assertTrue(line, bad == 0)
        }
    }

    private data class Quad(val name: String, val tex: Int, val bytes: ByteBuffer, val h: Int)

    @Test
    fun framesAreCheapAtPhoneSize() {
        val shared = RigAssets.shared(app.assets)
        val report = StringBuilder()
        withGl {
            val r = RigGlRenderer()
            // a phone screen's worth of Star: talk mode on a 1080 x 2400 screen is about 790 x 1370 px
            val w = 790
            val h = 1370
            framebuffer(w, h)
            for (outfit in listOf("painter_coat", "cardigan")) {
                val o = RigGlOutfit(RigArt.load(app.assets, outfit))
                val e = RigEngine(shared, o.pose, rng = Random(3), preset = "outdoor_breeze")
                val times = ArrayList<Double>()
                repeat(150) { f ->
                    val t0 = SystemClock.elapsedRealtimeNanos()
                    when (f) {
                        0 -> {
                            e.readingPosition = 0
                            e.attention = StarAttention.TYPING
                        }
                        6 -> e.readingPosition = 5
                        10 -> e.attention = StarAttention.AMUSED
                        45 -> e.attention = StarAttention.CURIOUS
                        75 -> e.attention = StarAttention.SKEPTICAL
                        110 -> e.attention = StarAttention.CONCERNED
                        120 -> e.attention = StarAttention.SHAKE
                    }
                    e.advanceTo(f / 60.0)
                    clear()
                    r.draw(o, e, shared.view, w, h)
                    GLES30.glFinish()
                    times.add((SystemClock.elapsedRealtimeNanos() - t0) / 1e6)
                }
                val s = times.drop(10).sorted()
                val line = "%s at %dx%d: median %.1f ms, p95 %.1f ms a frame (motion + draw + finish) on %s".format(
                    outfit, w, h, s[s.size / 2], s[(s.size * 95) / 100], GLES30.glGetString(GLES30.GL_RENDERER))
                Log.i(TAG, line)
                report.appendLine(line)
                assertTrue(GLES30.glGetError() == GLES30.GL_NO_ERROR)
                o.release()
            }
            r.release()
        }
        println(report)
    }

    companion object {
        private const val TAG = "RigGpuTest"
    }
}
