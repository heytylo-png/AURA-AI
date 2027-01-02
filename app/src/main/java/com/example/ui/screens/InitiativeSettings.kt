package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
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
internal fun InitiativeSettings(initial: Initiative, used: Int, close: () -> Unit, save: (Initiative) -> Unit) {
    var draft by remember { mutableStateOf(initial) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var denied by remember { mutableStateOf(false) }
    val permission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        denied = !granted
        draft = draft.copy(notifyReply = granted && draft.background)
    }
    val gold = Color(0xFFFFD187)
    val muted = Color(0xFFCBC5DC)
    BackHandler { close() }
    Column(Modifier.fillMaxSize().background(Color(0xFF191820)).verticalScroll(rememberScrollState())
        .padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Initiative", Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 23.sp)
            TextButton(onClick = close) { Text("Cancel", color = muted) }
            Button(onClick = { save(draft) }, modifier = Modifier.testTag("initiative_save"),
                colors = ButtonDefaults.buttonColors(containerColor = gold, contentColor = Color.Black)) { Text("Save") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Let members start a chat", Modifier.weight(1f), fontSize = 17.sp, color = Color.White)
            Switch(checked = draft.enabled, onCheckedChange = { draft = if (it) draft.copy(enabled = true) else draft.copy(enabled = false, background = false, notifyReply = false, awayRequests = 1) },
                modifier = Modifier.testTag("initiative_switch"))
        }
        Text("In chat, scrolling, typing and menus pause the timer. After one exchange, members wait for your next message.",
            color = muted, fontSize = 14.sp)
        Text("Automatic replies can cost money. Recent group text, your group name, relevant memories and any shared event go to the replying member’s provider (Anthropic, OpenAI or xAI).", color = muted, fontSize = 14.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Background Initiative", Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.Bold)
            Switch(checked = draft.background, enabled = draft.enabled, modifier = Modifier.testTag("background_switch"),
                onCheckedChange = { draft = draft.copy(background = it, notifyReply = false, awayRequests = 1); denied = false })
        }
        if (draft.background) {
            Text("After you leave, Android can start one exchange if you posted in the last 24 hours. It may run late. Reopening the app stops it.", color = muted, fontSize = 13.sp)
            Text("Requests per away conversation", color = Color.White, fontWeight = FontWeight.Bold)
            ChoiceRow(listOf(1, 3, 6).filter { it <= draft.cap }, draft.awayTurns, "") {
                draft = draft.copy(awayRequests = it)
            }
            Text("1 keeps a single reply. With 3 or 6, members can talk to each other or pass. Each attempt can cost money, even if no message appears. The daily limit below still applies.",
                color = muted, fontSize = 14.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Notify without message text", Modifier.weight(1f), color = Color.White)
                Switch(checked = draft.notifyReply, onCheckedChange = { on ->
                    denied = false
                    if (on && android.os.Build.VERSION.SDK_INT >= 33 &&
                        context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                        permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    else draft = draft.copy(notifyReply = on)
                })
            }
            if (denied) Text("Notifications are off. Replies can still appear in the chat.", color = muted)
        }
        Text("Idle time", color = Color.White, fontWeight = FontWeight.Bold)
        ChoiceRow(listOf(2, 5, 15), draft.minutes, " min") { draft = draft.copy(minutes = it) }
        Text("Daily requests  ·  $used used", color = Color.White, fontWeight = FontWeight.Bold)
        ChoiceRow(listOf(1, 3, 6), draft.cap, "") { draft = draft.copy(cap = it, awayRequests = minOf(it, draft.awayRequests)) }
        Text("Covers in-chat and background attempts, including failures. Resets at local midnight. Prices vary. No dollar cap.", color = muted, fontSize = 13.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Allow one named reply while open", Modifier.weight(1f), color = Color.White)
            Switch(checked = draft.exchanges, onCheckedChange = { draft = draft.copy(exchanges = it) })
        }
        Text("If the opener addresses another member, they can answer within your reply and daily limits.", color = muted, fontSize = 13.sp)
        Text("Quiet hours  ·  local time", color = Color.White, fontWeight = FontWeight.Bold)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        if (draft.quiet(hour)) {
            Text("Quiet hours are active until " + draft.until.toString().padStart(2, '0') +
                ":00. The idle timer starts after that.", color = gold, fontSize = 14.sp)
        }
        HourRow("From", draft.from) { draft = draft.copy(from = it) }
        HourRow("Until", draft.until) { draft = draft.copy(until = it) }
        Text(if (draft.from == draft.until) "Quiet hours are off." else "Set both hours equal to turn quiet hours off.", color = muted, fontSize = 13.sp)
    }
}

@Composable
private fun ChoiceRow(options: List<Int>, current: Int, suffix: String, choose: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        options.forEach { n ->
            FilterChip(selected = n == current, onClick = { choose(n) }, label = { Text("$n$suffix") },
                colors = FilterChipDefaults.filterChipColors(labelColor = Color.White,
                    selectedContainerColor = Color(0xFFFFD187), selectedLabelColor = Color.Black))
        }
    }
}

@Composable
private fun HourRow(label: String, hour: Int, change: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Color.White)
        TextButton(onClick = { change((hour + 23) % 24) }) { Text("−", color = Color.White, fontSize = 20.sp) }
        Text(hour.toString().padStart(2, '0') + ":00", color = Color.White)
        TextButton(onClick = { change((hour + 1) % 24) }) { Text("+", color = Color.White, fontSize = 20.sp) }
    }
}
