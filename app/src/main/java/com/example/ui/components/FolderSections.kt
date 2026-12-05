package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.ItemFolderEntity
import com.example.data.model.ItemFolders
import com.example.data.model.LibraryFolders

/**
 * A tappable section header with a chevron that turns when it opens or closes. [folder] shows a folder icon;
 * [onNewFolder], [onRename] and [onDelete] add buttons or a menu.
 */
@Composable
fun CollapsibleHeader(
    title: String,
    detail: String,
    collapsed: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    tag: String = "section",
    big: Boolean = false,
    folder: Boolean = false,
    onNewFolder: (() -> Unit)? = null,
    onRename: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null
) {
    val turn by animateFloatAsState(if (collapsed) -90f else 0f, label = "chevron")
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = if (collapsed) "Open" else "Close", onClick = onToggle)
            .semantics { stateDescription = if (collapsed) "Closed" else "Open" }
            .padding(vertical = 2.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Default.ExpandMore, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.rotate(turn)
        )
        Spacer(Modifier.size(4.dp))
        if (folder) {
            Icon(
                if (collapsed) Icons.Default.Folder else Icons.Default.FolderOpen, contentDescription = null,
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.size(6.dp))
        }
        Text(
            title,
            style = if (big) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
            fontWeight = if (folder) FontWeight.SemiBold else null,
            color = if (big || folder) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(Modifier.size(8.dp))
        Text(
            detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, modifier = Modifier.weight(1f)
        )
        if (onNewFolder != null) {
            IconButton(onClick = onNewFolder, modifier = Modifier.testTag("${tag}_new_folder")) {
                Icon(Icons.Default.CreateNewFolder, contentDescription = "New folder", tint = MaterialTheme.colorScheme.primary)
            }
        }
        if (onRename != null || onDelete != null) {
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.testTag("${tag}_menu")) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Folder options")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    onRename?.let { DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; it() }) }
                    onDelete?.let { DropdownMenuItem(text = { Text("Delete folder") }, onClick = { menu = false; it() }) }
                }
            }
        }
    }
}

/** Name a new folder or rename one. Checked as you type (length, "Unsorted", duplicates). */
@Composable
fun ItemFolderNameDialog(
    title: String,
    initial: String,
    folders: List<ItemFolderEntity>,
    exceptId: Long?,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var name by remember { mutableStateOf(initial) }
    val problem = ItemFolders.problem(name, folders, exceptId)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(LibraryFolders.MAX_NAME + 10) },
                label = { Text("Folder name") },
                singleLine = true,
                isError = problem != null && name.isNotBlank(),
                supportingText = { if (problem != null && name.isNotBlank()) Text(problem) },
                modifier = Modifier.fillMaxWidth().testTag("item_folder_name")
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(LibraryFolders.clean(name)) }, enabled = problem == null, modifier = Modifier.testTag("item_folder_name_save")) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Confirms deleting a folder; what's in it moves to Unsorted. */
@Composable
fun DeleteItemFolderDialog(folder: ItemFolderEntity, what: String, onDismiss: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete \"${folder.name}\"?") },
        text = { Text("Only the folder is deleted. Its $what move to ${LibraryFolders.UNSORTED}.") },
        confirmButton = { TextButton(onClick = { onDismiss(); onDelete() }, modifier = Modifier.testTag("item_folder_delete_confirm")) { Text("Delete folder") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Pick a folder or Unsorted, or type a new folder's name. [onMove] gets the folder name; null = Unsorted. */
@Composable
fun ItemFolderMoveDialog(
    itemName: String,
    folders: List<ItemFolderEntity>,
    currentId: Long?,
    onDismiss: () -> Unit,
    onMove: (String?) -> Unit
) {
    var choice by remember { mutableStateOf(currentId?.takeIf { id -> folders.any { it.id == id } }) }
    var newName by remember { mutableStateOf("") }
    val newProblem = if (newName.isBlank()) null else ItemFolders.problem(newName, folders)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to folder") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    itemName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 6.dp)
                )
                (folders.sortedBy { it.name.lowercase() } + listOf<ItemFolderEntity?>(null)).forEach { f ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { choice = f?.id; newName = "" }
                            .semantics { contentDescription = f?.name ?: LibraryFolders.UNSORTED }
                            .testTag("item_move_option_${f?.id ?: 0}")
                    ) {
                        RadioButton(selected = newName.isBlank() && choice == f?.id, onClick = { choice = f?.id; newName = "" })
                        Text(f?.name ?: LibraryFolders.UNSORTED, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.size(6.dp))
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it.take(LibraryFolders.MAX_NAME + 10) },
                    label = { Text("Or a new folder") },
                    singleLine = true,
                    isError = newProblem != null,
                    supportingText = { newProblem?.let { Text(it) } },
                    modifier = Modifier.fillMaxWidth().testTag("item_move_new_folder")
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onMove(if (newName.isNotBlank()) LibraryFolders.clean(newName) else folders.firstOrNull { it.id == choice }?.name)
                },
                enabled = newProblem == null,
                modifier = Modifier.testTag("item_move_confirm")
            ) { Text("Move") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
