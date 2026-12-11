package com.example.ai

import androidx.annotation.DrawableRes
import com.example.R

/**
 * Star's outfits for her adult body. She chooses what she wears; the owner can suggest. New outfits are
 * added here as their art is approved (each a full figure in the shared pose; transparent WebP in
 * res/drawable-nodpi). [look] is how she'd describe it, for the prompt.
 */
enum class Outfit(val key: String, val title: String, @DrawableRes val drawable: Int, val look: String) {
    PAINTER_COAT(
        "painter_coat", "Painter coat", R.drawable.starai_outfit_painter_coat,
        "oversized navy chore coat with paint stains and one odd teal button, black turtleneck, red bow, pleated skirt, knee socks, loafers"
    ),
    CARDIGAN(
        "cardigan", "Cozy cardigan", R.drawable.starai_outfit_cardigan,
        "oversized cream cable-knit cardigan with black snowflakes, black turtleneck, red ribbon, gold star pendant, plaid skirt, leg warmers, boots"
    );

    companion object {
        val DEFAULT = PAINTER_COAT
        fun of(key: String?): Outfit? = entries.firstOrNull { it.key == key?.trim()?.lowercase()?.replace(' ', '_') }
    }
}

/** What she's wearing now, and why (in her words). [since] is a local date, e.g. "2026-12-10". */
data class WardrobeState(val outfit: Outfit, val reason: String?, val since: String?)

/**
 * The `<<outfit:KEY|why>>` tag Star may add to a reply when she changes clothes. Like the mood tag it is
 * never shown, saved, spoken or sent back; the app applies the change and keeps the reason.
 */
object OutfitTag {
    const val MAX_REASON = 80
    private val TAG = Regex("""[ \t]*<<\s*outfit\s*:\s*([A-Za-z_ ]{1,30}?)\s*(?:\|\s*([^<>\n]{0,200}?))?\s*>>[ \t]*""", RegexOption.IGNORE_CASE)
    /** The start of an outfit tag still streaming in, at the very end of the text. */
    private val PARTIAL = Regex("""[ \t]*<<\s*o(?:u(?:t(?:f(?:i(?:t(?:\s*:[^<>\n]{0,240})?)?)?)?)?)?$""", RegexOption.IGNORE_CASE)

    data class Choice(val outfit: Outfit, val reason: String?)
    data class Parsed(val text: String, val choice: Choice?)

    /** The reply without outfit tags, and the last known outfit it chose (unknown ones are dropped). */
    fun parse(text: String): Parsed {
        val choice = TAG.findAll(text).mapNotNull { m ->
            Outfit.of(m.groupValues[1])?.let { Choice(it, cleanReason(m.groupValues[2])) }
        }.lastOrNull()
        val stripped = TAG.replace(text) { m ->
            val before = text.getOrNull(m.range.first - 1)
            val after = text.getOrNull(m.range.last + 1)
            if (before != null && after != null && !before.isWhitespace() && !after.isWhitespace()) " " else ""
        }
        return Parsed(stripped.replace(Regex("""\n{3,}"""), "\n\n").trim(), choice)
    }

    /** For text still streaming in: removes whole tags and a half-arrived one at the end. */
    fun stripStreaming(text: String): String = PARTIAL.replace(parse(text).text, "").trimEnd()

    private fun cleanReason(raw: String): String? =
        raw.replace(Regex("\\s+"), " ").trim().trimEnd('.').take(MAX_REASON).ifBlank { null }
}

/** The wardrobe part of Star's prompt. */
object WardrobePrompt {
    fun guide(state: WardrobeState): String = buildString {
        append("Your wardrobe: your adult body wears one of these outfits, and you choose which; the user can suggest, but it's your call. ")
        append("Outfits: ")
        append(Outfit.entries.joinToString("; ") { "${it.key} (${it.look})" })
        append(". You're wearing ${state.outfit.key}")
        state.since?.let { append(" since $it") }
        state.reason?.let { append(" (you said: \"${AuraPrompt.inert(it)}\")") }
        append(". To change, end a reply with <<outfit:KEY|a few words why>>, e.g. <<outfit:cardigan|cold out, cardigan day>>. ")
        append("Change only when it suits you (weather, mood, what you're doing, or a suggestion you like), usually at most once a day. ")
        append("The app hides the tag and shows the change; never mention or explain the tag itself.")
    }
}
