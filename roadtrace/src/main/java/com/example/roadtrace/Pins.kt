package com.example.roadtrace

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** A remembered place: a spot on the map with a date, a name, a note and photos. */
data class Pin(
    val id: String,
    val lat: Double,
    val lon: Double,
    val time: Long,
    val title: String,
    val note: String,
    val photos: List<String>, // file names in pins/photos
    val color: Int = 0, // index into PIN_COLORS
    val icon: String = "", // an emoji shown on the pin, or "" for a plain dot
)

/** The colours a pin can have. */
val PIN_COLORS = intArrayOf(
    0xFF2962FF.toInt(), 0xFFE53935.toInt(), 0xFF43A047.toInt(), 0xFFFB8C00.toInt(),
    0xFF8E24AA.toInt(), 0xFF00ACC1.toInt(), 0xFF212121.toInt(), 0xFFD81B60.toInt(),
)

/** Icons a pin can show. */
val PIN_ICONS = listOf("", "⭐", "❤️", "🏠", "🍔", "☕", "⛽", "🅿️", "🏞️", "🏖️", "🏔️", "📷", "🛒", "🏨", "⚠️", "🚩")

/** The saved pins, newest first. None if there are none yet, or if the file can't be read. */
internal fun readPins(file: File): List<Pin> = parsePins(file) ?: emptyList()

private fun parsePins(file: File): List<Pin>? = try {
    val arr = JSONArray(file.readText())
    List(arr.length()) { i ->
        val o = arr.getJSONObject(i)
        val ph = o.optJSONArray("photos") ?: JSONArray()
        Pin(
            o.getString("id"), o.getDouble("lat"), o.getDouble("lon"), o.getLong("time"),
            o.optString("title"), o.optString("note"), List(ph.length()) { ph.getString(it) },
            o.optInt("color", 0), o.optString("icon", ""),
        )
    }.sortedByDescending { it.time }
} catch (e: Exception) {
    null
}

/** Reads the pins, changes them and saves them as one step, so two changes at once can't undo each other. */
internal fun changePins(file: File, change: (List<Pin>) -> List<Pin>) = synchronized(Pins) {
    val now = parsePins(file) ?: emptyList<Pin>().also { setAside(file) }
    val arr = JSONArray()
    change(now).forEach { p ->
        arr.put(
            JSONObject().put("id", p.id).put("lat", p.lat).put("lon", p.lon).put("time", p.time)
                .put("title", p.title).put("note", p.note).put("photos", JSONArray(p.photos))
                .put("color", p.color).put("icon", p.icon),
        )
    }
    writeWhole(file, arr.toString())
}

/**
 * Pins and their photos stay on this phone only, in
 * Android/data/com.example.roadtrace/files/pins (pins.json + photos/).
 */
object Pins {
    private fun dir(ctx: Context) = File(Storage.root(ctx), "pins").apply { mkdirs() }
    fun photosDir(ctx: Context) = File(dir(ctx), "photos").apply { mkdirs() }
    private fun file(ctx: Context) = File(dir(ctx), "pins.json")
    fun photo(ctx: Context, name: String) = File(photosDir(ctx), name)

    fun all(ctx: Context): List<Pin> = readPins(file(ctx))

    private fun change(ctx: Context, change: (List<Pin>) -> List<Pin>) {
        changePins(file(ctx), change)
        Events.changed()
    }

    /** Adds photos to the pin as it is saved now, so a name or note changed meanwhile stays. */
    private fun addPhotos(ctx: Context, pinId: String, names: List<String>): Pin? {
        change(ctx) { all -> all.map { if (it.id == pinId) it.copy(photos = it.photos + names) else it } }
        return get(ctx, pinId)
    }

    fun get(ctx: Context, id: String) = all(ctx).firstOrNull { it.id == id }

    fun add(ctx: Context, lat: Double, lon: Double, time: Long = System.currentTimeMillis()): Pin {
        val p = Pin(UUID.randomUUID().toString().take(8), lat, lon, time, "", "", emptyList())
        change(ctx) { it + p }
        return p
    }

    fun save(ctx: Context, pin: Pin) {
        change(ctx) { all -> all.map { if (it.id == pin.id) pin else it } }
    }

    fun delete(ctx: Context, pin: Pin) {
        change(ctx) { all -> all.filter { it.id != pin.id } }
        pin.photos.forEach { photo(ctx, it).delete() }
    }

    fun removePhoto(ctx: Context, pin: Pin, name: String): Pin {
        val p = pin.copy(photos = pin.photos - name)
        save(ctx, p)
        photo(ctx, name).delete()
        return p
    }

    /** A new empty file for the camera to write into. */
    fun newPhotoFile(ctx: Context, pin: Pin) = photo(ctx, "${pin.id}_${System.currentTimeMillis()}.jpg")

    /** Adds a photo already written to pins/photos (from the camera). */
    fun attach(ctx: Context, pinId: String, file: File): Pin? {
        val pin = get(ctx, pinId) ?: return null
        if (!file.exists() || file.length() == 0L) {
            file.delete()
            return pin
        }
        return addPhotos(ctx, pinId, listOf(file.name))
    }

    /** Copies photos picked from the phone's gallery into the pin (the originals are left alone). */
    fun import(ctx: Context, pinId: String, uris: List<Uri>): Pin? {
        val pin = get(ctx, pinId) ?: return null
        val added = mutableListOf<String>()
        uris.forEachIndexed { i, uri ->
            try {
                val type = ctx.contentResolver.getType(uri) ?: ""
                val ext = when {
                    "png" in type -> "png"
                    "heic" in type || "heif" in type -> "heic"
                    "webp" in type -> "webp"
                    else -> "jpg"
                }
                val f = photo(ctx, "${pin.id}_${System.currentTimeMillis()}_$i.$ext")
                ctx.contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } }
                if (f.length() > 0) added += f.name else f.delete()
            } catch (e: Exception) {
            }
        }
        return addPhotos(ctx, pinId, added)
    }

    /** Where and when a gallery photo was taken, if the photo says (to place a new pin from it). */
    fun photoPlace(ctx: Context, uri: Uri): Triple<Double, Double, Long?>? = try {
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            val exif = ExifInterface(input)
            val ll = exif.latLong ?: return@use null
            val raw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
            val t = try {
                raw?.let { java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", java.util.Locale.US).parse(it)?.time }
            } catch (e: Exception) {
                null
            }
            Triple(ll[0], ll[1], t)
        }
    } catch (e: Exception) {
        null
    }

    /** A round coloured badge with the pin's icon, for pins without a photo. */
    fun badge(ctx: Context, pin: Pin, sizePx: Int): Bitmap {
        val size = (sizePx * 0.72f).toInt().coerceAtLeast(8)
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFFFFFFFF.toInt()
        c.drawCircle(size / 2f, size / 2f, size / 2f, p)
        p.color = PIN_COLORS[pin.color.coerceIn(0, PIN_COLORS.size - 1)]
        c.drawCircle(size / 2f, size / 2f, size / 2f * 0.84f, p)
        if (pin.icon.isBlank()) {
            p.color = 0xFFFFFFFF.toInt()
            c.drawCircle(size / 2f, size / 2f, size / 2f * 0.28f, p)
        } else {
            p.textSize = size * 0.5f
            p.textAlign = Paint.Align.CENTER
            val fm = p.fontMetrics
            c.drawText(pin.icon, size / 2f, size / 2f - (fm.ascent + fm.descent) / 2f, p)
        }
        return b
    }

    /** A small round photo for the map marker. */
    fun thumbnail(ctx: Context, pin: Pin, sizePx: Int): Bitmap? {
        val name = pin.photos.firstOrNull() ?: return null
        val f = photo(ctx, name)
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= sizePx && bounds.outHeight / (sample * 2) >= sizePx) sample *= 2
            val src = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val border = sizePx * 0.08f
            paint.color = 0xFFFFFFFF.toInt()
            c.drawOval(RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), paint)
            val inner = RectF(border, border, sizePx - border, sizePx - border)
            val layer = c.saveLayer(inner, null)
            c.drawOval(inner, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            val side = minOf(src.width, src.height)
            val crop = Rect((src.width - side) / 2, (src.height - side) / 2, (src.width + side) / 2, (src.height + side) / 2)
            c.drawBitmap(src, crop, inner, paint)
            c.restoreToCount(layer)
            src.recycle()
            out
        } catch (e: Exception) {
            null
        }
    }
}
