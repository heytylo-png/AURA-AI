package com.example.ui

import com.example.ui.theme.StarAmber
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
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Badge
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.dp
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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

    // Back: closes Settings; from a screen opened via More, returns to More; otherwise returns to Star.
    BackHandler(enabled = showSettings || AuraTabs.backFrom(selectedTab) != null) {
        if (showSettings) {
            viewModel.setShowSettings(false)
        } else {
            AuraTabs.backFrom(selectedTab)?.let(viewModel::setSelectedTab)
        }
    }

    val driving by viewModel.driveMode.collectAsState()
    if (driving) {
        com.example.ui.screens.HandsFreeTalkScreen(viewModel)
        return
    }
    val driveSummary by viewModel.driveSummary.collectAsState()
    driveSummary?.let { summary ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = viewModel::clearDriveSummary,
            title = { Text("Talk ended") },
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

    val immersiveRoom = remember(selectedTab) { mutableStateOf(false) }
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (!immersiveRoom.value) NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .coverWithKeyboard()
                    .navigationBarsPadding()
                    .testTag("bottom_nav_bar")
            ) {
                val tabColors = NavigationBarItemDefaults.colors(
                    selectedIconColor = StarAmber,
                    selectedTextColor = StarAmber,
                    indicatorColor = StarAmber.copy(alpha = 0.12f)
                )
                // Star: her home, the first screen.
                NavigationBarItem(
                    colors = tabColors,
                    selected = selectedTab == AuraTabs.STAR,
                    onClick = { viewModel.setSelectedTab(AuraTabs.STAR) },
                    icon = { Icon(Icons.Default.Star, contentDescription = "Star") },
                    label = { Text("Star") },
                    modifier = Modifier.testTag("nav_tab_star")
                )

                NavigationBarItem(
                    colors = tabColors,
                    selected = selectedTab == AuraTabs.CHAT,
                    onClick = { viewModel.setSelectedTab(AuraTabs.CHAT) },
                    icon = { Icon(Icons.Default.Chat, contentDescription = "Chat") },
                    label = { Text("Chat") },
                    modifier = Modifier.testTag("nav_tab_chat")
                )

                // More: projects, tasks, memory, identity, apartment, dashboard, settings.
                NavigationBarItem(
                    colors = tabColors,
                    selected = AuraTabs.moreSelected(selectedTab),
                    onClick = { viewModel.setSelectedTab(AuraTabs.MORE) },
                    icon = {
                        Box {
                            Icon(Icons.Default.MoreHoriz, contentDescription = "More")
                            if (pendingApprovals > 0) {
                                Badge(
                                    modifier = Modifier.align(androidx.compose.ui.Alignment.TopStart)
                                        .offset(x = 25.dp, y = (-4).dp),
                                    containerColor = StarAmber,
                                    contentColor = MaterialTheme.colorScheme.background
                                ) { Text(if (pendingApprovals > 99) "99+" else "$pendingApprovals") }
                            }
                        }
                    },
                    label = { Text("More") },
                    modifier = Modifier.testTag("nav_tab_more")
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
                .tabArrival(if (selectedTab == AuraTabs.CHAT) AuraTabs.STAR else selectedTab)
                .then(if (selectedTab == AuraTabs.CHAT) Modifier.imePadding() else Modifier)
        ) {
            when (selectedTab) {
                AuraTabs.STAR, AuraTabs.CHAT -> com.example.ui.screens.StarHomeScreen(
                    viewModel = viewModel,
                    chatOpen = selectedTab == AuraTabs.CHAT
                )
                AuraTabs.DASHBOARD -> DashboardScreen(
                    viewModel = viewModel,
                    onNavigateToChat = { viewModel.setSelectedTab(AuraTabs.CHAT) },
                    onNavigateToProjects = { viewModel.setSelectedTab(AuraTabs.PROJECTS) },
                    onNavigateToTasks = { viewModel.setSelectedTab(AuraTabs.TASKS) },
                    onNavigateToMemory = { viewModel.setSelectedTab(AuraTabs.MEMORY) },
                    onNavigateToIdentity = { viewModel.setSelectedTab(AuraTabs.IDENTITY) },
                    onNavigateToApartment = { viewModel.setSelectedTab(AuraTabs.APARTMENT) }
                )
                AuraTabs.MORE -> com.example.ui.screens.MoreScreen(viewModel = viewModel)
                AuraTabs.CLOSET -> com.example.ui.screens.ClosetScreen(viewModel = viewModel)
                2 -> ProjectsScreen(
                    viewModel = viewModel,
                    onNavigateToChat = { viewModel.setSelectedTab(1) }
                )
                3 -> TasksScreen(viewModel = viewModel)
                4 -> MemoryTab(viewModel = viewModel)
                5 -> IdentityScreen(viewModel = viewModel)
                // Starai's apartment, opened from More or its Dashboard card (no bottom-bar button).
                AuraTabs.APARTMENT -> com.example.apartment.Starpartment(
                    viewModel = viewModel,
                    onImmersiveChange = { immersiveRoom.value = it }
                )
            }
        }
    }
}
