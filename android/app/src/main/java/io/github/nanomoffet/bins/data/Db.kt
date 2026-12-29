package io.github.nanomoffet.bins.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

// Local copy of the server's data. `number` is assigned by the server, so a bin
// created offline has none until it syncs.
@Entity(tableName = "bins")
data class BinEntity(
    @PrimaryKey val code: String,
    val number: Int?,
    val name: String,
    val location: String,
    val notes: String,
    /** Normalized like the server: "camping,holiday" (lowercase, sorted). */
    @ColumnInfo(defaultValue = "") val tags: String = "",
) {
    val tagList: List<String> get() = if (tags.isEmpty()) emptyList() else tags.split(',')
}

@Entity(tableName = "items", indices = [Index("binCode")])
data class ItemEntity(
    @PrimaryKey val uid: String,
    val binCode: String,
    val name: String,
    val qty: Int,
    val position: Long,
)

/** A photo is on the server (remotePath), on this phone (localPath), or both. */
@Entity(tableName = "photos", indices = [Index("binCode")])
data class PhotoEntity(
    @PrimaryKey val uid: String,
    val binCode: String,
    val remotePath: String?,
    val localPath: String?,
    val position: Long,
)

/** A change made on this phone that the server hasn't confirmed yet. */
@Entity(tableName = "ops")
data class OpEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val opId: String,
    val type: String,
    val payload: String, // JSON object
    val filePath: String? = null,
)

data class BinWithItems(
    @Embedded val bin: BinEntity,
    @Relation(parentColumn = "code", entityColumn = "binCode") val items: List<ItemEntity>,
)

/** An item found by search, with the bin it's in. */
data class ItemHit(
    val uid: String,
    val name: String,
    val qty: Int,
    val binCode: String,
    val binNumber: Int?,
    val binName: String,
    val location: String,
)

@Dao
interface BinsDao {
    @Transaction
    @Query("SELECT * FROM bins ORDER BY number IS NULL, number, name")
    fun binsWithItems(): Flow<List<BinWithItems>>

    /** Bins matching by their own fields. Items are searched separately (itemHits). */
    @Transaction
    @Query(
        """SELECT * FROM bins WHERE name LIKE :like ESCAPE '\' OR location LIKE :like ESCAPE '\'
           OR notes LIKE :like ESCAPE '\' OR tags LIKE :like ESCAPE '\'
           ORDER BY number IS NULL, number, name"""
    )
    fun search(like: String): Flow<List<BinWithItems>>

    @Query(
        """SELECT i.uid, i.name, i.qty, b.code AS binCode, b.number AS binNumber, b.name AS binName, b.location
           FROM items i JOIN bins b ON b.code = i.binCode
           WHERE i.name LIKE :like ESCAPE '\' ORDER BY i.name COLLATE NOCASE, b.number LIMIT 200"""
    )
    fun itemHits(like: String): Flow<List<ItemHit>>

    @Query("SELECT location FROM bins WHERE location != '' GROUP BY location ORDER BY COUNT(*) DESC, location")
    fun locations(): Flow<List<String>>

    @Query("SELECT tags FROM bins WHERE tags != ''") fun tagColumns(): Flow<List<String>>

    @Query("SELECT * FROM bins ORDER BY number IS NULL, number, name") fun allBins(): Flow<List<BinEntity>>
    @Query("SELECT * FROM bins WHERE code = :code") fun bin(code: String): Flow<BinEntity?>
    @Query("SELECT * FROM items WHERE binCode = :code ORDER BY position") fun items(code: String): Flow<List<ItemEntity>>
    @Query("SELECT * FROM photos WHERE binCode = :code ORDER BY position") fun photos(code: String): Flow<List<PhotoEntity>>

    @Query("SELECT * FROM bins WHERE code = :code") suspend fun getBin(code: String): BinEntity?
    @Query("SELECT * FROM bins WHERE code IN (:codes)") suspend fun getBins(codes: List<String>): List<BinEntity>
    @Query("SELECT * FROM items WHERE uid = :uid") suspend fun getItem(uid: String): ItemEntity?
    @Query("SELECT * FROM photos") suspend fun allPhotos(): List<PhotoEntity>
    @Query("SELECT * FROM photos WHERE binCode = :code") suspend fun photosOf(code: String): List<PhotoEntity>

    @Upsert suspend fun upsertBin(bin: BinEntity)
    @Upsert suspend fun upsertItem(item: ItemEntity)
    @Upsert suspend fun upsertPhoto(photo: PhotoEntity)
    @Insert suspend fun insertBins(bins: List<BinEntity>)
    @Insert suspend fun insertItems(items: List<ItemEntity>)
    @Insert suspend fun insertPhotos(photos: List<PhotoEntity>)

    @Query("UPDATE items SET qty = MAX(1, qty + :delta) WHERE uid = :uid") suspend fun changeQty(uid: String, delta: Int)
    @Query("UPDATE items SET binCode = :to, position = :position WHERE uid = :uid") suspend fun moveItem(uid: String, to: String, position: Long)
    @Query("DELETE FROM items WHERE uid = :uid") suspend fun deleteItem(uid: String)
    @Query("DELETE FROM photos WHERE uid = :uid") suspend fun deletePhoto(uid: String)
    @Query("DELETE FROM bins WHERE code = :code") suspend fun deleteBinRow(code: String)
    @Query("DELETE FROM items WHERE binCode = :code") suspend fun deleteItemsOf(code: String)
    @Query("DELETE FROM photos WHERE binCode = :code") suspend fun deletePhotosOf(code: String)

    @Query("DELETE FROM bins") suspend fun clearBins()
    @Query("DELETE FROM items") suspend fun clearItems()
    @Query("DELETE FROM photos") suspend fun clearPhotos()

    @Insert suspend fun insertOp(op: OpEntity)
    @Query("SELECT * FROM ops ORDER BY seq LIMIT :limit") suspend fun nextOps(limit: Int): List<OpEntity>
    @Query("DELETE FROM ops WHERE seq IN (:seqs)") suspend fun deleteOps(seqs: List<Long>)
    @Query("SELECT COUNT(*) FROM ops") fun pendingCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM ops") suspend fun opCount(): Int
    @Query("SELECT filePath FROM ops WHERE filePath IS NOT NULL") suspend fun opFiles(): List<String>
}

@Database(
    entities = [BinEntity::class, ItemEntity::class, PhotoEntity::class, OpEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): BinsDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE bins ADD COLUMN tags TEXT NOT NULL DEFAULT ''")
            }
        }
    }
}
