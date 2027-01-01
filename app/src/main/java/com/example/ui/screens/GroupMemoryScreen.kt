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
    var items by remember(scope) { mutableStateOf(thread.journal(scope)) }
    var page by remember(pending) { mutableStateOf(0) }
    var kind by remember { mutableStateOf(JournalKind.suggest(seed.orEmpty())) }
    var query by remember(scope) { mutableStateOf("") }
    var filter by remember(scope) { mutableStateOf<JournalKind?>(null) }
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
    fun persist(next: List<JournalEntry>) {
        thread.saveJournal(scope, next)
        items = next
    }
    BackHandler { back() }
    Column(Modifier.fillMaxSize().background(Color(0xFF16151E)).imePadding().verticalScroll(scroll)
        .padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (editing) "Save for $scope" else "Memory journal", Modifier.weight(1f),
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
            pending.getOrNull(page)?.let { idea ->
                Column(Modifier.fillMaxWidth().background(Color(0xFF302938), RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("For ${idea.scope}  ·  ${page + 1} of ${pending.size}", Modifier.weight(1f), color = gold, fontSize = 14.sp)
                        if (pending.size > 1) TextButton(onClick = { page = (page + 1) % pending.size }) {
                            Text("Next draft", color = gold)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(GroupPerspectives.display(idea.text, thread.nickname), color = Color.White, fontSize = 16.sp)
                    Row {
                        TextButton(onClick = {
                            scope = idea.scope
                            index = null
                            humanDraft = idea.text.startsWith("Human: ")
                            draft = idea.text.removePrefix("Human: ")
                            kind = JournalKind.suggest(draft)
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
        if (!editing && items.isNotEmpty()) {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("journal_search"),
                singleLine = true, placeholder = { Text("Search $scope", color = muted) },
                trailingIcon = if (query.isEmpty()) null else ({ TextButton(onClick = { query = "" }) { Text("Clear", color = gold) } }),
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                    focusedBorderColor = gold, unfocusedBorderColor = muted, cursorColor = gold))
        }
        if (editing || items.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val choices = JournalKind.values().toList()
                val options: List<JournalKind?> = if (editing) choices else listOf(null) + choices
                options.forEach { option ->
                    FilterChip(selected = option == (if (editing) kind else filter),
                        onClick = { if (editing && option != null) kind = option else filter = option },
                        label = { Text(option?.label ?: "All") },
                        colors = FilterChipDefaults.filterChipColors(labelColor = muted,
                            selectedContainerColor = gold, selectedLabelColor = Color.Black))
                }
            }
        }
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
            val valid = !full && draft.isNotBlank() && storedDraft.length <= GroupRecall.length &&
                !draft.trim().last().isHighSurrogate()
            val earlier = if (index == null && kind == JournalKind.PREFERENCE)
                JournalUpdates.related(items, storedDraft) else null
            fun save(previous: JournalEntry?) {
                val now = System.currentTimeMillis()
                persist(if (previous == null) JournalEntry.revise(items, index, storedDraft, kind, now)
                    else JournalUpdates.save(items, storedDraft, now, previous))
                query = ""
                filter = null
                review?.let {
                    thread.dismiss(it)
                    pending = thread.suggestions()
                }
                back()
            }
            if (earlier != null) {
                Column(Modifier.fillMaxWidth().background(Color(0xFF302938), RoundedCornerShape(16.dp)).padding(14.dp)) {
                    Text("Earlier preference", color = gold, fontWeight = FontWeight.Bold)
                    Text(GroupPerspectives.display(earlier.text, thread.nickname), color = Color.White)
                    Text("You can resume the earlier memory anytime.", color = muted, fontSize = 13.sp)
                    Button(enabled = valid, onClick = { save(earlier) },
                        colors = ButtonDefaults.buttonColors(containerColor = gold, contentColor = Color.Black)) {
                        Text("Save and pause earlier")
                    }
                }
            }
            if (kind == JournalKind.JOKE) Text("After two recent mentions, recall cools down unless you bring it up.", color = muted, fontSize = 13.sp)
            Button(enabled = valid, onClick = { save(null) }, colors = ButtonDefaults.buttonColors(containerColor = gold, contentColor = Color.Black)) {
                Text(if (earlier == null) "Save memory" else "Keep both active")
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${items.size} / ${GroupRecall.limit} saved", Modifier.weight(1f), color = muted)
                Button(enabled = items.size < GroupRecall.limit, onClick = {
                    index = null
                    kind = filter ?: JournalKind.NOTE
                    humanDraft = false
                    draft = ""
                    editing = true
                }, colors = ButtonDefaults.buttonColors(containerColor = gold, contentColor = Color.Black)) {
                    Text("Add memory")
                }
            }
            if (items.isEmpty()) Text("Add a detail here or tap a chat bubble to save it. Memories come up when the conversation mentions matching words.",
                color = Color.White, fontSize = 16.sp)
            val visible = items.withIndex().filter { it.value.matches(query, filter, thread.nickname) }
            if (items.isNotEmpty() && visible.isEmpty()) Text("No matching memories.", color = muted)
            visible.forEach { (i, entry) ->
                val text = entry.text
                Column(Modifier.fillMaxWidth().background(Color(0xFF2B2738), RoundedCornerShape(16.dp))
                    .padding(start = 16.dp, top = 14.dp, end = 12.dp)) {
                    val date = if (entry.updated > 0) " · " + java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
                        .format(java.util.Date(entry.updated)) else ""
                    Text(entry.kind.label + date + if (entry.paused) " · Recall paused" else "", color = gold, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(GroupPerspectives.display(text, thread.nickname), color = Color.White, fontSize = 16.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton(onClick = { kind = entry.kind; index = i; humanDraft = text.startsWith("Human: "); draft = text.removePrefix("Human: "); editing = true }) { Text("Edit", color = gold) }
                        TextButton(onClick = {
                            persist(items.toMutableList().apply { set(i, entry.copy(paused = !entry.paused)) })
                        }) { Text(if (entry.paused) "Resume recall" else "Pause recall", color = gold) }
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
                if (items.isEmpty()) { query = ""; filter = null }
                forget = null
            }) { Text("Forget memory") } },
            dismissButton = { TextButton(onClick = { forget = null }) { Text("Cancel") } })
    }
}
