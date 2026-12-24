package com.dzianisv.docsapp.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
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
    /** PENDING = triage inbox (file in app pending dir); ACCEPTED = in the library. */
    val status: String,
    /** Local pending file path when PENDING; content/file uri string when ACCEPTED. */
    val uriString: String,
    val localPath: String?,
    val sha256: String,
    val confidence: Double,
    val signed: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val STATUS_PENDING = "PENDING"
        const val STATUS_ACCEPTED = "ACCEPTED"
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
}

@Database(entities = [DocEntity::class], version = 2, exportSchema = false)
abstract class DocDatabase : RoomDatabase() {
    abstract fun dao(): DocDao
}
