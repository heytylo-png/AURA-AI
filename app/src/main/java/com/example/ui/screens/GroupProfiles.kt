package com.example.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.ChatImages
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream

internal fun groupColor(name: String) = when (name) {
    "Star" -> Color(0xFFFFD187)
    "Nova" -> Color(0xFFCEB9FF)
    else -> Color(0xFFFFAC8D)
}

internal class Portraits(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("group_faces", Context.MODE_PRIVATE)
    fun read(name: String): Bitmap? {
        val saved = prefs.getString(name, null) ?: return null
        return runCatching {
            val data = Base64.decode(saved, Base64.NO_WRAP)
            BitmapFactory.decodeByteArray(data, 0, data.size)
        }.getOrNull()
    }

    fun write(name: String, bytes: ByteArray?) {
        prefs.edit().putString(name, bytes?.let { Base64.encodeToString(it, Base64.NO_WRAP) }).apply()
    }

    suspend fun crop(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        val bytes = ChatImages.prepare(context, uri).jpeg
        val source = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        try {
            val size = minOf(source.width, source.height)
            val square = Bitmap.createBitmap(source, (source.width - size) / 2, (source.height - size) / 2, size, size)
            val face = Bitmap.createScaledBitmap(square, 192, 192, true)
            val output = ByteArrayOutputStream()
            check(face.compress(Bitmap.CompressFormat.JPEG, 92, output))
            if (face !== square) face.recycle()
            if (square !== source) square.recycle()
            output.toByteArray()
        } finally {
            source.recycle()
        }
    }
}

@Composable
internal fun MemberFace(name: String, size: Int, faces: Map<String, Bitmap?>) {
    val face = faces[name]
    if (face == null && name != "Claude" && name != "Grok") {
        BadgeMark(name == "Star", size)
        return
    }
    Box(Modifier.size(size.dp).clip(CircleShape).background(Color(0xFF55322B))
        .border(1.dp, groupColor(name), CircleShape), contentAlignment = Alignment.Center) {
        if (face == null) Text(if (name == "Grok") "G" else "C", color = groupColor(name), fontSize = (size * .52f).sp)
        else Image(face.asImageBitmap(), null, Modifier.fillMaxSize())
    }
}

@Composable
internal fun GroupFaces(names: List<String>, size: Int, faces: Map<String, Bitmap?>) {
    Row(horizontalArrangement = Arrangement.spacedBy((-size * .24f).dp)) {
        names.forEach { MemberFace(it, size, faces) }
    }
}

@Composable
internal fun ProfileDialog(name: String, thread: GroupThread, portraits: Portraits,
    faces: Map<String, Bitmap?>, pin: String?, change: (Bitmap?) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var note by remember(name) { mutableStateOf((pin ?: thread.note(name)).take(120).trimEnd { it.isHighSurrogate() }) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            failed = false
            try {
                val data = portraits.crop(context, uri)
                ensureActive()
                portraits.write(name, data)
                change(portraits.read(name))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            } finally { busy = false }
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text(name) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MemberFace(name, 56, faces)
                TextButton(enabled = !busy, onClick = { pick.launch("image/*") }) { Text("Choose photo") }
                if (faces[name] != null) TextButton(enabled = !busy, onClick = {
                    portraits.write(name, null)
                    change(null)
                }) { Text("Reset") }
            }
            Text(if (failed) "Couldn’t open this photo." else "Photos update immediately and stay on this phone.", fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(value = note, onValueChange = { if (it.length <= 120) note = it },
                modifier = Modifier.fillMaxWidth().testTag("member_note"), label = { Text("$name’s profile note") },
                supportingText = { Text("${note.length}/120") }, maxLines = 5)
            Text("Standing note. Save additional memories in Group settings. Sent with $name’s replies when there’s room. Other members can see what $name says about it.", fontSize = 13.sp)
            if (pin != null && thread.note(name).isNotEmpty()) Text("Saving replaces the previous note.", fontSize = 13.sp)
            TextButton(onClick = { note = "" }) { Text("Clear note") }
        }
    }, confirmButton = { TextButton(enabled = !busy, onClick = { thread.note(name, note); close() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LineActions(line: RoomLine, members: List<String>, react: (String) -> Unit,
                        reactionsOnly: Boolean = false,
                        reply: () -> Unit, revisit: () -> Unit, pin: (String) -> Unit, close: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(if (line.speaker == "User") "You" else line.speaker) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(line.words, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text("React", modifier = Modifier.padding(top = 10.dp), fontSize = 14.sp)
            FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = 4,
                horizontalArrangement = Arrangement.SpaceEvenly) {
                for (emoji in GroupReactions.picker) {
                    val picked = line.reaction == emoji
                    IconToggleButton(checked = picked, onCheckedChange = { react(if (it) emoji else "") },
                        modifier = Modifier.testTag("react_$emoji")
                            .background(if (picked) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, CircleShape)) {
                        Text(emoji, fontSize = 21.sp)
                    }
                }
            }
            if (line.reaction.isNotEmpty()) TextButton(onClick = { react("") }) { Text("Remove reaction") }
            if (reactionsOnly) return@Column
            TextButton(onClick = reply) { Text("Reply to this message") }
            TextButton(onClick = revisit) { Text(if (line.revisit) "Remove reminder" else "Revisit later") }
            Text("Save as a group memory", fontSize = 14.sp)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                (listOf(GroupRecall.shared) + members).forEach { name -> TextButton(onClick = { pin(name) }) { Text(name) } }
            }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("Close") } })
}
