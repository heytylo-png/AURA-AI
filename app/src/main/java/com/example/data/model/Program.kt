package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A small program Starai made and the user approved: ONE self-contained web page that runs in
 * Aura's sealed sandbox ([com.example.programs.ProgramSandbox]). Design: "Starai programs".
 */
@Entity(tableName = "programs")
data class ProgramEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    val description: String = "",
    /** The whole page (HTML with inline CSS and JavaScript), at most [Programs.MAX_CHARS]. */
    val html: String,
    /** The project it belongs to, or null (then it shows on the Dashboard). */
    val projectId: Long? = null,
    /** The version before the last approved change, for one-tap undo. Null when there is none. */
    val previousHtml: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt
)

object Programs {
    /** Same cap as the relay's MAX_PROGRAM_CHARS. */
    const val MAX_CHARS = 60_000
    const val MAX_TITLE = 60
    const val MAX_PROGRAMS = 100
}
