package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.example.data.local.isCollapsed
import com.example.data.model.FolderKind
import com.example.data.model.ItemFolderEntity
import com.example.data.model.ItemFolders
import com.example.data.model.ProjectEntity
import com.example.data.model.Sections
import com.example.data.model.TodoEntity
import com.example.data.model.TodoRules

private const val DAY_MS = 86_400_000L

/**
 * The to-do part of the Tasks tab: open to-dos (grouped by folder once there are folders), then Done and
 * Recently deleted. Every header opens and closes; [collapsed] holds what the user changed (see [Sections]).
 */
fun LazyListScope.todoItems(
    visible: List<TodoEntity>,
    deleted: List<TodoEntity>,
    projects: List<ProjectEntity>,
    today: Long,
    folders: List<ItemFolderEntity>,
    collapsed: Map<String, Boolean>,
    onToggleSection: (String) -> Unit,
    onNewFolder: () -> Unit,
    onRenameFolder: (ItemFolderEntity) -> Unit,
    onDeleteFolder: (ItemFolderEntity) -> Unit,
    /** Long-press: move to another folder. */
    onMove: (TodoEntity) -> Unit,
    onToggle: (TodoEntity) -> Unit,
    onEdit: (TodoEntity) -> Unit,
    onDelete: (TodoEntity) -> Unit,
    onRestore: (TodoEntity) -> Unit,
    onDeleteForever: (TodoEntity) -> Unit,
    /** Add, view or remove the to-do's picture. */
    onPicture: (TodoEntity) -> Unit = {}
) {
    val open = visible.filter { !it.done }.sortedWith(TodoRules.openOrder)
    val done = visible.filter { it.done }.sortedByDescending { it.doneAt ?: 0 }
    val projectName = { id: Long? -> projects.firstOrNull { it.id == id }?.title }
    val todosClosed = collapsed.isCollapsed(Sections.TODOS)

    item(key = "todo-header") {
        CollapsibleHeader(
            "To-dos", "${open.size} open", todosClosed, { onToggleSection(Sections.TODOS) },
            modifier = Modifier.padding(top = 4.dp), tag = "todo_section_toggle", big = true, onNewFolder = onNewFolder
        )
    }
    if (todosClosed) return

    if (open.isEmpty() && folders.isEmpty()) {
        item(key = "todo-empty") {
            Text(
                "Nothing to do. Tap + to add a to-do.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp).animateItem()
            )
        }
    }
    ItemFolders.group(open, folders) { it.folderId }.forEach { group ->
        val key = group.key(FolderKind.TODO)
        // Without folders the list looks as before: no Unsorted header.
        val closed = folders.isNotEmpty() && collapsed.isCollapsed(key)
        if (folders.isNotEmpty()) {
            item(key = key) {
                val folder = group.folder
                CollapsibleHeader(
                    group.name, if (group.items.isEmpty()) "empty" else "${group.items.size}", closed, { onToggleSection(key) },
                    modifier = Modifier.animateItem(), tag = "todo_folder_${folder?.id ?: 0}", folder = true,
                    onRename = folder?.let { { onRenameFolder(it) } }, onDelete = folder?.let { { onDeleteFolder(it) } }
                )
            }
        }
        if (!closed) items(group.items, key = { "todo-${it.id}" }) { todo ->
            TodoRow(todo, projectName(todo.projectId), today, onToggle, onEdit, onDelete, onPicture, onMove, Modifier.animateItem())
        }
    }
    if (done.isNotEmpty()) {
        val closed = collapsed.isCollapsed(Sections.TODOS_DONE)
        item(key = "todo-done-toggle") {
            CollapsibleHeader("Done", "${done.size}", closed, { onToggleSection(Sections.TODOS_DONE) }, Modifier.animateItem(), tag = "todo_done_toggle")
        }
        if (!closed) items(done, key = { "todo-${it.id}" }) { todo ->
            TodoRow(todo, projectName(todo.projectId), today, onToggle, onEdit, onDelete, onPicture, onMove, Modifier.animateItem())
        }
    }
    if (deleted.isNotEmpty()) {
        val closed = collapsed.isCollapsed(Sections.TODOS_DELETED)
        item(key = "todo-deleted-toggle") {
            CollapsibleHeader("Recently deleted", "${deleted.size}", closed, { onToggleSection(Sections.TODOS_DELETED) }, Modifier.animateItem(), tag = "todo_deleted_toggle")
        }
        if (!closed) {
            item(key = "todo-deleted-note") {
                Text(
                    "Kept for ${TodoRules.KEEP_DELETED_DAYS} days, then removed for good.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.animateItem()
                )
            }
            items(deleted, key = { "todo-deleted-${it.id}" }) { todo -> DeletedRow(todo, onRestore, onDeleteForever, Modifier.animateItem()) }
        }
    }
}

@Composable
private fun TodoRow(
    todo: TodoEntity,
    projectName: String?,
    today: Long,
    onToggle: (TodoEntity) -> Unit,
    onEdit: (TodoEntity) -> Unit,
    onDelete: (TodoEntity) -> Unit,
    onPicture: (TodoEntity) -> Unit,
    onMove: (TodoEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val overdue = TodoRules.isOverdue(todo, today)
    Card(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClickLabel = "Edit to-do", onLongClickLabel = "Move to folder",
                onLongClick = { onMove(todo) }, onClick = { onEdit(todo) }
            )
            .testTag("todo_${todo.id}"),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onToggle(todo) }, modifier = Modifier.testTag("todo_toggle_${todo.id}")) {
                Icon(
                    imageVector = if (todo.done) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    contentDescription = if (todo.done) "Reopen to-do" else "Mark done",
                    tint = if (todo.done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(
                    todo.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (todo.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    textDecoration = if (todo.done) TextDecoration.LineThrough else null
                )
                val details = listOfNotNull(
                    todo.dueEpochDay?.let { dueLabel(it, today) },
                    todo.remindAt?.takeIf { !todo.done }?.let { "Reminder ${com.example.reminders.ReminderPlan.timeLabel(it)}" },
                    projectName,
                    todo.source?.label
                ).joinToString(" · ")
                if (details.isNotEmpty()) {
                    Text(
                        details,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (overdue) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (overdue) FontWeight.SemiBold else null
                    )
                }
            }
            val picture = todo.imageName
            if (picture != null) {
                MediaThumbnail(
                    picture,
                    Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Picture") { onPicture(todo) }
                        .testTag("todo_picture_${todo.id}"),
                    maxEdge = 160
                )
            } else if (!todo.done) {
                IconButton(onClick = { onPicture(todo) }, modifier = Modifier.testTag("todo_add_picture_${todo.id}")) {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = "Add a picture", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }
            IconButton(onClick = { onDelete(todo) }, modifier = Modifier.testTag("todo_delete_${todo.id}")) {
                Icon(Icons.Default.Delete, contentDescription = "Delete to-do", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun DeletedRow(todo: TodoEntity, onRestore: (TodoEntity) -> Unit, onDeleteForever: (TodoEntity) -> Unit, modifier: Modifier = Modifier) {
    var confirm by remember { mutableStateOf(false) }
    Row(modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            todo.title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = { onRestore(todo) }, modifier = Modifier.testTag("todo_restore_${todo.id}")) {
            Icon(Icons.Default.Restore, null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.size(4.dp))
            Text("Restore")
        }
        TextButton(onClick = { confirm = true }, modifier = Modifier.testTag("todo_delete_forever_${todo.id}")) {
            Text("Delete", color = MaterialTheme.colorScheme.error)
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete for good?") },
            text = { Text("\"${todo.title}\" will be removed and can't be restored.") },
            confirmButton = { TextButton(onClick = { confirm = false; onDeleteForever(todo) }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
        )
    }
}

/** "Due today", "Due tomorrow", "Overdue · 2026-11-01" or "Due 2026-11-20". */
fun dueLabel(due: Long, today: Long): String = when {
    due < today -> "Overdue · ${TodoRules.formatDue(due)}"
    due == today -> "Due today"
    due == today + 1 -> "Due tomorrow"
    else -> "Due ${TodoRules.formatDue(due)}"
}

/** Add or edit a to-do. [onSave] returns false when a limit is broken; the dialog then stays open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodoEditorDialog(
    initial: TodoEntity?,
    projects: List<ProjectEntity>,
    onSave: (title: String, notes: String, dueEpochDay: Long?, projectId: Long?) -> Boolean,
    onDismiss: () -> Unit,
    /** For a new to-do: the project to pre-select. */
    presetProjectId: Long? = null,
    /** For a saved to-do: the folder it's in, and a button to move it. */
    folderName: String? = null,
    onMoveToFolder: (() -> Unit)? = null
) {
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var notes by remember { mutableStateOf(initial?.notes ?: "") }
    var due by remember { mutableStateOf(initial?.dueEpochDay) }
    var projectId by remember { mutableStateOf(initial?.projectId ?: presetProjectId) }
    var pickingDate by remember { mutableStateOf(false) }
    var pickingProject by remember { mutableStateOf(false) }
    val valid = TodoRules.clean(title, notes) != null

    // Notification permission is asked the first time a due date is picked, not at app start.
    val context = androidx.compose.ui.platform.LocalContext.current
    val reminderPrefs = remember { com.example.reminders.ReminderPrefs(context) }
    var notificationsAllowed by remember { mutableStateOf(com.example.reminders.Reminders.notificationsAllowed(context)) }
    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted -> notificationsAllowed = granted }
    fun askForNotificationsIfNeeded() {
        if (!notificationsAllowed && reminderPrefs.enabled && android.os.Build.VERSION.SDK_INT >= 33) {
            permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New to-do" else "Edit to-do") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title, onValueChange = { title = it }, label = { Text("To-do") },
                    singleLine = true, modifier = Modifier.fillMaxWidth().testTag("todo_title_field")
                )
                OutlinedTextField(
                    value = notes, onValueChange = { notes = it }, label = { Text("Notes (optional)") },
                    minLines = 2, modifier = Modifier.fillMaxWidth().testTag("todo_notes_field")
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { pickingDate = true }, modifier = Modifier.weight(1f).testTag("todo_due_button")) {
                        Text(due?.let { "Due ${TodoRules.formatDue(it)}" } ?: "Add due date")
                    }
                    if (due != null) TextButton(onClick = { due = null }) { Text("Clear") }
                }
                Box {
                    OutlinedButton(onClick = { pickingProject = true }, modifier = Modifier.fillMaxWidth().testTag("todo_project_button")) {
                        Text(projects.firstOrNull { it.id == projectId }?.title ?: "No project")
                    }
                    DropdownMenu(expanded = pickingProject, onDismissRequest = { pickingProject = false }) {
                        DropdownMenuItem(text = { Text("No project") }, onClick = { projectId = null; pickingProject = false })
                        projects.forEach { p ->
                            DropdownMenuItem(text = { Text(p.title) }, onClick = { projectId = p.id; pickingProject = false })
                        }
                    }
                }
                if (onMoveToFolder != null) {
                    OutlinedButton(onClick = { onDismiss(); onMoveToFolder() }, modifier = Modifier.fillMaxWidth().testTag("todo_folder_button")) {
                        Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(folderName ?: com.example.data.model.LibraryFolders.UNSORTED, maxLines = 1)
                    }
                }
                Text(
                    text = when {
                        due == null -> "Add a due date to get a reminder that day."
                        !reminderPrefs.enabled -> "Reminders are off in Settings."
                        !notificationsAllowed -> "Reminders are off: notifications aren't allowed for Aura. You can allow them in the phone's app settings."
                        else -> "You'll get a reminder at ${com.example.reminders.ReminderPlan.hourLabel(reminderPrefs.hour)} on the due day."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("todo_reminder_note")
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { if (onSave(title, notes, due, projectId)) onDismiss() }, enabled = valid, modifier = Modifier.testTag("todo_save_button")) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )

    if (pickingDate) {
        // DatePicker works in UTC midnights; a day number maps 1:1.
        val state = rememberDatePickerState(initialSelectedDateMillis = due?.let { it * DAY_MS })
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { due = Math.floorDiv(it, DAY_MS); askForNotificationsIfNeeded() }
                    pickingDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text("Cancel") } }
        ) {
            DatePicker(state = state)
        }
    }
}

