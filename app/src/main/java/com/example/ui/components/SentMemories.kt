package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.ChatMessageEntity
import com.example.data.model.MemoryEntity
import com.example.data.model.MemorySharing

/** How many memory ids a reply recorded as sent with it. */
fun sentMemoryCount(message: ChatMessageEntity): Int =
    message.sentMemoryIds?.split(",")?.count { it.trim().toLongOrNull() != null } ?: 0

/**
 * "3 memories sent" under a Claude reply. Tapping lists them, each with "Never send" so a memory
 * that shouldn't have gone can be stopped on the spot (design "Smart memory").
 */
@Composable
fun SentMemoriesLine(
    message: ChatMessageEntity,
    load: suspend (ChatMessageEntity) -> List<MemoryEntity>,
    onNever: (MemoryEntity) -> Unit
) {
    val count = sentMemoryCount(message)
    if (count == 0) return
    var open by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .padding(top = 4.dp)
            .clickable { open = true }
            .padding(vertical = 4.dp)
            .testTag("sent_memories_${message.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Psychology, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(4.dp))
        Text(
            "$count memor${if (count == 1) "y" else "ies"} sent · see which",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    if (open) {
        var memories by remember { mutableStateOf<List<MemoryEntity>?>(null) }
        var stopped by remember { mutableStateOf(setOf<Long>()) }
        LaunchedEffect(message.id) { memories = load(message) }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Memories sent with this reply") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val list = memories
                    when {
                        list == null -> Text("Loading…")
                        list.isEmpty() -> Text("These memories have since been deleted.")
                        else -> {
                            list.forEach { m ->
                                Column(Modifier.fillMaxWidth()) {
                                    Text(m.content, style = MaterialTheme.typography.bodyMedium)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        val now = if (m.id in stopped) MemorySharing.NEVER else m.sharing
                                        Text(now.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                                        if (now != MemorySharing.NEVER) {
                                            TextButton(onClick = { onNever(m); stopped = stopped + m.id }, modifier = Modifier.testTag("never_send_${m.id}")) {
                                                Text("Never send")
                                            }
                                        }
                                    }
                                }
                            }
                            if (list.size < sentMemoryCount(message)) {
                                Text("${sentMemoryCount(message) - list.size} more have since been deleted.", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Done") } }
        )
    }
}
