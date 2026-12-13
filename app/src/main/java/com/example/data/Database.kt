package com.example.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import kotlinx.coroutines.flow.Flow

/**
 * Represents a distinct chat thread.
 */
@Entity(tableName = "conversations")
data class Conversation(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val title: String,
    val creationDate: Long = System.currentTimeMillis(),
    val lastModifiedDate: Long = System.currentTimeMillis(),
    val isPinned: Boolean = false,
    val isFavorite: Boolean = false,
    val isArchived: Boolean = false,
    // Temporary (ephemeral) chats are excluded from the normal conversation
    // list and history \u2014 they exist only while actively used and are not
    // auto-named or allowed to feed long-term memory.
    val isTemporary: Boolean = false,
    val aiProvider: String = "Google Gemini",
    val modelUsed: String = "gemini-3.5-flash",
    val messageCount: Int = 0,
    val folderName: String = "General",
    val workspace: String = "Cybertronics"
)

/**
 * Represents an individual message within a conversation.
 */
@Entity(tableName = "chat_messages")
data class ChatMessage(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val conversationId: Int = 0,
    val role: String,
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isOnlineModel: Boolean = true,
    val filePath: String? = null,
    val imagePath: String? = null,
    // Local path of a generated video (filesDir/generated_videos). Null for
    // all text/image messages; added in v11 so old rows read back as null.
    val videoPath: String? = null,
    val sources: String? = null,
    val isBookmarked: Boolean = false
)

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_messages ORDER BY timestamp ASC")
    fun getChatHistory(): Flow<List<ChatMessage>>

    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY timestamp ASC")
    fun getMessagesForConversation(conversationId: Int): Flow<List<ChatMessage>>

    // Reliable message count straight from the DB. Room returns the committed
    // count immediately, avoiding the stale in-memory snapshot that could lag
    // the insert a caller just performed.
    @Query("SELECT COUNT(*) FROM chat_messages WHERE conversationId = :conversationId")
    suspend fun getMessageCount(conversationId: Int): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessage): Long

    @Query("DELETE FROM chat_messages")
    suspend fun clearHistory()

    @Query("DELETE FROM chat_messages WHERE conversationId = :conversationId")
    suspend fun clearHistoryForConversation(conversationId: Int)

    @Query("DELETE FROM chat_messages WHERE id = :id")
    suspend fun deleteMessage(id: Int)

    // Batch delete used by multi-select \u2014 removes every selected message in
    // one transaction instead of firing N single deletes.
    @Query("DELETE FROM chat_messages WHERE id IN (:ids)")
    suspend fun deleteMessages(ids: List<Int>)

    @Query("UPDATE chat_messages SET text = :newText WHERE id = :id")
    suspend fun updateMessage(id: Int, newText: String)

    // Streaming replies assemble the text first and only know their grounding
    // sources once the stream ends, so text + sources are written together.
    @Query("UPDATE chat_messages SET text = :newText, sources = :sourcesJson WHERE id = :id")
    suspend fun updateMessageTextAndSources(id: Int, newText: String, sourcesJson: String?)

    @Query("DELETE FROM chat_messages WHERE imagePath = :imagePath")
    suspend fun deleteMessagesWithImage(imagePath: String)

    // Sidebar search across message content, not just conversation titles.
    @Query("SELECT * FROM chat_messages WHERE text LIKE '%' || :query || '%' ORDER BY timestamp DESC LIMIT 40")
    suspend fun searchMessages(query: String): List<ChatMessage>

    // Scoped "search this conversation": same unified search, limited to one
    // conversation so Search -> Chat context stays meaningful.
    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId AND text LIKE '%' || :query || '%' ORDER BY timestamp ASC")
    suspend fun searchMessagesInConversation(conversationId: Int, query: String): List<ChatMessage>

    // Used by the Library screen to link a generated picture back to the
    // conversation it came from ("From: [conversation]").
    @Query("SELECT * FROM chat_messages WHERE imagePath IS NOT NULL ORDER BY timestamp DESC")
    suspend fun getAllImageMessages(): List<ChatMessage>

    // Same for generated videos ("From: [conversation]" in Library).
    @Query("SELECT * FROM chat_messages WHERE videoPath IS NOT NULL ORDER BY timestamp DESC")
    suspend fun getAllVideoMessages(): List<ChatMessage>

    @Query("DELETE FROM chat_messages WHERE videoPath = :videoPath")
    suspend fun deleteMessagesWithVideo(videoPath: String)

    @Query("SELECT * FROM chat_messages WHERE isBookmarked = 1 ORDER BY timestamp DESC")
    fun getBookmarkedMessages(): Flow<List<ChatMessage>>

    @Query("UPDATE chat_messages SET isBookmarked = :isBookmarked WHERE id = :id")
    suspend fun updateBookmarked(id: Int, isBookmarked: Boolean)
}

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations WHERE isArchived = 0 AND isTemporary = 0 ORDER BY isPinned DESC, lastModifiedDate DESC")
    fun getAllActiveConversations(): Flow<List<Conversation>>

    @Query("SELECT * FROM conversations WHERE isArchived = 1 AND isTemporary = 0 ORDER BY lastModifiedDate DESC")
    fun getArchivedConversations(): Flow<List<Conversation>>

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun getConversationById(id: Int): Conversation?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversation(conversation: Conversation): Long

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteConversation(id: Int)

    // "Delete all chats" in Settings tears down every thread at once (the
    // ViewModel clears each conversation's messages first).
    @Query("DELETE FROM conversations")
    suspend fun deleteAllConversations()

    @Query("UPDATE conversations SET title = :title, lastModifiedDate = :lastModified WHERE id = :id")
    suspend fun renameConversation(id: Int, title: String, lastModified: Long)

    @Query("UPDATE conversations SET isPinned = :isPinned WHERE id = :id")
    suspend fun updatePinned(id: Int, isPinned: Boolean)

    @Query("UPDATE conversations SET isFavorite = :isFavorite WHERE id = :id")
    suspend fun updateFavorite(id: Int, isFavorite: Boolean)

    @Query("UPDATE conversations SET isArchived = :isArchived WHERE id = :id")
    suspend fun updateArchived(id: Int, isArchived: Boolean)

    @Query("UPDATE conversations SET messageCount = :messageCount, lastModifiedDate = :lastModified WHERE id = :id")
    suspend fun updateMessageCount(id: Int, messageCount: Int, lastModified: Long)

    @Query("UPDATE conversations SET folderName = :folderName WHERE id = :id")
    suspend fun updateConversationFolder(id: Int, folderName: String)

    @Query("UPDATE conversations SET workspace = :workspace WHERE id = :id")
    suspend fun updateWorkspace(id: Int, workspace: String)

    @Query("UPDATE conversations SET isTemporary = :isTemporary WHERE id = :id")
    suspend fun updateTemporary(id: Int, isTemporary: Boolean)
}

@Entity(tableName = "app_settings")
data class AppSetting(
    @PrimaryKey val key: String,
    val value: String
)

@Entity(tableName = "long_term_memories")
data class LongTermMemory(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
    // Optional link back to the conversation this memory was saved from
    // (e.g. via a "remember that..." message in chat). Null for memories
    // typed directly into the Memories screen. Lets "why remembered" show
    // the actual source conversation instead of only a generic explanation.
    val sourceConversationId: Int? = null,
    // Display category shown as a chip on the memory card (Learning,
    // Projects, Preferences, General). Assigned by keyword rules at save
    // time; old rows default to General via MIGRATION_9_10.
    val category: String = "General"
)

@Dao
interface MemoryDao {
    @Query("SELECT * FROM long_term_memories ORDER BY timestamp DESC")
    fun getAllMemoriesFlow(): Flow<List<LongTermMemory>>

    @Query("SELECT * FROM long_term_memories WHERE id = :id LIMIT 1")
    suspend fun getMemoryById(id: Int): LongTermMemory?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemory(memory: LongTermMemory): Long

    @Query("DELETE FROM long_term_memories WHERE id = :id")
    suspend fun deleteMemory(id: Int)

    @Query("UPDATE long_term_memories SET content = :content WHERE id = :id")
    suspend fun updateMemory(id: Int, content: String)

    @Query("DELETE FROM long_term_memories")
    suspend fun clearAll()
}

@Dao
interface SettingsDao {
    @Query("SELECT * FROM app_settings")
    suspend fun getAllSettings(): List<AppSetting>

    @Query("SELECT * FROM app_settings WHERE key = :key LIMIT 1")
    suspend fun getSetting(key: String): AppSetting?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveSetting(setting: AppSetting)

    // Used to wipe any legacy plaintext API key / PIN rows left over from
    // before they were moved into EncryptedSharedPreferences.
    @Query("DELETE FROM app_settings WHERE key = :key")
    suspend fun deleteSetting(key: String)
}

@Entity(tableName = "notes")
data class Note(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val workspace: String = "Cybertronics",
    val title: String,
    val content: String,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "saved_responses")
data class SavedResponse(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val workspace: String = "Cybertronics",
    val title: String,
    val text: String,
    val provider: String,
    val timestamp: Long = System.currentTimeMillis(),
    val modelUsed: String = "gemini-3.5-flash"
)

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes WHERE workspace = :workspace ORDER BY timestamp DESC")
    fun getNotesForWorkspace(workspace: String): Flow<List<Note>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNote(note: Note): Long

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteNote(id: Int)

    @Query("UPDATE notes SET title = :title, content = :content WHERE id = :id")
    suspend fun updateNote(id: Int, title: String, content: String)
}

@Dao
interface SavedResponseDao {
    @Query("SELECT * FROM saved_responses WHERE workspace = :workspace ORDER BY timestamp DESC")
    fun getSavedResponsesForWorkspace(workspace: String): Flow<List<SavedResponse>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSavedResponse(response: SavedResponse): Long

    @Query("DELETE FROM saved_responses WHERE id = :id")
    suspend fun deleteSavedResponse(id: Int)
}

@Entity(tableName = "library_files")
data class LibraryFile(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val conversationId: Int,
    val fileName: String,
    val mimeType: String,
    val fileSizeKb: Double,
    val timestamp: Long = System.currentTimeMillis()
)

@Dao
interface LibraryFileDao {
    @Query("SELECT * FROM library_files ORDER BY timestamp DESC")
    fun getAllFiles(): Flow<List<LibraryFile>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFile(file: LibraryFile): Long

    @Query("DELETE FROM library_files WHERE id = :id")
    suspend fun deleteFile(id: Int)

    @Query("DELETE FROM library_files WHERE conversationId = :conversationId")
    suspend fun deleteFilesForConversation(conversationId: Int)

    // Backs the agent's find_file tool. Scoped to Surge's own library on
    // purpose: Android 13+ blocks general Downloads/MediaStore access for
    // non-media files, so this is the set of files Surge can honestly see.
    @Query("SELECT * FROM library_files WHERE fileName LIKE '%' || :query || '%' ORDER BY timestamp DESC LIMIT :limit")
    suspend fun searchFiles(query: String, limit: Int): List<LibraryFile>
}

// ---------------------------------------------------------------------------
// Accounts & Cloud Sync — persistent state backing the modular account system.
// These are real Room tables (not caches): they survive restarts, rotation,
// and offline periods so synchronization can resume cleanly later.
// ---------------------------------------------------------------------------

/**
 * One queued synchronization operation. Expressions of work survive app
 * restarts, device rotation, temporary network loss, and background/foreground
 * transitions so a change made offline is always retried until it succeeds.
 */
@Entity(tableName = "sync_ops")
data class SyncOp(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val userId: String,
    val entityType: String, // "conversation" | "message" | "memory" | "preference" | "library_file"
    val op: String,         // "CREATE" | "UPDATE" | "DELETE"
    val localId: Long? = null,
    val remoteId: String? = null,
    val payloadJson: String = "{}",
    val createdAt: Long = System.currentTimeMillis(),
    var attemptCount: Int = 0,
    var nextRetryAt: Long = 0L
)

@Dao
interface SyncOpDao {
    @Query("SELECT * FROM sync_ops WHERE userId = :userId ORDER BY id ASC")
    suspend fun getOpsForUser(userId: String): List<SyncOp>

    @Query("SELECT * FROM sync_ops WHERE userId = :userId AND id = :id")
    suspend fun getOpById(userId: String, id: Long): SyncOp?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOp(op: SyncOp): Long

    @Query("DELETE FROM sync_ops WHERE id = :id")
    suspend fun deleteOp(id: Long)

    @Query("DELETE FROM sync_ops WHERE userId = :userId")
    suspend fun deleteOpsForUser(userId: String)

    @Query("SELECT * FROM sync_ops")
    suspend fun getAll(): List<SyncOp>

    @Query("DELETE FROM sync_ops")
    suspend fun deleteAllOps()
}

/**
 * The development cloud backend's per-user remote store. Stored in Room so the
 * full upload/download/merge pipeline runs genuinely end-to-end on-device and
 * is testable; each record is keyed by userId so the "server" can (and does)
 * enforce per-user authorization. A production deployment points the same
 * CloudRepository contract at a real remote database.
 */
@Entity(tableName = "cloud_records")
data class CloudRecord(
    @PrimaryKey val key: String, // "userId:entityType:remoteId"
    val userId: String,
    val entityType: String,
    val remoteId: String,
    val kind: String,            // entity kind, or "tombstone" for a deletion marker
    val payloadJson: String,
    val version: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null
)

@Dao
interface CloudRecordDao {
    @Query("SELECT * FROM cloud_records WHERE userId = :userId")
    suspend fun getAllForUser(userId: String): List<CloudRecord>

    @Query("SELECT * FROM cloud_records WHERE userId = :userId AND kind = 'tombstone'")
    suspend fun getTombstonesForUser(userId: String): List<CloudRecord>

    @Query("SELECT * FROM cloud_records WHERE userId = :userId AND entityType = :entityType")
    suspend fun getForUserAndType(userId: String, entityType: String): List<CloudRecord>

    @Query("SELECT COUNT(*) FROM cloud_records WHERE userId = :userId")
    suspend fun countForUser(userId: String): Long

    @Query("DELETE FROM cloud_records WHERE userId = :userId")
    suspend fun deleteAllForUser(userId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: CloudRecord)

    @Query("DELETE FROM cloud_records WHERE userId = :userId AND entityType = :entityType AND kind = 'tombstone' AND deletedAt < :since")
    suspend fun pruneTombstones(userId: String, entityType: String, since: Long)
}

/**
 * Tracks which account "owns" a given local entity, distinguishing device-local
 * (unowned) data from account-associated data. This is what prevents Account A's
 * data leaking into Account B on a shared device.
 */
@Entity(tableName = "data_ownership")
data class DataOwnership(
    @PrimaryKey val key: String,       // "entityType:localId"
    val userId: String?,               // null = device-local / unowned
    val remoteId: String? = null
)

@Dao
interface DataOwnershipDao {
    @Query("SELECT * FROM data_ownership WHERE userId = :userId")
    suspend fun getForUser(userId: String): List<DataOwnership>

    @Query("SELECT * FROM data_ownership WHERE key = :key")
    suspend fun getByKey(key: String): DataOwnership?

    @Query("SELECT * FROM data_ownership")
    suspend fun getAll(): List<DataOwnership>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(ownership: DataOwnership)

    @Query("DELETE FROM data_ownership WHERE key = :key")
    suspend fun deleteKey(key: String)
}

/**
 * The local mirror of the account's known remote state, used to make sync
 * incremental. Instead of re-downloading the whole dataset on every sync, the
 * SyncManager pulls only rows changed since the last cursor and merges them
 * into this per-user table, then feeds the merged view to the merge engine so
 * its decisions stay correct (unchanged rows resolve to no-op, and the
 * last-write-wins/version rules still use the authoritative remote version).
 * One row per (user, remote object); primary key is the stable remote id.
 */
@Entity(
    tableName = "remote_records",
    primaryKeys = ["userId", "remoteId"]
)
data class RemoteRecord(
    val userId: String,
    val remoteId: String,
    val entityType: String,
    val payloadJson: String,
    val version: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Dao
interface RemoteRecordDao {
    @Query("SELECT * FROM remote_records WHERE userId = :userId ORDER BY updatedAt ASC")
    suspend fun getAllForUser(userId: String): List<RemoteRecord>

    @Query("SELECT COUNT(*) FROM remote_records WHERE userId = :userId")
    suspend fun countForUser(userId: String): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(records: List<RemoteRecord>)

    @Query("DELETE FROM remote_records WHERE userId = :userId")
    suspend fun deleteAllForUser(userId: String)

    @Query("DELETE FROM remote_records WHERE userId = :userId AND entityType = :entityType AND deleted = 1 AND updatedAt < :since")
    suspend fun pruneTombstones(userId: String, entityType: String, since: Long)
}

/**
 * The persisted session record for a signed-in account. Presence here means a
 * session existed; the credential itself lives in secure (Encrypted) storage.
 */
@Entity(tableName = "account_session")
data class AccountSession(
    @PrimaryKey val userId: String,
    val email: String,
    val displayName: String? = null,
    val avatarUri: String? = null,
    val signedInAt: Long = System.currentTimeMillis()
)

@Dao
interface AccountSessionDao {
    @Query("SELECT * FROM account_session LIMIT 1")
    suspend fun getSession(): AccountSession?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(session: AccountSession)

    @Query("DELETE FROM account_session")
    suspend fun clear()
}

/**
 * Registration/sign-in accounts for the development authentication backend.
 * Passwords are never stored in plaintext — only a salted hash.
 */
@Entity(tableName = "auth_accounts")
data class AuthAccount(
    @PrimaryKey val userId: String,
    val email: String,
    val passwordHash: String,
    val displayName: String? = null,
    val avatarUri: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface AuthAccountDao {
    @Query("SELECT * FROM auth_accounts WHERE email = :email COLLATE NOCASE LIMIT 1")
    suspend fun findByEmail(email: String): AuthAccount?

    @Query("SELECT * FROM auth_accounts WHERE userId = :userId LIMIT 1")
    suspend fun findById(userId: String): AuthAccount?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(account: AuthAccount)

    @Query("DELETE FROM auth_accounts WHERE userId = :userId")
    suspend fun deleteById(userId: String)

    @Query("DELETE FROM auth_accounts")
    suspend fun deleteAll()
}

@Database(
    entities = [
        ChatMessage::class,
        AppSetting::class,
        Conversation::class,
        LongTermMemory::class,
        Note::class,
        SavedResponse::class,
        LibraryFile::class,
        SyncOp::class,
        CloudRecord::class,
        DataOwnership::class,
        RemoteRecord::class,
        AccountSession::class,
        AuthAccount::class,
        com.example.agent.AgentSkillEntity::class
    ],
    version = 12,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
    abstract fun conversationDao(): ConversationDao
    abstract fun settingsDao(): SettingsDao
    abstract fun memoryDao(): MemoryDao
    abstract fun noteDao(): NoteDao
    abstract fun savedResponseDao(): SavedResponseDao
    abstract fun libraryFileDao(): LibraryFileDao
    abstract fun syncOpDao(): SyncOpDao
    abstract fun cloudRecordDao(): CloudRecordDao
    abstract fun dataOwnershipDao(): DataOwnershipDao
    abstract fun remoteRecordDao(): RemoteRecordDao
    abstract fun accountSessionDao(): AccountSessionDao
    abstract fun authAccountDao(): AuthAccountDao
    abstract fun agentSkillDao(): com.example.agent.AgentSkillDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /**
         * v5 -> v6: memories gain an optional [LongTermMemory.sourceConversationId]
         * column so "why remembered" can point back to the real source chat.
         * Kept as a real migration (not a destructive reset) so existing saved
         * memories, conversations and chat history survive an upgrade.
         */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE long_term_memories ADD COLUMN sourceConversationId INTEGER")
            }
        }

        /**
         * v6 -> v7: conversations gain an [Conversation.isTemporary] column to
         * back Temporary Chat. Existing rows default to non-temporary (0), so
         * no history is disturbed \u2014 a real migration, not a destructive reset.
         */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN isTemporary INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v7 -> v8: introduce the Accounts & Cloud Sync tables. All are brand-new
         * tables (no existing schema changes), so existing chats, messages,
         * memories, scribbles, saved responses, files and settings are untouched.
         */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS sync_ops (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "userId TEXT NOT NULL, " +
                        "entityType TEXT NOT NULL, " +
                        "op TEXT NOT NULL, " +
                        "localId INTEGER, " +
                        "remoteId TEXT, " +
                        "payloadJson TEXT NOT NULL, " +
                        "createdAt INTEGER NOT NULL, " +
                        "attemptCount INTEGER NOT NULL, " +
                        "nextRetryAt INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS cloud_records (" +
                        "key TEXT PRIMARY KEY NOT NULL, " +
                        "userId TEXT NOT NULL, " +
                        "entityType TEXT NOT NULL, " +
                        "remoteId TEXT NOT NULL, " +
                        "kind TEXT NOT NULL, " +
                        "payloadJson TEXT NOT NULL, " +
                        "version INTEGER NOT NULL, " +
                        "createdAt INTEGER NOT NULL, " +
                        "updatedAt INTEGER NOT NULL, " +
                        "deletedAt INTEGER)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS data_ownership (" +
                        "key TEXT PRIMARY KEY NOT NULL, " +
                        "userId TEXT, " +
                        "remoteId TEXT)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS account_session (" +
                        "userId TEXT PRIMARY KEY NOT NULL, " +
                        "email TEXT NOT NULL, " +
                        "displayName TEXT, " +
                        "avatarUri TEXT, " +
                        "signedInAt INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS auth_accounts (" +
                        "userId TEXT PRIMARY KEY NOT NULL, " +
                        "email TEXT NOT NULL, " +
                        "passwordHash TEXT NOT NULL, " +
                        "displayName TEXT, " +
                        "avatarUri TEXT, " +
                        "createdAt INTEGER NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_sync_ops_userId ON sync_ops(userId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_cloud_records_userId ON cloud_records(userId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_data_ownership_userId ON data_ownership(userId)")
            }
        }

        /**
         * v8 -> v9: introduce the `remote_records` mirror table so cloud sync can
         * be incremental (pull only rows changed since the last cursor, merge them
         * into the local mirror, then run the merge engine against the full mirror).
         * Brand-new table — existing schema and data are untouched.
         */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS remote_records (" +
                        "userId TEXT NOT NULL, " +
                        "remoteId TEXT NOT NULL, " +
                        "entityType TEXT NOT NULL, " +
                        "payloadJson TEXT NOT NULL, " +
                        "version INTEGER NOT NULL, " +
                        "createdAt INTEGER NOT NULL, " +
                        "updatedAt INTEGER NOT NULL, " +
                        "deleted INTEGER NOT NULL DEFAULT 0, " +
                        "PRIMARY KEY (userId, remoteId))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_remote_records_userId ON remote_records(userId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_remote_records_user_updated ON remote_records(userId, updatedAt)")
            }
        }

        /**
         * v9 -> v10: memories gain a [LongTermMemory.category] display column
         * for the memory-card chips. Existing rows default to General, so no
         * saved memory is disturbed — a real migration, not a destructive reset.
         */
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE long_term_memories ADD COLUMN category TEXT NOT NULL DEFAULT 'General'")
            }
        }

        /**
         * v10 -> v11: chat messages gain an optional [ChatMessage.videoPath]
         * column for generated videos. Existing rows default to NULL, so no
         * history is disturbed — a real migration, not a destructive reset.
         */
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN videoPath TEXT")
            }
        }

        /**
         * v11 -> v12: learned phone-control skills (agent_skills). Brand-new
         * table, so chats, memories, settings and account data are untouched.
         */
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS agent_skills (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "goal TEXT NOT NULL, " +
                        "normalizedGoal TEXT NOT NULL, " +
                        "stepsJson TEXT NOT NULL, " +
                        "expectedPackage TEXT NOT NULL, " +
                        "successCount INTEGER NOT NULL, " +
                        "createdAt INTEGER NOT NULL, " +
                        "lastUsedAt INTEGER NOT NULL)"
                )
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "surge_ai_db"
                )
                .addMigrations(MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12)
                .build()
                
                INSTANCE = instance
                instance
            }
        }
    }
}