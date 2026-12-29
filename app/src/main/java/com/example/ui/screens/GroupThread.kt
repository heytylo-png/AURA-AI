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
                    if (name in listOf("User", "Star", "Nova")) add(RoomLine(name, item.getString(1)))
                }
            }.takeLast(200)
        }.getOrDefault(emptyList())
    }

    fun save(lines: List<RoomLine>) {
        val array = JSONArray()
        lines.takeLast(200).forEach { array.put(JSONArray().put(it.speaker).put(it.words)) }
        prefs.edit().putString("messages", array.toString()).apply()
    }

    fun clear() = prefs.edit().remove("messages").apply()
}

internal object GroupTurns {
    private val mention = Regex("""(?<![\w@])@(Starai|Star|Nova)\b""", RegexOption.IGNORE_CASE)
    fun addressed(text: String) = mention.findAll(text).map {
        if (it.groupValues[1].equals("Nova", true)) "Nova" else "Star"
    }.distinct().toList()

    fun other(name: String) = if (name == "Star") "Nova" else "Star"

    // Addressing someone aloud is a lead cue. Only an explicit @ makes a solo round.
    private val named = Regex("""^\s*(?:hey\s+)?(starai|star|nova)(?:[,:!?]|\s+(?:can|could|would|do|what|why|how)\b)""", RegexOption.IGNORE_CASE)
    fun lead(text: String): String? = named.find(text)?.groupValues?.get(1)?.let {
        if (it.equals("Nova", true)) "Nova" else "Star"
    }

    fun waitForUser(reply: String): Boolean {
        val end = reply.trimEnd()
        return end.endsWith("?") && lead(end) == null && addressed(end).isEmpty() &&
            Regex("""\b(what about you|your turn|how about you|do you want|would you like|what do you think)\b""", RegexOption.IGNORE_CASE).containsMatchIn(end)
    }

    fun plan(text: String, previous: String?, limit: Int, attachment: Boolean): List<String> {
        val direct = addressed(text)
        val lead = when {
            attachment -> "Star"
            direct.isNotEmpty() -> direct.first()
            else -> lead(text) ?: other(previous ?: "Nova")
        }
        val count = if (!attachment && direct.size == 1) 1 else limit.coerceIn(1, 4)
        return List(count) { if (it % 2 == 0) lead else other(lead) }
    }

    fun ideas(last: RoomLine?): List<String> = when {
        last == null -> listOf("What’s happening in the apartment?", "Who moved the music box?", "Let’s plan something together.")
        last.speaker == "User" -> listOf("What do you both think?", "Any other ideas?")
        else -> listOf("@"+other(last.speaker)+", what’s your take?", "@"+last.speaker+", tell me more.", "How would you two work that out?")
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
                    ". Describe what is visible for Nova, who only receives your words.")
        } finally {
            clip.discard()
        }
    } else {
        GroupMedia(listOf(ChatImages.prepare(context, uri).jpeg), 0,
            "Describe the attached picture for Nova, who only receives your words.")
    }
}
