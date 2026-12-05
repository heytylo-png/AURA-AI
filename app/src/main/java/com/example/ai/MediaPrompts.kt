package com.example.ai

/** Extra words for the image model when saved reference pictures go along with a request. */
object MediaPrompts {
    fun referenceNote(names: List<String>, editing: Boolean, descriptions: Map<String, String> = emptyMap()): String {
        val who = names.joinToString(" and ") { "\"$it\"" }
        val described = descriptions.filterValues { it.isNotBlank() }
            .entries.joinToString(" ") { (name, text) -> "\"$name\": $text." }
        return (if (editing) {
            "The first picture is the one to change. The other pictures are references for $who: keep $who looking exactly as in them."
        } else {
            "The attached pictures are references for $who: keep $who looking exactly as in them (face, hair, outfit, colours, art style)."
        }) + (if (described.isEmpty()) "" else " $described")
    }
}
