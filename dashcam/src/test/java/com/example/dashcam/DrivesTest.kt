package com.example.dashcam

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.text.SimpleDateFormat
import java.util.Locale

class DrivesTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A clip that starts at [start] and was last written [seconds] later. */
    private fun clip(start: String, seconds: Int, cam: String = "back"): Clip {
        val stamp = "2026-12-30_$start"
        val at = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).parse(stamp)!!.time
        val f = tmp.newFile("${stamp}_$cam.mp4")
        f.setLastModified(at + seconds * 1000L)
        return Clip(f, false)
    }

    @Test fun piecesOfOneDriveBecomeOneVideo() {
        val clips = listOf(clip("18-00-00", 180), clip("18-03-00", 181), clip("18-06-00", 40), clip("19-00-00", 60))
        val drives = Drives.group(clips.shuffled())
        assertEquals(listOf(1, 3), drives.map { it.pieces.size })
        assertEquals("2026-12-30_18-00-00", drives[1].stamp)
        assertEquals(listOf("18-00-00", "18-03-00", "18-06-00"), drives[1].pieces.map { it.stamp.substringAfter('_') })
    }

    @Test fun anotherCameraIsAnotherDrive() {
        val drives = Drives.group(listOf(clip("18-00-00", 180), clip("18-03-00", 60, "front")))
        assertEquals(2, drives.size)
    }

    @Test fun backAndFrontStayTogether() {
        val clips = listOf("back", "front").flatMap { listOf(clip("18-00-00", 180, it), clip("18-03-00", 60, it)) }
        val drive = Drives.group(clips).single()
        assertEquals(listOf(2, 2), drive.pieces.map { it.clips.size })
    }

    @Test fun onlyAClipOfThisRecordingIsBeingFilmed() {
        val at = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).parse("2026-12-30_19-00-00")!!.time + 700
        val old = clip("18-00-00", 180)
        assertEquals(emptySet<String>(), Drives.filming(listOf(old), setOf("back"), at))
        val now = clip("19-00-00", 5)
        assertEquals(setOf(now.file.path), Drives.filming(listOf(old, now), setOf("back"), at))
    }

    @Test fun thePieceBeingFilmedStandsAlone() {
        val now = clip("18-06-00", 5)
        val drives = Drives.group(listOf(clip("18-00-00", 180), clip("18-03-00", 180), now), setOf(now.file.path))
        assertEquals(listOf(1, 2), drives.map { it.pieces.size })
    }
}
