package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.example.data.model.NotebookEntryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface NotebookDao {
    @Query("SELECT * FROM notebook_entries ORDER BY updatedAt DESC, id DESC")
    fun observeAll(): Flow<List<NotebookEntryEntity>>

    @Query("SELECT * FROM notebook_entries ORDER BY updatedAt DESC, id DESC")
    suspend fun getAll(): List<NotebookEntryEntity>

    @Query("SELECT * FROM notebook_entries WHERE id = :id")
    suspend fun getById(id: Long): NotebookEntryEntity?

    @Insert
    suspend fun insert(entry: NotebookEntryEntity): Long

    @Update
    suspend fun update(entry: NotebookEntryEntity)

    @Query("DELETE FROM notebook_entries WHERE id = :id")
    suspend fun delete(id: Long)
}
