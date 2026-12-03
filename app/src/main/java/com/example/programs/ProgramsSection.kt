package com.example.programs

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.ProgramEntity
import com.example.viewmodel.AuraViewModel

/**
 * A list of programs (a project's, or the ones without a project on the Dashboard). Tapping one
 * opens it full screen in the sandbox. Shows nothing when there are none.
 */
@Composable
fun ProgramsSection(
    viewModel: AuraViewModel,
    projectId: Long?,
    modifier: Modifier = Modifier,
    extraActions: (ProgramEntity) -> List<ProgramMenuAction> = { emptyList() }
) {
    val all by viewModel.programs.collectAsState()
    val list = all.filter { it.projectId == projectId }
    var openId by remember { mutableStateOf<Long?>(null) }
    if (list.isEmpty()) return

    Column(modifier) {
        Text(
            "Programs (${list.size})",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(4.dp))
        list.forEach { p ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { openId = p.id }
                    .padding(vertical = 6.dp, horizontal = 4.dp)
                    .testTag("program_row_${p.id}"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (p.description.isNotBlank()) {
                        Text(p.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    val open = list.firstOrNull { it.id == openId }
    if (open != null) {
        ProgramScreen(
            title = open.title,
            programId = open.id,
            html = open.html,
            onClose = { openId = null },
            actions = extraActions(open) + listOfNotNull(
                ProgramMenuAction("Ask Starai to change it") {
                    openId = null
                    viewModel.attachProgramForChange(open)
                },
                open.previousHtml?.let {
                    ProgramMenuAction("Undo last change", confirm = "Go back to the version before the last change?") {
                        viewModel.undoProgramChange(open.id)
                    }
                },
                ProgramMenuAction("Delete program", danger = true, confirm = "Delete \"${open.title}\" and its saved data? This can't be undone.") {
                    openId = null
                    viewModel.deleteProgram(open.id)
                }
            )
        )
    }
}
