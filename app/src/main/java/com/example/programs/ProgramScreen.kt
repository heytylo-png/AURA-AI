package com.example.programs

import android.os.Build
import android.webkit.WebView
import android.webkit.WebViewRenderProcess
import android.webkit.WebViewRenderProcessClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** One extra action in the program screen's menu (Undo, Delete, Ask Starai to change it...). */
data class ProgramMenuAction(val label: String, val danger: Boolean = false, val confirm: String? = null, val onClick: () -> Unit)

/**
 * Full-screen runner for a program, in [ProgramSandbox]. Closing it (or Stop) destroys the
 * WebView, so nothing keeps running in the background.
 */
@Composable
fun ProgramScreen(
    title: String,
    programId: Long,
    html: String,
    onClose: () -> Unit,
    subtitle: String = "Runs on this phone with no internet and no access to your files or Aura's data.",
    actions: List<ProgramMenuAction> = emptyList()
) {
    var stopped by remember(programId, html) { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf<ProgramMenuAction?>(null) }
    var webView by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(programId, html) {
        onDispose { webView?.let(ProgramSandbox::stop); webView = null }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose, modifier = Modifier.testTag("program_close")) {
                    Icon(Icons.Default.Close, contentDescription = "Stop and close")
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                }
                if (actions.isNotEmpty()) {
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.testTag("program_menu")) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            actions.forEach { a ->
                                DropdownMenuItem(
                                    text = { Text(a.label, color = if (a.danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) },
                                    onClick = { menuOpen = false; if (a.confirm != null) confirming = a else a.onClick() }
                                )
                            }
                        }
                    }
                }
            }
            Box(Modifier.fillMaxSize()) {
                val reason = stopped
                if (reason != null) {
                    Text(reason, modifier = Modifier.align(Alignment.Center).padding(24.dp), color = MaterialTheme.colorScheme.error)
                } else {
                    AndroidView(
                        modifier = Modifier.fillMaxSize().testTag("program_webview"),
                        factory = { ctx ->
                            WebView(ctx).also { view ->
                                ProgramSandbox.configure(view) { stopped = "The program stopped unexpectedly." }
                                if (Build.VERSION.SDK_INT >= 29) {
                                    view.setWebViewRenderProcessClient(object : WebViewRenderProcessClient() {
                                        override fun onRenderProcessUnresponsive(v: WebView, process: WebViewRenderProcess?) {
                                            // An endless loop: end it rather than let Aura hang.
                                            process?.terminate()
                                            stopped = "The program stopped responding, so Aura stopped it."
                                        }
                                        override fun onRenderProcessResponsive(v: WebView, process: WebViewRenderProcess?) = Unit
                                    })
                                }
                                ProgramSandbox.load(view, programId, html)
                                webView = view
                            }
                        }
                    )
                }
            }
        }
    }

    confirming?.let { a ->
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text(a.label) },
            text = { Text(a.confirm ?: "") },
            confirmButton = {
                TextButton(onClick = { confirming = null; a.onClick() }) {
                    Text(a.label, color = if (a.danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text("Cancel") } }
        )
    }
}
