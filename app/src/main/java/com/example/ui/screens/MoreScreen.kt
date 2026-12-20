package com.example.ui.screens

import com.example.ui.theme.StarAmber
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assignment
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.AuraTabs
import com.example.ui.theme.auraBackground
import com.example.viewmodel.AuraViewModel

/** Everything that isn't Star or Chat: nothing was removed, it just lives here now. */
@Composable
fun MoreScreen(viewModel: AuraViewModel) {
    val pending by viewModel.pendingApprovalCount.collectAsState()
    val identity by viewModel.identity.collectAsState()
    val name = identity.name.ifBlank { "Starai" }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .auraBackground()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp)
            .testTag("more_screen")
    ) {
        Text(
            "More",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
        )
        MoreGroup("Personal") {
            MoreRow(Icons.Default.Home, "$name's apartment", "more_apartment") { viewModel.setSelectedTab(AuraTabs.APARTMENT) }
            MoreRow(Icons.Default.Checkroom, "$name's closet", "more_closet") { viewModel.setSelectedTab(AuraTabs.CLOSET) }
            MoreRow(Icons.Default.Person, "Who $name is", "more_identity") { viewModel.setSelectedTab(AuraTabs.IDENTITY) }
            MoreRow(Icons.Default.Psychology, "Memory", "more_memory") { viewModel.setSelectedTab(AuraTabs.MEMORY) }
        }
        MoreGroup("Workspace") {
            MoreRow(
                Icons.Default.Assignment, "Tasks and approvals", "more_tasks",
                badge = pending.takeIf { it > 0 }
            ) { viewModel.setSelectedTab(AuraTabs.TASKS) }
            MoreRow(Icons.Default.Folder, "Projects", "more_projects") { viewModel.setSelectedTab(AuraTabs.PROJECTS) }
            MoreRow(Icons.Default.Dashboard, "Dashboard", "more_dashboard") { viewModel.setSelectedTab(AuraTabs.DASHBOARD) }
        }
        MoreGroup(null) {
            MoreRow(Icons.Default.Settings, "Settings", "more_settings") { viewModel.setShowSettings(true) }
        }
    }
}

@Composable
private fun MoreGroup(title: String?, content: @Composable () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (title != null) Text(
            title, style = MaterialTheme.typography.labelLarge, color = StarAmber,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
        )
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
            Column { content() }
        }
    }
}

@Composable
private fun MoreRow(icon: ImageVector, label: String, tag: String, badge: Int? = null, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        leadingContent = { Icon(icon, contentDescription = null) },
        trailingContent = badge?.let { count ->
            { Badge(containerColor = StarAmber, contentColor = MaterialTheme.colorScheme.background) { Text("$count") } }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick).testTag(tag)
    )
}
