package com.example.ui.screens

import com.example.ui.theme.auraSwitchColors
import com.example.ui.theme.auraBackground
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Interests
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.viewmodel.AuraViewModel
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: AuraViewModel,
    onBack: () -> Unit
) {
    val currentSettings by viewModel.userSettings.collectAsState()
    val identity by viewModel.identity.collectAsState()

    var userName by remember(currentSettings.userName) { mutableStateOf(currentSettings.userName) }
    var primaryInterest by remember(currentSettings.primaryInterest) { mutableStateOf(currentSettings.primaryInterest) }
    var showSavedBanner by remember { mutableStateOf(false) }

    LaunchedEffect(showSavedBanner) {
        if (showSavedBanner) {
            delay(2500)
            showSavedBanner = false
        }
    }

    val suggestedInterests = listOf(
        "Android & Kotlin",
        "Generative AI & ML",
        "Astrophysics",
        "Creative Writing",
        "Design & Architecture",
        "Productivity & Systems",
        "Philosophy",
        "Fitness & Nutrition"
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Personalization Settings",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Stored locally in Room Database",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("settings_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back to Chat"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .auraBackground()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Explanatory Card
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Adaptive AI Personalization",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Your User Name and Primary Interest are stored locally on device and automatically injected into the system prompt for ${identity.name} (on-device replies, and Claude when you allow personal context).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 18.sp
                        )
                    }
                }
            }

            // User Name Input Card
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "User Name",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "How ${identity.name} should address you in conversations.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = userName,
                        onValueChange = { userName = it },
                        placeholder = { Text("e.g. Alex, Maya, Jordan") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_user_name_input"),
                        shape = RoundedCornerShape(12.dp),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                        )
                    )
                }
            }

            // Primary Interest Input Card
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Interests,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Primary Interest",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "A topic or domain ${identity.name} will use to contextualize explanations, analogies, and suggestions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = primaryInterest,
                        onValueChange = { primaryInterest = it },
                        placeholder = { Text("e.g. Android Development, Astrophysics, Product Design") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_primary_interest_input"),
                        shape = RoundedCornerShape(12.dp),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                        )
                    )

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Quick Suggestions:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        suggestedInterests.forEach { suggestion ->
                            val isSelected = primaryInterest.equals(suggestion, ignoreCase = true)
                            FilterChip(
                                selected = isSelected,
                                onClick = { primaryInterest = suggestion },
                                label = { Text(suggestion, style = MaterialTheme.typography.labelSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            )
                        }
                    }
                }
            }

            // Starai's mascot in the chat header (on the phone only).
            val mascotEnabled by viewModel.mascotEnabled.collectAsState()
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Show Starai in the chat", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "A small Starai at the top of the chat. Her expression follows what happens: thinking while she " +
                                    "replies, proud when you finish a to-do, pleased when you approve a suggestion, asleep late at night.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = mascotEnabled,
                            onCheckedChange = viewModel::setMascotEnabled,
                            colors = auraSwitchColors(),
                            modifier = Modifier.testTag("mascot_switch")
                        )
                    }
                }
            }

            com.example.rig.StarMotionSettingsCard()

            val apartmentRequester = remember { BringIntoViewRequester() }
            Box(Modifier.bringIntoViewRequester(apartmentRequester)) {
                com.example.apartment.ApartmentSettingsCard()
            }

            com.example.ui.components.ExpressionStickersCard(viewModel)

            val interruptions by viewModel.voiceInterruptions.collectAsState()
            val micContext = androidx.compose.ui.platform.LocalContext.current
            val supported = remember(micContext) {
                com.example.voice.LocalInterruptionInput.supported(micContext)
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Voice interruptions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (supported) "Talk and hands-free Talk can listen while Star speaks on screen. " +
                                "English speech is recognized on this device. An interruption can send a normal chat message. " +
                                "Nearby voices can also trigger it. Say “stop” to end playback without sending a message."
                            else "Requires Android 12 or newer, an English phone language and on-device speech recognition. You can still tap to interrupt.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    androidx.compose.material3.Switch(
                        checked = interruptions,
                        onCheckedChange = viewModel::setVoiceInterruptions,
                        enabled = supported || interruptions,
                        colors = auraSwitchColors(),
                        modifier = Modifier.testTag("voice_interruptions_switch")
                    )
                }
            }

            com.example.ui.components.DriveSettingsCard(viewModel)

            // The room menu focuses apartment settings. The classic turntable still focuses Spotify.
            val settingsFocus by viewModel.settingsFocus.collectAsState()
            val spotifyRequester = remember { BringIntoViewRequester() }
            LaunchedEffect(settingsFocus) {
                val target = when (settingsFocus) {
                    AuraViewModel.SETTINGS_APARTMENT -> apartmentRequester
                    AuraViewModel.SETTINGS_SPOTIFY -> spotifyRequester
                    else -> return@LaunchedEffect
                }
                delay(150) // let the cards above it be laid out first
                target.bringIntoView()
                viewModel.clearSettingsFocus()
            }
            Box(
                Modifier
                    .bringIntoViewRequester(spotifyRequester)
                    .testTag("settings_spotify")
            ) {
                com.example.ui.components.SpotifyCard(viewModel)
            }

            com.example.ui.components.BackupCard(viewModel)

            // Due-date reminders: on the phone only; nothing is sent anywhere.
            val remindersEnabled by viewModel.remindersEnabled.collectAsState()
            val reminderHour by viewModel.reminderHour.collectAsState()
            val reminderContext = androidx.compose.ui.platform.LocalContext.current
            var notificationsAllowed by remember { mutableStateOf(com.example.reminders.Reminders.notificationsAllowed(reminderContext)) }
            val notificationPermission = androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
            ) { granted -> notificationsAllowed = granted }
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("To-do reminders", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "One notification on the day a to-do is due. The lock screen shows only that something is due, not the title. Runs on this phone only.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = remindersEnabled,
                            onCheckedChange = { on ->
                                viewModel.setRemindersEnabled(on)
                                if (on && !notificationsAllowed && android.os.Build.VERSION.SDK_INT >= 33) {
                                    notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            colors = auraSwitchColors(),
                            modifier = Modifier.testTag("reminders_switch")
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Remind me at", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(
                            onClick = { viewModel.setReminderHour(reminderHour - 1) },
                            enabled = remindersEnabled && reminderHour > com.example.reminders.ReminderPlan.HOURS.first,
                            modifier = Modifier.testTag("reminder_earlier")
                        ) { Text("\u2212") }
                        Text(
                            com.example.reminders.ReminderPlan.hourLabel(reminderHour),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.testTag("reminder_hour")
                        )
                        TextButton(
                            onClick = { viewModel.setReminderHour(reminderHour + 1) },
                            enabled = remindersEnabled && reminderHour < com.example.reminders.ReminderPlan.HOURS.last,
                            modifier = Modifier.testTag("reminder_later")
                        ) { Text("+") }
                    }
                    val customSound by viewModel.customAlertSound.collectAsState()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Sound", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                if (customSound) "Your video's sound" else "The phone's notification sound. To use a video's sound, open the video and tap Alert sound.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (customSound) {
                            TextButton(onClick = { viewModel.resetAlertSound() }, modifier = Modifier.testTag("reset_alert_sound")) { Text("Use default") }
                        }
                    }
                    if (remindersEnabled && !notificationsAllowed) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Notifications aren't allowed for Aura, so reminders can't show. Allow them in the phone's app settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            // Cloud processing is a separate opt-in. Personal context remains excluded.
            val cloudChatEnabled by viewModel.cloudChatEnabled.collectAsState()
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Cloud AI", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "When enabled, the message you send in a chat is sent to Anthropic's Claude through your private Aura relay, together with that chat's earlier Claude exchanges (so it can follow the conversation) and the assistant's name and personality. Keep this off to use on-device replies only. Unless you turn on sharing below, Aura does not send your memories or profile. It never sends projects, custom directives, core values, or messages that were answered on this phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(if (cloudChatEnabled) "Cloud chat enabled" else "Cloud chat off", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        androidx.compose.material3.Switch(
                            checked = cloudChatEnabled,
                            onCheckedChange = viewModel::setCloudChatEnabled,
                            colors = auraSwitchColors(),
                            modifier = Modifier.testTag("cloud_chat_consent_switch")
                        )
                    }

                    // "Full access for Starai": overrides the sharing switches below and applies her changes
                    // without a card (removals still ask).
                    val fullAccess by viewModel.fullAccess.collectAsState()
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Full access for Starai", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Starai sees everything the switches below would share: your profile and memories, open to-dos, every project, the Notebook and your library. " +
                                    "Her changes (adding, editing, completing, moving, saving) happen straight away without a card. Removing anything still asks you first. " +
                                    "Memories set to Never still stay on this phone. Video audio analysis still requires its separate switch. Turn this off to choose each part with the switches below.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = fullAccess,
                            onCheckedChange = viewModel::setFullAccess,
                            colors = auraSwitchColors(),
                            enabled = cloudChatEnabled,
                            modifier = Modifier.testTag("full_access_switch")
                        )
                    }

                    // Separate consent for personal details.
                    val sharePersonal by viewModel.sharePersonalContext.collectAsState()
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Share personal details with Claude", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Sends your name and main interest, plus only memories set to \"Always sent\" in Memory (up to 12). Memories set to Never stay on this phone. Projects, custom directives and core values are never sent.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = sharePersonal,
                            onCheckedChange = viewModel::setSharePersonalContext,
                            colors = auraSwitchColors(),
                            enabled = cloudChatEnabled,
                            modifier = Modifier.testTag("share_personal_context_switch")
                        )
                    }

                    // Explicit, separate consent for read-only library pixels.
                    val shareLibraryPictures by viewModel.shareLibraryPictures.collectAsState()
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Let Starai view library images", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Claude can request saved pictures, stickers and video stills by name or ID. Only requested pixels and matching labels are shared; nothing is edited, moved or saved.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = shareLibraryPictures,
                            onCheckedChange = viewModel::setShareLibraryPictures,
                            enabled = cloudChatEnabled,
                            colors = auraSwitchColors(),
                            modifier = Modifier.testTag("share_library_pictures_switch")
                        )
                    }

                    val shareLibraryVideos by viewModel.shareLibraryVideos.collectAsState()
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Let Starai analyze library videos", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Requires library image viewing or Full Access. Only requested frames go to Claude, and selected audio (up to 60 seconds per request) goes to the OpenAI listener. The original video stays on this phone. Off by default; uses cloud AI limits.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = shareLibraryVideos,
                            onCheckedChange = viewModel::setShareLibraryVideos,
                            enabled = cloudChatEnabled && (shareLibraryPictures || fullAccess),
                            colors = auraSwitchColors(),
                            modifier = Modifier.testTag("share_library_videos_switch")
                        )
                    }

                    // Claude may suggest changes as approval cards.
                    val claudeProposals by viewModel.claudeProposals.collectAsState()
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Let Claude propose changes", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Claude can suggest saving a memory, creating a project or adding a milestone. Each shows as a card; nothing changes unless you tap Approve.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = claudeProposals,
                            onCheckedChange = viewModel::setClaudeProposals,
                            enabled = cloudChatEnabled,
                            colors = auraSwitchColors(),
                            modifier = Modifier.testTag("claude_proposals_switch")
                        )
                    }

                    // Starai programs: proposals of small programs that run in Aura's sandbox.
                    val programsEnabled by viewModel.programsEnabled.collectAsState()
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Let Starai make programs", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Claude can write small programs (calculators, trackers, games) for you to preview and save. They run on this phone with no internet and no access to your files or Aura's data. Turning this off doesn't remove saved programs.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = programsEnabled,
                            onCheckedChange = viewModel::setProgramsEnabled,
                            enabled = cloudChatEnabled,
                            colors = auraSwitchColors(),
                            modifier = Modifier.testTag("programs_switch")
                        )
                    }

                    val shareTodos by viewModel.shareTodos.collectAsState()
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Share open to-dos with Claude", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Sends the titles and due dates of up to 30 open to-dos so Claude can help you plan. Notes, finished to-dos and projects stay on this phone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = shareTodos,
                            onCheckedChange = viewModel::setShareTodos,
                            enabled = cloudChatEnabled,
                            colors = auraSwitchColors(),
                            modifier = Modifier.testTag("share_todos_switch")
                        )
                    }

                    val webSearch by viewModel.webSearch.collectAsState()
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Let Claude search the web", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Claude may run up to 3 web searches for a reply when it needs current information, and lists the pages it used. " +
                                    "Claude writes the search queries and they go to a search engine, so they can include things from your chat. " +
                                    "Each reply's details show exactly what was searched. Searches cost extra (about 1 cent each).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = webSearch,
                            onCheckedChange = viewModel::setWebSearch,
                            enabled = cloudChatEnabled,
                            colors = auraSwitchColors(),
                            modifier = Modifier.testTag("web_search_switch")
                        )
                    }

                    val linkReading by viewModel.linkReading.collectAsState()
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Let Claude open links you send", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "When your chat has a link, Claude can open that page to read it (up to 3 pages a reply). " +
                                    "Anthropic fetches the page, so the website sees Anthropic, not your phone. Claude can only open links " +
                                    "already in the chat. Each reply's details show which links were opened.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = linkReading,
                            onCheckedChange = viewModel::setLinkReading,
                            enabled = cloudChatEnabled,
                            colors = auraSwitchColors(),
                            modifier = Modifier.testTag("link_reading_switch")
                        )
                    }

                    val mediaGeneration by viewModel.mediaGeneration.collectAsState()
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Let Claude create images and videos", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "When you ask for a picture or a video, Claude writes a description and OpenAI's models make it. " +
                                    "The description goes to OpenAI through your relay. Images are made straight away (a few cents each); " +
                                    "videos only after you confirm, because they cost much more (roughly 10 cents per second). " +
                                    "Needs an OpenAI key on the relay.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = mediaGeneration,
                            onCheckedChange = viewModel::setMediaGeneration,
                            enabled = cloudChatEnabled,
                            colors = auraSwitchColors(),
                            modifier = Modifier.testTag("media_generation_switch")
                        )
                    }

                    val elevenLabsVoice by viewModel.elevenLabsVoice.collectAsState()
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Read replies with ElevenLabs voice", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Sends Claude's reply text (up to 1,500 characters) to ElevenLabs through Aura's relay to read it in your voice. Uses ElevenLabs credits. Replies answered on this phone are never sent: the phone's voice reads those, and anything else when this is off, offline or out of credits.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = elevenLabsVoice,
                            onCheckedChange = viewModel::setElevenLabsVoice,
                            enabled = cloudChatEnabled,
                            colors = auraSwitchColors(),
                            modifier = Modifier.testTag("elevenlabs_voice_switch")
                        )
                    }

                    if (elevenLabsVoice) {
                        val earlyVoice by viewModel.earlyElevenLabs.collectAsState()
                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Start speaking sooner", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    "In Talk and hands-free Talk, send the first sentence to ElevenLabs while the rest is being written. This can use two billable voice requests per reply.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            androidx.compose.material3.Switch(
                                checked = earlyVoice,
                                enabled = cloudChatEnabled,
                                onCheckedChange = viewModel::setEarlyElevenLabs,
                                colors = auraSwitchColors(),
                                modifier = Modifier.testTag("early_elevenlabs_switch")
                            )
                        }
                    }

                    // Quicker, cheaper model for spoken conversation.
                    val quickVoiceModel by viewModel.quickVoiceModel.collectAsState()
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Quicker model when talking", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Spoken conversation (Talk and hands-free Talk) uses Claude Haiku: faster replies, much cheaper. Typed chat, and anything where she writes a program, keeps the main model.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = quickVoiceModel,
                            onCheckedChange = viewModel::setQuickVoiceModel,
                            enabled = cloudChatEnabled,
                            colors = auraSwitchColors(),
                            modifier = Modifier.testTag("quick_voice_model_switch")
                        )
                    }

                    // Today's estimated spending against the relay's daily cap.
                    val spendToday by viewModel.spendToday.collectAsState()
                    androidx.compose.runtime.LaunchedEffect(Unit) { if (viewModel.relayConfigured) viewModel.refreshSpendToday() }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = spendToday ?: "Today's spending: not checked yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).padding(end = 8.dp).testTag("spend_today")
                        )
                        androidx.compose.material3.TextButton(
                            onClick = viewModel::refreshSpendToday,
                            enabled = viewModel.relayConfigured,
                            modifier = Modifier.testTag("spend_today_refresh")
                        ) { Text("Check") }
                    }

                    // Claude relay access ID: the owner adds it to the relay's allowlist once.
                    val relayAccessId by viewModel.relayAccessId.collectAsState()
                    val relayAccessStatus by viewModel.relayAccessStatus.collectAsState()
                    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = if (viewModel.relayConfigured) "Claude relay: set up in this build" else "Claude relay: not set up in this build (no relay address)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    val accessId = relayAccessId
                    if (accessId == null) {
                        androidx.compose.material3.OutlinedButton(
                            onClick = viewModel::requestRelayAccessId,
                            modifier = Modifier.testTag("relay_get_access_id")
                        ) { Text("Get access ID") }
                    } else {
                        Text("Your access ID", style = MaterialTheme.typography.labelMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = accessId,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f).testTag("relay_access_id")
                            )
                            androidx.compose.material3.TextButton(
                                onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(accessId)) }
                            ) { Text("Copy") }
                        }
                        Text(
                            text = "Add it to the AURA_ALLOWED_UIDS secret on GitHub so the relay accepts this phone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    relayAccessStatus?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            // Save Confirmation Banner
            AnimatedVisibility(
                visible = showSavedBanner,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Settings saved to Room Database! AI prompt updated.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Action Buttons
            Button(
                onClick = {
                    viewModel.saveUserSettings(userName, primaryInterest)
                    showSavedBanner = true
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("save_settings_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Save,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Save Settings",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
