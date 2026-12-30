package com.dzianisv.docsapp.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "docs")
data class DocEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val filename: String,
    val category: String,
    val isoDate: String?,
    val issuer: String?,
    val amount: String?,
    val desc: String?,
    val ocrText: String,
    /** PENDING = could not be read at all (file in app pending dir, waits in the Couldn't read strip for a manual name); ACCEPTED = in the library. Readable docs are filed automatically (v0.1.26) — PENDING is never a review queue. */
    val status: String,
    /** Local pending file path when PENDING; content/file uri string when ACCEPTED. */
    val uriString: String,
    val localPath: String?,
    val sha256: String,
    val confidence: Double,
    val signed: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    /** How this doc entered the app — drives the v0.1.7 documents-only purge. */
    val source: String = SOURCE_LEGACY
) {
    companion object {
        const val STATUS_PENDING = "PENDING"
        const val STATUS_ACCEPTED = "ACCEPTED"

        /** Auto-discovery (MediaStore documents) — grid tap or auto-ingest. */
        const val SOURCE_DISCOVERED = "discovered"
        /** Explicit user action: file picker or share-in. */
        const val SOURCE_IMPORT = "import"
        /** The app's own scanner / scan review. */
        const val SOURCE_SCAN = "scan"
        /** The built-in sample receipt. */
        const val SOURCE_SAMPLE = "sample"
        /** The user-picked SAF library folder. */
        const val SOURCE_SAF = "saf"
        /** Written before the source column existed (pre-v0.1.7). */
        const val SOURCE_LEGACY = "legacy"
    }
}

@Dao
interface DocDao {
    @Query("SELECT * FROM docs WHERE status = 'PENDING' ORDER BY createdAt DESC")
    fun pending(): Flow<List<DocEntity>>

    @Query("SELECT * FROM docs WHERE status = 'ACCEPTED' ORDER BY createdAt DESC")
    fun accepted(): Flow<List<DocEntity>>

    @Query(
        "SELECT * FROM docs WHERE status = 'ACCEPTED' AND " +
            "(filename LIKE '%' || :q || '%' OR ocrText LIKE '%' || :q || '%' OR " +
            "issuer LIKE '%' || :q || '%' OR category LIKE '%' || :q || '%') " +
            "ORDER BY createdAt DESC"
    )
    fun search(q: String): Flow<List<DocEntity>>

    @Query("SELECT * FROM docs WHERE status = 'ACCEPTED' AND category = :category ORDER BY createdAt DESC")
    fun byCategory(category: String): Flow<List<DocEntity>>

    @Query("SELECT filename FROM docs WHERE status = 'ACCEPTED'")
    suspend fun acceptedFilenames(): List<String>

    @Query("SELECT * FROM docs WHERE sha256 = :sha LIMIT 1")
    suspend fun findBySha(sha: String): DocEntity?

    @Insert
    suspend fun insert(doc: DocEntity): Long

    @Update
    suspend fun update(doc: DocEntity)

    @Query("DELETE FROM docs WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM docs WHERE id = :id")
    suspend fun get(id: Long): DocEntity?

    @Query("SELECT * FROM docs")
    suspend fun allDocs(): List<DocEntity>
}

@Database(entities = [DocEntity::class], version = 3, exportSchema = false)
abstract class DocDatabase : RoomDatabase() {
    abstract fun dao(): DocDao

    companion object {
        /** v2 -> v3: the source column; existing rows default to 'legacy'. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE docs ADD COLUMN source TEXT NOT NULL DEFAULT 'legacy'")
            }
        }
    }
}
