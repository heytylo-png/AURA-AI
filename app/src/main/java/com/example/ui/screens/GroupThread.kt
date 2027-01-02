package com.example.ui.screens

import android.content.Context
import android.net.Uri
import com.example.data.model.ChatImages
import com.example.data.model.ChatVideos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** Only explicitly posted group messages. Never use a private chat session as a fallback. */
internal class GroupThread(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("group_chat_v1", Context.MODE_PRIVATE)
    fun read(): List<RoomLine> {
        val raw = prefs.getString("messages", null) ?: return emptyList()
        return runCatching {
            val items = JSONArray(raw)
            buildList {
                for (i in 0 until items.length()) {
                    val item = items.getJSONArray(i)
                    val name = item.getString(0)
                    if (name == "User" || name == "Claude" || name in GroupMembers.all) add(RoomLine(
                        name, item.getString(1), item.optString(2), item.optString(3), item.optLong(4, 0L), item.optBoolean(5, false),
                        GroupReactions.decode(item.optJSONArray(6))
                    ))
                }
            }.takeLast(200)
        }.getOrDefault(emptyList())
    }

    fun save(lines: List<RoomLine>) {
        val array = JSONArray()
        lines.takeLast(200).forEach { line ->
            val row = JSONArray().put(line.speaker).put(line.words).put(line.quote)
                .put(line.reaction).put(line.sentAt).put(line.revisit)
            if (line.memberReactions.isNotEmpty()) row.put(GroupReactions.encode(line))
            array.put(row)
        }
        prefs.edit().putString("messages", array.toString()).apply()
    }

    fun readMembers() = GroupMembers.all.filter { it in prefs.getStringSet("members", null).orEmpty() }
        .ifEmpty { GroupMembers.original }
    fun members(names: List<String>) = prefs.edit().putStringSet("members", names.toSet()).apply()
    fun note(who: String) = prefs.getString("note_$who", "").orEmpty()
    fun note(who: String, text: String) = prefs.edit().putString("note_$who", text.trim().take(120)).apply()
    var nickname: String
        get() = prefs.getString("nickname", "").orEmpty()
        set(value) { prefs.edit().putString("nickname", value.trim().take(24)).apply() }

    var shareTiming: Boolean
        get() = prefs.getBoolean("share_timing", false)
        set(value) { prefs.edit().putBoolean("share_timing", value).apply() }

    fun leftAt(time: Long) { prefs.edit().putLong("chat_left", time).apply() }

    fun returnGap(now: Long): String? {
        val left = prefs.getLong("chat_left", 0L)
        prefs.edit().remove("chat_left").apply()
        return GroupTiming.gap(left, now)
    }

    var openFloor: Boolean
        get() = prefs.getBoolean("open_floor", true)
        set(value) { prefs.edit().putBoolean("open_floor", value).apply() }

    var paced: Boolean
        get() = prefs.getBoolean("paced", false)
        set(value) { prefs.edit().putBoolean("paced", value).apply() }

    fun journal(scope: String): List<JournalEntry> {
        require(scope in GroupRecall.scopes)
        val data = JSONArray(prefs.getString("recall_$scope", "[]") ?: "[]")
        val meta = JSONArray(prefs.getString("journal_$scope", "[]") ?: "[]")
        return List(data.length()) { i ->
            val row = meta.optJSONArray(i)
            val kind = JournalKind.values().firstOrNull { it.name == row?.optString(0) }
            JournalEntry(data.getString(i), kind ?: JournalKind.NOTE,
                row?.optLong(1, 0L) ?: 0L, row?.optBoolean(2, false) ?: false)
        }
    }

    fun memories(scope: String) = journal(scope).filterNot { it.paused }.map { it.text }

    fun saveMemories(scope: String, items: List<String>) {
        val previous = journal(scope).associateBy { it.text }
        saveJournal(scope, items.map { previous[it] ?: JournalEntry(it) })
    }

    fun saveJournal(scope: String, items: List<JournalEntry>) {
        require(scope in GroupRecall.scopes && items.size <= GroupRecall.limit)
        val array = JSONArray()
        val meta = JSONArray()
        items.forEach {
            require(it.text.isNotBlank() && it.text.length <= GroupRecall.length)
            array.put(it.text)
            meta.put(JSONArray().put(it.kind.name).put(it.updated).put(it.paused))
        }
        prefs.edit().putString("recall_$scope", array.toString())
            .putString("journal_$scope", meta.toString()).apply()
    }

    var suggestionsEnabled: Boolean
        get() = prefs.getBoolean("suggest_ideas", true)
        set(value) {
            val change = prefs.edit().putBoolean("suggest_ideas", value)
            if (!value) change.remove("pending_ideas")
            change.apply()
        }

    fun suggestions(): List<MemoryIdea> {
        val data = JSONArray(prefs.getString("pending_ideas", "[]") ?: "[]")
        return List(data.length()) { i ->
            val item = data.getJSONArray(i)
            MemoryIdea(item.getString(0), item.getString(1))
        }
    }

    private fun writeIdeas(ideas: List<MemoryIdea>) {
        val data = JSONArray()
        ideas.take(12).forEach { data.put(JSONArray().put(it.scope).put(it.text)) }
        prefs.edit().putString("pending_ideas", data.toString()).apply()
    }

    fun consider(line: RoomLine, members: List<String>) {
        if (!suggestionsEnabled) return
        val idea = GroupPerspectives.suggest(line, members) ?: return
        val old = suggestions()
        if (old.any { it.text.equals(idea.text, true) } ||
            GroupRecall.scopes.any { scope -> journal(scope).any { it.text.equals(idea.text, true) } }) return
        writeIdeas(listOf(idea) + old)
    }

    fun dismiss(idea: MemoryIdea) = writeIdeas(suggestions() - idea)

    fun clear() {

        val edit = prefs.edit().remove("chat_left").remove("pending_ideas").remove("messages").remove("note_Claude")
        GroupMembers.all.forEach { edit.remove("note_$it") }
        GroupRecall.scopes.forEach { edit.remove("recall_$it").remove("journal_$it") }
        edit.apply()
    }
}

internal class ReplyUnavailable(val detail: String) : Exception(detail)

internal object GroupTurns {
    // Isolate only the provider call. Never treat cancellation, storage or permission changes as a skip.
    suspend fun request(block: suspend () -> String): String {
        try {
            return block().ifBlank { throw ReplyUnavailable("Empty reply.") }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (failure: GrokUnavailable) {
            throw failure
        } catch (failure: ReplyUnavailable) {
            throw failure
        } catch (_: java.net.SocketTimeoutException) {
            throw ReplyUnavailable("Request timed out.")
        } catch (_: java.io.IOException) {
            throw ReplyUnavailable("Connection failed.")
        } catch (_: Exception) {
            throw ReplyUnavailable("Couldn’t get a reply.")
        }
    }

    // Only run scheduled turns. Never redirect a direct mention or retry a failed guest.
    suspend fun runRound(plan: List<String>, latest: (() -> String?)? = null, eligible: List<String> = plan, turn: suspend (Int, String) -> Boolean): String {
        val failures = linkedMapOf<String, String>()
        val remaining = plan.toMutableList()
        val heard = mutableSetOf<String>()
        for (index in plan.indices) {
            val reply = if (index > 0) latest?.invoke() else null
            val cue = reply?.let(GroupSocial::cue)
            val name = when {
                cue != null && cue in remaining -> cue
                cue != null && cue in eligible && cue !in heard -> cue
                latest == null -> remaining.first()
                else -> remaining.firstOrNull { it !in heard } ?: break
            }
            if (!remaining.remove(name)) remaining.removeAt(remaining.lastIndex)
            heard.add(name)
            if (name in failures) continue
            try {
                if (turn(index, name)) break
            } catch (failure: GrokUnavailable) {
                if (name != "Grok") throw failure
                failures[name] = failure.message.orEmpty()
            } catch (failure: ReplyUnavailable) {
                failures[name] = failure.detail
            }
        }
        return failures.entries.joinToString(" ") { (name, detail) -> "$name skipped. $detail" }
    }

    private val mention = Regex("""(?<![\w@])@(Starai|Star|Nova|Grok)\b""", RegexOption.IGNORE_CASE)
    fun addressed(text: String) = mention.findAll(text).map {
        GroupMembers.canonical(it.groupValues[1])
    }.distinct().toList()

    fun other(name: String) = if (name == "Star") "Nova" else "Star"

    // Addressing someone aloud is a lead cue. Only an explicit @ makes a solo round.
    private val named = Regex("""^\s*(?:hey\s+)?(starai|star|nova|grok)(?:[,:!?]|\s+(?:can|could|would|do|what|why|how)\b)""", RegexOption.IGNORE_CASE)
    fun lead(text: String): String? = named.find(text)?.groupValues?.get(1)?.let {
        GroupMembers.canonical(it)
    }

    private val closing = Regex("""(?i)^(thanks( a lot)?|thank you|got it|ok(ay)?|lo+l+|lmao+|(?:ha){2,}a*|haha+|yeah? lol|ok(?:ay)? (?:nice|sweet|cool)|sounds good|good ?night|bye|[😂🤣👍😄]+)[.! 😂🤣👍😄]*$""")
    fun brief(text: String) = closing.matches(text.trim())

    fun waitForUser(reply: String, nickname: String = ""): Boolean {
        val end = StickerTurns.withoutGesture(reply).trimEnd()
        if (GroupSocial.cue(end) != null) return false
        if (nickname.isNotBlank() && end.endsWith("?") &&
            Regex("""(?i)(?<!\w)${Regex.escape(nickname)}(?!\w)""").containsMatchIn(end) && lead(end) == null) return true
        return end.endsWith("?") && lead(end) == null && addressed(end).isEmpty() &&
            Regex("""\b(what about you|your turn|how about you|do you want|would you like|what do you think)\b""", RegexOption.IGNORE_CASE).containsMatchIn(end)
    }

    fun plan(text: String, previous: String?, limit: Int, attachment: Boolean,
             members: List<String> = GroupMembers.original, replyingTo: String? = null): List<String> {
        if (Regex("""(?i)(?<![\w@])@claude\b""").containsMatchIn(text)) return emptyList()
        if (members.size < 2 || (attachment && "Star" !in members)) return emptyList()
        val direct = addressed(text)
        if (!members.containsAll(direct)) return emptyList()
        val lead = when {
            attachment -> "Star"
            direct.isNotEmpty() -> direct.first()
            replyingTo in members -> requireNotNull(replyingTo)
            else -> lead(text)?.takeIf { it in members } ?: members[(members.indexOf(previous) + 1) % members.size]
        }
        val order = if (direct.isNotEmpty() && !attachment) direct else {
            val index = members.indexOf(lead)
            (listOf(lead) + direct + members.drop(index) + members.take(index)).distinct()
        }
        val count = if (!attachment && (direct.size == 1 || brief(text))) 1 else limit.coerceIn(1, 4)
        return List(count) { order[it % order.size] }
    }

    fun ideas(last: RoomLine?, members: List<String> = GroupMembers.original): List<String> = when {
        last == null -> listOf("What’s happening in the apartment?", "Who moved the music box?", "Let’s plan something together.")
        last.speaker == "User" -> listOf("What do you think?", "Any other ideas?")
        else -> listOf("@"+(members.firstOrNull { it != last.speaker } ?: members.first())+", what’s your take?", "@"+last.speaker.takeIf { it in members }.orEmpty().ifEmpty { members.first() }+", tell me more.", "How would you work that out?")
    }
}

internal data class GroupMedia(val images: List<ByteArray>, val frames: Int, val note: String)

internal suspend fun prepareGroupMedia(context: Context, uri: Uri, video: Boolean) = withContext(Dispatchers.IO) {
    if (video) {
        val clip = ChatVideos.prepare(context, uri)
        try {
            require(clip.frames.isNotEmpty())
            GroupMedia(clip.frames.map { it.jpeg }, clip.frames.size,
                "Silent video samples in ms: " + clip.frames.joinToString { it.timeMs.toString() } +
                    ". Describe what is visible for the other speakers, who only receive your words.")
        } finally {
            clip.discard()
        }
    } else {
        GroupMedia(listOf(ChatImages.prepare(context, uri).jpeg), 0,
            "Describe the attached picture for the other speakers, who only receive your words.")
    }
}
