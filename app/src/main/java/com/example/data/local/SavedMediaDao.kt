package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.example.data.model.LibraryFolders
import com.example.data.model.MediaFolderEntity
import com.example.data.model.SavedMediaEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SavedMediaDao {
    @Query("SELECT * FROM saved_media ORDER BY createdAt DESC, id DESC")
    fun observeAll(): Flow<List<SavedMediaEntity>>

    @Query("SELECT * FROM saved_media ORDER BY createdAt DESC, id DESC")
    suspend fun getAll(): List<SavedMediaEntity>

    @Query("SELECT * FROM saved_media WHERE isReference = 1 AND label != ''")
    suspend fun getReferences(): List<SavedMediaEntity>

    @Query("SELECT * FROM saved_media WHERE id = :id")
    suspend fun getById(id: Long): SavedMediaEntity?

    @Insert
    suspend fun insert(item: SavedMediaEntity): Long

    @Update
    suspend fun update(item: SavedMediaEntity)

    @Query("DELETE FROM saved_media WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT fileName FROM saved_media")
    suspend fun fileNamesInUse(): List<String>

    @Query("SELECT * FROM media_folders ORDER BY name COLLATE NOCASE")
    fun observeFolders(): Flow<List<MediaFolderEntity>>

    @Query("SELECT * FROM media_folders ORDER BY name COLLATE NOCASE")
    suspend fun getFolders(): List<MediaFolderEntity>

    @Query("SELECT * FROM media_folders WHERE name = :name COLLATE NOCASE LIMIT 1")
    suspend fun folderNamed(name: String): MediaFolderEntity?

    @Insert
    suspend fun insertFolder(folder: MediaFolderEntity): Long

    @Query("UPDATE media_folders SET name = :name WHERE id = :id")
    suspend fun renameFolder(id: Long, name: String)

    @Query("DELETE FROM media_folders WHERE id = :id")
    suspend fun deleteFolder(id: Long)

    @Query("UPDATE saved_media SET folderId = :folderId WHERE id = :itemId")
    suspend fun moveToFolder(itemId: Long, folderId: Long?)

    /** Moves everything in a folder to Unsorted. */
    @Query("UPDATE saved_media SET folderId = NULL WHERE folderId = :folderId")
    suspend fun unsortFolder(folderId: Long)

    @Query("DELETE FROM saved_media WHERE folderId = :folderId")
    suspend fun deleteItemsInFolder(folderId: Long)
}

/**
 * The folder called [name] (ignoring case), created if it doesn't exist; null for a blank name (Unsorted).
 * Call it inside a transaction when the item is saved in the same step.
 */
suspend fun SavedMediaDao.folderIdFor(name: String?): Long? {
    val clean = LibraryFolders.clean(name.orEmpty())
    if (clean.isEmpty()) return null
    require(clean.length <= LibraryFolders.MAX_NAME) { "The folder name is too long." }
    require(!clean.equals(LibraryFolders.UNSORTED, ignoreCase = true)) { "\u201c${LibraryFolders.UNSORTED}\u201d is for pictures without a folder." }
    return folderNamed(clean)?.id ?: insertFolder(MediaFolderEntity(name = clean))
}
