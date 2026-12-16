package com.example.photos

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min

/**
 * Turns photos into one PDF, one photo per page, in the order given.
 * Pages are A4 and turn sideways for wide photos. Saved to the phone's Downloads folder.
 */
object PdfMaker {
    private const val A4_W = 595 // points (1/72 inch)
    private const val A4_H = 842
    private const val MARGIN = 24f
    private const val MAX_PIXELS = 1800 // keeps the PDF a sensible size

    /** Letters, digits, spaces, dots, dashes and underscores only; always ends in .pdf. */
    fun cleanName(raw: String): String {
        val base = raw.trim().removeSuffix(".pdf").removeSuffix(".PDF")
            .replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().ifBlank { "Photos" }
        return "$base.pdf"
    }

    suspend fun make(
        ctx: Context,
        photos: List<Photo>,
        name: String,
        onProgress: (Int, Int) -> Unit,
    ): Uri = withContext(Dispatchers.IO) {
        val images = photos.filter { !it.video }
        require(images.isNotEmpty()) { "No photos to put in the PDF" }
        val doc = PdfDocument()
        try {
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            var pageNo = 0
            images.forEachIndexed { i, p ->
                val bmp = decode(ctx, p.uri)
                if (bmp != null) {
                    val wide = bmp.width > bmp.height
                    val pw = if (wide) A4_H else A4_W
                    val ph = if (wide) A4_W else A4_H
                    pageNo++
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, pageNo).create())
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    val scale = min((pw - 2 * MARGIN) / bmp.width, (ph - 2 * MARGIN) / bmp.height)
                    val w = bmp.width * scale
                    val h = bmp.height * scale
                    val left = (pw - w) / 2f
                    val top = (ph - h) / 2f
                    canvas.drawBitmap(bmp, null, RectF(left, top, left + w, top + h), paint)
                    doc.finishPage(page)
                    bmp.recycle()
                }
                withContext(Dispatchers.Main) { onProgress(i + 1, images.size) }
            }
            require(pageNo > 0) { "None of the photos could be opened" }
            save(ctx, cleanName(name)) { out -> doc.writeTo(out) }
        } finally {
            doc.close()
        }
    }

    /** Loads a photo upright and no bigger than MAX_PIXELS on its longest side. */
    private fun decode(ctx: Context, uri: Uri): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 28) {
            val src = if (uri.scheme == "file") {
                ImageDecoder.createSource(File(uri.path!!))
            } else {
                ImageDecoder.createSource(ctx.contentResolver, uri)
            }
            ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val s = min(1f, MAX_PIXELS.toFloat() / max(info.size.width, info.size.height))
                decoder.setTargetSize(
                    max(1, (info.size.width * s).toInt()),
                    max(1, (info.size.height * s).toInt()),
                )
            }
        } else {
            decodeOld(ctx, uri)
        }
    } catch (e: Exception) {
        null
    }

    private fun decodeOld(ctx: Context, uri: Uri): Bitmap? {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_PIXELS) sample *= 2
        val bmp = cr.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val rotation = cr.openInputStream(uri)?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
        if (rotation == 0f) return bmp
        val turned = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotation) }, true)
        if (turned != bmp) bmp.recycle()
        return turned
    }

    /** Writes the PDF into Downloads and returns a link other apps can open. */
    private fun save(ctx: Context, fileName: String, write: (OutputStream) -> Unit): Uri {
        if (Build.VERSION.SDK_INT >= 29) {
            val cr = ctx.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Couldn't create the file")
            try {
                cr.openOutputStream(uri)?.use(write) ?: error("Couldn't write the file")
                cr.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                cr.delete(uri, null, null)
                throw e
            }
            return uri
        }
        // Android 9 and older.
        @Suppress("DEPRECATION")
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }
        var file = File(dir, fileName)
        var n = 2
        while (file.exists()) file = File(dir, fileName.removeSuffix(".pdf") + " ($n).pdf").also { n++ }
        file.outputStream().use(write)
        MediaScannerConnection.scanFile(ctx, arrayOf(file.absolutePath), arrayOf("application/pdf"), null)
        return FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
    }

    fun open(ctx: Context, uri: Uri): Boolean = try {
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/pdf")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    } catch (e: Exception) {
        false
    }

    fun share(ctx: Context, uri: Uri): Boolean = try {
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, "Share PDF").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        false
    }
}
