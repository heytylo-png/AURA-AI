package com.example.ui.screens

/** Short, human-readable directions stay part of the normal transcript. No media,
 * extra requests, generated speakers or changes to the turn budget. */
internal enum class StickerMove(val phrase: String) {
    FIVE("high five"), HEART("sends a heart"), PHOTO("takes a selfie"),
    PAT("head pat"), STEAL("steals the beret"), RETURN("returns the beret"),
    CATCH("catches the heart"), JOIN("photobomb")
}

internal data class StickerBeat(
    val move: StickerMove, val sender: String, val partner: String? = null,
    val third: String? = null, val caption: String = ""
) {
    val description: String get() = when (move) {
        StickerMove.FIVE -> if (partner == null) "$sender offers a high five" else "$partner and $sender high five"
        StickerMove.HEART -> "$sender sends a heart"
        StickerMove.PHOTO -> "$sender poses for a photo"
        StickerMove.PAT -> "$sender gives $partner a head pat"
        StickerMove.STEAL -> "$sender takes the beret from $partner"
        StickerMove.RETURN -> "Nova gets the beret back from $partner"
        StickerMove.CATCH -> "$sender catches a heart from $partner"
        StickerMove.JOIN -> if (third == null) "$sender photobombs $partner" else "$sender joins $third and $partner"
    }
}

internal object StickerTurns {
    private val suffix = Regex("""(?i)(?:^|\s)\*([^*\r\n]{1,28})\*$""")
    private val phrases = StickerMove.entries.associateBy { it.phrase } + mapOf(
        "high five back" to StickerMove.FIVE, "takes the beret" to StickerMove.STEAL,
        "joins the photo" to StickerMove.JOIN
    )
    private fun decode(line: RoomLine): Pair<StickerMove, String>? {
        if (line.speaker !in GroupMembers.all) return null
        val text = line.words.trimEnd()
        val match = suffix.find(text.takeLast(32)) ?: return null
        val length = match.groupValues[1].length + 2
        if (text.length > length && !text[text.length - length - 1].isWhitespace()) return null
        val move = phrases[match.groupValues[1].lowercase()] ?: return null
        return move to text.dropLast(length).trimEnd()
    }

    // A gesture after “what about you?” must not mask the turn boundary.
    fun withoutGesture(text: String): String = decode(RoomLine("Star",text))?.second ?: text

    // Pair only adjacent replies. An interrupted, self-directed or malformed
    // gesture stays readable as plain text instead of inventing another turn.
    fun timeline(lines: List<RoomLine>): List<StickerBeat?> {
        val beats = ArrayList<StickerBeat?>(lines.size)
        for ((index, line) in lines.withIndex()) {
            val prior = lines.getOrNull(index - 1)?.takeIf {
                it.speaker in GroupMembers.all && it.speaker != line.speaker
            }
            val prev = if (prior == null) null else beats.lastOrNull()
            val parsed = decode(line)
            if (parsed == null) {
                beats.add(null)
                continue
            }
            val (move, caption) = parsed
            val name = line.speaker
            fun beat(partner: String? = null, third: String? = null) =
                StickerBeat(move, name, partner, third, caption)
            val result = when (move) {
                StickerMove.FIVE -> beat(prev?.takeIf { it.move == move && it.partner == null }?.sender)
                StickerMove.HEART, StickerMove.PHOTO -> beat()
                StickerMove.PAT -> prior?.let { beat(it.speaker) }
                StickerMove.STEAL -> when {
                    name == "Nova" -> null
                    prior?.speaker == "Nova" -> beat("Nova")
                    prev?.move == StickerMove.STEAL && prev.partner == "Nova" -> beat(prev.sender, "Nova")
                    else -> null
                }
                StickerMove.RETURN -> if (name == "Nova" && prev?.move == StickerMove.STEAL)
                    beat(prev.sender, prev.third?.let { prev.partner }) else null
                StickerMove.CATCH -> if (prev?.move == StickerMove.HEART) beat(prev.sender) else null
                StickerMove.JOIN -> when {
                    prev?.move == StickerMove.PHOTO -> beat(prev.sender)
                    prev?.move == StickerMove.JOIN && prev.third == null && prev.partner != name ->
                        beat(prev.sender, prev.partner)
                    else -> null
                }
            }
            beats.add(result)
        }
        return beats
    }

    fun hint(name: String, lines: List<RoomLine>, members: List<String>): String {
        if (name !in members || name !in GroupMembers.all || members.size < 2) return ""
        val last = lines.lastOrNull()?.speaker?.takeIf { it != name && it in members }
        val prev = if (last == null) null else timeline(lines).lastOrNull()
        val choices = buildList {
            when (prev?.move) {
                StickerMove.FIVE -> if (prev.partner == null) add(StickerMove.FIVE)
                StickerMove.HEART -> add(StickerMove.CATCH)
                StickerMove.PHOTO -> add(StickerMove.JOIN)
                StickerMove.JOIN -> if (prev.third == null && prev.partner != name && prev.partner in members)
                    add(StickerMove.JOIN)
                StickerMove.STEAL -> if (name == "Nova") add(StickerMove.RETURN)
                    else if (prev.partner == "Nova" && "Nova" in members) add(StickerMove.STEAL)
                else -> Unit
            }
            if (last == "Nova") add(StickerMove.STEAL)
            if (last != null) add(StickerMove.PAT)
            add(StickerMove.FIVE)
            add(StickerMove.HEART)
            add(StickerMove.PHOTO)
        }.distinct().take(3)
        return "Only when playful, optionally end with one sticker: " +
            choices.joinToString(" or ") {
                // Distinct replies also survive normal duplicate-text filtering.
                when {
                    it == StickerMove.FIVE && prev?.move == it && prev.partner == null -> "*high five back*"
                    it == StickerMove.STEAL && prev?.move == it -> "*takes the beret*"
                    it == StickerMove.JOIN && prev?.move == it -> "*joins the photo*"
                    else -> "*${it.phrase}*"
                }
            } + "\n"
    }
}
