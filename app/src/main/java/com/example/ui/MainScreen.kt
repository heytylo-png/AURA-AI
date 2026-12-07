package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assignment
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.IdentityScreen
import com.example.ui.screens.MemoryScreen
import com.example.ui.screens.MemoryTab
import com.example.ui.screens.ProjectsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TasksScreen
import com.example.viewmodel.AuraViewModel

@Composable
fun MainScreen(viewModel: AuraViewModel) {
    // Pictures and videos opened anywhere in the app get the same Save, Share and Library actions.
    androidx.compose.runtime.CompositionLocalProvider(
        com.example.ui.components.LocalMediaViewerActions provides com.example.ui.components.rememberAuraMediaActions(viewModel)
    ) {
        MainScreenContent(viewModel)
    }
}

@Composable
private fun MainScreenContent(viewModel: AuraViewModel) {
    val selectedTab by viewModel.selectedTab.collectAsState()
    val pendingApprovals by viewModel.pendingApprovalCount.collectAsState()
    val allMemories by viewModel.allMemories.collectAsState()
    val showSettings by viewModel.showSettings.collectAsState()
    val isKeyboardVisible = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(LocalDensity.current) > 0

    // BackHandler: If settings is open, close it; otherwise if on secondary tab, back returns to Dashboard
    BackHandler(enabled = showSettings || selectedTab != 0) {
        if (showSettings) {
            viewModel.setShowSettings(false)
        } else {
            viewModel.setSelectedTab(0)
        }
    }

    val driving by viewModel.driveMode.collectAsState()
    if (driving) {
        com.example.ui.screens.DriveScreen(viewModel)
        return
    }
    val driveSummary by viewModel.driveSummary.collectAsState()
    driveSummary?.let { summary ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = viewModel::clearDriveSummary,
            title = { Text("Drive ended") },
            text = { Text(summary) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    viewModel.clearDriveSummary()
                    viewModel.setShowSettings(false)
                    viewModel.setSelectedTab(3)
                }) { Text("Review") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = viewModel::clearDriveSummary) { Text("Later") }
            }
        )
    }

    if (showSettings) {
        SettingsScreen(
            viewModel = viewModel,
            onBack = { viewModel.setShowSettings(false) }
        )
        return
    }

    // A modal screen keeps the originating Dashboard or Chat (including an unsent draft) mounted.
    var apartmentOpen by androidx.compose.runtime.saveable.rememberSaveable {
        androidx.compose.runtime.mutableStateOf(false)
    }
    if (apartmentOpen) {
        com.example.ui.apartment.ApartmentScreen(
            onClose = { apartmentOpen = false },
            onOpenFeature = { zone ->
                apartmentOpen = false
                when (zone) {
                    "bookshelf" -> viewModel.setSelectedTab(4)
                    "corkboard" -> viewModel.setSelectedTab(3)
                    "couch", "easel" -> viewModel.setSelectedTab(1)
                    "workstation" -> viewModel.setSelectedTab(2)
                    "turntable" -> viewModel.setShowSettings(true)
                }
            }
        )
    }
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (!isKeyboardVisible) NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .navigationBarsPadding()
                    .testTag("bottom_nav_bar")
            ) {
                // Tab 0: Dashboard (Primary Home)
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { viewModel.setSelectedTab(0) },
                    icon = { Icon(Icons.Default.Dashboard, contentDescription = "Dashboard") },
                    label = { Text("Dashboard") },
                    modifier = Modifier.testTag("nav_tab_dashboard")
                )

                // Tab 1: Chat
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { viewModel.setSelectedTab(1) },
                    icon = { Icon(Icons.Default.Chat, contentDescription = "Chat") },
                    label = { Text("Chat") },
                    modifier = Modifier.testTag("nav_tab_chat")
                )

                // Tab 2: Projects
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { viewModel.setSelectedTab(2) },
                    icon = { Icon(Icons.Default.Folder, contentDescription = "Projects") },
                    label = { Text("Projects") },
                    modifier = Modifier.testTag("nav_tab_projects")
                )

                // Tab 3: Tasks & Approvals
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { viewModel.setSelectedTab(3) },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (pendingApprovals > 0) {
                                    Badge(
                                        containerColor = MaterialTheme.colorScheme.primary
                                    ) {
                                        Text("$pendingApprovals")
                                    }
                                }
                            }
                        ) {
                            Icon(Icons.Default.Assignment, contentDescription = "Tasks")
                        }
                    },
                    label = { Text("Tasks") },
                    modifier = Modifier.testTag("nav_tab_tasks")
                )

                // Tab 4: Memory
                NavigationBarItem(
                    selected = selectedTab == 4,
                    onClick = { viewModel.setSelectedTab(4) },
                    icon = {
                        // No count badge: badges mean "needs attention", and memories don't.
                        Icon(Icons.Default.Psychology, contentDescription = "Memory")
                    },
                    label = { Text("Memory") },
                    modifier = Modifier.testTag("nav_tab_memory")
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                // contentWindowInsets = safeDrawing already includes the keyboard, so innerPadding
                // can contain the IME height. Mark it consumed so imePadding() adds only what is left;
                // without this the keyboard height is applied twice.
                .consumeWindowInsets(innerPadding)
                .then(if (selectedTab == 1) Modifier.imePadding() else Modifier)
        ) {
            when (selectedTab) {
                0 -> DashboardScreen(
                    viewModel = viewModel,
                    onNavigateToChat = { viewModel.setSelectedTab(1) },
                    onNavigateToProjects = { viewModel.setSelectedTab(2) },
                    onNavigateToTasks = { viewModel.setSelectedTab(3) },
                    onNavigateToMemory = { viewModel.setSelectedTab(4) },
                    onNavigateToIdentity = { viewModel.setSelectedTab(5) },
                    onOpenApartment = { apartmentOpen = true }
                )
                1 -> ChatScreen(viewModel = viewModel, onOpenApartment = { apartmentOpen = true })
                2 -> ProjectsScreen(
                    viewModel = viewModel,
                    onNavigateToChat = { viewModel.setSelectedTab(1) }
                )
                3 -> TasksScreen(viewModel = viewModel)
                4 -> MemoryTab(viewModel = viewModel)
                5 -> IdentityScreen(viewModel = viewModel)
            }
        }
    }
}
