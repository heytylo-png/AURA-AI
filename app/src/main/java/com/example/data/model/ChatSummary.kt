package com.example.data.model

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "Summarize this chat": a short, fixed-shape summary of a chat, offered as a draft Notebook entry.
 *
 * The model writes plain text under four headings; the phone parses it, rebuilds it in the fixed template with
 * the chat's title and date, enforces the length caps, and makes an ordinary "Notebook entry" card. Nothing is
 * saved until the user approves that card (and they can edit it first). No relay change is needed.
 */
object ChatSummary {
    /** The user's message that starts a summary. */
    const val REQUEST_TEXT = "Summarize this chat for my Notebook."

    /** The whole body, kept under the length of an entry Starai is shown in full (see CloudNotebook.MAX_BODY). */
    const val MAX_BODY = 600
    const val MAX_CONTEXT = 120
    const val MAX_DECISIONS = 190
    const val MAX_OPEN_QUESTION = 90
    const val MAX_NEXT_STEPS = 108
    private const val MAX_TITLE_IN_HEADER = 30
    private const val MAX_TITLE_IN_ENTRY_TITLE = 60

    /** Newest exchanges that may go with a summary request (the relay takes 40 messages, the request is one). */
    const val MAX_EXCHANGES = 19

    // The automatic offer.
    /** Fewer messages than this and the chat is never offered a summary. */
    const val MIN_MESSAGES_FOR_OFFER = 8
    /** The chat must have been quiet this long before the offer appears. */
    const val IDLE_MS = 10 * 60 * 1000L
    /** Chats quiet for longer than this are not offered one (so opening old chats isn't a string of offers). */
    const val MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000L

    const val HEADING_CONTEXT = "CONTEXT"
    const val HEADING_DECISIONS = "DECISIONS"
    const val HEADING_OPEN_QUESTION = "OPEN QUESTION"
    const val HEADING_NEXT_STEPS = "NEXT STEPS"

    data class Sections(val context: String, val decisions: String, val openQuestion: String, val nextSteps: String)

    /** What the model is told, for a summary request only. */
    fun guide(): String =
        "SUMMARY TASK: the user asked for a summary of THIS chat, to be saved in their Notebook so a later chat can pick up " +
            "where this one left off. Reply with ONLY these four sections, in this order, each heading on its own line, and " +
            "nothing before or after. Plain words, no markdown, no tools. Keep each short, as lines starting with \"- \". " +
            "Write \"None\" when a section has nothing.\n" +
            "$HEADING_CONTEXT (what the chat was about; at most $MAX_CONTEXT characters)\n" +
            "$HEADING_DECISIONS (what was decided; at most $MAX_DECISIONS characters)\n" +
            "$HEADING_OPEN_QUESTION (the one thing still unanswered; at most $MAX_OPEN_QUESTION characters)\n" +
            "$HEADING_NEXT_STEPS (what to do next; at most $MAX_NEXT_STEPS characters)\n" +
            "Only include what is in this chat. Do not say anything was saved: the user approves it first."

    private val HEADING = Regex(
        """^[\s#*_>]*(CONTEXT|DECISIONS?|OPEN\s+QUESTIONS?|NEXT\s+STEPS?)[\s*_]*(?:[:\u2013\u2014-]\s*(.*)|\s*(\(.*\)))?\s*$""",
        RegexOption.IGNORE_CASE
    )

    private fun key(heading: String): String = when {
        heading.startsWith("C", ignoreCase = true) -> HEADING_CONTEXT
        heading.startsWith("D", ignoreCase = true) -> HEADING_DECISIONS
        heading.startsWith("O", ignoreCase = true) -> HEADING_OPEN_QUESTION
        else -> HEADING_NEXT_STEPS
    }

    /** The four sections found in [text] (missing ones are empty), or null when it has fewer than two headings. */
    fun parse(text: String): Sections? {
        val found = linkedMapOf<String, MutableList<String>>()
        var current: MutableList<String>? = null
        for (raw in text.lines()) {
            val m = HEADING.matchEntire(raw)
            if (m != null) {
                // A heading never repeats; a second one is treated as more text under the first.
                current = found.getOrPut(key(m.groupValues[1])) { mutableListOf() }
                // Text after "CONTEXT:" is content; a "(what the chat was about; ...)" echoed from the guide is not.
                val rest = m.groupValues[2].trim()
                if (rest.isNotEmpty()) current.add(rest)
            } else if (current != null) {
                val line = raw.trim()
                if (line.isNotEmpty()) current.add(line)
            }
        }
        if (found.size < 2) return null
        fun section(k: String) = found[k].orEmpty().joinToString("\n") { tidyLine(it) }
        return Sections(section(HEADING_CONTEXT), section(HEADING_DECISIONS), section(HEADING_OPEN_QUESTION), section(HEADING_NEXT_STEPS))
    }

    /** One line: bullets become "- ", markdown emphasis is dropped, spaces collapsed. */
    private fun tidyLine(line: String): String {
        val noEmphasis = line.replace("**", "").replace("__", "").replace("`", "").replace(Regex("""\s+"""), " ").trim()
        val bullet = Regex("""^[-*\u2022]\s*""").find(noEmphasis)
        return if (bullet != null) "- " + noEmphasis.substring(bullet.range.last + 1).trim() else noEmphasis
    }

    private fun isNone(text: String) = text.isBlank() || text.trim().trimStart('-', ' ').trimEnd('.').lowercase() in setOf("none", "n/a", "na", "nothing")

    /** [text] cut to at most [max] characters, at a line or word end where it can, with an ellipsis. */
    fun cap(text: String, max: Int): String {
        val t = text.trim()
        if (t.length <= max) return t
        val room = max - 1
        val cut = t.take(room)
        val at = maxOf(cut.lastIndexOf('\n'), cut.lastIndexOf(' '))
        return (if (at >= room / 2) cut.take(at) else cut).trimEnd(' ', '-', ',', ';', ':', '\n') + "\u2026"
    }

    /** "2026-12-08" in the user's time zone. */
    fun date(millis: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(millis))

    private fun oneLine(s: String) = s.replace(Regex("""\s+"""), " ").trim()

    /** The first line of an entry: which chat and when. */
    fun header(chatTitle: String, dateMillis: Long): String =
        "Chat \u201c${cap(oneLine(chatTitle).ifEmpty { "Chat" }, MAX_TITLE_IN_HEADER)}\u201d \u00b7 ${date(dateMillis)}"

    /** The entry's title, e.g. "Chat summary: Trip plans (2026-12-08)". */
    fun entryTitle(chatTitle: String, dateMillis: Long): String =
        "Chat summary: ${cap(oneLine(chatTitle).ifEmpty { "Chat" }, MAX_TITLE_IN_ENTRY_TITLE)} (${date(dateMillis)})"

    /** The body in the fixed template, every section capped, the whole at most [MAX_BODY] characters. */
    fun body(sections: Sections, chatTitle: String, dateMillis: Long): String {
        fun part(heading: String, text: String, max: Int) = "$heading\n" + (if (isNone(text)) "None" else cap(text, max))
        return listOf(
            header(chatTitle, dateMillis),
            part(HEADING_CONTEXT, sections.context, MAX_CONTEXT),
            part(HEADING_DECISIONS, sections.decisions, MAX_DECISIONS),
            part(HEADING_OPEN_QUESTION, sections.openQuestion, MAX_OPEN_QUESTION),
            part(HEADING_NEXT_STEPS, sections.nextSteps, MAX_NEXT_STEPS)
        ).joinToString("\n\n").take(MAX_BODY)
    }

    /**
     * The draft "Notebook entry" card for a reply, or null when the reply isn't a summary in the template.
     * It is an ordinary ADD_NOTEBOOK_ENTRY proposal: the user can edit its title, text and open question, and
     * nothing reaches the Notebook until they approve it.
     */
    fun draft(reply: String, chatTitle: String, dateMillis: Long, now: Long = System.currentTimeMillis()): TaskActionEntity? {
        val sections = parse(reply) ?: return null
        if (listOf(sections.context, sections.decisions, sections.openQuestion, sections.nextSteps).all { isNone(it) }) return null
        val body = body(sections, chatTitle, dateMillis)
        val title = entryTitle(chatTitle, dateMillis)
        val question = if (isNone(sections.openQuestion)) "" else oneLine(cap(sections.openQuestion, MAX_OPEN_QUESTION).trimStart('-', ' '))
        return TaskActionEntity(
            title = "Add notebook entry",
            description = title,
            actionType = ActionType.ADD_NOTEBOOK_ENTRY,
            reasoning = "A summary of this chat, so Starai can pick up where it left off. Read it, edit it if you like, then approve.",
            payloadJson = JSONObject().put("title", title).put("body", body).put("openQuestion", question).toString(),
            status = ActionStatus.PROPOSED,
            createdAt = now
        )
    }

    /**
     * Whether to offer a summary of this chat in the chat itself (a small notice with "Summarize" and "Not now").
     * Needs: the offer switched on, the chat not already handled, at least [MIN_MESSAGES_FOR_OFFER] real messages
     * with a Claude reply among them, and the last message between [IDLE_MS] and [MAX_AGE_MS] old.
     * Returning to a chat later counts as the chat having gone quiet.
     */
    fun shouldOffer(messages: List<ChatMessageEntity>, now: Long, handled: Boolean, enabled: Boolean, generating: Boolean = false): Boolean {
        if (!enabled || handled || generating) return false
        val real = messages.filter { it.sender == Sender.USER || it.modelUsed != AiModelUsed.NONE }
        if (real.size < MIN_MESSAGES_FOR_OFFER) return false
        if (real.none { it.sender == Sender.AI && it.modelUsed == AiModelUsed.CLOUD }) return false
        val quietFor = now - real.maxOf { it.timestamp }
        return quietFor in IDLE_MS..MAX_AGE_MS
    }
}
