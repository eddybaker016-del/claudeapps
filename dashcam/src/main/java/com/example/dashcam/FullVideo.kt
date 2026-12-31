package com.example.dashcam

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.FileDescriptor
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlin.coroutines.cancellation.CancellationException

/**
 * Joins the short clips of a drive into one MP4. The filmed picture and sound are copied as they
 * are, so nothing is lost and it takes seconds, not the length of the drive.
 */
object FullVideo {
    /** Phones and other apps often refuse MP4 files over 4 GB, so a longer drive becomes parts. */
    private const val MAX_BYTES = 3_800L * 1024 * 1024

    /**
     * Splits a drive's clips into the videos to write. One is enough unless the phone was turned
     * while filming, the format changed, or the video would pass 3.8 GB. Unreadable clips (the
     * phone died while filming) are left out.
     */
    fun plan(files: List<File>): List<List<File>> {
        val parts = mutableListOf<MutableList<File>>()
        var last: List<Any?>? = null
        var bytes = 0L
        for (f in files) {
            val shape = runCatching { shapeOf(f) }.getOrNull() ?: continue
            if (last != shape || bytes + f.length() > MAX_BYTES) {
                parts += mutableListOf<File>()
                bytes = 0L
            }
            parts.last() += f
            bytes += f.length()
            last = shape
        }
        return parts
    }

    /** What must be the same for two clips to share one video. Null without a picture. */
    private fun shapeOf(file: File): List<Any?>? = open(file) { ex ->
        val tracks = (0 until ex.trackCount).map { ex.getTrackFormat(it) }.sortedBy { it.getString(MediaFormat.KEY_MIME) }
        if (tracks.none { it.isVideo() }) return@open null
        tracks.flatMap { t ->
            listOf(
                t.getString(MediaFormat.KEY_MIME),
                t.int(MediaFormat.KEY_WIDTH), t.int(MediaFormat.KEY_HEIGHT), t.int(MediaFormat.KEY_ROTATION),
                t.int(MediaFormat.KEY_SAMPLE_RATE), t.int(MediaFormat.KEY_CHANNEL_COUNT),
                // The decoder's setup data. Compared by content, not by object.
                t.getByteBuffer("csd-0")?.bytes(), t.getByteBuffer("csd-1")?.bytes(),
            )
        }
    }

    /**
     * Writes [files] (one part of a [plan]) as one MP4 into [out]. [onBytes] hears how many bytes
     * were copied so far; when [cancelled] turns true it stops with a CancellationException.
     */
    fun join(files: List<File>, out: FileDescriptor, onBytes: (Long) -> Unit, cancelled: () -> Boolean) {
        val muxer = MediaMuxer(out, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            // Track number in the joined video, by kind.
            val tracks = mutableMapOf<String, Int>()
            val lastTime = mutableMapOf<Int, Long>()
            var buffer = ByteBuffer.allocateDirect(1 shl 20)
            open(files.first()) { ex ->
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i)
                    f.int(MediaFormat.KEY_ROTATION)?.let { if (f.isVideo()) muxer.setOrientationHint(it) }
                    tracks[f.kind()] = muxer.addTrack(f)
                }
            }
            muxer.start()
            started = true
            var copied = 0L
            var offset = 0L
            val info = MediaCodec.BufferInfo()
            for (file in files) {
                var end = offset
                open(file) { ex ->
                    val map = (0 until ex.trackCount).associateWith { tracks.getValue(ex.getTrackFormat(it).kind()) }
                    var length = 0L
                    map.keys.forEach {
                        val f = ex.getTrackFormat(it)
                        if (f.containsKey(MediaFormat.KEY_DURATION)) length = maxOf(length, f.getLong(MediaFormat.KEY_DURATION))
                        ex.selectTrack(it)
                    }
                    while (true) {
                        if (cancelled()) throw CancellationException("Stopped")
                        if (ex.sampleTrackIndex < 0) break
                        if (android.os.Build.VERSION.SDK_INT >= 28 && ex.sampleSize > buffer.capacity()) {
                            buffer = ByteBuffer.allocateDirect(ex.sampleSize.toInt() * 2)
                        }
                        val size = try {
                            ex.readSampleData(buffer, 0)
                        } catch (e: IllegalArgumentException) {
                            // Android 8 can't tell the size beforehand: try once more with plenty of room.
                            buffer = ByteBuffer.allocateDirect(16 shl 20)
                            ex.readSampleData(buffer, 0)
                        }
                        if (size < 0) break
                        val track = map.getValue(ex.sampleTrackIndex)
                        val time = maxOf(offset + ex.sampleTime, (lastTime[track] ?: -1L) + 1)
                        val key = ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                        info.set(0, size, time, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        muxer.writeSampleData(track, buffer, info)
                        lastTime[track] = time
                        copied += size
                        onBytes(copied)
                        end = maxOf(end, time)
                        ex.advance()
                    }
                    end = maxOf(end, offset + length)
                }
                // Picture and sound of the next clip start together, where this one ended.
                offset = end
            }
            muxer.stop()
            started = false
        } finally {
            if (started) runCatching { muxer.stop() }
            muxer.release()
        }
    }

    private fun sharedDir(ctx: Context) = File(ctx.cacheDir, "shared").apply { mkdirs() }

    /** Clears joined copies made for sharing, once the other app has had time to read them. */
    fun tidyShared(ctx: Context) {
        val old = System.currentTimeMillis() - 60 * 60_000L
        sharedDir(ctx).listFiles().orEmpty().filter { it.lastModified() < old }.forEach { it.delete() }
    }

    fun clearShared(ctx: Context) = sharedDir(ctx).listFiles().orEmpty().forEach { it.delete() }

    /** Joined videos as files another app can be given. Empty when nothing is readable. */
    fun forSharing(ctx: Context, files: List<File>, onBytes: (Long) -> Unit, cancelled: () -> Boolean): List<File> {
        val made = mutableListOf<File>()
        try {
            var before = 0L
            val parts = plan(files)
            parts.forEachIndexed { i, part ->
                val f = File(sharedDir(ctx), name(part, i, parts.size))
                made += f
                RandomAccessFile(f, "rw").use { raf -> join(part, raf.fd, { onBytes(before + it) }, cancelled) }
                before += part.sumOf { it.length() }
            }
            return made
        } catch (e: Exception) {
            made.forEach { it.delete() }
            throw e
        }
    }

    fun hasRoom(ctx: Context, files: List<File>) = Clips.freeBytes(ctx) > files.sumOf { it.length() } + Clips.MIN_FREE_BYTES

    /** For example 2026-12-30_18-05-00_back_full.mp4, or ..._full-2.mp4 for a second part. */
    fun name(part: List<File>, index: Int, count: Int): String =
        part.first().name.removeSuffix(".mp4") + "_full" + (if (count > 1) "-${index + 1}" else "") + ".mp4"

    private fun <T> open(file: File, use: (MediaExtractor) -> T): T {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(file.path)
            return use(ex)
        } finally {
            ex.release()
        }
    }

    private fun MediaFormat.kind() = getString(MediaFormat.KEY_MIME).orEmpty().substringBefore('/')
    private fun MediaFormat.isVideo() = kind() == "video"
    private fun MediaFormat.int(key: String): Int? = if (containsKey(key)) getInteger(key) else null
    private fun ByteBuffer.bytes(): List<Byte> = duplicate().let { b -> b.rewind(); ByteArray(b.remaining()).also { b.get(it) }.toList() }
}
