package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ai.Expression
import com.example.ai.ExpressionStickers
import com.example.data.model.ChatImages
import com.example.data.model.MediaLibrary
import com.example.ui.theme.auraSwitchColors
import com.example.viewmodel.AuraViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A small Starai sticker by a reply, fading in. Draws nothing at all if the file is missing or can't be read,
 * so a deleted sticker never leaves a gap or an error.
 */
@Composable
fun ExpressionSticker(file: String, description: String?, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching { MediaLibrary.find(context, file)?.let { ChatImages.thumbnail(it, 160)?.asImageBitmap() } }.getOrNull()
        }
    }
    val fade = remember(file) { Animatable(0f) }
    val image = bitmap
    LaunchedEffect(file, image != null) { if (image != null) fade.animateTo(1f, tween(durationMillis = 350)) }
    if (image != null) Image(
        image, contentDescription = null, contentScale = ContentScale.Fit,
        modifier = modifier.size(size).alpha(fade.value).semantics { description?.let { contentDescription = it } }
    )
}

/** Settings: the expression stickers switch, and which sticker each expression shows. */
@Composable
fun ExpressionStickersCard(viewModel: AuraViewModel) {
    val enabled by viewModel.expressionStickersEnabled.collectAsState()
    val chosen by viewModel.chosenExpressionStickers.collectAsState()
    val items by viewModel.library.collectAsState()
    val folders by viewModel.libraryFolders.collectAsState()
    val candidates = remember(items, folders) { ExpressionStickers.candidates(items, folders) }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Starai expression stickers", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Now and then, a small sticker by Starai's reply matching its tone: smug, sleepy, flustered, celebrating, " +
                            "sulking or heart hands. It only labels the tone. Never on two replies in a row or on serious topics. " +
                            "Stickers come from your library folder \"${ExpressionStickers.FOLDER}\"; ones labelled alt or " +
                            "\"don't use\" are skipped.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enabled, onCheckedChange = viewModel::setExpressionStickersEnabled,
                    colors = auraSwitchColors(), modifier = Modifier.testTag("expression_stickers_switch")
                )
            }
            if (enabled) {
                Spacer(Modifier.height(8.dp))
                if (candidates.isEmpty()) {
                    Text(
                        "No stickers found yet. Put Starai stickers in a library folder called \"${ExpressionStickers.FOLDER}\", " +
                            "labelled with the expression (e.g. \"smug starai\").",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Expression.entries.forEach { e ->
                    ExpressionRow(
                        e,
                        file = ExpressionStickers.fileFor(e, items, folders, chosen),
                        automatic = ExpressionStickers.match(e, candidates)?.fileName,
                        picked = chosen[e.key],
                        candidates = candidates,
                        onPick = { viewModel.chooseExpressionSticker(e, it) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ExpressionRow(
    expression: Expression,
    file: String?,
    automatic: String?,
    picked: String?,
    candidates: List<com.example.data.model.SavedMediaEntity>,
    onPick: (String?) -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                .clickable(onClickLabel = "Choose sticker") { menu = true }
                .testTag("expression_row_${expression.key}")
        ) {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                if (file != null) MediaThumbnail(file, Modifier.size(40.dp), maxEdge = 160)
            }
            Spacer(Modifier.size(10.dp))
            Column(Modifier.weight(1f)) {
                Text(expression.label, style = MaterialTheme.typography.bodyMedium)
                Text(
                    when {
                        picked == ExpressionStickers.NONE -> "No sticker"
                        file == null -> "No sticker found"
                        picked != null && picked == file -> "Chosen: " + (candidates.firstOrNull { it.fileName == file }?.label ?: "library sticker")
                        else -> "Automatic: " + (candidates.firstOrNull { it.fileName == file }?.label ?: "")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text("Automatic" + (candidates.firstOrNull { it.fileName == automatic }?.let { " (${it.label})" } ?: " (none found)")) },
                onClick = { menu = false; onPick(null) }
            )
            candidates.forEach { c ->
                DropdownMenuItem(
                    text = { Text(c.label.ifBlank { "Unnamed sticker" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { MediaThumbnail(c.fileName, Modifier.size(32.dp), maxEdge = 120) },
                    onClick = { menu = false; onPick(c.fileName) }
                )
            }
            DropdownMenuItem(text = { Text("No sticker") }, onClick = { menu = false; onPick(ExpressionStickers.NONE) })
        }
    }
}
