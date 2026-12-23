package com.example.apartment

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

/** Dedicated origin. No JavaScript interface, token, permissive file URLs or external requests. */
internal class RoomBrowser(
    private val scope: CoroutineScope,
    private val preferences: ApartmentPrefs,
    private val onReady: () -> Unit,
    private val onFailure: (String) -> Unit
) : WebViewClient() {
    companion object {
        const val ORIGIN = "https://starpartment.aura.invalid"
        const val URL = "$ORIGIN/home"
        const val CSP = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
            "img-src data: blob:; media-src data: blob:; connect-src 'none'; form-action 'none'; " +
            "frame-src 'none'; frame-ancestors 'none'; base-uri 'none'; worker-src 'none'"
    }
    private val served = AtomicBoolean()
    private val relay by lazy { NovaRelay() }
    private var port: WebMessagePort? = null
    private var pending: Job? = null
    private var lastTurn = 0L
    private var disposed = false
    private var rendererGone = false
    private var attached = false
    private var foreground = true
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
                ApartmentPack.open(room))
        } catch (_: Exception) {
            view.post { if (!disposed) onFailure("The 3D room could not be verified. Import the original file again.") }
            ProgramSandbox.blockedResponse()
        }
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

    override fun onPageFinished(view: WebView, url: String) {
        if (disposed || attached || !served.get() || url != URL || view.url != URL) return
        attached = true
        val host = view.context.assets.open("apartment/host.js").bufferedReader().use { it.readText() }
        view.evaluateJavascript("window.auraReduceMotion = " + preferences.motionOff() + ";\n" + host) { ready ->
            if (disposed || view.url != URL) return@evaluateJavascript
            if (ready != "true") {
                onFailure("The 3D room needs WebGL. Update Android System WebView or use the classic room.")
                return@evaluateJavascript
            }
            if (preferences.novaEnabled && BuildConfig.AURA_RELAY_URL.isNotBlank()) {
                runCatching { attachChat(view) }.onFailure {
                    closePort()
                    onFailure("Couldn’t connect the chat controls. Turn off Nova chat to use the offline room.")
                    return@evaluateJavascript
                }
            }
            onReady()
        }
    }

    private fun attachChat(view: WebView) {
        val channel = view.createWebMessageChannel()
        port = channel[0]
        channel[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(port: WebMessagePort, message: WebMessage) {
                if (disposed || !foreground || !preferences.novaEnabled || view.url != URL) return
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
                    if (!disposed && foreground && preferences.novaEnabled && turn == lastTurn && view.url == URL) {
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

    private fun closePort() {
        pending?.cancel()
        runCatching { port?.close() }
        port = null
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        rendererGone = true
        closePort()
        if (!disposed) onFailure("The graphics process stopped. Close other apps and reopen the room.")
        return true
    }

    fun release(view: WebView) {
        disposed = true
        closePort()
        if (rendererGone) view.destroy() else ProgramSandbox.stop(view)
    }
}
