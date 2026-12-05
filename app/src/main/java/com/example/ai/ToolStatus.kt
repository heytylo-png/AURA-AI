package com.example.ai

/**
 * What really happened to a tool call Claude made in a reply (an image, a video, saving to the library),
 * written as an "[Aura: ...]" note. It is stored on that reply and sent with it on the next turn, so
 * Claude never has to guess whether something worked. Proposals and programs get theirs from their card
 * (see [CloudHistory.outcomeNote]).
 */
object ToolStatus {
    enum class Status(val word: String) {
        OK("ok"),
        ERROR("error"),
        PENDING_APPROVAL("pending approval"),
        RUNNING("still running"),
        DISMISSED("dismissed")
    }

    /** Longest error reason kept in a note. */
    const val MAX_REASON = 200

    /** The note for [tool] (its tool name, e.g. generate_image) with [status] and what it means. */
    fun note(tool: String, status: Status, detail: String): String =
        "[Aura: your $tool call: ${status.word}; ${detail.trim().trimEnd('.')}.]"

    fun image(sticker: Boolean, status: Status, reason: String? = null): String {
        val what = if (sticker) "sticker" else "image"
        return note(
            MediaRequest.IMAGE_TOOL, status, when (status) {
                Status.OK -> "the $what was made and is shown in the chat"
                Status.ERROR -> "the $what was NOT made (${shortReason(reason)})"
                Status.RUNNING -> "the $what was still being made when the user wrote next; don't say it's ready"
                Status.PENDING_APPROVAL -> "the $what is waiting for the user"
                Status.DISMISSED -> "the $what was not made"
            }
        )
    }

    fun video(status: Status, reason: String? = null): String = note(
        MediaRequest.VIDEO_TOOL, status, when (status) {
            Status.OK -> "the video was made and is shown in the chat"
            Status.ERROR -> "the video was NOT made (${shortReason(reason)})"
            Status.RUNNING -> "the user confirmed it and the video was still being made; don't say it's ready"
            Status.PENDING_APPROVAL -> "nothing is made until the user confirms the video; they haven't yet"
            Status.DISMISSED -> "the user declined the video, so it was not made"
        }
    )

    fun librarySave(label: String, saved: Boolean): String = note(
        LibrarySave.TOOL_NAME,
        if (saved) Status.OK else Status.ERROR,
        if (saved) "the attachments were saved to the library as “${label.take(80)}”"
        else "nothing could be saved to the library"
    )

    /** Claude's media tool call couldn't be read, so nothing was made. */
    fun unreadable(tool: String): String =
        note(tool, Status.ERROR, "Aura couldn't read the request, so nothing was made")

    private fun shortReason(reason: String?): String =
        reason?.replace(Regex("\\s+"), " ")?.trim()?.trimEnd('.')?.take(MAX_REASON)?.ifBlank { null } ?: "no reason given"
}
