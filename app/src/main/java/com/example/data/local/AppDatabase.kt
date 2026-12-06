package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.model.ChatMessageEntity
import com.example.data.model.ChatSessionEntity
import com.example.data.model.MemoryEntity
import com.example.data.model.MilestoneEntity
import com.example.data.model.ProjectArtifactEntity
import com.example.data.model.ProjectEntity
import com.example.data.model.TaskActionEntity
import com.example.data.model.UserSettingsEntity
import com.example.data.model.TodoEntity
import com.example.data.model.SavedMediaEntity
import com.example.data.model.ProgramEntity

/**
 * Current schema version. Raising it REQUIRES, in the same change:
 *  1. a Migration from the previous version added to [AppDatabase.MIGRATIONS],
 *  2. the new schema file committed under app/schemas/ (written by the build),
 * DatabaseUpgradeTest fails until both exist.
 */
const val DATABASE_VERSION = 18

@Database(
    entities = [
        MemoryEntity::class,
        ProjectEntity::class,
        MilestoneEntity::class,
        ProjectArtifactEntity::class,
        TaskActionEntity::class,
        ChatMessageEntity::class,
        ChatSessionEntity::class,
        UserSettingsEntity::class,
        TodoEntity::class,
        SavedMediaEntity::class,
        com.example.data.model.MediaFolderEntity::class,
        com.example.data.model.ItemFolderEntity::class,
        com.example.data.model.NotebookEntryEntity::class,
        ProgramEntity::class
    ],
    version = DATABASE_VERSION,
    // Room writes the schema of every version to app/schemas/ (committed to git), so
    // future migrations can be written and tested against the exact previous schema.
    exportSchema = true
)
@TypeConverters(RoomConverters::class)
abstract class AppDatabase : RoomDatabase() {

    /**
     * Data Access Object for persisting and querying active and contextual user memories.
     */
    abstract fun memoryDao(): MemoryDao
    abstract fun todoDao(): TodoDao
    abstract fun savedMediaDao(): SavedMediaDao
    abstract fun programDao(): ProgramDao
    abstract fun itemFolderDao(): ItemFolderDao
    abstract fun notebookDao(): NotebookDao

    /**
     * Data Access Object for persisting projects, milestones, and knowledge artifacts.
     */
    abstract fun projectDao(): ProjectDao

    /**
     * Data Access Object for managing pending AI task actions and human-in-the-loop approvals.
     */
    abstract fun taskActionDao(): TaskActionDao

    /**
     * Data Access Object for managing persistent chat conversation message history.
     */
    abstract fun chatMessageDao(): ChatMessageDao

    /**
     * Data Access Object for managing chat sessions and conversation threading.
     */
    abstract fun chatSessionDao(): ChatSessionDao

    /**
     * Data Access Object for managing user profile settings and directives.
     */
    abstract fun userSettingsDao(): UserSettingsDao

    companion object {
        const val DATABASE_NAME = "aura_ai_database"

        /** Oldest version whose schema is in app/schemas/; upgrades are guaranteed from here on. */
        const val OLDEST_SUPPORTED_VERSION = 4

        /** 4 -> 5: memories record where they came from and when they were last edited. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Existing memories keep source = NULL ("saved by an older version").
                db.execSQL("ALTER TABLE memories ADD COLUMN source TEXT")
                db.execSQL("ALTER TABLE memories ADD COLUMN updatedAt INTEGER")
            }
        }

        /** 5 -> 6: per-memory "share with Claude" flag; every existing memory starts unshared. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE memories ADD COLUMN shareWithCloud INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** 6 -> 7: new to-do list. Only adds a table; nothing existing changes. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `todos` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`title` TEXT NOT NULL, `notes` TEXT NOT NULL, `dueEpochDay` INTEGER, `projectId` INTEGER, " +
                        "`done` INTEGER NOT NULL, `doneAt` INTEGER, `source` TEXT, `createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER, `deletedAt` INTEGER)"
                )
            }
        }

        /** 7 -> 8: a chat message can carry an attached image (its file name). Existing messages have none. */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN imageName TEXT")
            }
        }

        /**
         * 8 -> 9: the media library (a new table), and a to-do can carry a picture for its reminder.
         * Nothing existing changes; existing to-dos have no picture.
         */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `saved_media` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`fileName` TEXT NOT NULL, `kind` TEXT NOT NULL, `label` TEXT NOT NULL, " +
                        "`isReference` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)"
                )
                db.execSQL("ALTER TABLE todos ADD COLUMN imageName TEXT")
            }
        }

        /** 9 -> 10: programs Starai made (a new table). Nothing existing changes. */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `programs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`title` TEXT NOT NULL, `description` TEXT NOT NULL, `html` TEXT NOT NULL, `projectId` INTEGER, " +
                        "`previousHtml` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)"
                )
            }
        }

        /**
         * 10 -> 11: smart memory. Each memory gets a three-way sharing choice, migrated from the old
         * checkbox (marked = ALWAYS, unmarked = NEVER), so nothing starts being sent. Replies record
         * which memories went with them.
         */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE memories ADD COLUMN sharing TEXT NOT NULL DEFAULT 'NEVER'")
                db.execSQL("UPDATE memories SET sharing = 'ALWAYS' WHERE shareWithCloud = 1")
                db.execSQL("ALTER TABLE memories ADD COLUMN lastSentAt INTEGER")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN sentMemoryIds TEXT")
            }
        }

        /** 11 -> 12: a to-do can have a reminder at a set time. Existing to-dos have none. */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE todos ADD COLUMN remindAt INTEGER")
            }
        }

        /** 12 -> 13: a reply remembers what happened to the image, video or library save it asked for. */
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN toolStatus TEXT")
            }
        }

        /** 13 -> 14: a saved picture can keep a text description. Existing pictures start without one. */
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE saved_media ADD COLUMN description TEXT NOT NULL DEFAULT ''")
            }
        }

        /** 14 -> 15: library folders. Everything saved before stays in Unsorted (no folder). */
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `media_folders` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL COLLATE NOCASE, `createdAt` INTEGER NOT NULL)"
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_media_folders_name` ON `media_folders` (`name`)")
                db.execSQL("ALTER TABLE saved_media ADD COLUMN folderId INTEGER")
            }
        }

        /** 15 -> 16: folders for to-dos and projects. Everything existing stays in Unsorted (no folder). */
        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `item_folders` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`kind` TEXT NOT NULL, `name` TEXT NOT NULL COLLATE NOCASE, `createdAt` INTEGER NOT NULL)"
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_item_folders_kind_name` ON `item_folders` (`kind`, `name`)")
                db.execSQL("ALTER TABLE todos ADD COLUMN folderId INTEGER")
                db.execSQL("ALTER TABLE projects ADD COLUMN folderId INTEGER")
            }
        }

        /** 16 -> 17: the expression sticker label on Starai's replies. Existing replies have none. */
        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN expression TEXT")
            }
        }

        /** 17 -> 18: the Notebook. It starts empty; old "Entry N" to-dos can be imported from the app. */
        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `notebook_entries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`title` TEXT NOT NULL, `body` TEXT NOT NULL, `openQuestion` TEXT, `resolved` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notebook_entries_updatedAt` ON `notebook_entries` (`updatedAt`)")
            }
        }

        /** Every schema upgrade, in order. */
        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)

        @Volatile
        private var INSTANCE: AppDatabase? = null

        /**
         * Returns the thread-safe singleton [AppDatabase] instance.
         * Ensures a single connection pool is shared across the entire application lifecycle.
         */
        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: buildDatabase(context.applicationContext).also { INSTANCE = it }
            }
        }

        private fun buildDatabase(appContext: Context): AppDatabase = build(appContext, DATABASE_NAME)

        /** The production configuration; also used by DatabaseUpgradeTest on a copy of old data. */
        internal fun build(appContext: Context, name: String): AppDatabase {
            return Room.databaseBuilder(
                appContext,
                AppDatabase::class.java,
                name
            )
                .addMigrations(*MIGRATIONS)
                // No destructive fallback: a schema change without a matching Migration must
                // fail loudly instead of silently deleting the user's memories, chats and projects.
                // Every version bump needs .addMigrations(MIGRATION_x_y) and a migration test.
                .build()
        }

        /**
         * Creates an isolated, transient in-memory database instance primarily for testing.
         */
        fun createInMemory(context: Context): AppDatabase {
            return Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                AppDatabase::class.java
            )
                .allowMainThreadQueries()
                .build()
        }

        /**
         * Closes the active database connection and resets the singleton instance.
         */
        fun closeDatabase() {
            synchronized(this) {
                INSTANCE?.let { db ->
                    if (db.isOpen) {
                        db.close()
                    }
                    INSTANCE = null
                }
            }
        }
    }
}
