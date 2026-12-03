package com.example.programs

import android.annotation.SuppressLint
import android.os.Build
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.net.Uri
import android.os.Message
import java.io.ByteArrayInputStream

/**
 * The sealed room a program runs in (design "Starai programs", section "The sandbox").
 * A program can draw and compute, and keep its own small notes in browser storage. It can't reach
 * the internet, files, sensors, other programs, or anything of Aura's. Every program is untrusted.
 */
object ProgramSandbox {
    /** `.invalid` never resolves on the internet; each program gets its own origin for storage. */
    fun origin(programId: Long): String = "https://p$programId.aura-program.invalid"

    /** Origin used for previews before saving; its storage is wiped at every preview. */
    const val PREVIEW_ID = 0L

    /**
     * Content policy written into the page before anything else runs. Inline code only: no network
     * (fetch, XHR, WebSocket, EventSource, beacons), no outside scripts, frames, forms or workers.
     */
    const val CSP = "default-src 'none'; script-src 'unsafe-inline' 'unsafe-eval'; style-src 'unsafe-inline'; " +
        "img-src data: blob:; font-src data:; media-src data: blob:; connect-src 'none'; frame-src 'none'; " +
        "child-src 'none'; worker-src 'none'; object-src 'none'; form-action 'none'; base-uri 'none'; " +
        "manifest-src 'none'; prefetch-src 'none'"

    /** The page as loaded: the policy goes first, so it applies before any of the program's code. */
    fun wrap(html: String): String {
        val meta = "<meta http-equiv=\"Content-Security-Policy\" content=\"$CSP\">" +
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
        return "<!DOCTYPE html>$meta\n" + html.replaceFirst(Regex("^\\s*<!DOCTYPE[^>]*>", RegexOption.IGNORE_CASE), "")
    }

    /** Every request is answered here with an empty "blocked" response; nothing leaves the phone. */
    fun blockedResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    class Client(private val onRendererGone: () -> Unit) : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse = blockedResponse()
        @Deprecated("Deprecated in Java")
        override fun shouldInterceptRequest(view: WebView, url: String): WebResourceResponse = blockedResponse()
        /** No navigation away from the program: links, redirects and form posts all stop here. */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
        @Deprecated("Deprecated in Java")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = true
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            onRendererGone()
            return true // Aura keeps running; the program screen shows that it stopped.
        }
    }

    class Chrome : WebChromeClient() {
        override fun onPermissionRequest(request: PermissionRequest) = request.deny()
        override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback) =
            callback.invoke(origin, false, false)
        override fun onShowFileChooser(view: WebView?, callback: ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
            callback?.onReceiveValue(null)
            return true
        }
        override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean = false
    }

    /** Locks a WebView down. Call before loading anything. */
    @SuppressLint("SetJavaScriptEnabled")
    fun configure(webView: WebView, onRendererGone: () -> Unit) {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION") allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION") allowUniversalAccessFromFileURLs = false
            @Suppress("DEPRECATION") databaseEnabled = false
            setGeolocationEnabled(false)
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = true
            blockNetworkLoads = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            builtInZoomControls = false
            if (Build.VERSION.SDK_INT >= 26) safeBrowsingEnabled = false // nothing to look up: no network
        }
        webView.webViewClient = Client(onRendererGone)
        webView.webChromeClient = Chrome()
        webView.setDownloadListener { _, _, _, _, _ -> } // downloads go nowhere
        webView.isLongClickable = true
    }

    fun load(webView: WebView, programId: Long, html: String) {
        if (programId == PREVIEW_ID) clearStorage(PREVIEW_ID)
        webView.loadDataWithBaseURL("${origin(programId)}/", wrap(html), "text/html", "utf-8", null)
    }

    /** Wipes a program's own saved data (on delete, and before each preview). */
    fun clearStorage(programId: Long) {
        runCatching { WebStorage.getInstance().deleteOrigin(origin(programId)) }
    }

    /** Stops a program for good: blank page, then the WebView is destroyed. */
    fun stop(webView: WebView) {
        runCatching {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        }
    }
}
