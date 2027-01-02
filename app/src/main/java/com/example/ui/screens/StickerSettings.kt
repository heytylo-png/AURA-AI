package com.example.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun StickerSettings(
    pack: StickerPack, sheet: Bitmap?, enabled: Boolean,
    members: List<String>, canDraft: Boolean,
    updated: (Bitmap?, Boolean) -> Unit, draft: (String) -> Unit, close: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var watch by remember { mutableStateOf(false) }
    var step by remember { mutableIntStateOf(0) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            loading = true
            scope.launch {
                try {
                    val bitmap = pack.importPng(uri)
                    updated(bitmap,true)
                    message = "Ready. Tap the preview to replay."
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    message = "Choose the original transparent 1254 × 1254 PNG, not a screenshot."
                } finally { loading = false }
            }
        }
    }
    val examples = remember {
        listOf(
            StickerBeat(StickerMove.FIVE,"Star","Nova"),
            StickerBeat(StickerMove.STEAL,"Star","Nova"),
            StickerBeat(StickerMove.STEAL,"Grok","Star","Nova"),
            StickerBeat(StickerMove.RETURN,"Nova","Grok","Star"),
            StickerBeat(StickerMove.PAT,"Star","Nova"),
            StickerBeat(StickerMove.CATCH,"Grok","Star"),
            StickerBeat(StickerMove.JOIN,"Nova","Grok","Star")
        )
    }
    LaunchedEffect(watch,step) {
        if (watch) {
            delay(2800)
            step = (step + 1) % examples.size
        }
    }
    AlertDialog(onDismissRequest = { if (!loading) close() }, title = { Text("Sticker duets") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Members can add a sticker to a regular reply. A second member can answer it on their next turn.")
                if (sheet != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("In group chat",Modifier.weight(1f))
                        Switch(enabled, modifier = Modifier.testTag("duet_switch"), enabled = !loading,
                            onCheckedChange = { pack.enabled = it; updated(sheet,it) })
                    }
                    Text("Local preview · no messages sent", style = MaterialTheme.typography.labelLarge)
                    StickerTile(sheet,examples[step],"duet_preview")
                    Row {
                        TextButton(onClick = { watch = !watch }, modifier = Modifier.testTag("duet_watch")) {
                            Text(if (watch) "Stop show" else "Watch")
                        }
                        TextButton(onClick = { step = (step+1) % examples.size },
                            modifier = Modifier.testTag("duet_next")) { Text("Next") }
                    }
                    if (enabled && members.size >= 2 && canDraft) {
                        OutlinedButton(onClick = {
                            val pair = members.take(2)
                            draft("@${pair[0]} @${pair[1]} High five each other! First end with *high five*, then answer with *high five back*.")
                        }, modifier = Modifier.testTag("duet_try")) { Text("Draft a high five") }
                        Text("Review before sending. Allow at least two replies for a duet.", style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    Text("Import the original 3 × 3 transparent PNG once. Columns: Nova, Star, Grok. Don’t attach it as a chat photo.")
                }
                if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.primary)
                Text("Art stays on this phone. Only text cues like *high five* travel with normal group messages. No extra AI requests. Regular reply costs still apply.",
                    style = MaterialTheme.typography.bodyMedium)
                if (sheet == null) {
                    Button(onClick = { picker.launch(arrayOf("image/png")) }, enabled = !loading,
                        modifier = Modifier.testTag("duet_import")) { Text(if (loading) "Importing…" else "Import sticker sheet") }
                } else {
                    TextButton(enabled = !loading, onClick = {
                        loading = true
                        scope.launch {
                            try {
                                pack.remove()
                                watch = false
                                step = 0
                                updated(null,false)
                                message = "App copy removed. Your original PNG is unchanged."
                            } catch (cancel: CancellationException) { throw cancel }
                            catch (_: Exception) {
                                updated(sheet,pack.enabled)
                                message = "Couldn’t remove the copy. Please retry."
                            } finally { loading = false }
                        }
                    },modifier = Modifier.testTag("duet_remove")) { Text("Remove app copy") }
                }
            }
        }, confirmButton = { TextButton(onClick = close,enabled = !loading) { Text("Done") } })
}
