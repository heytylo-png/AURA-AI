package com.example.data.model

import org.json.JSONArray
import org.json.JSONObject

/**
 * An improvement Starai suggests for itself, written as a GitHub issue draft.
 *
 * It's only a draft: the user approves or dismisses it on a card, and an approved draft can be
 * copied as Markdown to paste into a new GitHub issue. Nothing is ever sent to GitHub by the app.
 * The same draft always gives the same Markdown (fields in a fixed order, labels deduplicated in
 * the order given).
 */
data class UpgradeDraft(
    val title: String,
    val what: String,
    val why: String,
    val approach: String,
    val acceptanceCriteria: List<String>,
    val labels: List<String>
) {
    /** The issue as Markdown: the title as a heading, then the body. */
    fun markdown(): String = buildString {
        append("# ").append(title).append("\n\n")
        if (labels.isNotEmpty()) {
            append("**Labels:** ").append(labels.joinToString(", ") { "`$it`" }).append("\n\n")
        }
        append(body())
    }

    /** The issue body, without the title (what GitHub's description box expects). */
    fun body(): String = buildString {
        append("## What\n").append(what).append("\n\n")
        append("## Why\n").append(why).append("\n\n")
        append("## Suggested approach\n").append(approach).append("\n\n")
        append("## Acceptance criteria\n")
        acceptanceCriteria.forEach { append("- [ ] ").append(it).append('\n') }
        append('\n').append(FOOTER)
    }

    fun toJson(): String = JSONObject()
        .put("title", title)
        .put("what", what)
        .put("why", why)
        .put("approach", approach)
        .put("acceptanceCriteria", JSONArray(acceptanceCriteria))
        .put("labels", JSONArray(labels))
        .toString()

    /** The result of checking a draft's fields. */
    sealed interface Checked {
        data class Ok(val draft: UpgradeDraft) : Checked
        data class Problem(val reason: String) : Checked
    }

    companion object {
        const val MAX_TITLE = 100
        const val MAX_SECTION = 1500
        const val MAX_APPROACH = 2000
        const val MAX_CRITERIA = 8
        const val MAX_CRITERION = 200
        const val MAX_LABELS = 5
        const val MAX_LABEL = 30
        const val FOOTER = "_Drafted by Starai in Aura. Review it before filing._"
        private val LABEL = Regex("[a-z0-9][a-z0-9 :._/-]*")

        /**
         * Checks a draft's fields (from Claude's tool input, or a stored card) against the limits.
         * Labels are lower-cased, trimmed and deduplicated; ones that aren't plain words are dropped.
         */
        fun check(input: JSONObject): Checked {
            val title = input.optString("title").trim()
            val what = input.optString("what").trim()
            // Claude's tool calls it "reason", like the other proposal tools; stored drafts call it "why".
            val why = input.optString("why").ifBlank { input.optString("reason") }.trim()
            val approach = input.optString("approach").trim()
            val criteria = strings(input.optJSONArray("acceptance_criteria") ?: input.optJSONArray("acceptanceCriteria"))
            val labels = strings(input.optJSONArray("labels"))
                .map { it.lowercase() }
                .filter { it.length <= MAX_LABEL && LABEL.matches(it) }
                .distinct()
                .take(MAX_LABELS)
            return when {
                title.isEmpty() -> Checked.Problem("the upgrade had no title")
                title.length > MAX_TITLE -> Checked.Problem("the upgrade title was over $MAX_TITLE characters")
                what.isEmpty() || why.isEmpty() || approach.isEmpty() -> Checked.Problem("the upgrade was missing what, why or the approach")
                what.length > MAX_SECTION || why.length > MAX_SECTION || approach.length > MAX_APPROACH ->
                    Checked.Problem("a section of the upgrade was too long")
                criteria.isEmpty() -> Checked.Problem("the upgrade had no acceptance criteria")
                criteria.size > MAX_CRITERIA -> Checked.Problem("the upgrade had more than $MAX_CRITERIA acceptance criteria")
                criteria.any { it.length > MAX_CRITERION } -> Checked.Problem("an acceptance criterion was over $MAX_CRITERION characters")
                else -> Checked.Ok(UpgradeDraft(title, what, why, approach, criteria, labels))
            }
        }

        /** The draft stored on a card, or null if it can't be read. */
        fun fromJson(json: String): UpgradeDraft? =
            runCatching { (check(JSONObject(json)) as? Checked.Ok)?.draft }.getOrNull()

        private fun strings(array: JSONArray?): List<String> {
            if (array == null) return emptyList()
            return (0 until array.length()).mapNotNull { i -> array.optString(i).trim().takeIf { it.isNotEmpty() } }
        }
    }
}
