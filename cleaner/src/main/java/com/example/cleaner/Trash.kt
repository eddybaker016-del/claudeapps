package com.example.cleaner

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

data class Trashed(val id: String, val from: String, val size: Long, val at: Long, val payload: File) {
    val name get() = from.substringAfterLast('/')
}

/**
 * The 30 day trash: a hidden folder at the top of the phone's storage. Each thing has its own folder there, with a small
 * note saying where it came from, so one damaged note can never lose the rest. Moving is a rename, so it is instant and
 * either happens completely or not at all.
 */
class Trash(private val root: File) {
    private val dir = File(root, Rules.TRASH)

    fun put(i: Item, now: Long): Boolean {
        val f = File(i.path)
        if (!unchanged(i, f)) return false
        val slot = File(dir, UUID.randomUUID().toString())
        if (!slot.mkdirs()) return false
        runCatching { File(dir, ".nomedia").createNewFile() } // keeps galleries out
        return try {
            File(slot, INFO).writeText(JSONObject().put("from", f.path).put("size", i.size).put("at", now).toString())
            val to = File(slot, "item").apply { mkdir() }
            f.renameTo(File(to, f.name)).also { if (!it) wipe(slot) }
        } catch (e: IOException) {
            if (f.exists()) wipe(slot)
            false
        }
    }

    /** Only moves what was scanned: same size, same date, and for a duplicate the file that stays must still be there. */
    private fun unchanged(i: Item, f: File): Boolean {
        if (!f.path.startsWith(root.path + "/") || "/../" in f.path || f.path.startsWith(dir.path) || Files.isSymbolicLink(f.toPath())) return false
        if (i.inside != null) return f.isDirectory && f.parentFile == root && Rules.look(root, f) == i.inside
        if (!f.isFile || f.length() != i.size || f.lastModified() != i.modified) return false
        return i.keeper == null || File(i.keeper).let { it.isFile && (i.group != Group.Duplicates || it.length() == i.size) }
    }

    /** Deletes junk, empty folders and installers for good. Anything else, or anything that changed, is refused. */
    fun throwAway(i: Item): Boolean {
        val f = File(i.path)
        if (i.group == Group.Empty) {
            if (!f.path.startsWith(root.path + "/") || f.path.startsWith(dir.path) || Files.isSymbolicLink(f.toPath())) return false
            // delete() refuses a folder that holds something, so a file that appeared meanwhile is safe.
            return f.walkBottomUp().filter { it.isDirectory }.toList().all { it.delete() }
        }
        return (i.group == Group.Junk || i.group == Group.Installers) && unchanged(i, f) && f.delete()
    }

    fun list(): List<Trashed> = dir.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { slot ->
        val payload = File(slot, "item").listFiles()?.firstOrNull() ?: return@mapNotNull null
        // Without a complete note, it can still be restored, to Download.
        runCatching {
            val j = JSONObject(File(slot, INFO).readText())
            Trashed(slot.name, j.getString("from"), j.getLong("size"), j.getLong("at"), payload)
        }.getOrElse { Trashed(slot.name, File(root, "Download/${payload.name}").path, payload.length(), slot.lastModified(), payload) }
    }.sortedByDescending { it.at }

    /** Puts it back where it was. If something else has that name now, it goes beside it. Returns the new path. */
    fun restore(t: Trashed): String? {
        val want = File(t.from)
        want.parentFile?.mkdirs()
        var to = want
        var n = 1
        while (to.exists()) {
            val tail = if (n == 1) " (restored)" else " (restored $n)"
            to = File(want.parentFile, if (t.payload.isDirectory || '.' !in want.name) want.name + tail else "${want.nameWithoutExtension}$tail.${want.extension}")
            n++
        }
        if (!t.payload.renameTo(to)) return null
        wipe(File(dir, t.id))
        return to.path
    }

    fun delete(items: List<Trashed>) = items.forEach { wipe(File(dir, it.id)) }

    /** Deletes for good what has been here for 30 days. */
    fun purge(now: Long) = delete(list().filter { now - it.at > 30 * Rules.DAY })

    private fun wipe(slot: File) {
        // Only ever inside our own folder, and a link is removed without touching what it points to.
        if (slot.parentFile != dir || !slot.exists()) return
        runCatching {
            Files.walkFileTree(slot.toPath(), object : SimpleFileVisitor<Path>() {
                override fun visitFile(p: Path, a: BasicFileAttributes) = FileVisitResult.CONTINUE.also { Files.delete(p) }
                override fun postVisitDirectory(p: Path, e: IOException?) = FileVisitResult.CONTINUE.also { Files.delete(p) }
            })
        }
    }

    private companion object { const val INFO = "info.json" }
}
