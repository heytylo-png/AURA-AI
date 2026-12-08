package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.NotebookEntryEntity
import com.example.data.model.NotebookRules
import com.example.ui.theme.auraBackground
import com.example.ui.theme.auraSwitchColors
import com.example.viewmodel.AuraViewModel

/** The Memory tab: Memories and the Notebook, side by side. */
@Composable
fun MemoryTab(viewModel: AuraViewModel) {
    var section by rememberSaveable { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = section) {
            Tab(selected = section == 0, onClick = { section = 0 }, text = { Text("Memories") }, modifier = Modifier.testTag("memory_section_tab"))
            Tab(selected = section == 1, onClick = { section = 1 }, text = { Text("Notebook") }, modifier = Modifier.testTag("notebook_section_tab"))
        }
        Box(Modifier.weight(1f)) {
            if (section == 0) MemoryScreen(viewModel) else NotebookScreen(viewModel)
        }
    }
}

@Composable
fun NotebookScreen(viewModel: AuraViewModel) {
    val entries by viewModel.notebookEntries.collectAsState()
    val sharing by viewModel.shareNotebook.collectAsState()
    val summaryOffers by viewModel.summaryAutoOffer.collectAsState()
    val importOffer by viewModel.notebookImportOffer.collectAsState()
    var openOnly by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<NotebookEntryEntity?>(null) }
    var adding by remember { mutableStateOf(false) }
    var confirmImport by remember { mutableStateOf(false) }
    val openCount = entries.count { it.isOpen }
    val shown = if (openOnly) entries.filter { it.isOpen } else entries

    Box(Modifier.fillMaxSize().auraBackground()) {
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item(key = "header") {
                Column {
                    Text("Notebook", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        "${entries.size} entr${if (entries.size == 1) "y" else "ies"} · $openCount open question${if (openCount == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            item(key = "sharing") {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Share Notebook with Starai", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                if (sharing) "Sent with every Claude chat: open questions, the newest entries in full, older ones as titles."
                                else "Off: the Notebook stays on this phone and Starai can't see it.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(sharing, viewModel::setShareNotebook, colors = auraSwitchColors(), modifier = Modifier.testTag("share_notebook_switch"))
                    }
                }
            }
            item(key = "summary_offers") {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Offer to summarize quiet chats", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                if (summaryOffers) "A long chat that goes quiet gets one small offer to draft a summary for this Notebook. You approve it first."
                                else "Off. You can still choose \u201cSummarize this chat\u201d from a chat's menu.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(summaryOffers, viewModel::setSummaryAutoOffer, colors = auraSwitchColors(), modifier = Modifier.testTag("summary_offer_switch"))
                    }
                }
            }
            if (importOffer.isNotEmpty()) item(key = "import") {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().testTag("notebook_import_offer")
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            "Import ${importOffer.size} entr${if (importOffer.size == 1) "y" else "ies"} from to-dos?",
                            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            importOffer.joinToString(", ") { it.title },
                            style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = viewModel::dismissNotebookImport) { Text("Not now") }
                            TextButton(onClick = { confirmImport = true }, modifier = Modifier.testTag("notebook_import_button")) { Text("Import") }
                        }
                    }
                }
            }
            item(key = "filters") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip("All (${entries.size})", !openOnly) { openOnly = false }
                    FilterChip("Open questions ($openCount)", openOnly) { openOnly = true }
                }
            }
            if (shown.isEmpty()) item(key = "empty") {
                Text(
                    if (openOnly) "No open questions." else "Nothing written yet. Tap + to add an entry, or ask Starai to note something down.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
            items(shown, key = { it.id }) { entry ->
                NotebookEntryCard(entry, onOpen = { editing = entry }, onResolve = { viewModel.setNotebookResolved(entry, it) }, modifier = Modifier.animateItem())
            }
        }
        FloatingActionButton(
            onClick = { adding = true },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("add_notebook_entry_fab")
        ) { Icon(Icons.Default.Add, contentDescription = "Add notebook entry") }
    }

    if (adding) NotebookEntryDialog(null, onDismiss = { adding = false }, onSave = { t, b, q, _ -> viewModel.addNotebookEntry(t, b, q) })
    editing?.let { entry ->
        NotebookEntryDialog(
            entry, onDismiss = { editing = null },
            onSave = { t, b, q, r -> viewModel.editNotebookEntry(entry, t, b, q, r) },
            onDelete = { viewModel.deleteNotebookEntry(entry) }
        )
    }
    if (confirmImport) {
        AlertDialog(
            onDismissRequest = { confirmImport = false },
            title = { Text("Import into the Notebook?") },
            text = {
                Text(
                    "Each of these to-dos becomes a notebook entry with the same title and date, and its notes as the text: " +
                        importOffer.joinToString(", ") { "“${it.title}”" } +
                        ". The to-dos then move to Recently deleted, where you can restore them for 30 days."
                )
            },
            confirmButton = { TextButton(onClick = { confirmImport = false; viewModel.importEntryTodos() }, modifier = Modifier.testTag("notebook_import_confirm")) { Text("Import") } },
            dismissButton = { TextButton(onClick = { confirmImport = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun NotebookEntryCard(entry: NotebookEntryEntity, onOpen: () -> Unit, onResolve: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth().clickable(onClickLabel = "Open entry", onClick = onOpen).testTag("notebook_entry_${entry.id}")
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(entry.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(formatNotebookDate(entry.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (entry.body.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(entry.body, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            entry.openQuestion?.takeIf { it.isNotBlank() }?.let { q ->
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = if (entry.resolved) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Row(Modifier.fillMaxWidth().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (entry.resolved) Icons.Default.CheckCircle else Icons.Default.HelpOutline, contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = if (entry.resolved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                            Text(
                                if (entry.resolved) "Resolved" else "Open question",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (entry.resolved) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            Text(
                                q, style = MaterialTheme.typography.bodySmall,
                                color = if (entry.resolved) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                        TextButton(onClick = { onResolve(!entry.resolved) }, modifier = Modifier.testTag("notebook_resolve_${entry.id}")) {
                            Text(if (entry.resolved) "Reopen" else "Resolve")
                        }
                    }
                }
            }
        }
    }
}

/** Add or edit an entry. [onSave] returns false when a limit is broken; the dialog then stays open. */
@Composable
private fun NotebookEntryDialog(
    initial: NotebookEntryEntity?,
    onDismiss: () -> Unit,
    onSave: (title: String, body: String, question: String, resolved: Boolean) -> Boolean,
    onDelete: (() -> Unit)? = null
) {
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var body by remember { mutableStateOf(initial?.body ?: "") }
    var question by remember { mutableStateOf(initial?.openQuestion ?: "") }
    var resolved by remember { mutableStateOf(initial?.resolved ?: false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val problem = NotebookRules.problem(title, body, question)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New entry" else "Edit entry") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("notebook_title_field"))
                OutlinedTextField(body, { body = it }, label = { Text("Text") }, minLines = 4, modifier = Modifier.fillMaxWidth().testTag("notebook_body_field"))
                OutlinedTextField(question, { question = it }, label = { Text("Open question (optional)") }, modifier = Modifier.fillMaxWidth().testTag("notebook_question_field"))
                if (question.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { resolved = !resolved }) {
                        Checkbox(resolved, { resolved = it })
                        Text("Resolved (Starai still sees the entry)", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (problem != null && title.isNotEmpty()) Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                if (onDelete != null) {
                    TextButton(onClick = { confirmDelete = true }, modifier = Modifier.testTag("notebook_delete_button")) {
                        Text("Delete entry", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (onSave(title, body, question, resolved)) onDismiss() }, enabled = problem == null, modifier = Modifier.testTag("notebook_save_button")) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
    if (confirmDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this entry?") },
            text = { Text("“${initial?.title}” will be removed from the Notebook. This can't be undone.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete(); onDismiss() }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}

private fun formatNotebookDate(millis: Long): String =
    java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault()).format(java.util.Date(millis))
