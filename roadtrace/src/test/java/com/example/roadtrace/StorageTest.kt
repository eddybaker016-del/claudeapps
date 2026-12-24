package com.example.roadtrace

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.GZIPInputStream

class StorageTest {
    @get:Rule val dir = TemporaryFolder()
    private val live get() = File(dir.root, "a.jsonl")
    private val drive get() = File(dir.root, "a.json.gz")
    private val info get() = File(dir.root, "a.info.json")

    private fun record(points: Int) = live.writeText(
        (0 until points).joinToString("") { "{\"t\":${1000L * it},\"lat\":10.0,\"lon\":${20 + it * 0.001}}\n" } + "{\"t\":99, \"la",
    )

    @Test
    fun aFinishedDriveReplacesItsRecording() {
        record(3)
        Storage.finish(live, drive, info, "a")
        val saved = JSONObject(GZIPInputStream(drive.inputStream()).bufferedReader().readText())
        assertEquals(3, saved.getJSONArray("points").length())
        assertEquals(3, JSONObject(info.readText()).getInt("points"))
        assertEquals(listOf("a.info.json", "a.json.gz"), dir.root.list()!!.sorted())
    }

    @Test
    fun theRecordingStaysWhenTheDriveCannotBeSaved() {
        record(3)
        File(drive, "in the way").mkdirs() // the finished file can't take this name
        Storage.finish(live, drive, info, "a")
        assertTrue(live.exists())
        assertFalse(info.exists())
        drive.deleteRecursively()
        Storage.finish(live, drive, info, "a")
        assertTrue(drive.isFile && info.exists())
        assertFalse(live.exists())
    }

    @Test
    fun aRecordingWithoutADriveIsDropped() {
        record(1)
        Storage.finish(live, drive, info, "a")
        assertEquals(0, dir.root.list()!!.size)
    }

    @Test
    fun onlyFilesAreTakenFromAGitHubFolder() {
        val answer = """{"sha":"x","tree":[{"path":"a.json","type":"blob","sha":"1"},{"path":"old","type":"tree","sha":"2"}],"truncated":false}"""
        assertEquals(mapOf("a.json" to "1"), treeFiles(answer))
    }
}
