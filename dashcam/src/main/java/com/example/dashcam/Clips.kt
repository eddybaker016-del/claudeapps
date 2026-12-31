package com.example.dashcam

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Clip(val file: File, val locked: Boolean) {
    val name: String get() = file.name
    val size: Long get() = file.length()
    val time: Long get() = file.lastModified()
}

/**
 * All footage lives in the app's private internal storage (files/clips). Other apps and the
 * phone's gallery can't see it. Locked clips sit in files/clips/locked and loop recording
 * never deletes them.
 */
object Clips {
    /** Recording stops (or loop deletes old clips) when the phone has less free space than this. */
    const val MIN_FREE_BYTES = 400L * 1024 * 1024

    fun dir(ctx: Context) = File(ctx.filesDir, "clips").apply { mkdirs() }
    fun lockedDir(ctx: Context) = File(dir(ctx), "locked").apply { mkdirs() }

    private val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)

    /** Name tag of a Both recording saved as one combined video. */
    const val BOTH = "both"

    fun newFile(ctx: Context, facing: Facing, at: Date): File = newFile(ctx, facing.tag, at)

    fun newFile(ctx: Context, tag: String, at: Date): File =
        File(dir(ctx), "${stamp.format(at)}_$tag.mp4")

    fun list(ctx: Context): List<Clip> {
        val open = dir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".mp4") }.orEmpty().map { Clip(it, false) }
        val locked = lockedDir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".mp4") }.orEmpty().map { Clip(it, true) }
        return (open + locked).sortedByDescending { it.name }
    }

    fun totalBytes(ctx: Context): Long = list(ctx).sumOf { it.size }

    fun freeBytes(ctx: Context): Long = ctx.filesDir.usableSpace

    fun setLocked(ctx: Context, clip: Clip, locked: Boolean): Boolean {
        val target = File(if (locked) lockedDir(ctx) else dir(ctx), clip.name)
        return clip.file.renameTo(target)
    }

    /**
     * Loop recording: deletes the oldest unlocked clips until those fit in [limitBytes]
     * and the phone keeps some free space. Files being written right now are never touched.
     * Locked clips don't count, or a few of them could push out every new clip.
     * With [limitBytes] null (loop off) nothing is deleted.
     * Returns false if there is not enough free space left to keep recording.
     */
    fun makeRoom(ctx: Context, limitBytes: Long?, busy: Set<File>): Boolean {
        if (limitBytes == null) return freeBytes(ctx) >= MIN_FREE_BYTES
        val unlocked = dir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".mp4") }.orEmpty()
        val deletable = unlocked.filter { it !in busy }
            .sortedBy { it.name }
            .toMutableList()
        var total = unlocked.sumOf { it.length() }
        while (deletable.isNotEmpty() &&
            (total > limitBytes || freeBytes(ctx) < MIN_FREE_BYTES)
        ) {
            val f = deletable.removeAt(0)
            val len = f.length()
            if (f.delete()) total -= len
        }
        return freeBytes(ctx) >= MIN_FREE_BYTES
    }

    /** Saves a clip to the phone's Movies/Dashcam folder so it shows in the gallery. */
    fun exportToGallery(ctx: Context, clip: Clip): Boolean = try {
        toGallery(ctx, clip.name) { fd ->
            FileOutputStream(fd).let { out -> clip.file.inputStream().use { it.copyTo(out) } }
        }
        true
    } catch (e: Exception) {
        false
    }

    /**
     * Saves [files], the clips of one camera in order, to the gallery as one full video (or a few
     * parts, see [FullVideo.plan]). Returns how many videos were saved.
     */
    fun exportJoined(ctx: Context, files: List<File>, onBytes: (Long) -> Unit, cancelled: () -> Boolean): Int {
        val parts = FullVideo.plan(files)
        var before = 0L
        parts.forEachIndexed { i, part ->
            toGallery(ctx, FullVideo.name(part, i, parts.size)) { fd ->
                FullVideo.join(part, fd, { onBytes(before + it) }, cancelled)
            }
            before += part.sumOf { it.length() }
        }
        return parts.size
    }

    /** Makes a new gallery video and lets [write] fill it. Nothing is left behind if that fails. */
    private fun toGallery(ctx: Context, name: String, write: (FileDescriptor) -> Unit) {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Dashcam")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = ctx.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("No gallery")
            try {
                resolver.openFileDescriptor(uri, "rw")!!.use { write(it.fileDescriptor) }
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Dashcam")
            dir.mkdirs()
            val file = File(dir, name)
            try {
                RandomAccessFile(file, "rw").use {
                    it.setLength(0)
                    write(it.fd)
                }
            } catch (e: Exception) {
                file.delete()
                throw e
            }
        }
    }

    fun formatSize(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format(Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> String.format(Locale.US, "%.0f MB", bytes / (1L shl 20).toDouble())
        else -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    }
}
