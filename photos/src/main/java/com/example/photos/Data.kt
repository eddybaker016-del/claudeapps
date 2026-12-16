package com.example.photos

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** One picture. [key] is stable: the original MediaStore uri, even for the backed up copy. */
data class Photo(
    val key: String,
    val uri: Uri,
    val date: Long,
    val name: String,
    val w: Int,
    val h: Int,
    val backedUp: Boolean = false,
    val favorite: Boolean = false,
    val video: Boolean = false,
    val duration: Long = 0,
)

// ---------------------------------------------------------------- database

@Entity(tableName = "albums")
data class AlbumEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/** A photo inside a custom album. Deleting an album never touches the photos. */
@Entity(tableName = "album_items", primaryKeys = ["albumId", "uri"], indices = [Index("uri")])
data class AlbumItemEntity(
    val albumId: Long,
    val uri: String,
    val addedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "favorites")
data class FavoriteEntity(@PrimaryKey val uri: String)

@Entity(tableName = "backups")
data class BackupEntity(
    @PrimaryKey val sourceUri: String,
    val vaultPath: String,
    val dateTaken: Long,
    val name: String,
    val width: Int,
    val height: Int,
    val isVideo: Boolean = false,
    val duration: Long = 0,
    val backedUpAt: Long = System.currentTimeMillis(),
)

@Dao
interface PhotoDao {
    @Query("SELECT * FROM albums ORDER BY createdAt DESC")
    fun albums(): Flow<List<AlbumEntity>>

    @Query("SELECT * FROM album_items")
    fun albumItems(): Flow<List<AlbumItemEntity>>

    @Query("SELECT * FROM albums")
    suspend fun albumsNow(): List<AlbumEntity>

    @Query("SELECT * FROM album_items")
    suspend fun albumItemsNow(): List<AlbumItemEntity>

    @Query("SELECT * FROM backups")
    suspend fun backupsNow(): List<BackupEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addAlbum(album: AlbumEntity): Long

    @Query("UPDATE albums SET name = :name WHERE id = :id")
    suspend fun renameAlbum(id: Long, name: String)

    @Query("DELETE FROM albums WHERE id = :id")
    suspend fun deleteAlbum(id: Long)

    @Query("DELETE FROM album_items WHERE albumId = :id")
    suspend fun clearAlbum(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addItems(items: List<AlbumItemEntity>)

    @Query("DELETE FROM album_items WHERE albumId = :id AND uri IN (:uris)")
    suspend fun removeItems(id: Long, uris: List<String>)

    @Query("SELECT uri FROM favorites")
    fun favorites(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addFavorite(f: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE uri = :uri")
    suspend fun removeFavorite(uri: String)

    @Query("SELECT * FROM backups")
    fun backups(): Flow<List<BackupEntity>>

    @Query("SELECT * FROM backups WHERE sourceUri = :src")
    suspend fun backupFor(src: String): BackupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addBackup(b: BackupEntity)

    @Query("DELETE FROM backups WHERE sourceUri = :src")
    suspend fun removeBackup(src: String)

    // After a restore the picture has a new phone address. These move the backup, its
    // albums and its heart over to that address, so everything stays linked.
    @Query("UPDATE backups SET sourceUri = :newKey WHERE sourceUri = :oldKey")
    suspend fun rekeyBackup(oldKey: String, newKey: String)

    @Query("UPDATE OR IGNORE album_items SET uri = :newKey WHERE uri = :oldKey")
    suspend fun rekeyAlbumItems(oldKey: String, newKey: String)

    @Query("UPDATE OR IGNORE favorites SET uri = :newKey WHERE uri = :oldKey")
    suspend fun rekeyFavorite(oldKey: String, newKey: String)
}

@Database(
    entities = [AlbumEntity::class, AlbumItemEntity::class, FavoriteEntity::class, BackupEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): PhotoDao

    companion object {
        @Volatile private var instance: AppDb? = null

        fun get(context: Context): AppDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDb::class.java, "photos.db")
                .build()
                .also { instance = it }
        }
    }
}

// ---------------------------------------------------------------- phone library

object MediaRepo {
    /** Reads every picture on the phone through MediaStore (no copies, nothing leaves the device). */
    fun load(ctx: Context): List<Photo> =
        (loadImages(ctx) + loadVideos(ctx)).sortedByDescending { it.date }

    private fun loadVideos(ctx: Context): List<Photo> {
        val out = ArrayList<Photo>()
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATE_TAKEN,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DURATION,
        )
        try {
            ctx.contentResolver.query(collection, projection, null, null, null)?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val iTaken = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_TAKEN)
                val iAdded = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val iW = c.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val iH = c.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                val iDur = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    val taken = c.getLong(iTaken)
                    val date = if (taken > 0) taken else c.getLong(iAdded) * 1000
                    val uri = ContentUris.withAppendedId(collection, id)
                    out += Photo(
                        key = uri.toString(),
                        uri = uri,
                        date = date,
                        name = c.getString(iName) ?: "video_$id.mp4",
                        w = c.getInt(iW),
                        h = c.getInt(iH),
                        video = true,
                        duration = c.getLong(iDur),
                    )
                }
            }
        } catch (e: SecurityException) {
            // No video access was granted; show photos only.
        }
        return out
    }

    private fun loadImages(ctx: Context): List<Photo> {
        val out = ArrayList<Photo>()
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
        )
        ctx.contentResolver.query(collection, projection, null, null, null)?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val iName = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val iTaken = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
            val iAdded = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val iW = c.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
            val iH = c.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                val taken = c.getLong(iTaken)
                val date = if (taken > 0) taken else c.getLong(iAdded) * 1000
                val uri = ContentUris.withAppendedId(collection, id)
                out += Photo(
                    key = uri.toString(),
                    uri = uri,
                    date = date,
                    name = c.getString(iName) ?: "photo_$id.jpg",
                    w = c.getInt(iW),
                    h = c.getInt(iH),
                )
            }
        }
        return out
    }

    /**
     * A cheap fingerprint of the phone's media library (Android 11+). It changes whenever a
     * photo or video is added, edited or deleted, so the app can skip re-reading everything
     * when nothing changed. Returns null when it can't tell, which means "reload".
     */
    fun stamp(ctx: Context): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        // With "Allow limited access" (Android 14+), the shared set can change without the
        // library changing, so always reload. Those sets are small anyway.
        if (Build.VERSION.SDK_INT >= 34 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        return try {
            val volume = MediaStore.VOLUME_EXTERNAL
            "${MediaStore.getVersion(ctx, volume)}:${MediaStore.getGeneration(ctx, volume)}"
        } catch (e: Exception) {
            null
        }
    }
}

// ---------------------------------------------------------------- the app's own gallery

/** Backed up photos are copied into the app's private storage. No network involved. */
object Vault {
    private fun dir(ctx: Context) = File(ctx.filesDir, "vault").apply { mkdirs() }

    suspend fun copy(ctx: Context, p: Photo): BackupEntity? = withContext(Dispatchers.IO) {
        // Only a short, plain extension from the file name; anything odd falls back to a safe default.
        val raw = p.name.substringAfterLast('.', "").lowercase()
        val ext = if (Regex("[a-z0-9]{1,5}").matches(raw)) raw else if (p.video) "mp4" else "jpg"
        val out = File(dir(ctx), "${UUID.randomUUID()}.$ext")
        try {
            val input = ctx.contentResolver.openInputStream(p.uri) ?: return@withContext null
            input.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            BackupEntity(
                sourceUri = p.key,
                vaultPath = out.absolutePath,
                dateTaken = p.date,
                name = p.name,
                width = p.w,
                height = p.h,
                isVideo = p.video,
                duration = p.duration,
            )
        } catch (e: Exception) {
            out.delete()
            null
        }
    }

    suspend fun delete(path: String) = withContext(Dispatchers.IO) { File(path).delete() }

    /**
     * Copies a backed up picture or video back into the phone's gallery, in a "Restored"
     * folder (Pictures/Restored or Movies/Restored). The backup copy is left in place.
     * Returns the new gallery address, or null if it didn't work.
     */
    suspend fun restore(ctx: Context, b: BackupEntity): Uri? = withContext(Dispatchers.IO) {
        val src = File(b.vaultPath)
        if (!src.exists()) return@withContext null
        val resolver = ctx.contentResolver
        val ext = src.extension.lowercase()
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: if (b.isVideo) "video/mp4" else "image/jpeg"
        val name = b.name.ifBlank { src.name }
        val collection = if (b.isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val topDir = if (b.isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            if (b.dateTaken > 0) {
                put(if (b.isVideo) MediaStore.Video.Media.DATE_TAKEN else MediaStore.Images.Media.DATE_TAKEN, b.dateTaken)
            }
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$topDir/Restored")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            } else {
                // Android 9 and older: write to a real file path in the shared folder.
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(topDir), "Restored").apply { mkdirs() }
                var target = File(dir, name)
                var n = 1
                while (target.exists()) {
                    target = File(dir, "${name.substringBeforeLast('.')} ($n).${name.substringAfterLast('.', ext)}")
                    n++
                }
                @Suppress("DEPRECATION")
                put(MediaStore.MediaColumns.DATA, target.absolutePath)
            }
        }
        var uri: Uri? = null
        try {
            uri = resolver.insert(collection, values) ?: return@withContext null
            val out = resolver.openOutputStream(uri) ?: throw IllegalStateException("no stream")
            out.use { o -> src.inputStream().use { i -> i.copyTo(o) } }
            if (Build.VERSION.SDK_INT >= 29) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            }
            uri
        } catch (e: Exception) {
            uri?.let { runCatching { resolver.delete(it, null, null) } }
            null
        }
    }
}
