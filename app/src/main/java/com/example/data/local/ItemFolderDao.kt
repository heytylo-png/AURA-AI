package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.example.data.model.FolderKind
import com.example.data.model.ItemFolderEntity
import kotlinx.coroutines.flow.Flow

/** Folders for to-dos and projects, and moving things between them. */
@Dao
interface ItemFolderDao {
    @Query("SELECT * FROM item_folders WHERE kind = :kind ORDER BY name COLLATE NOCASE")
    fun observe(kind: FolderKind): Flow<List<ItemFolderEntity>>

    @Query("SELECT * FROM item_folders WHERE kind = :kind ORDER BY name COLLATE NOCASE")
    suspend fun get(kind: FolderKind): List<ItemFolderEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(folder: ItemFolderEntity): Long

    @Query("UPDATE item_folders SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("DELETE FROM item_folders WHERE id = :id")
    suspend fun deleteRow(id: Long)

    @Query("UPDATE todos SET folderId = :folderId WHERE id = :todoId")
    suspend fun moveTodo(todoId: Long, folderId: Long?)

    @Query("UPDATE projects SET folderId = :folderId WHERE id = :projectId")
    suspend fun moveProject(projectId: Long, folderId: Long?)

    /** Includes done and recently deleted to-dos, so nothing points at a missing folder. */
    @Query("UPDATE todos SET folderId = NULL WHERE folderId = :folderId")
    suspend fun unsortTodos(folderId: Long)

    @Query("UPDATE projects SET folderId = NULL WHERE folderId = :folderId")
    suspend fun unsortProjects(folderId: Long)

    /** Removes the folder only: what was in it moves to Unsorted. */
    @Transaction
    suspend fun delete(folder: ItemFolderEntity) {
        when (folder.kind) {
            FolderKind.TODO -> unsortTodos(folder.id)
            FolderKind.PROJECT -> unsortProjects(folder.id)
        }
        deleteRow(folder.id)
    }
}

/** The id of this kind's folder called [name] (ignoring case and extra spaces), made if new; null for blank (Unsorted). */
suspend fun ItemFolderDao.folderIdFor(kind: FolderKind, name: String?): Long? {
    val clean = com.example.data.model.LibraryFolders.clean(name ?: return null)
    if (clean.isEmpty()) return null
    get(kind).firstOrNull { it.name.equals(clean, ignoreCase = true) }?.let { return it.id }
    return insert(ItemFolderEntity(kind = kind, name = clean))
}
