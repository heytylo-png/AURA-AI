package com.example.data.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** What a folder holds. To-dos and projects have separate sets of folders. Stored by name. */
enum class FolderKind { TODO, PROJECT }

/**
 * A named group of to-dos or of projects, e.g. "SKYJINN". Names are unique per kind, ignoring case, and follow
 * the Library's folder rules ([LibraryFolders]). Deleting one moves what was in it to Unsorted.
 */
@Entity(tableName = "item_folders", indices = [Index(value = ["kind", "name"], unique = true)])
data class ItemFolderEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val kind: FolderKind,
    @ColumnInfo(collate = ColumnInfo.NOCASE)
    val name: String,
    val createdAt: Long = System.currentTimeMillis()
)

/** Grouping to-dos or projects under folders (A to Z), then Unsorted. */
object ItemFolders {
    /** Why [name] can't be used for a folder of this kind (other than [exceptId]), or null when it can. */
    fun problem(name: String, folders: List<ItemFolderEntity>, exceptId: Long? = null): String? =
        LibraryFolders.problem(name, folders.map { MediaFolderEntity(id = it.id, name = it.name) }, exceptId)

    /** One folder (or Unsorted, when [folder] is null) and its items. */
    data class Group<T>(val folder: ItemFolderEntity?, val items: List<T>) {
        val name get() = folder?.name ?: LibraryFolders.UNSORTED
        /** The key its collapsed state is saved under. */
        fun key(kind: FolderKind) = Sections.folder(kind, folder?.id)
    }

    /**
     * Folders A to Z (empty ones too, so they can be filled), then Unsorted: items with no folder or one that no
     * longer exists. Without folders there is a single Unsorted group, shown without a header.
     */
    fun <T> group(items: List<T>, folders: List<ItemFolderEntity>, folderOf: (T) -> Long?): List<Group<T>> {
        val ids = folders.map { it.id }.toSet()
        val grouped = folders.sortedBy { it.name.lowercase() }.map { f -> Group(f, items.filter { folderOf(it) == f.id }) }
        val unsorted = items.filter { folderOf(it).let { id -> id == null || id !in ids } }
        return grouped + if (unsorted.isNotEmpty() || folders.isEmpty()) listOf(Group(null, unsorted)) else emptyList()
    }
}

/** Keys for collapsible sections, and which start collapsed. */
object Sections {
    const val TODOS = "todos"
    const val TODOS_DONE = "todos-done"
    const val TODOS_DELETED = "todos-deleted"

    fun folder(kind: FolderKind, folderId: Long?) = "${kind.name.lowercase()}-folder-${folderId ?: "unsorted"}"
    fun projectTodos(projectId: Long) = "project-todos-$projectId"

    /** Done and Recently deleted start collapsed, as before; everything else starts open. */
    fun collapsedByDefault(key: String) = key == TODOS_DONE || key == TODOS_DELETED
}
