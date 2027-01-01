package com.example.cleaner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class CleaningTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var root: File
    private val now = 1_800_000_000_000L
    private val phone = (1..25).map { AppName("com.maker.tool$it", "Zz Tool $it") } +
        listOf(AppName("com.whatsapp", "WhatsApp"), AppName("com.adobe.reader", "Acrobat"))

    @Before fun setUp() { root = tmp.root.canonicalFile }

    private fun file(path: String, bytes: Int = 20_000, fill: Int = 1, daysOld: Int = 0) = File(root, path).apply {
        parentFile!!.mkdirs()
        writeBytes(ByteArray(bytes) { fill.toByte() })
        setLastModified(now - daysOld * Rules.DAY)
    }

    private fun sorted(leftovers: List<Item> = emptyList(), apk: ApkState = ApkState.Unknown): List<Item> {
        val all = ArrayList<Entry>(); Rules.walk(root) { all += it }
        return Rules.sort(root, all, leftovers, now, { apk })
    }

    private fun List<Item>.of(g: Group) = filter { it.group == g }.map { it.path.removePrefix(root.path + "/") }

    @Test fun duplicatesKeepOneAndPreferTheCamera() {
        file("Pictures/a.jpg", daysOld = 50); file("DCIM/Camera/b.jpg"); file("Download/c.jpg", fill = 2)
        val d = sorted().filter { it.group == Group.Duplicates }
        assertEquals(listOf("Pictures/a.jpg"), d.map { it.path.removePrefix(root.path + "/") })
        assertTrue(d[0].keeper!!.endsWith("DCIM/Camera/b.jpg"))
        assertTrue(d[0].suggested)
    }

    @Test fun copyInsideAnAppIsNotTicked() {
        file("DCIM/Camera/b.jpg"); file("Android/media/com.whatsapp/x.jpg")
        assertFalse(sorted().single().suggested)
    }

    @Test fun onlyOldThingsAreOffered() {
        file("DCIM/Screenshots/old.png", fill = 1, daysOld = 91); file("DCIM/Screenshots/new.png", fill = 2, daysOld = 89)
        file("Download/old.pdf", fill = 3, daysOld = 91); file("Download/new.pdf", fill = 4, daysOld = 5)
        val s = sorted()
        assertEquals(listOf("DCIM/Screenshots/old.png"), s.of(Group.Screenshots))
        assertEquals(listOf("Download/old.pdf"), s.of(Group.Downloads))
        assertEquals(2, s.size)
        assertTrue(s.none { it.suggested })
    }

    @Test fun installersAreTickedOnlyWhenTheAppIsInstalled() {
        file("Download/a.apk", daysOld = 200)
        assertTrue(sorted(apk = ApkState.SameOrOlder).single().suggested)
        for (s in listOf(ApkState.Newer, ApkState.NotInstalled, ApkState.Unknown)) assertFalse(sorted(apk = s).single().suggested)
    }

    @Test fun hiddenLockedAndTrashedFilesAreNeverOffered() {
        file("Download/.hidden/x.pdf", daysOld = 200); file("Android/data/app/x.apk", daysOld = 200)
        file("${Rules.TRASH}/id/item/x.apk", daysOld = 200)
        assertEquals(emptyList<Item>(), sorted())
    }

    @Test fun linksAreNotFollowed() {
        val outside = tmp.newFolder("zz-outside"); File(outside, "x.apk").writeBytes(ByteArray(10))
        val inner = File(root, "Download").apply { mkdirs() }
        Files.createSymbolicLink(File(inner, "link").toPath(), outside.toPath())
        val seen = ArrayList<Entry>(); Rules.walk(root, inner) { seen += it }
        assertEquals(0, seen.size)
    }

    @Test fun leftoverFolders() {
        for (d in listOf("DCIM", "Samsung", "WhatsApp", "Adobe", "ZzTool3", ".secret", "QQ")) file("$d/x.bin", 5)
        file("OldGame/a.bin", 5); file("OldGame/me.jpg", 6); file("Scan Pro/x.pdf", 7)
        val l = Rules.leftovers(root, phone, listOf(AppName("com.scan.pro", "Scan Pro")))
        assertEquals(setOf("OldGame", "Scan Pro"), l.map { it.name }.toSet())
        assertTrue(l.none { it.suggested })
        val game = l.first { it.name == "OldGame" }
        assertEquals(11L, game.size); assertEquals(1, game.inside!!.photos); assertTrue(game.inside!!.maybeYours)
        assertEquals("From Scan Pro, which you removed", l.first { it.name == "Scan Pro" }.note)
        // Too few apps visible: Android is hiding some, so nothing can be told.
        assertEquals(0, Rules.leftovers(root, phone.take(5), emptyList()).size)
    }

    @Test fun filesInALeftoverFolderAreOfferedOnce() {
        file("OldGame/a.apk")
        assertEquals(0, sorted(Rules.leftovers(root, phone, emptyList())).size)
    }

    @Test fun trashAndRestore() {
        val f = file("Download/old.pdf", daysOld = 91); val t = Trash(root)
        assertTrue(t.put(sorted().single(), now))
        assertFalse(f.exists())
        val x = t.list().single()
        assertEquals("old.pdf", x.name); assertEquals(f.path, x.from)
        assertEquals(f.path, t.restore(x))
        assertEquals(20_000L, f.length()); assertEquals(0, t.list().size)
    }

    @Test fun restoreNeverOverwrites() {
        val f = file("Download/old.pdf", fill = 1, daysOld = 91); val t = Trash(root)
        t.put(sorted().single(), now)
        file("Download/old.pdf", fill = 9, bytes = 3)
        assertEquals(File(root, "Download/old (restored).pdf").path, t.restore(t.list().single()))
        assertEquals(3L, f.length())
    }

    @Test fun leftoverFolderRoundTrip() {
        file("OldGame/deep/a.bin", 5); val t = Trash(root)
        assertTrue(t.put(Rules.leftovers(root, phone, emptyList()).single(), now))
        assertFalse(File(root, "OldGame").exists())
        t.restore(t.list().single())
        assertTrue(File(root, "OldGame/deep/a.bin").exists())
    }

    @Test fun nothingMovesIfItChangedSinceTheScan() {
        val t = Trash(root)
        val f = file("Download/old.pdf", daysOld = 91); val i = sorted().single()
        f.appendText("new work")
        assertFalse(t.put(i, now)); assertTrue(f.exists())
        file("OldGame/a.bin", 5); val g = Rules.leftovers(root, phone, emptyList()).single()
        file("OldGame/new.jpg", 5)
        assertFalse(t.put(g, now)); assertEquals(0, t.list().size)
    }

    @Test fun lastCopyOfAPhotoIsNotMoved() {
        val keep = file("DCIM/Camera/b.jpg"); val copy = file("Pictures/a.jpg"); val i = sorted().single()
        keep.delete()
        assertFalse(Trash(root).put(i, now)); assertTrue(copy.exists())
    }

    @Test fun trashRefusesPathsOutsideThePhone() {
        val out = Files.createTempFile("x", ".txt").toFile()
        assertFalse(Trash(root).put(Item(Group.Largest, out.path, out.length(), out.lastModified()), now))
        assertFalse(Trash(root).put(Item(Group.Largest, root.path, root.length(), root.lastModified()), now))
        assertTrue(out.delete())
    }

    @Test fun purgeOnlyAfter30Days() {
        file("Download/old.pdf", daysOld = 91); val t = Trash(root); t.put(sorted().single(), now)
        t.purge(now + 29 * Rules.DAY); assertEquals(1, t.list().size)
        t.purge(now + 31 * Rules.DAY); assertEquals(0, t.list().size)
    }

    @Test fun incompleteNoteCanStillBeRestored() {
        file("Download/old.pdf", daysOld = 91); val t = Trash(root); t.put(sorted().single(), now)
        File(root, "${Rules.TRASH}/${t.list().single().id}/info.json").writeText("{\"size\":5}")
        assertEquals(File(root, "Download/old.pdf").path, t.restore(t.list().single()))
    }

    @Test fun damagedNoteCanStillBeRestored() {
        file("Download/old.pdf", daysOld = 91); val t = Trash(root); t.put(sorted().single(), now)
        File(root, "${Rules.TRASH}/${t.list().single().id}/info.json").writeText("{")
        assertTrue(t.restore(t.list().single())!!.endsWith("Download/old.pdf"))
    }

    @Test fun blur() {
        val w = 200; val h = 200
        val sharp = IntArray(w * h) { if ((it % w / 9 + it / w / 9) % 2 == 0) 40 else 200 }
        val soft = IntArray(w * h) { (120 + 60 * Math.sin(it % w / 10.0) * Math.cos(it / w / 10.0)).toInt() }
        assertFalse(Blur.isBlurry(Blur.score(sharp, w, h)))
        assertTrue(Blur.isBlurry(Blur.score(soft, w, h)))
        assertFalse("a plain wall", Blur.isBlurry(Blur.score(IntArray(w * h) { 90 }, w, h)))
    }

    @Test fun sizes() {
        assertEquals("1.2 GB", size(1_200_000_000)); assertEquals("340 MB", size(340_000_000)); assertEquals("256 GB", size(256_000_000_000))
        assertEquals("1.0 GB", size(999_900_000)); assertNull(Rules.hash(Entry("/nope", 1, 1)))
    }

    private fun allFiles() = ArrayList<Entry>().also { l -> Rules.walk(root) { l += it } }

    @Test fun junkIsOnlyOldTemporaryFilesAndPreviews() {
        file("Download/a.crdownload", daysOld = 3); file("Download/busy.crdownload", daysOld = 1); file("Movies/x.tmp", daysOld = 9); file("app.log", daysOld = 9)
        file("DCIM/.thumbnails/1.jpg"); file("DCIM/.thumbnails/.nomedia"); file(".secret/b.tmp", daysOld = 9); file("Android/media/app/c.tmp", daysOld = 9)
        file("OldGame/d.tmp", daysOld = 9); file("Documents/real.pdf", daysOld = 9)
        val left = Rules.leftovers(root, phone, emptyList())
        val j = Rules.junk(root, allFiles(), left, now)
        assertEquals(setOf("Download/a.crdownload", "Movies/x.tmp", "app.log", "DCIM/.thumbnails/1.jpg"), j.map { it.path.removePrefix(root.path + "/") }.toSet())
        assertTrue(j.all { Trash(root).throwAway(it) })
        assertTrue(File(root, "Documents/real.pdf").exists()); assertTrue(File(root, "OldGame/d.tmp").exists())
    }

    private fun oldDir(p: String) = File(root, p).apply { mkdirs() }
    private fun age() = root.walkBottomUp().filter { it.isDirectory }.forEach { it.setLastModified(now - 5 * Rules.DAY) }

    @Test fun emptyFolders() {
        oldDir("Zed/a/b"); oldDir("Podcasts"); oldDir("DCIM/Camera"); oldDir("Android/x"); oldDir(".hid/a"); oldDir("Pictures/Trip"); file("Full/deep/x.txt", 1); oldDir("Full/none")
        age()
        val e = Rules.emptyFolders(root, now)
        assertEquals(setOf("Zed", "Pictures/Trip", "Full/none"), e.map { it.path.removePrefix(root.path + "/") }.toSet())
        file("Pictures/Trip/new.jpg") // appeared after the scan
        val t = Trash(root)
        assertEquals(listOf(false), e.filter { it.name == "Trip" }.map { t.throwAway(it) })
        assertTrue(File(root, "Pictures/Trip/new.jpg").exists())
        assertTrue(t.throwAway(e.first { it.name == "Zed" })); assertFalse(File(root, "Zed").exists())
    }

    @Test fun throwAwayRefusesYourFiles() {
        val f = file("Download/old.pdf", daysOld = 91)
        assertFalse(Trash(root).throwAway(sorted().single())); assertTrue(f.exists())
    }

    @Test fun chatsWithoutTheirBackups() {
        file("Android/media/com.whatsapp/WhatsApp/Media/a.jpg", fill = 1); file("Android/media/com.whatsapp/WhatsApp/Media/v.opus", fill = 2)
        file("Android/media/com.whatsapp/WhatsApp/Databases/msgstore.db", fill = 3, bytes = 90_000); file("Android/media/com.whatsapp/WhatsApp/Backups/w.zip", fill = 4)
        val s = sorted()
        assertEquals(1, s.of(Group.ChatPhotos).size); assertEquals(1, s.of(Group.ChatOther).size); assertEquals(2, s.size)
        assertTrue(s.none { it.suggested })
    }

    @Test fun lookAlikes() {
        fun p(n: String, min: Int, sharp: Double, print: Long) = Entry("/d/$n.jpg", 100, now + min * 60_000L) to Rules.Look(sharp, print)
        val a = 0x1234567890ABCDEFL
        val s = Rules.similar(listOf(p("a", 0, 0.3, a), p("b", 1, 0.9, a xor 3), p("c", 2, 0.5, a.inv()), p("late", 300, 0.2, a), p("plain1", 3, 0.1, 0), p("plain2", 4, 0.1, 0)))
        assertEquals(listOf("a.jpg"), s.map { it.name }); assertTrue(s[0].keeper!!.endsWith("b.jpg")); assertFalse(s[0].suggested)
    }

    @Test fun fingerprints() {
        val w = 180; val h = 160
        val a = IntArray(w * h) { (120 + 80 * Math.sin(it % w / 25.0) * Math.cos(it / w / 20.0)).toInt() }
        val brighter = IntArray(w * h) { a[it] + 9 }
        val other = IntArray(w * h) { (120 + 80 * Math.cos(it % w / 11.0 + it / w / 30.0)).toInt() }
        fun far(x: IntArray, y: IntArray) = java.lang.Long.bitCount(Blur.print(x, w, h) xor Blur.print(y, w, h))
        assertTrue(far(a, brighter) <= 2); assertTrue(far(a, other) > 10); assertEquals(0L, Blur.print(IntArray(w * h) { 90 }, w, h))
    }

    @Test fun folderSizes() {
        file("a/b/x.bin", 10); file("a/y.bin", 30); file("z.bin", 5)
        val top = Rules.inside(root.path, allFiles())
        assertEquals(listOf("a", "z.bin"), top.map { it.name }); assertEquals(40L, top[0].size); assertTrue(top[0].folder); assertFalse(top[1].folder)
        assertEquals(listOf("y.bin", "b"), Rules.inside(root.path + "/a", allFiles()).map { it.name })
    }
}
