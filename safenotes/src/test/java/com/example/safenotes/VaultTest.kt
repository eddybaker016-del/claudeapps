package com.example.safenotes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.concurrent.thread

/** All passwords and notes here are made up. */
class VaultTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun note(id: String, text: String, updated: Long = 1) = Note(id, "t", text, 1, updated, false)
    private fun vault(name: String = "a") = Vault(File(tmp.root, name))

    /** Leaving the app locks it, and that can happen while the new password is still being worked on. */
    @Test fun lockingWhileThePasswordChangesKeepsTheNotesReadable() {
        val v = vault()
        v.create("old password".toCharArray())
        v.save(note("one", "hello"))
        val work = thread { v.changePassword("new password".toCharArray()) }
        Thread.sleep(100)
        v.lock()
        work.join()
        v.unlock("new password".toCharArray())
        assertEquals("hello", v.loadAll().single().body)
        assertFalse(v.checkPassword("old password".toCharArray()))
    }

    @Test fun aBackupOnlyReplacesOlderNotes() {
        val v = vault()
        v.create("password 1".toCharArray())
        v.saveAll(listOf(note("one", "old", 1), note("two", "gone", 1)))
        val backup = v.exportBackup()
        v.save(note("one", "new", 5))
        v.delete("two")
        assertEquals(1, v.importBackup(backup, "password 1".toCharArray()))
        assertEquals(mapOf("one" to "new", "two" to "gone"), v.loadAll().associate { it.id to it.body })

        val fresh = vault("b")
        assertEquals(2, fresh.importBackup(backup, "password 1".toCharArray()))
        fresh.lock()
        fresh.unlock("password 1".toCharArray())
        assertEquals(2, fresh.loadAll().size)
    }
}
