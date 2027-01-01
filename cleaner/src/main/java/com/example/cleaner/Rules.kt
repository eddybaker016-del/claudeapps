package com.example.cleaner

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/** One file found on the phone. */
data class Entry(val path: String, val size: Long, val modified: Long) {
    val name get() = path.substringAfterLast('/')
    val ext get() = name.substringAfterLast('.', "").lowercase()
}

enum class Group { Duplicates, Similar, Blurry, Screenshots, Videos, ChatPhotos, ChatVideos, ChatOther, Junk, Empty, Leftovers, Installers, Downloads, Largest }

/** Groups that hold nothing of yours. These are deleted for good, not moved to the trash. */
val THROWAWAY = setOf(Group.Junk, Group.Empty)

/** Something you could clean. [size], [modified] and [count] let the trash check that nothing changed since the scan. */
data class Item(
    val group: Group,
    val path: String,
    val size: Long,
    val modified: Long,
    val note: String = "",
    /** Ticked as soon as it is found. Only for things that are surely safe. */
    val suggested: Boolean = false,
    /** For a copy or a look-alike: the photo that stays. */
    val keeper: String? = null,
    /** For a folder: what is in it. */
    val inside: Inside? = null,
) {
    val name get() = path.substringAfterLast('/')
}

data class Inside(val photos: Int, val videos: Int, val sounds: Int, val documents: Int, val others: Int, val size: Long, val readable: Boolean) {
    val count get() = photos + videos + sounds + documents + others
    /** Pictures, recordings and documents may be your own, not the app's. */
    val maybeYours get() = photos + videos + sounds + documents > 0
}

data class AppName(val pkg: String, val label: String)

/** What an installer file holds, compared with the phone. */
enum class ApkState { SameOrOlder, Newer, NotInstalled, Unknown }

/** All decisions about what may be offered for cleaning. No Android code here, so it is all tested. */
object Rules {
    const val DAY = 24 * 60 * 60 * 1000L
    const val OLD = 90 * DAY
    const val BIG_VIDEO = 100_000_000L
    const val BIG_FILE = 50_000_000L
    const val TRASH = ".CleanerTrash"

    private val PHOTO = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp", "dng", "avif")
    private val VIDEO = setOf("mp4", "mkv", "mov", "webm", "3gp", "avi", "m4v", "ts")
    private val SOUND = setOf("mp3", "m4a", "wav", "ogg", "opus", "flac", "aac", "amr", "3ga")
    private val DOCUMENT = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "odt", "csv", "rtf", "zip", "vcf", "gpx")
    private val APK = setOf("apk", "apks", "xapk", "apkm")

    /** Folders that come with Android or Samsung. They are never offered as leftovers. */
    private val SYSTEM_FOLDERS = setOf(
        "android", "dcim", "pictures", "movies", "music", "download", "downloads", "documents", "alarms", "notifications",
        "ringtones", "podcasts", "audiobooks", "recordings", "samsung", "smartswitch", "knox", "playlists", "bluetooth",
        "voicerecorder", "sounds", "call", "callrecordings", "quickshare", "nearbyshare", "lostdir", "screenshots", "camera", "data", "obb",
        "backup", "backups", "themes", "customsounds", "myfiles", "smartthings", "sdcard", "system",
    )

    fun isPhoto(e: Entry) = e.ext in PHOTO
    fun isVideo(e: Entry) = e.ext in VIDEO
    fun isMedia(e: Entry) = isPhoto(e) || isVideo(e)
    fun isApk(e: Entry) = e.ext in APK

    fun isScreenshot(e: Entry) = isPhoto(e) &&
        (e.path.contains("/Screenshots/", true) || e.name.startsWith("Screenshot", true))

    /** Every file under [dir]. Never follows links, and leaves out Android's locked folders and our own trash. */
    fun walk(root: File, dir: File = root, onUnreadable: (File) -> Unit = {}, onFile: (Entry) -> Unit) {
        val todo = ArrayDeque(listOf(dir))
        while (todo.isNotEmpty()) {
            val d = todo.removeLast()
            val list = d.listFiles()
            if (list == null) { onUnreadable(d); continue }
            for (f in list) {
                if (Files.isSymbolicLink(f.toPath())) continue
                if (f.isDirectory) {
                    val rel = f.path.removePrefix(root.path + "/")
                    if (rel != TRASH && rel != "Android/data" && rel != "Android/obb") todo.addLast(f)
                } else onFile(Entry(f.path, f.length(), f.lastModified()))
            }
        }
    }

    fun look(root: File, dir: File): Inside {
        var p = 0; var v = 0; var s = 0; var d = 0; var o = 0; var size = 0L; var ok = true
        walk(root, dir, onUnreadable = { ok = false }) { e ->
            size += e.size
            when {
                isPhoto(e) -> p++
                isVideo(e) -> v++
                e.ext in SOUND -> s++
                e.ext in DOCUMENT -> d++
                else -> o++
            }
        }
        return Inside(p, v, s, d, o, size, ok)
    }

    // ---- Leftover folders ----

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    private fun words(s: String) = s.replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase()
        .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 4 }.toSet()

    /** True if the folder could belong to an app on the phone. When in doubt it says yes, so the folder is left alone. */
    fun belongs(folder: String, apps: List<AppName>): Boolean {
        val n = norm(folder)
        if (n.length < 3 || n in SYSTEM_FOLDERS || folder.startsWith(".")) return true
        val w = words(folder)
        return apps.any { a ->
            val label = norm(a.label)
            norm(a.pkg).contains(n) || label.contains(n) || label.length >= 4 && n.contains(label) ||
                a.pkg.lowercase() == folder.lowercase() ||
                w.any { it in words(a.label) || it in a.pkg.lowercase().split('.') }
        }
    }

    /** Folders at the top of the phone's storage with no matching app. [removed] are apps Cleaner saw before that are gone now. */
    fun leftovers(root: File, apps: List<AppName>, removed: List<AppName>): List<Item> {
        // A phone always has many apps. A short list means Android hid some, and then nothing can be told.
        if (apps.size < 20) return emptyList()
        return root.listFiles().orEmpty()
            .filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) && !belongs(it.name, apps) }
            .mapNotNull { d ->
                val inside = look(root, d)
                if (!inside.readable || inside.count == 0) return@mapNotNull null // an empty one is offered as empty
                val from = removed.firstOrNull { belongs(d.name, listOf(it)) }
                Item(
                    Group.Leftovers, d.path, inside.size, d.lastModified(),
                    if (from != null) "From ${from.label}, which you removed" else "No app with this name",
                    inside = inside,
                )
            }
            .sortedByDescending { it.size }
    }

    // ---- Junk ----

    private val TEMP = setOf("tmp", "temp", "crdownload", "part", "partial", "log")

    /** Temporary files, logs, downloads that never finished, and small previews the gallery makes again by itself. */
    fun junk(root: File, all: List<Entry>, leftovers: List<Item>, now: Long): List<Item> = all.mapNotNull { e ->
        val rel = e.path.removePrefix(root.path + "/")
        if (rel.startsWith("Android/") || leftovers.any { e.path.startsWith(it.path + "/") }) return@mapNotNull null
        val folders = rel.split('/').dropLast(1)
        val note = when {
            ".thumbnails" in folders -> if (e.name.startsWith(".")) null else "Old preview"
            folders.any { it.startsWith(".") } -> null
            // A file still being written is newer than this.
            e.ext in TEMP && now - e.modified > 2 * DAY -> if (e.ext == "log") "Log" else if (e.ext.startsWith("t")) "Temporary file" else "Unfinished download"
            else -> null
        }
        note?.let { Item(Group.Junk, e.path, e.size, e.modified, it, true) }
    }

    /** Folders with no file anywhere inside. Android's own folders stay, and so do new ones. */
    fun emptyFolders(root: File, now: Long): List<Item> {
        val out = ArrayList<Item>()
        /** True if [d] holds no file at all. */
        fun visit(d: File, depth: Int): Boolean {
            val list = d.listFiles() ?: return false
            val empty = list.map { f -> if (Files.isSymbolicLink(f.toPath()) || !f.isDirectory) false else if (f.name.startsWith(".") || depth == 0 && f.name == "Android") false else visit(f, depth + 1) }
            val all = empty.all { it }
            val mayGo = all && depth > 0 && norm(d.name) !in SYSTEM_FOLDERS && now - d.lastModified() > DAY
            if (!mayGo) list.forEachIndexed { i, f -> if (empty[i] && norm(f.name) !in SYSTEM_FOLDERS && now - f.lastModified() > DAY) out += Item(Group.Empty, f.path, 0, f.lastModified(), "Empty folder", true) }
            return mayGo
        }
        visit(root, 0)
        return out
    }

    // ---- Chats ----

    private val CHAT = listOf("Android/media/com.whatsapp", "WhatsApp/", "Telegram/", "Android/media/org.telegram", "Pictures/Telegram/", "Movies/Telegram/", "Pictures/Messenger/", "Movies/Messenger/", "Android/media/com.facebook.orca/", "Pictures/Signal/", "Movies/Signal/", "Pictures/Viber/", "Android/media/com.viber")

    /** Photos, videos and voice messages kept by chat apps. Never their message backups. */
    fun isChat(root: File, e: Entry): Boolean {
        val rel = e.path.removePrefix(root.path + "/")
        return CHAT.any { rel.startsWith(it) } && !rel.contains("/Databases/") && !rel.contains("/Backups/")
    }

    // ---- Look-alikes ----

    /** What was measured in a photo: how sharp it is, and a fingerprint of the picture (0 if it is too plain to compare). */
    data class Look(val sharp: Double, val print: Long)

    /** Photos taken within an hour of each other that look nearly the same. The sharpest one stays. */
    fun similar(photos: List<Pair<Entry, Look>>): List<Item> {
        val list = photos.filter { it.second.print != 0L }.sortedBy { it.first.modified }
        val group = IntArray(list.size) { it }
        fun top(i: Int): Int { var x = i; while (group[x] != x) x = group[x]; return x }
        for (i in list.indices) for (j in maxOf(0, i - 12) until i)
            if (list[i].first.modified - list[j].first.modified < 3_600_000 && java.lang.Long.bitCount(list[i].second.print xor list[j].second.print) <= 6) group[top(i)] = top(j)
        return list.indices.groupBy { top(it) }.values.filter { it.size > 1 }.flatMap { g ->
            val best = g.map { list[it] }.sortedWith(compareByDescending<Pair<Entry, Look>> { it.second.sharp }.thenByDescending { it.first.size }).first().first
            g.map { list[it].first }.filter { it != best }.map { Item(Group.Similar, it.path, it.size, it.modified, keeper = best.path) }
        }
    }

    // ---- Folder sizes ----

    data class Sized(val name: String, val path: String, val size: Long, val folder: Boolean, val files: Int)

    /** What is directly inside [dir], biggest first. */
    fun inside(dir: String, all: List<Entry>): List<Sized> {
        val at = "$dir/"
        return all.filter { it.path.startsWith(at) }.groupBy { it.path.substring(at.length).substringBefore('/') }
            .map { (n, l) -> Sized(n, at + n, l.sumOf { it.size }, l.size > 1 || l[0].path != at + n, l.size) }.sortedByDescending { it.size }
    }

    // ---- Files ----

    /** Sorts all files into groups. A file is offered at most once. */
    fun sort(
        root: File, all: List<Entry>, leftovers: List<Item>, now: Long,
        apkState: (Entry) -> ApkState, hash: (Entry) -> String? = ::hash,
    ): List<Item> {
        val base = root.path + "/"
        // Hidden files and folders belong to apps. Files in a leftover folder are offered with that folder.
        val files = all.filter { e ->
            !e.path.removePrefix(base).split('/').any { it.startsWith(".") } && leftovers.none { e.path.startsWith(it.path + "/") }
        }
        val used = HashSet<String>()
        val out = ArrayList<Item>()
        fun inApp(e: Entry) = e.path.startsWith(base + "Android/")

        for (same in duplicates(files.filter(::isMedia), hash)) {
            val keep = same.sortedWith(compareBy({ !it.path.startsWith(base + "DCIM/") }, { inApp(it) }, { it.modified }, { it.path.length }, { it.path })).first()
            used += keep.path
            for (e in same) if (e != keep) {
                used += e.path
                // A copy inside an app's own folder (a chat app, for example) may still be shown by that app: not ticked.
                out += Item(Group.Duplicates, e.path, e.size, e.modified, if (inApp(e)) "Used by an app" else "", !inApp(e), keep.path)
            }
        }
        fun add(g: Group, e: Entry, note: String = "", on: Boolean = false) { if (used.add(e.path)) out += Item(g, e.path, e.size, e.modified, note, on) }

        for (e in files.sortedByDescending { it.size }) if (isChat(root, e))
            add(if (isPhoto(e)) Group.ChatPhotos else if (isVideo(e)) Group.ChatVideos else Group.ChatOther, e, if (now - e.modified > OLD) "Older than 3 months" else "")
        for (e in files) if (isScreenshot(e) && now - e.modified > OLD) add(Group.Screenshots, e)
        for (e in files.filter { isVideo(it) && it.size >= BIG_VIDEO }.sortedByDescending { it.size }) add(Group.Videos, e)
        for (e in files) if (isApk(e) && !inApp(e)) when (apkState(e)) {
            ApkState.SameOrOlder -> add(Group.Installers, e, "Already installed", true)
            ApkState.Newer -> add(Group.Installers, e, "Newer than the app on your phone")
            ApkState.NotInstalled -> add(Group.Installers, e, "This app is not installed")
            ApkState.Unknown -> add(Group.Installers, e, "Installer file")
        }
        for (e in files.sortedByDescending { it.size })
            if (e.path.startsWith(base + "Download/") && now - e.modified > OLD) add(Group.Downloads, e)
        for (e in files.filter { !isMedia(it) && !inApp(it) && it.size >= BIG_FILE }.sortedByDescending { it.size }.take(50)) add(Group.Largest, e)
        return out
    }

    /** Groups of files that are the same, byte for byte. */
    fun duplicates(files: List<Entry>, hash: (Entry) -> String?): List<List<Entry>> =
        files.filter { it.size > 10_000 }.groupBy { it.size }.values.filter { it.size > 1 }
            .flatMap { same -> same.mapNotNull { e -> hash(e)?.let { it to e } }.groupBy({ it.first }, { it.second }).values.filter { it.size > 1 } }

    fun hash(e: Entry): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        File(e.path).inputStream().use { s ->
            val b = ByteArray(256 * 1024)
            while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /** Camera photos worth checking for blur, newest first. */
    fun blurCandidates(root: File, all: List<Entry>, taken: Set<String>) = all
        .filter { it.path.startsWith(root.path + "/DCIM/") && isPhoto(it) && it.ext != "gif" && !isScreenshot(it) && !it.path.contains("/.") && it.path !in taken }
        .sortedByDescending { it.modified }
}

/** 1.2 GB, 340 MB... in the same units as the phone's own settings. */
fun size(bytes: Long): String = when {
    bytes >= 999_500_000 -> (bytes / 1e9).let { if (it >= 99.95) "%.0f GB".format(it) else "%.1f GB".format(it) }
    bytes >= 999_500 -> "%.0f MB".format(bytes / 1e6)
    bytes > 0 -> "%.0f KB".format(maxOf(1.0, bytes / 1e3))
    else -> "0 MB"
}
