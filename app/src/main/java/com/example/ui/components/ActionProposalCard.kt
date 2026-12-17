package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.example.data.model.ProjectEntity
import com.example.data.model.ActionType
import com.example.ai.CloudProposals
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.actions.ActionExecutor
import com.example.data.model.ActionStatus
import com.example.data.model.TaskActionEntity
import com.example.data.model.UpgradeDraft

@Composable
fun ActionProposalCard(
    action: TaskActionEntity,
    onApprove: (TaskActionEntity) -> Unit,
    onDismiss: (TaskActionEntity) -> Unit,
    modifier: Modifier = Modifier,
    /** The card came from a Claude reply (not Aura's on-phone keyword rules). */
    proposedByClaude: Boolean = false,
    /** For "Add milestone": the projects the user can pick from. */
    projects: List<ProjectEntity> = emptyList(),
    /** Why approving failed, when known. */
    failureReason: String? = null,
    /** Puts back what an approved removal took away; offered for 30 seconds after approving. */
    onUndo: ((TaskActionEntity) -> Unit)? = null
) {
    val removal = com.example.data.model.ItemRemoval.isRemoval(action.actionType)
    var confirmingRemoval by remember(action.id) { mutableStateOf<TaskActionEntity?>(null) }
    // Undo stays on screen until the window closes.
    var undoLeft by remember(action.id, action.status, action.executedAt, action.payloadJson) {
        mutableStateOf(com.example.data.model.ItemRemoval.undoLeft(action, System.currentTimeMillis()))
    }
    androidx.compose.runtime.LaunchedEffect(action.id, action.status, action.executedAt, action.payloadJson) {
        while (undoLeft > 0) {
            kotlinx.coroutines.delay(minOf(undoLeft, 1_000))
            undoLeft = com.example.data.model.ItemRemoval.undoLeft(action, System.currentTimeMillis())
        }
    }
    val isPending = action.status == ActionStatus.PROPOSED
    val isExecuted = action.status == ActionStatus.APPROVED_EXECUTED
    // Approve is offered only for action types that can actually run.
    val canExecute = ActionExecutor.isSupported(action.actionType)

    // Editable fields while the action waits for approval: what you approve is exactly what's saved.
    val editable = isPending && canExecute
    val initial = remember(action.id) { CloudProposals.editableFields(action) }
    var primary by remember(action.id) { mutableStateOf(initial.first) }
    var secondary by remember(action.id) { mutableStateOf(initial.second) }
    var projectId by remember(action.id) { mutableStateOf(action.associatedProjectId) }
    var dueDay by remember(action.id) { mutableStateOf(CloudProposals.dueOf(action)) }
    var remindAt by remember(action.id) { mutableStateOf(CloudProposals.remindAtOf(action)) }
    var folder by remember(action.id) { mutableStateOf(CloudProposals.folderOf(action)) }
    var question by remember(action.id) { mutableStateOf(CloudProposals.questionOf(action)) }
    val edited = if (editable) CloudProposals.withEdits(action, primary, secondary, projectId)
        ?.let { CloudProposals.withDue(it, dueDay) }
        ?.let { CloudProposals.withRemindAt(it, remindAt) }
        ?.let { CloudProposals.withFolder(it, folder) }
        ?.let { CloudProposals.withQuestion(it, question) } else null

    // A to-do with a reminder time asks for the notification permission when it's approved (Android 13+),
    // not before. Whatever the answer, the to-do is saved; without permission the reminder just can't show.
    val context = androidx.compose.ui.platform.LocalContext.current
    var approving by remember(action.id) { mutableStateOf<TaskActionEntity?>(null) }
    val notificationPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { _ -> approving?.let(onApprove); approving = null }
    val approve: (TaskActionEntity) -> Unit = { ready ->
        val needsPermission = CloudProposals.remindAtOf(ready) != null &&
            android.os.Build.VERSION.SDK_INT >= 33 &&
            !com.example.reminders.Reminders.notificationsAllowed(context)
        if (needsPermission) {
            approving = ready
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onApprove(ready)
        }
    }

    val cardBorder = when (action.status) {
        ActionStatus.PROPOSED -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
        ActionStatus.EXECUTING -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))
        ActionStatus.APPROVED_EXECUTED -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
        ActionStatus.FAILED -> BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f))
        ActionStatus.DISMISSED -> BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("action_proposal_card_${action.id}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
        ),
        border = cardBorder
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Header row with Action Type chip and status
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = action.actionType.title,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (isExecuted) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Executed",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            // An approved upgrade is a draft to copy, not something Aura saved or filed.
                            text = when {
                                action.actionType == ActionType.PROPOSE_UPGRADE -> "Approved"
                                removal && com.example.data.model.ItemRemoval.undone(action) -> "Undone"
                                removal -> "Removed"
                                action.actionType == ActionType.MOVE_PICTURE -> "Moved"
                                action.actionType == ActionType.EDIT_PICTURE || action.actionType == ActionType.EDIT_MEMORY ||
                                    action.actionType == ActionType.EDIT_NOTEBOOK_ENTRY || action.actionType == ActionType.EDIT_PROJECT ||
                                    action.actionType == ActionType.EDIT_MILESTONE -> "Changed"
                                else -> "Saved"
                            },
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                } else if (action.status == ActionStatus.FAILED) {
                    Text(
                        text = "Failed \u2014 nothing was changed",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.testTag("action_failed_label_${action.id}")
                    )
                } else if (action.status == ActionStatus.EXECUTING) {
                    Text(
                        text = "Running\u2026",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 11.sp
                    )
                } else if (isPending && proposedByClaude) {
                    Text(
                        text = "Proposed by Claude \u00b7 nothing has changed yet",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        modifier = Modifier.testTag("action_proposed_by_claude_${action.id}")
                    )
                } else if (!isPending) {
                    Text(
                        text = "Dismissed",
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        fontSize = 11.sp
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Headline. A generic title ("Add to-do") only repeats the badge, so the card leads with
            // the change itself instead: the editable fields while waiting, the saved text afterwards.
            val genericTitle = action.title in GENERIC_TITLES
            val showFields = editable && action.actionType in EDITABLE_TYPES
            if (!genericTitle || !showFields) {
                Text(
                    text = if (genericTitle && action.description.isNotBlank()) action.description else action.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            if (editable && action.actionType in EDITABLE_TYPES) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = primary,
                    onValueChange = { primary = it },
                    label = { Text(primaryLabel(action.actionType)) },
                    modifier = Modifier.fillMaxWidth().testTag("action_edit_primary_${action.id}")
                )
                if (action.actionType == ActionType.CREATE_PROJECT || action.actionType == ActionType.CREATE_TODO ||
                    action.actionType == ActionType.SAVE_PICTURE || action.actionType == ActionType.ADD_NOTEBOOK_ENTRY
                ) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = secondary,
                        onValueChange = { secondary = it },
                        label = {
                            Text(
                                when (action.actionType) {
                                    ActionType.CREATE_TODO -> "Notes (optional)"
                                    ActionType.SAVE_PICTURE -> "Description (optional)"
                                    ActionType.ADD_NOTEBOOK_ENTRY -> "Text"
                                    else -> "Description"
                                }
                            )
                        },
                        minLines = if (action.actionType == ActionType.ADD_NOTEBOOK_ENTRY) 6 else 1,
                        modifier = Modifier.fillMaxWidth().testTag("action_edit_secondary_${action.id}")
                    )
                }
                if (action.actionType == ActionType.ADD_NOTEBOOK_ENTRY) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = question,
                        onValueChange = { question = it.take(com.example.data.model.NotebookRules.MAX_QUESTION + 20) },
                        label = { Text("Open question (optional)") },
                        modifier = Modifier.fillMaxWidth().testTag("action_edit_question_${action.id}")
                    )
                }
                if (action.actionType == ActionType.SAVE_PICTURE) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = folder,
                        onValueChange = { folder = it.take(com.example.data.model.LibraryFolders.MAX_NAME + 10) },
                        label = { Text("Folder (optional)") },
                        placeholder = { Text(com.example.data.model.LibraryFolders.UNSORTED) },
                        singleLine = true,
                        supportingText = { Text("Leave empty to keep it in Unsorted. A new name makes a new folder.") },
                        modifier = Modifier.fillMaxWidth().testTag("action_edit_folder_${action.id}")
                    )
                }
                if (action.actionType == ActionType.ADD_MILESTONE) {
                    Spacer(Modifier.height(6.dp))
                    ProjectPicker(projects = projects, selectedId = projectId, onPick = { projectId = it }, actionId = action.id)
                }
                if (action.actionType == ActionType.CREATE_TODO) {
                    Spacer(Modifier.height(6.dp))
                    TodoCardExtras(
                        actionId = action.id,
                        due = dueDay,
                        onDue = { dueDay = it },
                        remindAt = remindAt,
                        onRemindAt = { remindAt = it },
                        projects = projects,
                        projectId = projectId,
                        onProject = { projectId = it }
                    )
                }
                if (edited == null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (action.actionType == ActionType.ADD_MILESTONE && projectId == null) "Pick a project to approve."
                        else "Check the text: it's empty or too long.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            } else if (!genericTitle && action.description.isNotBlank() && action.description != action.title) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = action.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!editable && action.actionType == ActionType.ADD_NOTEBOOK_ENTRY) {
                val savedQuestion = remember(action.id, action.payloadJson) { CloudProposals.questionOf(action) }
                if (savedQuestion.isNotBlank()) {
                    Text(
                        text = "Open question: $savedQuestion",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (!editable && action.actionType == ActionType.SAVE_PICTURE) {
                val savedFolder = remember(action.id, action.payloadJson) { CloudProposals.folderOf(action) }
                if (savedFolder.isNotBlank()) {
                    Text(
                        text = "Folder: $savedFolder",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("action_folder_${action.id}")
                    )
                }
            }

            // Finishing or changing an existing to-do: which one, and exactly what changes.
            if (action.actionType == ActionType.COMPLETE_TODO && isPending) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "Marks this to-do done. Nothing changes until you approve.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (action.actionType == ActionType.MOVE_PICTURE && isPending) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "Nothing moves until you approve.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("move_picture_note_${action.id}")
                )
            }
            val todoChanges = remember(action.id, action.payloadJson) { CloudProposals.todoChanges(action) + CloudProposals.itemChanges(action) }
            if (todoChanges.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                todoChanges.forEachIndexed { i, line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("todo_change_${action.id}_$i")
                    )
                }
            }

            // Upgrade ideas: the whole GitHub issue draft, to read before deciding. Once approved it can
            // be copied as Markdown; Aura never posts it anywhere.
            val upgrade = remember(action.id, action.payloadJson) { CloudProposals.upgradeDraft(action) }
            if (upgrade != null) {
                Spacer(Modifier.height(6.dp))
                if (upgrade.labels.isNotEmpty()) {
                    Text(
                        text = "Labels: " + upgrade.labels.joinToString(", "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("upgrade_labels_${action.id}")
                    )
                    Spacer(Modifier.height(4.dp))
                }
                MarkdownText(
                    text = upgrade.body().removeSuffix(UpgradeDraft.FOOTER).trimEnd(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("upgrade_body_${action.id}")
                )
                if (isPending) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "A GitHub issue draft. Approving doesn't post it anywhere; you can copy it afterwards.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isExecuted) {
                    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                    var copied by remember(action.id) { mutableStateOf(false) }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(androidx.compose.ui.text.AnnotatedString(upgrade.markdown()))
                            copied = true
                        },
                        modifier = Modifier.testTag("copy_upgrade_${action.id}")
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (copied) "Copied as Markdown" else "Copy as Markdown", fontSize = 12.sp)
                    }
                }
            }

            // Removals: a clear warning while waiting, and Undo for a short time after approving.
            val warning = remember(action.id) { CloudProposals.removalWarning(action) }
            if (warning != null && isPending) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = warning,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("removal_warning_${action.id}")
                )
            }
            if (undoLeft > 0 && onUndo != null) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { onUndo(action) }, modifier = Modifier.testTag("undo_removal_${action.id}")) {
                        Text("Undo", fontSize = 12.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${(undoLeft + 999) / 1000} s left to undo",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Library pictures a change or removal is about.
            val libraryFile = remember(action.id, action.payloadJson) { CloudProposals.libraryPicture(action) }
            if (libraryFile != null && (isPending || undoLeft > 0)) {
                val context = androidx.compose.ui.platform.LocalContext.current
                val thumb = remember(libraryFile) {
                    com.example.data.model.MediaLibrary.file(context, libraryFile)
                        ?.takeIf { !com.example.data.model.MediaLibrary.isVideoName(it.name) }
                        ?.let { com.example.data.model.ChatImages.thumbnail(it, 480) }
                }
                if (thumb != null) {
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.foundation.Image(
                        bitmap = thumb.asImageBitmap(),
                        contentDescription = "The picture this is about",
                        modifier = Modifier.size(96.dp).clip(RoundedCornerShape(10.dp)).testTag("library_picture_thumb_${action.id}")
                    )
                }
            }

            // Moving pictures to a folder: the pictures themselves (up to four), so the user can see which ones.
            val movedFiles = remember(action.id, action.payloadJson) { CloudProposals.movedPictures(action) }
            if (movedFiles.isNotEmpty() && isPending) {
                val context = androidx.compose.ui.platform.LocalContext.current
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    movedFiles.take(4).forEachIndexed { i, file ->
                        val thumb = remember(file) {
                            com.example.data.model.MediaLibrary.file(context, file)
                                ?.takeIf { !com.example.data.model.MediaLibrary.isVideoName(it.name) }
                                ?.let { com.example.data.model.ChatImages.thumbnail(it, 320) }
                        }
                        if (thumb != null) {
                            androidx.compose.foundation.Image(
                                bitmap = thumb.asImageBitmap(),
                                contentDescription = "A picture to move",
                                modifier = Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)).testTag("move_picture_thumb_${action.id}_$i")
                            )
                        }
                    }
                }
            }

            // Pictures: show what would be saved.
            val pictureName = remember(action.id, action.payloadJson) { CloudProposals.picturePage(action) }
            if (pictureName != null) {
                val context = androidx.compose.ui.platform.LocalContext.current
                val thumb = remember(pictureName) {
                    com.example.data.model.ChatImages.file(context, pictureName)?.let { com.example.data.model.ChatImages.thumbnail(it, 480) }
                }
                Spacer(Modifier.height(8.dp))
                if (thumb != null) {
                    androidx.compose.foundation.Image(
                        bitmap = thumb.asImageBitmap(),
                        contentDescription = "The picture to save",
                        modifier = Modifier.size(120.dp).clip(RoundedCornerShape(10.dp)).testTag("save_picture_thumb_${action.id}")
                    )
                } else {
                    Text("That picture is no longer on this phone.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
            }

            // Programs: preview in the sandbox before deciding. Nothing is saved by previewing.
            val programPage = remember(action.id, action.payloadJson) { CloudProposals.programPage(action) }
            if (programPage != null && isPending) {
                var previewing by remember(action.id) { mutableStateOf(false) }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { previewing = true }, modifier = Modifier.testTag("preview_program_${action.id}")) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Preview", fontSize = 12.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "%,d characters \u00b7 runs offline in a sealed sandbox".format(programPage.length),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (previewing) {
                    com.example.programs.ProgramScreen(
                        title = "Preview: " + CloudProposals.editableFields(action).first,
                        programId = com.example.programs.ProgramSandbox.PREVIEW_ID,
                        html = programPage,
                        onClose = { previewing = false },
                        subtitle = "Nothing is saved until you approve it. No internet, no access to your files or Aura's data."
                    )
                }
            }

            if (action.status == ActionStatus.FAILED && failureReason != null) {
                Spacer(Modifier.height(8.dp))
                NoticeBox(MessageNotice.Notice(MessageNotice.Kind.ERROR, "Not saved", failureReason))
            }

            // Reasoning notice
            if (action.reasoning.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f))
                        .padding(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Default.Psychology,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = action.reasoning,
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
                    )
                }
            }

            // Action buttons if pending approval
            if (isPending) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    OutlinedButton(
                        onClick = { onDismiss(action) },
                        modifier = Modifier.testTag("dismiss_action_btn_${action.id}")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Dismiss", fontSize = 12.sp)
                    }

                    Spacer(Modifier.width(8.dp))

                    if (!canExecute) {
                        Text(
                            text = "Not available yet",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .align(Alignment.CenterVertically)
                                .testTag("action_unavailable_${action.id}")
                        )
                    } else Button(
                        // A removal asks once more before anything is removed.
                        onClick = { edited?.let { if (removal) confirmingRemoval = it else approve(it) } },
                        enabled = edited != null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.testTag("approve_action_btn_${action.id}")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Approve",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
    confirmingRemoval?.let { ready ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmingRemoval = null },
            title = { Text(action.actionType.title + "?") },
            text = {
                Text(
                    "\u201c${action.description}\u201d will be removed. You can undo it for 30 seconds afterwards.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = { confirmingRemoval = null; approve(ready) },
                    modifier = Modifier.testTag("confirm_removal_${action.id}")
                ) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmingRemoval = null }) { Text("Cancel") } }
        )
    }
}

private val EDITABLE_TYPES = setOf(ActionType.SAVE_MEMORY, ActionType.CREATE_PROJECT, ActionType.ADD_MILESTONE, ActionType.CREATE_TODO, ActionType.CREATE_PROGRAM, ActionType.SAVE_PICTURE, ActionType.ADD_NOTEBOOK_ENTRY)

private fun primaryLabel(type: ActionType): String = when (type) {
    ActionType.SAVE_MEMORY -> "Memory"
    ActionType.CREATE_PROJECT -> "Project title"
    ActionType.ADD_MILESTONE -> "Milestone"
    ActionType.CREATE_TODO -> "To-do"
    ActionType.CREATE_PROGRAM -> "Program name"
    ActionType.SAVE_PICTURE -> "Name in your library"
    ActionType.ADD_NOTEBOOK_ENTRY -> "Title"
    else -> "Text"
}

@Composable
private fun ProjectPicker(projects: List<ProjectEntity>, selectedId: Long?, onPick: (Long) -> Unit, actionId: Long) {
    var open by remember { mutableStateOf(false) }
    val selected = projects.firstOrNull { it.id == selectedId }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().testTag("action_pick_project_$actionId")) {
            Text(
                text = selected?.title ?: if (projects.isEmpty()) "No projects yet: create one first" else "Choose a project",
                fontSize = 13.sp
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            projects.forEach { project ->
                DropdownMenuItem(text = { Text(project.title) }, onClick = { onPick(project.id); open = false })
            }
        }
    }
}

/** Due date and optional project for a to-do card. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun TodoCardExtras(
    actionId: Long,
    due: Long?,
    onDue: (Long?) -> Unit,
    projects: List<ProjectEntity>,
    projectId: Long?,
    onProject: (Long?) -> Unit,
    remindAt: Long? = null,
    onRemindAt: (Long?) -> Unit = {}
) {
    var pickingDate by remember { mutableStateOf(false) }
    // Reminder time: a date, then a time. Only future times are kept.
    var reminderDay by remember { mutableStateOf<Long?>(null) }
    var pickingReminderDate by remember { mutableStateOf(false) }
    var pickingProject by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { pickingDate = true }, modifier = Modifier.weight(1f).testTag("action_todo_due_$actionId")) {
            Text(due?.let { "Due ${com.example.data.model.TodoRules.formatDue(it)}" } ?: "No due date", fontSize = 13.sp)
        }
        if (due != null) TextButton(onClick = { onDue(null) }) { Text("Clear", fontSize = 13.sp) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { pickingReminderDate = true }, modifier = Modifier.weight(1f).testTag("action_todo_remind_$actionId")) {
            Text(remindAt?.let { "Remind me ${com.example.reminders.ReminderPlan.timeLabel(it)}" } ?: "No reminder time", fontSize = 13.sp)
        }
        if (remindAt != null) TextButton(onClick = { onRemindAt(null) }, modifier = Modifier.testTag("action_todo_remind_clear_$actionId")) {
            Text("Clear", fontSize = 13.sp)
        }
    }
    Box {
        OutlinedButton(onClick = { pickingProject = true }, modifier = Modifier.fillMaxWidth().testTag("action_todo_project_$actionId")) {
            Text(projects.firstOrNull { it.id == projectId }?.title ?: "No project", fontSize = 13.sp)
        }
        DropdownMenu(expanded = pickingProject, onDismissRequest = { pickingProject = false }) {
            DropdownMenuItem(text = { Text("No project") }, onClick = { onProject(null); pickingProject = false })
            projects.forEach { p -> DropdownMenuItem(text = { Text(p.title) }, onClick = { onProject(p.id); pickingProject = false }) }
        }
    }
    if (pickingDate) {
        val state = androidx.compose.material3.rememberDatePickerState(initialSelectedDateMillis = due?.let { it * 86_400_000L })
        androidx.compose.material3.DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onDue(Math.floorDiv(it, 86_400_000L)) }
                    pickingDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text("Cancel") } }
        ) { androidx.compose.material3.DatePicker(state = state) }
    }
    if (pickingReminderDate) {
        val today = com.example.data.model.TodoRules.today()
        val start = remindAt?.let { com.example.data.model.TodoRules.today(it) } ?: today
        val state = androidx.compose.material3.rememberDatePickerState(initialSelectedDateMillis = start * 86_400_000L)
        androidx.compose.material3.DatePickerDialog(
            onDismissRequest = { pickingReminderDate = false },
            confirmButton = {
                TextButton(onClick = {
                    reminderDay = state.selectedDateMillis?.let { Math.floorDiv(it, 86_400_000L) }
                    pickingReminderDate = false
                }) { Text("Next") }
            },
            dismissButton = { TextButton(onClick = { pickingReminderDate = false }) { Text("Cancel") } }
        ) { androidx.compose.material3.DatePicker(state = state) }
    }
    reminderDay?.let { day ->
        val zone = java.util.TimeZone.getDefault()
        val current = remindAt?.let { java.util.Calendar.getInstance(zone).apply { timeInMillis = it } }
        val state = androidx.compose.material3.rememberTimePickerState(
            initialHour = current?.get(java.util.Calendar.HOUR_OF_DAY) ?: 9,
            initialMinute = current?.get(java.util.Calendar.MINUTE) ?: 0
        )
        val chosen = com.example.reminders.ReminderPlan.localAt(day, state.hour * 60 + state.minute, zone)
        val inFuture = chosen > System.currentTimeMillis()
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { reminderDay = null },
            title = { Text("Reminder time") },
            text = {
                Column {
                    androidx.compose.material3.TimePicker(state = state)
                    if (!inFuture) Text("Pick a time in the future.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { onRemindAt(chosen); reminderDay = null }, enabled = inFuture) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { reminderDay = null }) { Text("Cancel") } }
        )
    }
}

/** Titles that only name the kind of change (the badge already does). */
private val GENERIC_TITLES = setOf("Save memory", "Create project", "Add milestone", "Add to-do", "Save program", "Upgrade idea", "Mark done", "Change to-do", "Save picture", "Add notebook entry")
