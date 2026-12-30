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

    fun voice(name: String) = when (name) {
        "Star" -> "Dry. Notice visual details and mood. Disagree freely."
        "Nova" -> "Warm. Notice goals and practical next steps."
        else -> "Direct. Question assumptions and weigh tradeoffs."
    }

    private val declarative = Regex("""(?i)^(?:i (?:prefer|love|like|dislike|hate|always|usually|plan to|decided|want to)|i['’]m (?:working on|building|planning|designing)|my (?:favou?rite|goal|project|plan|preference)|our inside joke|let[’']s revisit|we (?:still need to|left off|jokingly call|celebrated|decided|agreed|finished|chose|plan to|need to)|our (?:goal|project|plan|next)|remember (?:that|to))\b""")
    private val opinion = Regex("""(?i)^i (?:prefer|like|dislike|would choose|think|love|hate)\b""")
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
