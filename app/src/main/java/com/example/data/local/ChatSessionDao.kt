package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.model.ChatSessionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatSessionDao {
    // Use the auto-incremented ID as a deterministic tie-breaker when sessions
    // are created within the same millisecond.
    @Query("SELECT * FROM chat_sessions ORDER BY lastModifiedAt DESC, id DESC LIMIT :limit")
    fun getLastSessions(limit: Int = 5): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_sessions ORDER BY lastModifiedAt DESC, id DESC")
    fun getAllSessions(): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSessionById(sessionId: Long): ChatSessionEntity?

    @Query("SELECT * FROM chat_sessions WHERE associatedProjectId = :projectId LIMIT 1")
    suspend fun getSessionForProject(projectId: Long): ChatSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: ChatSessionEntity): Long

    @Update
    suspend fun updateSession(session: ChatSessionEntity)

    @Query("DELETE FROM chat_sessions WHERE id = :sessionId")
    suspend fun deleteSession(sessionId: Long)

    @Query("DELETE FROM chat_sessions WHERE associatedProjectId = :projectId")
    suspend fun deleteForProject(projectId: Long)

    /** Projects that still have chats although the project itself is gone (a removal finished while the app was closed). */
    @Query("SELECT DISTINCT associatedProjectId FROM chat_sessions WHERE associatedProjectId IS NOT NULL AND associatedProjectId NOT IN (SELECT id FROM projects)")
    suspend fun projectIdsWithoutProject(): List<Long>

    @Query("SELECT COUNT(*) FROM chat_sessions")
    suspend fun getSessionCount(): Int

    @Query("DELETE FROM chat_sessions")
    suspend fun clearAllSessions()
}
