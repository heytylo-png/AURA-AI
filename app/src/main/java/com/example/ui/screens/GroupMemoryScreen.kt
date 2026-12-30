package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun GroupMemoryScreen(thread: GroupThread, initial: String, seed: String?, close: () -> Unit) {
    var scope by remember { mutableStateOf(initial) }
    var items by remember(scope) { mutableStateOf(thread.memories(scope)) }
    var editing by remember { mutableStateOf(seed != null) }
    var index by remember { mutableStateOf<Int?>(null) }
    var draft by remember { mutableStateOf(seed.orEmpty()) }
    var forget by remember { mutableStateOf<Int?>(null) }
    val gold = Color(0xFFFFD389)
    val muted = Color(0xFFC4BFD1)
    val scroll = key(scope, editing) { rememberScrollState() }
    fun back() {
        if (!editing || seed != null) close() else editing = false
    }
    fun persist(next: List<String>) {
        thread.saveMemories(scope, next)
        items = next
    }
    BackHandler { back() }
    Column(Modifier.fillMaxSize().background(Color(0xFF16151E)).imePadding().verticalScroll(scroll)
        .padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (editing) "Save for $scope" else "Group memories", Modifier.weight(1f),
                color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = { back() }) { Text(if (editing) "Cancel" else "Done", color = gold) }
        }
        if (!editing) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GroupRecall.scopes.forEach { name ->
                    FilterChip(selected = name == scope, onClick = { scope = name }, label = { Text(name) },
                        colors = FilterChipDefaults.filterChipColors(labelColor = muted,
                            selectedContainerColor = gold, selectedLabelColor = Color.Black))
                }
            }
        }
        Text(if (scope == GroupRecall.shared)
            "Matching memories can go to every replying member’s provider, including members added later."
            else "Matching memories go only to $scope’s provider. Others can read what $scope says about them.",
            color = muted, fontSize = 14.sp)
        if (editing) {
            OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth().testTag("memory_text"),
                minLines = 3, maxLines = 7, placeholder = { Text("One detail worth remembering", color = muted) },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                    focusedBorderColor = gold, unfocusedBorderColor = muted, cursorColor = gold))
            val full = index == null && items.size >= GroupRecall.limit
            Text(when {
                full -> "Collection full. Forget an entry in Group memories first."
                draft.length > GroupRecall.length -> "Shorten by ${draft.length - GroupRecall.length} characters to save."
                else -> "${draft.length}/${GroupRecall.length} · Include a topic you’ll mention again."
            }, color = muted, fontSize = 13.sp)
            Button(enabled = !full && draft.isNotBlank() && draft.length <= GroupRecall.length &&
                !draft.trim().last().isHighSurrogate(), onClick = {
                persist(GroupRecall.revise(items, index, draft))
                back()
            }, colors = ButtonDefaults.buttonColors(containerColor = gold, contentColor = Color.Black)) {
                Text("Save memory")
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${items.size} / ${GroupRecall.limit} saved", Modifier.weight(1f), color = muted)
                Button(enabled = items.size < GroupRecall.limit, onClick = {
                    index = null
                    draft = ""
                    editing = true
                }, colors = ButtonDefaults.buttonColors(containerColor = gold, contentColor = Color.Black)) {
                    Text("Add memory")
                }
            }
            if (items.isEmpty()) Text("Add a detail here or tap a chat bubble to save it. Memories come up when the conversation mentions matching words.",
                color = Color.White, fontSize = 16.sp)
            items.forEachIndexed { i, text ->
                Column(Modifier.fillMaxWidth().background(Color(0xFF2B2738), RoundedCornerShape(16.dp))
                    .padding(start = 16.dp, top = 14.dp, end = 12.dp)) {
                    Text(text, color = Color.White, fontSize = 16.sp)
                    Row {
                        TextButton(onClick = { index = i; draft = text; editing = true }) { Text("Edit", color = gold) }
                        TextButton(onClick = { forget = i }) { Text("Forget", color = muted) }
                    }
                }
            }
        }
    }
    forget?.let { i ->
        AlertDialog(onDismissRequest = { forget = null }, title = { Text("Forget this memory?") },
            text = { Text("This removes the saved entry. Original chat messages stay in the thread.") },
            confirmButton = { TextButton(onClick = {
                persist(items.filterIndexed { n, _ -> n != i })
                forget = null
            }) { Text("Forget memory") } },
            dismissButton = { TextButton(onClick = { forget = null }) { Text("Cancel") } })
    }
}
