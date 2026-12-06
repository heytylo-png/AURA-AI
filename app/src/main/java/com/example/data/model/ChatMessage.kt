package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class Sender {
    USER,
    AI
}

enum class AiModelUsed(val label: String, val badgeIcon: String) {
    LOCAL("Local Offline Model", "bolt"),
    CLOUD("Claude (Cloud)", "cloud"), // stored by name; label only
    /** No model answered: a notice such as "cloud chat is off" or a cloud error. */
    NONE("Not answered", "info"),
    /** An image or video made by OpenAI's models from Claude's description. */
    MEDIA("Made by OpenAI", "image")
}

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val sender: Sender,
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
    val modelUsed: AiModelUsed? = null,
    val reasoningExplanation: String? = null,
    val associatedProjectId: Long? = null,
    val proposedActionId: Long? = null, // Link to task action if AI proposed one in this turn
    val sessionId: Long = 1L,
    /** Files the user attached, stored on the phone, as names separated by commas (see [Attachments]); null when none. */
    val imageName: String? = null,
    /** Memory ids sent to Claude with the request that produced this reply, comma-separated; null = none. */
    val sentMemoryIds: String? = null,
    /** What happened to the image, video or library save Claude asked for in this reply, as an "[Aura: ...]" note. */
    val toolStatus: String? = null,
    /** The tone label Starai gave this reply ([com.example.ai.Expression] key), shown as a small sticker; null = none. */
    val expression: String? = null
) {
    /**
     * Returns a human-readable timestamp, e.g. "10:45 AM" or "Yesterday, 3:15 PM" or "Oct 24, 10:45 AM".
     */
    fun getFormattedTime(): String {
        return try {
            val messageDate = java.util.Date(timestamp)
            val now = java.util.Calendar.getInstance()
            val msgCal = java.util.Calendar.getInstance().apply { time = messageDate }

            val timeFormat = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
            val formattedTime = timeFormat.format(messageDate)

            val isSameYear = now.get(java.util.Calendar.YEAR) == msgCal.get(java.util.Calendar.YEAR)
            val dayDiff = now.get(java.util.Calendar.DAY_OF_YEAR) - msgCal.get(java.util.Calendar.DAY_OF_YEAR)

            if (isSameYear && dayDiff == 0) {
                formattedTime
            } else if (isSameYear && dayDiff == 1) {
                "Yesterday, $formattedTime"
            } else {
                val dateFormat = java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault())
                dateFormat.format(messageDate)
            }
        } catch (e: Exception) {
            "Just now"
        }
    }
}
