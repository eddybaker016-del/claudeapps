package com.example.cleaner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.lang.reflect.Modifier

/** Saves a photo again with a little more compression: same number of pixels, date, place and rotation. The original goes to the trash. */
object Shrink {
    const val MIN = 3_000_000L

    fun candidates(root: File, all: List<Entry>) = all
        .filter { (it.ext == "jpg" || it.ext == "jpeg") && it.size >= MIN && it.path.startsWith(root.path + "/DCIM/") && !it.path.contains("/.") }
        .sortedByDescending { it.size }.take(600)
        .map { Item(Group.Largest, it.path, it.size, it.modified) }

    /** Returns the bytes saved; 0 if the photo was left as it was. */
    fun shrink(i: Item, trash: Trash, now: Long): Long {
        val f = File(i.path)
        val small = File(f.parentFile, ".cleaner-${f.nameWithoutExtension}.tmp")
        try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            if (o.outWidth <= 0 || o.outWidth.toLong() * o.outHeight > 60_000_000L) return 0
            val b = BitmapFactory.decodeFile(f.path) ?: return 0
            small.outputStream().use { if (!b.compress(Bitmap.CompressFormat.JPEG, 80, it)) return 0 }
            b.recycle()
            copyDetails(f, small)
            if (small.length() > i.size * 7 / 10 || small.length() < 1000) return 0 // not worth it
            // Nothing is replaced until the original is safe in the trash.
            if (!trash.put(i, now)) return 0
            if (!small.renameTo(f)) {
                trash.list().firstOrNull { it.from == f.path && it.at == now }?.let { trash.restore(it) }
                return 0
            }
            f.setLastModified(i.modified)
            return i.size - f.length()
        } catch (e: Exception) {
            return 0
        } catch (e: OutOfMemoryError) {
            return 0
        } finally {
            small.delete()
        }
    }

    private fun copyDetails(from: File, to: File) {
        val a = ExifInterface(from); val b = ExifInterface(to)
        val skip = setOf(ExifInterface.TAG_IMAGE_WIDTH, ExifInterface.TAG_IMAGE_LENGTH, ExifInterface.TAG_COMPRESSION, ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT, ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT_LENGTH, ExifInterface.TAG_STRIP_OFFSETS, ExifInterface.TAG_STRIP_BYTE_COUNTS, ExifInterface.TAG_ROWS_PER_STRIP)
        ExifInterface::class.java.fields.filter { Modifier.isStatic(it.modifiers) && it.name.startsWith("TAG_") }.forEach { field ->
            val tag = field.get(null) as? String ?: return@forEach
            if (tag !in skip) a.getAttribute(tag)?.let { b.setAttribute(tag, it) }
        }
        b.saveAttributes()
    }
}
