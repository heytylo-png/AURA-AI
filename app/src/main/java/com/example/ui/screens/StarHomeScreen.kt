package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.components.StaraiMascot
import com.example.ui.components.StaraiMood
import com.example.ui.theme.auraBackground
import com.example.viewmodel.AuraViewModel

/**
 * Star's home: the first thing the app shows. Her chibi body, her name, and two ways to reach her:
 * Talk (opens chat with the mic on) and Type (opens chat). Everything else lives under More.
 *
 * Her body shows her current mood (thinking while she writes, a reaction for a few seconds, asleep
 * late at night). Tapping her gets a small reaction.
 */
@Composable
fun StarHomeScreen(viewModel: AuraViewModel) {
    val identity by viewModel.identity.collectAsState()
    val mood by viewModel.staraiMood.collectAsState()
    val mascotOn by viewModel.mascotEnabled.collectAsState()
    val name = identity.name.ifBlank { "Starai" }
    val shown = if (mascotOn) mood else StaraiMood.CONTENT

    Box(
        modifier = Modifier
            .fillMaxSize()
            .auraBackground()
            .testTag("star_home"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            StaraiMascot(
                mood = shown,
                size = 240.dp,
                modifier = Modifier
                    .testTag("star_home_body")
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClickLabel = "Poke $name"
                    ) { if (mascotOn) viewModel.reactMascot(StaraiMood.SMUG) }
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = name,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(Modifier.height(32.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = viewModel::talkFromHome,
                    modifier = Modifier.height(52.dp).testTag("star_home_talk")
                ) {
                    Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Talk")
                }
                OutlinedButton(
                    onClick = { viewModel.setSelectedTab(com.example.ui.AuraTabs.CHAT) },
                    modifier = Modifier.height(52.dp).testTag("star_home_type")
                ) {
                    Icon(Icons.Default.Chat, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Type")
                }
            }
        }
    }
}
