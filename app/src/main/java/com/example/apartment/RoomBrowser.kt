package com.example.apartment

import android.content.res.AssetManager
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.programs.ProgramSandbox
import com.example.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/** The room can only request one of these screens. It cannot pass arguments to them. */
internal enum class RoomDestination(val command: String) {
    MORE("more"), STAR_CHAT("starChat"), SETTINGS("settings"), CLASSIC("classic");

    companion object {
        fun parse(raw: String?): RoomDestination? = entries.firstOrNull { it.command == raw }
    }
}

/** Dedicated origin. No JavaScript interface, token, permissive file URLs or external requests. */
internal class RoomBrowser(
    private val scope: CoroutineScope,
    private val preferences: ApartmentPrefs,
    private val onReady: () -> Unit,
    private val onNavigate: (RoomDestination) -> Unit,
    private val onFailure: (String) -> Unit
) : WebViewClient() {
    companion object {
        const val ORIGIN = "https://starpartment.aura.invalid"
        const val URL = "$ORIGIN/home"
        const val CSP = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
            "img-src data: blob:; media-src data: blob:; connect-src 'none'; form-action 'none'; " +
            "frame-src 'none'; frame-ancestors 'none'; base-uri 'none'; worker-src 'none'"

        // Keep host.js last. Its boolean result tells Android whether the room is usable.
        fun hostScript(assets: AssetManager, reduceMotion: Boolean): String {
            fun read(name: String) = assets.open("apartment/$name").bufferedReader().use { it.readText() }
            return "window.auraReduceMotion = $reduceMotion;\n" +
                "document.head.appendChild(document.createElement('style')).textContent = " +
                JSONObject.quote(read("room.css")) + ";\n" + read("room.js") + "\n;\n" + read("host.js")
        }
    }
    private val served = AtomicBoolean()
    private val verified = AtomicBoolean()
    private val relay by lazy { NovaRelay() }
    private var port: WebMessagePort? = null
    private var navigationPort: WebMessagePort? = null
    private var pending: Job? = null
    private var lastTurn = 0L
    private var disposed = false
    private var rendererGone = false
    private var attached = false
    private var foreground = false
    private lateinit var room: java.io.File

    fun load(view: WebView) {
        room = ApartmentPack.file(view.context)
        ProgramSandbox.configure(view) {}
        view.webViewClient = this
        view.settings.mediaPlaybackRequiresUserGesture = false
        view.loadUrl(URL)
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
        if (!request.isForMainFrame || request.method != "GET" || request.url.toString() != URL ||
            !served.compareAndSet(false, true)) return ProgramSandbox.blockedResponse()
        return try {
            WebResourceResponse("text/html", "UTF-8", 200, "OK",
                mapOf("Content-Security-Policy" to CSP, "Cache-Control" to "no-store"),
                ApartmentPack.open(room)).also { verified.set(true) }
        } catch (_: Exception) {
            view.post { if (!disposed) onFailure("The 3D room could not be verified. Import the original file again.") }
            ProgramSandbox.blockedResponse()
        }
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

    override fun onPageFinished(view: WebView, url: String) {
        if (disposed || rendererGone || attached || !verified.get() || url != URL || view.url != URL) return
        attached = true
        view.evaluateJavascript(hostScript(view.context.assets, preferences.motionOff())) { ready ->
            if (disposed || rendererGone || view.url != URL) return@evaluateJavascript
            if (ready != "true") {
                onFailure("The 3D room needs WebGL. Update Android System WebView or use the classic room.")
                return@evaluateJavascript
            }
            runCatching { attachNavigation(view) }.onFailure {
                closePorts()
                onFailure("Couldn’t open the apartment controls. Retry or use the classic room.")
                return@evaluateJavascript
            }
            if (preferences.novaEnabled && BuildConfig.AURA_RELAY_URL.isNotBlank()) {
                runCatching { attachChat(view) }.onFailure {
                    closePorts()
                    onFailure("Couldn’t connect the chat controls. Turn off Nova chat to use the offline room.")
                    return@evaluateJavascript
                }
            }
            onReady()
        }
    }

    private fun active(view: WebView) =
        !disposed && !rendererGone && foreground && navigationPort != null && view.url == URL

    private fun leave(destination: RoomDestination) {
        closePorts()
        onNavigate(destination)
    }

    fun back(view: WebView) {
        if (!active(view)) return
        view.evaluateJavascript("window.apartmentBack?.()") { handled ->
            if (handled != "true" && active(view)) leave(RoomDestination.MORE)
        }
    }

    private fun attachNavigation(view: WebView) {
        val channel = view.createWebMessageChannel()
        navigationPort = channel[0]
        channel[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(port: WebMessagePort, message: WebMessage) {
                if (!active(view)) return
                val destination = RoomDestination.parse(message.data)
                if (destination != null) leave(destination)
                else RecentScene.pending.record(message.data, android.os.SystemClock.elapsedRealtime())
            }
        })
        view.postWebMessage(WebMessage("aura.navigation.v1", arrayOf(channel[1])), Uri.parse(ORIGIN))
    }

    private fun attachChat(view: WebView) {
        val channel = view.createWebMessageChannel()
        port = channel[0]
        channel[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(port: WebMessagePort, message: WebMessage) {
                if (!active(view) || !preferences.novaEnabled) return
                val raw = message.data?.takeIf { it.length <= 8192 } ?: return
                val body = runCatching { JSONObject(raw) }.getOrNull() ?: return
                val turn = body.optLong("turn", -1)
                if (body.optBoolean("cancel")) {
                    if (turn == lastTurn) pending?.cancel()
                    return
                }
                if (turn <= lastTurn) return
                lastTurn = turn
                pending?.cancel()
                pending = scope.launch {
                    val result = relay.ask(body)
                    if (active(view) && preferences.novaEnabled && turn == lastTurn) {
                        runCatching { port.postMessage(WebMessage(result.put("turn", turn).toString())) }
                    }
                }
            }
        })
        view.postWebMessage(WebMessage("aura.nova.v1", arrayOf(channel[1])), Uri.parse(ORIGIN))
    }

    fun visibility(view: WebView, active: Boolean) {
        if (disposed || rendererGone) return
        foreground = active
        if (active) view.onResume() else {
            pending?.cancel()
            view.evaluateJavascript("window.NovaChat?.cancel()", null)
            view.onPause()
        }
    }

    private fun closePorts() {
        pending?.cancel()
        runCatching { navigationPort?.close() }
        navigationPort = null
        runCatching { port?.close() }
        port = null
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        rendererGone = true
        closePorts()
        if (!disposed) onFailure("The graphics process stopped. Close other apps and reopen the room.")
        return true
    }

    fun release(view: WebView) {
        disposed = true
        closePorts()
        if (rendererGone) view.destroy() else ProgramSandbox.stop(view)
    }
}
