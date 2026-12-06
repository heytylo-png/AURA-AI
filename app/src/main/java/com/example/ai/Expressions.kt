package com.example.ai

import com.example.data.model.MediaFolderEntity
import com.example.data.model.MediaLibrary
import com.example.data.model.SavedMediaEntity

/**
 * A label for the tone of one of Starai's replies, shown as a small sticker. Only a tone label, never a claim
 * about feelings. [words] are what a library sticker's label must contain to match.
 */
enum class Expression(val key: String, val label: String, val words: String) {
    SMUG("smug", "Smug", "smug"),
    SLEEPY("sleepy", "Sleepy", "sleep"),
    FLUSTERED("flustered", "Flustered", "fluster"),
    CELEBRATING("celebrating", "Celebrating", "celebrat"),
    SULKING("sulking", "Sulking", "sulk"),
    HEART_HANDS("heart_hands", "Heart hands", "heart hands");

    companion object {
        fun of(key: String?): Expression? = entries.firstOrNull { it.key == key?.trim()?.lowercase() }
    }
}

/** The `<<mood:...>>` tag Starai may end a reply with. It is never shown, saved, spoken or sent back. */
object ExpressionTag {
    private val TAG = Regex("""[ \t]*<<\s*mood\s*:\s*([A-Za-z_ ]{0,30}?)\s*>>[ \t]*""", RegexOption.IGNORE_CASE)
    /** The start of a tag still streaming in, at the very end of the text ("<", "<<mo", "<<mood:sm"). */
    private val PARTIAL = Regex("""[ \t]*<(?:<\s*(?:m(?:o(?:o(?:d(?:\s*:\s*[A-Za-z_ ]{0,30})?)?)?)?)?)?$""", RegexOption.IGNORE_CASE)

    data class Parsed(val text: String, val expression: Expression?)

    /** The reply without any tags, and the last known expression it named (unknown ones are dropped). */
    fun parse(text: String): Parsed {
        val named = TAG.findAll(text).mapNotNull { Expression.of(it.groupValues[1].replace(' ', '_')) }.lastOrNull()
        return Parsed(tidy(remove(text)), named)
    }

    /** Removes tags; one between two words leaves a single space so they don't run together. */
    private fun remove(text: String) = TAG.replace(text) { m ->
        val before = text.getOrNull(m.range.first - 1)
        val after = text.getOrNull(m.range.last + 1)
        if (before != null && after != null && !before.isWhitespace() && !after.isWhitespace()) " " else ""
    }

    /** For text still streaming in: removes whole tags and a half-arrived one at the end. */
    fun stripStreaming(text: String): String = PARTIAL.replace(remove(text), "").trimEnd()

    private fun tidy(text: String) = text.replace(Regex("""\n{3,}"""), "\n\n").trim()
}

/** When an expression may be shown at all. The prompt asks for the same; this makes sure. */
object ExpressionRules {
    /**
     * Words that mark a serious or emotional moment: no sticker then. Whole words, except stems ending in "*"
     * ("griev*" matches grieving), so "deadline" or "fired up" don't count.
     */
    private val SERIOUS = listOf(
        "died", "dying", "death", "dead", "funeral", "griev*", "grief", "mourn*", "passed away",
        "suicid*", "self-harm", "self harm", "kill myself", "hurt myself", "end it all", "want to die",
        "depress*", "anxiety", "anxious", "panic*", "crying", "cried", "lonely", "heartbroken", "breakup", "broke up",
        "divorce*", "abuse*", "abusive", "assault*", "trauma*", "cancer", "diagnos*", "hospital*", "emergency", "surgery",
        "miscarriage", "laid off", "got fired", "been fired", "evict*", "condolence*", "crisis"
    ).map { w ->
        val stem = w.endsWith("*")
        Regex("""(?<![\p{L}])""" + Regex.escape(w.removeSuffix("*")) + if (stem) "" else """(?![\p{L}])""", RegexOption.IGNORE_CASE)
    }

    fun serious(text: String): Boolean = SERIOUS.any { it.containsMatchIn(text) }

    /**
     * The expression to keep for a reply, or null: never two replies in a row (the previous reply in the
     * chat had one), and never when the user's message or the reply is serious or emotional.
     */
    fun keep(expression: Expression?, previousReplyExpression: String?, userText: String, replyText: String): Expression? = when {
        expression == null -> null
        previousReplyExpression != null -> null
        serious(userText) || serious(replyText) -> null
        else -> expression
    }
}

/** Which library sticker shows for each expression. */
object ExpressionStickers {
    const val FOLDER = "Starai stickers"
    /** A sticker whose label or description says this is never picked automatically. */
    private val NOT_CANON = Regex(
        """(?<![\p{L}])(alt|alts|alternate|alternative|non[- ]?canon|not canon|off[- ]model|unused|do ?n['’]?t use|do not use|never use)(?![\p{L}])""",
        RegexOption.IGNORE_CASE
    )

    private fun words(s: String) = " " + s.lowercase().replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim() + " "

    /** Pictures in the "Starai stickers" folder (any case) that may be used for an expression. */
    fun candidates(items: List<SavedMediaEntity>, folders: List<MediaFolderEntity>): List<SavedMediaEntity> {
        val folderIds = folders.filter { it.name.trim().equals(FOLDER, ignoreCase = true) }.map { it.id }.toSet()
        return items.filter {
            it.folderId in folderIds && !it.isVideo && MediaLibrary.isValidName(it.fileName) &&
                !NOT_CANON.containsMatchIn(it.label) && !NOT_CANON.containsMatchIn(it.description)
        }
    }

    /** The automatic choice: a candidate whose label has the expression's word; the shortest label, then the oldest. */
    fun match(expression: Expression, candidates: List<SavedMediaEntity>): SavedMediaEntity? {
        val want = " " + expression.words
        return candidates
            .filter { words(it.label).contains(want) }
            .minWithOrNull(compareBy<SavedMediaEntity>({ it.label.length }, { it.createdAt }, { it.id }))
    }

    /** Chosen in Settings: a file name, or [NONE] for no sticker. */
    const val NONE = "-"

    /**
     * The sticker file for [expression]: the user's choice if it is still in the library (or none), otherwise
     * the automatic match. Null when there is nothing to show.
     */
    fun fileFor(
        expression: Expression,
        items: List<SavedMediaEntity>,
        folders: List<MediaFolderEntity>,
        chosen: Map<String, String>
    ): String? {
        when (val pick = chosen[expression.key]) {
            null -> {}
            NONE -> return null
            else -> items.firstOrNull { it.fileName == pick && !it.isVideo }?.let { return it.fileName }
        }
        return match(expression, candidates(items, folders))?.fileName
    }
}
