package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.example.data.model.ProgramEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ProgramDao {
    @Query("SELECT * FROM programs ORDER BY updatedAt DESC, id DESC")
    fun observeAll(): Flow<List<ProgramEntity>>

    @Query("SELECT * FROM programs ORDER BY updatedAt DESC, id DESC")
    suspend fun getAll(): List<ProgramEntity>

    @Query("SELECT * FROM programs WHERE id = :id")
    suspend fun getById(id: Long): ProgramEntity?

    @Query("SELECT COUNT(*) FROM programs")
    suspend fun count(): Int

    @Insert
    suspend fun insert(program: ProgramEntity): Long

    @Update
    suspend fun update(program: ProgramEntity)

    @Query("DELETE FROM programs WHERE id = :id")
    suspend fun delete(id: Long)

    /** A deleted project's programs stay, without a project (like its to-dos). */
    @Query("UPDATE programs SET projectId = NULL WHERE projectId = :projectId")
    suspend fun clearProject(projectId: Long)

    @Query("SELECT id FROM programs WHERE projectId = :projectId")
    suspend fun idsInProject(projectId: Long): List<Long>

    /** Undoing a project removal: its programs rejoin it, unless they were moved to another project meanwhile. */
    @Query("UPDATE programs SET projectId = :projectId WHERE id IN (:ids) AND projectId IS NULL")
    suspend fun rejoinProject(projectId: Long, ids: List<Long>)
}
