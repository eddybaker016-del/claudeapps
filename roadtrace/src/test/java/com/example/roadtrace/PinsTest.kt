package com.example.roadtrace

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Made-up places only. */
class PinsTest {
    @get:Rule val dir = TemporaryFolder()
    private val file get() = File(dir.root, "pins.json")
    private fun pin(id: String, time: Long = 1) = Pin(id, 10.0, 20.0, time, "", "", emptyList())

    @Test
    fun pinsComeBackAsTheyWereNewestFirst() {
        val full = Pin("b", 1.5, -2.5, 9, "Name", "Note", listOf("b_1.jpg"), 3, "⭐")
        changePins(file) { it + pin("a") }
        changePins(file) { it + full }
        assertEquals(listOf(full, pin("a")), readPins(file))
        assertEquals(listOf("pins.json"), dir.root.list()!!.toList())
    }

    @Test
    fun changesAtTheSameTimeAllStay() {
        val threads = List(8) { t -> Thread { repeat(10) { i -> changePins(file) { it + pin("$t-$i") } } } }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertEquals(80, readPins(file).size)
    }

    @Test
    fun unreadablePinsAreSetAsideNotOverwritten() {
        file.writeText("[{\"id\":\"a\"") // the phone died while writing
        changePins(file) { it + pin("b") }
        assertEquals(listOf(pin("b")), readPins(file))
        assertEquals("[{\"id\":\"a\"", File(dir.root, "pins.json.damaged").readText())
    }
}
