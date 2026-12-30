package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.voice.GroupSpeech
import com.example.voice.VoiceManager

@Composable
internal fun GroupVoicePanel(voice: VoiceManager, done: () -> Unit) {
    val installed by voice.groupVoices.collectAsState()
    var note by remember { mutableStateOf("") }
    fun exit() { voice.stopSpeaking(); done() }
    BackHandler { exit() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Group voices", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                TextButton(onClick = { exit() }) { Text("Done") }
            }
            Text("Applies to Group Talk and group chat read-aloud. Changes save on this phone.")
            Text(if (installed.isEmpty()) "Using the phone’s speech engine with different pitch and pace."
                else "${installed.size} installed English voices. Auto picks by member. Pitch and pace help separate a small voice set.",
                style = MaterialTheme.typography.bodySmall)
            GroupMembers.all.forEach { name ->
                key(name) {
                    var choice by remember(installed) { mutableStateOf(voice.voiceChoice(name)?.takeIf { it in installed }) }
                    var menu by remember { mutableStateOf(false) }
                    val selected = GroupSpeech.pick(GroupSpeech.profile(name), choice, installed)
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(name, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                                TextButton(onClick = {
                                    voice.stopSpeaking()
                                    val sample = when (name) {
                                        "Star" -> "Star here. Who moved my sketchbook?"
                                        "Nova" -> "It's Nova. Check the shelf by the window."
                                        else -> "Grok here. The toaster looks suspicious."
                                    }
                                    note = if (voice.previewGroupVoice(name, sample)) "" else "Phone speech unavailable. Check Android speech settings."
                                }) { Text("Preview") }
                            }
                            Box {
                                OutlinedButton(onClick = { menu = true }, enabled = installed.isNotEmpty()) {
                                    Text(if (choice == null) "Auto · " + (selected ?: "Phone default") else choice.orEmpty())
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.heightIn(max = 280.dp)) {
                                    (listOf<String?>(null) + installed).forEach { option ->
                                        DropdownMenuItem(text = { Text(option ?: "Auto") }, onClick = {
                                            voice.stopSpeaking()
                                            choice = option
                                            voice.chooseVoice(name, option)
                                            menu = false
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.error)
        }
    }
}
