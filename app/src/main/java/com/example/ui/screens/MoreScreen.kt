package com.example.ui.screens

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
import androidx.compose.material3.HorizontalDivider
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
        MoreRow(Icons.Default.Home, "$name's apartment", "more_apartment") { viewModel.setSelectedTab(AuraTabs.APARTMENT) }
        MoreRow(Icons.Default.Checkroom, "$name's closet", "more_closet") { viewModel.setSelectedTab(AuraTabs.CLOSET) }
        MoreRow(Icons.Default.Person, "Who $name is", "more_identity") { viewModel.setSelectedTab(AuraTabs.IDENTITY) }
        MoreRow(Icons.Default.Psychology, "Memory", "more_memory") { viewModel.setSelectedTab(AuraTabs.MEMORY) }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        MoreRow(
            Icons.Default.Assignment, "Tasks and approvals", "more_tasks",
            badge = pending.takeIf { it > 0 }
        ) { viewModel.setSelectedTab(AuraTabs.TASKS) }
        MoreRow(Icons.Default.Folder, "Projects", "more_projects") { viewModel.setSelectedTab(AuraTabs.PROJECTS) }
        MoreRow(Icons.Default.Dashboard, "Dashboard", "more_dashboard") { viewModel.setSelectedTab(AuraTabs.DASHBOARD) }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        MoreRow(Icons.Default.Settings, "Settings", "more_settings") { viewModel.setShowSettings(true) }
    }
}

@Composable
private fun MoreRow(icon: ImageVector, label: String, tag: String, badge: Int? = null, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        leadingContent = { Icon(icon, contentDescription = null) },
        trailingContent = badge?.let { count ->
            { Badge(containerColor = MaterialTheme.colorScheme.primary) { Text("$count") } }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick).testTag(tag)
    )
}
