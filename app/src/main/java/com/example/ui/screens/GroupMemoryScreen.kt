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
    var pending by remember { mutableStateOf(thread.suggestions()) }
    var suggest by remember { mutableStateOf(thread.suggestionsEnabled) }
    var review by remember { mutableStateOf<MemoryIdea?>(null) }
    var scope by remember { mutableStateOf(initial) }
    var items by remember(scope) { mutableStateOf(thread.memories(scope)) }
    var editing by remember { mutableStateOf(seed != null) }
    var index by remember { mutableStateOf<Int?>(null) }
    var draft by remember { mutableStateOf(seed.orEmpty()) }
    var humanDraft by remember { mutableStateOf(false) }
    var forget by remember { mutableStateOf<Int?>(null) }
    val gold = Color(0xFFFFD389)
    val muted = Color(0xFFC4BFD1)
    val scroll = key(scope, editing) { rememberScrollState() }
    fun back() {
        if (!editing || seed != null) close() else {
            review = null
            editing = false
        }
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Suggest memories", color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Switch(checked = suggest, modifier = Modifier.testTag("suggest_memories"), onCheckedChange = {
                    thread.suggestionsEnabled = it
                    suggest = it
                    pending = thread.suggestions()
                })
            }
            Text(if (suggest) "New group messages can create local drafts. Only saved drafts enter recall. Turning this off clears drafts."
                else "Suggestions are off. Your saved memories still work.", color = muted, fontSize = 13.sp)
            pending.firstOrNull()?.let { idea ->
                Column(Modifier.fillMaxWidth().background(Color(0xFF302938), RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text("For ${idea.scope}  ·  ${pending.size} pending", color = gold, fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(GroupPerspectives.display(idea.text, thread.nickname), color = Color.White, fontSize = 16.sp)
                    Row {
                        TextButton(onClick = {
                            scope = idea.scope
                            index = null
                            humanDraft = idea.text.startsWith("Human: ")
                            draft = idea.text.removePrefix("Human: ")
                            review = idea
                            editing = true
                        }) { Text("Review", color = gold) }
                        TextButton(onClick = {
                            thread.dismiss(idea)
                            pending = thread.suggestions()
                        }) { Text("Dismiss", color = muted) }
                    }
                }
            }
            Text("Saved memories", color = Color.White, fontWeight = FontWeight.Bold)
        }
        if (!editing || review != null) {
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
            val storedDraft = if (humanDraft) "Human: " + draft.trim() else draft.trim()
            if (humanDraft) Text(thread.nickname.ifBlank { "You" }, color = gold)
            OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth().testTag("memory_text"),
                minLines = 3, maxLines = 7, placeholder = { Text("One detail worth remembering", color = muted) },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                    focusedBorderColor = gold, unfocusedBorderColor = muted, cursorColor = gold))
            val full = index == null && items.size >= GroupRecall.limit
            Text(when {
                full -> "Collection full. Forget an entry in Group memories first."
                storedDraft.length > GroupRecall.length -> "Shorten by ${storedDraft.length - GroupRecall.length} characters to save."
                else -> "${storedDraft.length}/${GroupRecall.length} · Include a topic you’ll mention again."
            }, color = muted, fontSize = 13.sp)
            Button(enabled = !full && draft.isNotBlank() && storedDraft.length <= GroupRecall.length &&
                !draft.trim().last().isHighSurrogate(), onClick = {
                persist(GroupRecall.revise(items, index, storedDraft))
                review?.let {
                    thread.dismiss(it)
                    pending = thread.suggestions()
                }
                back()
            }, colors = ButtonDefaults.buttonColors(containerColor = gold, contentColor = Color.Black)) {
                Text("Save memory")
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${items.size} / ${GroupRecall.limit} saved", Modifier.weight(1f), color = muted)
                Button(enabled = items.size < GroupRecall.limit, onClick = {
                    index = null
                    humanDraft = false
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
                    Text(GroupPerspectives.display(text, thread.nickname), color = Color.White, fontSize = 16.sp)
                    Row {
                        TextButton(onClick = { index = i; humanDraft = text.startsWith("Human: "); draft = text.removePrefix("Human: "); editing = true }) { Text("Edit", color = gold) }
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
