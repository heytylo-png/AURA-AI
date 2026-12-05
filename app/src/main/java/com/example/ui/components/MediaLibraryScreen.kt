package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.LibraryFolders
import com.example.data.model.MediaFolderEntity
import com.example.data.model.MediaLibrary
import com.example.data.model.SavedMediaEntity

/**
 * The pictures, stickers and videos the user saved. With [onPick], tapping an item chooses it (to attach
 * to a message or a to-do); otherwise it opens the item, with options to rename, change whether Claude may
 * see it, or remove it.
 */
@Composable
fun MediaLibraryScreen(
    items: List<SavedMediaEntity>,
    onDismiss: () -> Unit,
    onUpdate: (SavedMediaEntity) -> Unit,
    onDelete: (SavedMediaEntity) -> Unit,
    onPick: ((SavedMediaEntity) -> Unit)? = null,
    picturesOnly: Boolean = false,
    title: String = if (onPick != null) "Choose from your library" else "Your library",
    /** Folders to group items under; items without one are shown under Unsorted. */
    folders: List<MediaFolderEntity> = emptyList(),
    onCreateFolder: ((String) -> Unit)? = null,
    onRenameFolder: ((MediaFolderEntity, String) -> Unit)? = null,
    /** The Boolean is true when the user confirmed deleting the folder's items too. */
    onDeleteFolder: ((MediaFolderEntity, Boolean) -> Unit)? = null,
    /** Moves an item to the folder with that name (made if new); null = Unsorted. */
    onMove: ((SavedMediaEntity, String?) -> Unit)? = null
) {
    var opened by remember { mutableStateOf<SavedMediaEntity?>(null) }
    var editing by remember { mutableStateOf<SavedMediaEntity?>(null) }
    var deleting by remember { mutableStateOf<SavedMediaEntity?>(null) }
    var moving by remember { mutableStateOf<SavedMediaEntity?>(null) }
    var creatingFolder by remember { mutableStateOf(false) }
    var renamingFolder by remember { mutableStateOf<MediaFolderEntity?>(null) }
    var deletingFolder by remember { mutableStateOf<MediaFolderEntity?>(null) }
    val managing = onPick == null
    val shown = if (picturesOnly) items.filterNot { it.isVideo } else items
    val groups = remember(shown, folders, managing) { LibraryGroups.of(shown, folders, showEmpty = managing) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("media_library")) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (managing && onCreateFolder != null) {
                    IconButton(onClick = { creatingFolder = true }, modifier = Modifier.testTag("library_new_folder")) {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = "New folder")
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.testTag("close_media_library")) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }
            if (groups.isEmpty()) {
                Text(
                    text = "Nothing saved yet. Open a picture or video in a chat and tap Library to keep it here. " +
                        "Stickers you make are saved here too.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 104.dp),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    groups.forEach { group ->
                    if (group.header) {
                        item(key = "folder_${group.folder?.id ?: 0}", span = { GridItemSpan(maxLineSpan) }) {
                            FolderHeader(
                                group = group,
                                onRename = if (managing && group.folder != null && onRenameFolder != null) { { renamingFolder = group.folder } } else null,
                                onDelete = if (managing && group.folder != null && onDeleteFolder != null) { { deletingFolder = group.folder } } else null
                            )
                        }
                    }
                    items(group.items, key = { it.id }) { item ->
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { if (onPick != null) onPick(item) else opened = item }
                                .testTag("library_item_${item.id}")
                        ) {
                            Box {
                                MediaThumbnail(item.fileName, Modifier.fillMaxWidth().aspectRatio(1f))
                                if (item.isReference) {
                                    Icon(
                                        Icons.Default.Psychology, contentDescription = "Claude can see this when you mention it",
                                        tint = Color.White,
                                        modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp)
                                            .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(9.dp)).padding(2.dp)
                                    )
                                }
                            }
                            Text(
                                text = item.label.ifBlank {
                                    when (item.kind) { MediaLibrary.KIND_VIDEO -> "Video"; MediaLibrary.KIND_STICKER -> "Sticker"; else -> "Picture" }
                                },
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp)
                            )
                        }
                    }
                    }
                }
            }
        }
    }

    opened?.let { item ->
        MediaViewer(item.fileName, onClose = { opened = null }, topStart = {
            Row {
                TextButton(onClick = { editing = item }, modifier = Modifier.testTag("library_edit")) { Text("Name & Claude", color = Color.White) }
                if (onMove != null) {
                    TextButton(onClick = { moving = item }, modifier = Modifier.testTag("library_move")) { Text("Move", color = Color.White) }
                }
                TextButton(onClick = { deleting = item }, modifier = Modifier.testTag("library_delete")) { Text("Remove", color = Color.White) }
            }
        })
    }
    editing?.let { item ->
        AddToLibraryDialog(
            initialLabel = item.label,
            initialReference = item.isReference,
            initialDescription = if (item.isVideo) null else item.description,
            title = "Name and Claude access",
            onDismiss = { editing = null },
            onSave = { label, reference, description ->
                onUpdate(item.copy(label = label, isReference = reference && !item.isVideo, description = description))
                editing = null
                opened = null
            }
        )
    }
    deleting?.let { item ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Remove from your library?") },
            text = { Text("It's removed from Aura's library. Copies in chats, the gallery or other apps stay.") },
            confirmButton = {
                TextButton(onClick = { onDelete(item); deleting = null; opened = null }, modifier = Modifier.testTag("library_confirm_delete")) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }
        )
    }
    moving?.let { item ->
        MoveToFolderDialog(
            folders = folders,
            currentId = item.folderId,
            onDismiss = { moving = null },
            onMove = { name -> onMove?.invoke(item, name); moving = null; opened = null }
        )
    }
    if (creatingFolder) {
        FolderNameDialog(
            title = "New folder",
            initial = "",
            folders = folders,
            exceptId = null,
            onDismiss = { creatingFolder = false },
            onSave = { name -> onCreateFolder?.invoke(name); creatingFolder = false }
        )
    }
    renamingFolder?.let { folder ->
        FolderNameDialog(
            title = "Rename folder",
            initial = folder.name,
            folders = folders,
            exceptId = folder.id,
            onDismiss = { renamingFolder = null },
            onSave = { name -> onRenameFolder?.invoke(folder, name); renamingFolder = null }
        )
    }
    deletingFolder?.let { folder ->
        val count = items.count { it.folderId == folder.id }
        AlertDialog(
            onDismissRequest = { deletingFolder = null },
            title = { Text("Delete \u201c${folder.name}\u201d?") },
            text = {
                Text(
                    if (count == 0) "The folder is empty."
                    else "It has $count ${if (count == 1) "item" else "items"}. You can keep ${if (count == 1) "it" else "them"} " +
                        "(${if (count == 1) "it moves" else "they move"} to ${LibraryFolders.UNSORTED}) or delete ${if (count == 1) "it" else "them"} with the folder."
                )
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(
                        onClick = { onDeleteFolder?.invoke(folder, false); deletingFolder = null },
                        modifier = Modifier.testTag("folder_delete_keep_items")
                    ) { Text(if (count == 0) "Delete folder" else "Delete folder, keep ${if (count == 1) "item" else "items"}") }
                    if (count > 0) {
                        TextButton(
                            onClick = { onDeleteFolder?.invoke(folder, true); deletingFolder = null },
                            modifier = Modifier.testTag("folder_delete_with_items")
                        ) {
                            Text("Delete folder and $count ${if (count == 1) "item" else "items"}", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    TextButton(onClick = { deletingFolder = null }) { Text("Cancel") }
                }
            }
        )
    }
}

/** One section of the library: a folder (or Unsorted) and what's in it. */
data class LibraryGroup(val folder: MediaFolderEntity?, val items: List<SavedMediaEntity>, val header: Boolean) {
    val name get() = folder?.name ?: LibraryFolders.UNSORTED
}

object LibraryGroups {
    /**
     * Folders A to Z, then Unsorted (items with no folder, or a folder that no longer exists). Without any
     * folders there is one group and no header, as before folders existed.
     */
    fun of(items: List<SavedMediaEntity>, folders: List<MediaFolderEntity>, showEmpty: Boolean): List<LibraryGroup> {
        if (folders.isEmpty()) return if (items.isEmpty()) emptyList() else listOf(LibraryGroup(null, items, header = false))
        val ids = folders.map { it.id }.toSet()
        val inFolders = folders.sortedBy { it.name.lowercase() }.map { f -> LibraryGroup(f, items.filter { it.folderId == f.id }, header = true) }
            .filter { showEmpty || it.items.isNotEmpty() }
        val unsorted = items.filter { it.folderId == null || it.folderId !in ids }
        val all = inFolders + if (unsorted.isNotEmpty()) listOf(LibraryGroup(null, unsorted, header = true)) else emptyList()
        return if (all.all { it.items.isEmpty() } && !showEmpty) emptyList() else all
    }
}

@Composable
private fun FolderHeader(group: LibraryGroup, onRename: (() -> Unit)?, onDelete: (() -> Unit)?) {
    var menu by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("library_folder_${group.folder?.id ?: 0}")
    ) {
        Icon(Icons.Default.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            text = group.name,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = if (group.items.isEmpty()) "empty" else group.items.size.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        if (onRename != null || onDelete != null) {
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.testTag("folder_menu_${group.folder?.id}")) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Folder options")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    onRename?.let { DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; it() }, modifier = Modifier.testTag("folder_rename")) }
                    onDelete?.let { DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; it() }, modifier = Modifier.testTag("folder_delete")) }
                }
            }
        }
    }
}

@Composable
private fun FolderNameDialog(
    title: String,
    initial: String,
    folders: List<MediaFolderEntity>,
    exceptId: Long?,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var name by remember { mutableStateOf(initial) }
    val problem = LibraryFolders.problem(name, folders, exceptId)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(LibraryFolders.MAX_NAME + 10) },
                label = { Text("Folder name") },
                placeholder = { Text("e.g. Starai stickers") },
                singleLine = true,
                isError = problem != null && name.isNotBlank(),
                supportingText = { if (problem != null && name.isNotBlank()) Text(problem) },
                modifier = Modifier.fillMaxWidth().testTag("folder_name")
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(LibraryFolders.clean(name)) }, enabled = problem == null, modifier = Modifier.testTag("folder_name_save")) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Pick a folder, Unsorted, or type a new folder's name. */
@Composable
private fun MoveToFolderDialog(
    folders: List<MediaFolderEntity>,
    currentId: Long?,
    onDismiss: () -> Unit,
    onMove: (String?) -> Unit
) {
    // null = Unsorted; otherwise a folder id. A typed new name wins over the choice.
    var choice by remember { mutableStateOf(currentId?.takeIf { id -> folders.any { it.id == id } }) }
    var newName by remember { mutableStateOf("") }
    val newProblem = if (newName.isBlank()) null else LibraryFolders.problem(newName, folders)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to folder") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                (listOf<MediaFolderEntity?>(null) + folders.sortedBy { it.name.lowercase() }).forEach { f ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { choice = f?.id; newName = "" }.testTag("move_option_${f?.id ?: 0}")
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
                    modifier = Modifier.fillMaxWidth().testTag("move_new_folder")
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onMove(if (newName.isNotBlank()) LibraryFolders.clean(newName) else folders.firstOrNull { it.id == choice }?.name)
                },
                enabled = newProblem == null,
                modifier = Modifier.testTag("move_confirm")
            ) { Text("Move") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
