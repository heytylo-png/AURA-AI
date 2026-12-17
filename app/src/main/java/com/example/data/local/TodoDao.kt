package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.example.data.model.TodoEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TodoDao {
    /** Every to-do that isn't in Recently deleted (open and done). */
    @Query("SELECT * FROM todos WHERE deletedAt IS NULL")
    fun observeVisible(): Flow<List<TodoEntity>>

    @Query("SELECT * FROM todos WHERE deletedAt IS NULL")
    suspend fun getVisible(): List<TodoEntity>

    @Query("SELECT * FROM todos WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    fun observeDeleted(): Flow<List<TodoEntity>>

    @Query("SELECT COUNT(*) FROM todos WHERE deletedAt IS NULL AND done = 0")
    fun observeOpenCount(): Flow<Int>

    @Query("SELECT * FROM todos WHERE deletedAt IS NULL AND done = 0")
    suspend fun getOpen(): List<TodoEntity>

    /** Library pictures attached to to-dos (kept when cleaning up the library). */
    @Query("SELECT imageName FROM todos WHERE imageName IS NOT NULL")
    suspend fun imageNamesInUse(): List<String>

    @Query("SELECT * FROM todos WHERE id = :id")
    suspend fun getById(id: Long): TodoEntity?

    @Insert
    suspend fun insert(todo: TodoEntity): Long

    @Update
    suspend fun update(todo: TodoEntity)

    @Query("DELETE FROM todos WHERE id = :id AND deletedAt IS NOT NULL")
    suspend fun deleteForever(id: Long): Int

    @Query("DELETE FROM todos WHERE deletedAt IS NOT NULL AND deletedAt < :cutoff")
    suspend fun purgeDeletedBefore(cutoff: Long): Int

    /** A deleted project leaves its to-dos without a project rather than deleting them. */
    @Query("UPDATE todos SET projectId = NULL WHERE projectId = :projectId")
    suspend fun clearProject(projectId: Long)

    @Query("SELECT id FROM todos WHERE projectId = :projectId")
    suspend fun idsInProject(projectId: Long): List<Long>

    /** Undoing a project removal: its to-dos rejoin it, unless they were moved to another project meanwhile. */
    @Query("UPDATE todos SET projectId = :projectId WHERE id IN (:ids) AND projectId IS NULL")
    suspend fun rejoinProject(projectId: Long, ids: List<Long>)
}
