package com.example.data.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class MemoryCategory(val displayName: String, val iconName: String) {
    PREFERENCE("Preference", "tune"),
    FACT("Personal Fact", "person"),
    GOAL("Goal & Milestone", "flag"),
    CONTEXT("Work Context", "work"),
    IDENTITY_RULE("Behavior Rule", "psychology")
}

@Entity(
    tableName = "memories",
    indices = [
        Index(value = ["category"]),
        Index(value = ["isActive", "importance"])
    ]
)
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val content: String,
    val category: MemoryCategory,
    val importance: Int = 3, // 1 (low) to 5 (critical)
    val isActive: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val lastAccessedAt: Long = System.currentTimeMillis(),
    /** Where this memory came from; null = saved by a version of Aura before this was recorded. */
    val source: MemorySource? = null,
    /** When the user last edited it; null = never edited. */
    val updatedAt: Long? = null,
    /**
     * Old "Share with Claude" checkbox (database 6-10). Kept in step with [sharing] (true = Always)
     * so nothing is lost; [sharing] is what decides now.
     */
    @ColumnInfo(defaultValue = "0")
    val shareWithCloud: Boolean = false,
    /**
     * When this memory may go to Claude (only with "Share personal details" on). New memories
     * start at When relevant (owner's decision, 2026-12-04); memories from before database 11
     * were migrated from the checkbox: marked = Always, unmarked = Never.
     */
    @ColumnInfo(defaultValue = "'NEVER'")
    val sharing: MemorySharing = MemorySharing.RELEVANT,
    /** When it was last sent to Claude; null = never. */
    val lastSentAt: Long? = null
)

/** Per-memory choice of when it may be sent to Claude (design "Smart memory"). */
enum class MemorySharing(val label: String, val explanation: String) {
    NEVER("Never sent", "Stays on this phone"),
    RELEVANT("When relevant", "Sent only with messages it matches"),
    ALWAYS("Always sent", "Sent with every message to Claude")
}

/** The memory with a new sharing choice; keeps the old checkbox column in step. */
fun MemoryEntity.withSharing(choice: MemorySharing): MemoryEntity =
    copy(sharing = choice, shareWithCloud = choice == MemorySharing.ALWAYS)

/** How a memory got into Aura. Shown on each memory so the user can judge it. */
enum class MemorySource(val label: String) {
    TYPED("Added by you"),
    CHAT_APPROVED("From chat, approved by you")
}

/** Label for a memory's origin, including ones saved before origins were recorded. */
val MemoryEntity.sourceLabel: String
    get() = source?.label ?: "Saved by an older version of Aura"

/**
 * Applies a user's edit. Returns null when the new text is blank (nothing to save).
 * Keeps id, creation time, origin and on/off state; records the edit time.
 */
fun MemoryEntity.edited(content: String, category: MemoryCategory, importance: Int, now: Long): MemoryEntity? {
    val text = content.trim()
    if (text.isEmpty()) return null
    return copy(content = text, category = category, importance = importance.coerceIn(1, 5), updatedAt = now)
}
