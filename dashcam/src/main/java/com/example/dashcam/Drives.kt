package com.example.dashcam

import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs

/** One piece of a drive: a single video, or the back and front videos that started together. */
class Piece(val stamp: String, val clips: List<Clip>) {
    val start: Long = runCatching { SimpleDateFormat(STAMP, Locale.US).parse(stamp)!!.time }.getOrDefault(0L)
    /** A clip's file is last written the moment it ends. */
    val end: Long = clips.maxOf { it.time }
    val cameras: Set<String> = clips.map { it.name.substringAfterLast('_') }.toSet()

    private companion object {
        const val STAMP = "yyyy-MM-dd_HH-mm-ss"
    }
}

/** Everything filmed between Start and Stop: the short pieces, in the order they were filmed. */
class Drive(val pieces: List<Piece>) {
    val stamp: String = pieces.first().stamp
    val clips: List<Clip> = pieces.flatMap { it.clips }
    val paths: Set<String> = clips.map { it.file.path }.toSet()
    /** Stays the same while newer pieces are added to the end. */
    val key: String = pieces.first().clips.joinToString("|") { it.file.path }
    val size: Long = clips.sumOf { it.size }
    val anyLocked: Boolean = clips.any { it.locked }
    val allLocked: Boolean = clips.all { it.locked }
    /** Filmed time, from the clock. */
    val lengthMs: Long = pieces.sumOf { (it.end - it.start).coerceAtLeast(0L) }
}

object Drives {
    /** The next piece starts as the last one ends; stopping and starting by hand takes longer. */
    private const val MAX_GAP_MS = 4_000L

    /**
     * The clips being written now: the newest of each camera, and only if it began in this recording. The list on
     * screen can be a moment old, and then its newest clip is a finished one.
     */
    fun filming(clips: List<Clip>, tags: Set<String>, startedAt: Long): Set<String> = tags.mapNotNull { tag ->
        clips.filter { !it.locked && it.name.endsWith("_$tag.mp4") }.maxByOrNull { it.name }
            // A file name counts whole seconds, so it can look up to a second early.
            ?.takeIf { Piece(it.name.substringBeforeLast('_'), listOf(it)).start > startedAt - 1_000L }
            ?.file?.path
    }.toSet()

    /**
     * Puts the short clips of each drive back together, newest drive first. Two pieces belong to
     * the same drive when the second starts right when the first ends, with the same cameras.
     * A piece still being written ([busy]) stands on its own, so the finished ones can be watched.
     */
    fun group(clips: List<Clip>, busy: Set<String> = emptySet()): List<Drive> {
        val pieces = clips.groupBy { it.name.substringBeforeLast('_') }
            .map { (stamp, list) -> Piece(stamp, list.sortedBy { !it.name.endsWith("_${Facing.BACK.tag}.mp4") }) }
            .sortedBy { it.stamp }
        val drives = mutableListOf<MutableList<Piece>>()
        for (p in pieces) {
            val last = drives.lastOrNull()?.last()
            val follows = last != null && last.cameras == p.cameras && abs(p.start - last.end) <= MAX_GAP_MS &&
                p.clips.none { it.file.path in busy }
            if (follows) drives.last() += p else drives += mutableListOf(p)
        }
        return drives.map { Drive(it) }.reversed()
    }
}
