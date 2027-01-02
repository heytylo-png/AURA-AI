package com.example.ui.screens

internal data class MemoryIdea(val scope: String, val text: String)

internal object GroupPerspectives {
    private val interests = mapOf(
        "Star" to "art artwork artist design designs color colors colour palette sketch drawing painting character characters animation animations pose model models visual style music story outfit concept",
        "Nova" to "plan plans planning roadmap project projects milestone milestones deadline schedule progress priority priorities build tasks task release goal goals next finish organize",
        "Grok" to "rules mechanics mechanic gameplay combat balance balancing attack attacks defense damage hitbox hitboxes strategy physics weapon weapons testing bug bugs performance tradeoffs"
    ).mapValues { it.value.split(" ").toSet() }

    fun display(text: String, nickname: String): String =
        if (text.startsWith("Human: ")) nickname.trim().ifBlank { "You" } + text.removePrefix("Human")
        else text

    fun weight(name: String, words: Set<String>) = words.count { it in interests[name].orEmpty() }.coerceAtMost(3)

    // Use the current human turn, not another speaker's joke, to set the register.
    private val serious = Regex("""(?i)\b(serious(?:ly)?|no jokes?|stop joking|worried|scared|upset|stressed|sad|grieving|rough day|bad day|hurt|struggling|overwhelmed|anxious|frustrated)\b""")
    private val critique = Regex("""(?i)\b(critique|be honest|feedback|disagree|pros and cons|what would you change|what do you think|poke holes)\b""")
    private val playful = Regex("""(?i)\b(lol+|lmao+|haha+|kidding|teasing|joking)\b|😂|🤣|👀""")
    private val choice = Regex("""(?i)\b(favou?rites?|prefer|pick one|would you rather|choose one)\b""")

    private val emoji = Regex("""[\x{1F300}-\x{1FAFF}\u2600-\u27BF]""")
    private val noEmoji = Regex("""(?i)\b(no|without|skip|avoid|stop using|don['’]?t use) (?:any )?emojis?\b""")

    fun texting(name: String, lines: List<RoomLine>, optional: Boolean, poll: Boolean): String {
        val human = lines.takeLast(5).lastOrNull { it.speaker == "User" }?.words ?: return ""
        if (serious.containsMatchIn(human)) return ""
        val style = when (name) {
            "Star" -> "Clipped, dry. A flat period works."
            "Nova" -> "Easy contractions, soft punctuation."
            else -> "Loose fragments. Skip the polished punchline."
        }
        val move = when {
            critique.containsMatchIn(human) || poll -> "Own your take. No forced consensus."
            GroupSocial.quickReaction(human) || GroupTurns.brief(human) -> "A few words can be the whole text."
            optional && '?' !in human && GroupRecall.repeatedTopic(lines) ->
                "If the bit is spent, follow one detail elsewhere or pass."
            optional -> "Disagree freely. No need to wrap up."
            playful.containsMatchIn(human) -> "A quick reaction is enough."
            else -> ""
        }
        return (style + " " + move).trimEnd() + "\n"
    }

    fun emojiCue(name: String, lines: List<RoomLine>): String {
        val human = lines.takeLast(5).lastOrNull { it.speaker == "User" }?.words ?: return ""
        if (serious.containsMatchIn(human) || noEmoji.containsMatchIn(human) ||
            lines.takeLast(3).any { it.speaker != "User" && emoji.containsMatchIn(it.words) }) return ""
        if (!playful.containsMatchIn(human) && !emoji.containsMatchIn(human) &&
            !choice.containsMatchIn(human) && !human.contains("disagree", ignoreCase = true)) return ""
        val examples = when (name) {
            "Star" -> "🙄 or 😐"
            "Nova" -> "👀 or 😂"
            else -> "💀 or 🤨"
        }
        return "Use one emoji if it fits, e.g. $examples. One alone reacts to the last text.\n"
    }

    private enum class Tone { PLAIN, SERIOUS, CRITIQUE, CHOICE, PLAYFUL }

    fun voice(name: String, lines: List<RoomLine> = emptyList()): String {
        val human = lines.takeLast(5).lastOrNull { it.speaker == "User" }?.words.orEmpty()
        val register = when {
            serious.containsMatchIn(human) -> Tone.SERIOUS
            critique.containsMatchIn(human) -> Tone.CRITIQUE
            choice.containsMatchIn(human) -> Tone.CHOICE
            playful.containsMatchIn(human) -> Tone.PLAYFUL
            else -> Tone.PLAIN
        }
        return when (name) {
            "Star" -> when (register) {
                Tone.SERIOUS -> "Plain, quietly kind. Skip sarcasm."
                Tone.CRITIQUE -> "Blunt. Point to one concrete detail and why it matters."
                Tone.CHOICE -> "Deadpan. Give your pick with one tiny detail."
                Tone.PLAYFUL -> "Underplay it. A dry aside is plenty."
                else -> "Dry, observant. Short, plain phrasing. Understated warmth."
            }
            "Nova" -> when (register) {
                Tone.SERIOUS -> "Warm. Hear them out. No teasing or unsolicited fixes."
                Tone.CRITIQUE -> "Curious. Gently test an assumption if it seems shaky."
                Tone.CHOICE -> "Warm. Pick for yourself. Share a small reason."
                Tone.PLAYFUL -> "Lightly tease one detail. Let the joke end."
                else -> "Warm, curious. Notice a detail others missed. Advice only if asked."
            }
            else -> when (register) {
                Tone.SERIOUS -> "Direct and considerate. Drop the jokes."
                Tone.CRITIQUE -> "Candid. Give a counterexample only if it changes the answer."
                Tone.CHOICE -> "Decisive. Lead with your pick. No sales pitch."
                Tone.PLAYFUL -> "Quick wit. Try an unexpected angle or just agree."
                else -> "Candid, concise. An odd angle is welcome. No forced debate."
            }
        }
    }

    private val declarative = Regex("""(?i)^(?:i (?:now prefer|no longer like|prefer|love|like|dislike|hate|always|usually|plan to|decided|want to)|i['’]m (?:working on|building|planning|designing)|my (?:favou?rite|goal|project|plan|preference)|our inside joke|let[’']s revisit|we (?:still need to|left off|jokingly call|celebrated|decided|agreed|finished|chose|plan to|need to)|our (?:goal|project|plan|next)|remember (?:that|to))\b""")
    private val opinion = Regex("""(?i)^(?:i (?:now prefer|no longer like|prefer|like|dislike|would choose|think|love|hate)|my favou?rite|i[’']d (?:pick|choose))\b""")
    private val skip = Regex("""(?i)https?://|www\.|@|[0-9]{5}|(?:password|passcode|secret|token|api[ _-]?key|private|address|phone|email|medical|diagnos|bank|credit card|don't remember|don’t remember|do not remember|forget this)""")
    private val word = Regex("""[\p{L}\p{N}]+""")

    // Extract only a short sentence from the newly posted turn. Never infer facts from a quote.
    fun suggest(line: RoomLine, members: List<String>): MemoryIdea? {
        val human = line.speaker == "User"
        if (!human && line.speaker !in members) return null
        val raw = line.words.trim()
        if (skip.containsMatchIn(raw) || raw.startsWith("[") || raw.contains('\n')) return null
        val sentence = raw.split(Regex("""(?<=[.!?])\s+"""), limit = 2).first()
        if (sentence.length < 14 || '?' in sentence || !(if (human) declarative else opinion).containsMatchIn(sentence)) return null
        val text = (if (human) "Human" else line.speaker + "’s view") + ": " + sentence
        if (text.length > GroupRecall.length) return null
        if (!human) return MemoryIdea(line.speaker, text)
        val keys = word.findAll(sentence.lowercase()).map { it.value }.toSet()
        val scores = members.associateWith { weight(it, keys) }
        val best = scores.values.maxOrNull() ?: 0
        val scope = if (best == 0) null else scores.filterValues { it == best }.keys.singleOrNull()
        return MemoryIdea(scope ?: GroupRecall.shared, text)
    }
}
