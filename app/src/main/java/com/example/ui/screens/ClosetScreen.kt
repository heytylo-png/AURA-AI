package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ai.Outfit
import com.example.ui.theme.auraBackground
import com.example.viewmodel.AuraViewModel

/**
 * Star's closet: every outfit she owns, what she's wearing and why. She chooses; Suggest only puts the
 * idea in the chat box, and sending it is up to the user.
 */
@Composable
fun ClosetScreen(viewModel: AuraViewModel) {
    val wardrobe by viewModel.wardrobe.collectAsState()
    val identity by viewModel.identity.collectAsState()
    val name = identity.name.ifBlank { "Starai" }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .auraBackground()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("closet_screen")
    ) {
        Text("$name's closet", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(
            "She picks what she wears. Suggest puts the idea in your chat box; whether she takes it is up to her.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))

        // What she's wearing now.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(wardrobe.outfit.drawable),
                contentDescription = "$name wearing the ${wardrobe.outfit.title.lowercase()}",
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(width = 120.dp, height = 300.dp).testTag("closet_current")
            )
            Spacer(Modifier.width(16.dp))
            Column {
                Text("Wearing", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(wardrobe.outfit.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                wardrobe.since?.let {
                    Text("since $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = wardrobe.reason?.let { "“$it”" } ?: "She hasn't said why yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    fontStyle = FontStyle.Italic,
                    modifier = Modifier.testTag("closet_reason")
                )
            }
        }

        Spacer(Modifier.height(24.dp))
        Text("All outfits (${Outfit.entries.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Outfit.entries.forEach { outfit ->
            val wearing = outfit == wardrobe.outfit
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                    .padding(12.dp)
                    .testTag("closet_outfit_${outfit.key}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Image(
                    painter = painterResource(outfit.drawable),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(width = 56.dp, height = 140.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(outfit.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(outfit.look, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (wearing) {
                    Text("Wearing", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                } else {
                    OutlinedButton(
                        onClick = { viewModel.suggestOutfit(outfit) },
                        modifier = Modifier.testTag("closet_suggest_${outfit.key}")
                    ) { Text("Suggest") }
                }
            }
        }
    }
}
