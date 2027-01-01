package com.example.safenotes

import android.content.Context
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** One decrypted note or saved password. Only ever lives in memory while the app is unlocked. */
data class Note(
    val id: String,
    val title: String,
    val body: String,
    val created: Long,
    val updated: Long,
    val pinned: Boolean,
    /** Set when this is a saved password rather than a note. */
    val login: Login? = null,
)

internal fun encodeNote(n: Note): ByteArray = JSONObject()
    .put("t", n.title).put("b", n.body).put("c", n.created).put("u", n.updated).put("p", n.pinned)
    .apply {
        n.login?.let {
            put("login", JSONObject().put("url", it.url).put("user", it.username).put("pw", it.password).put("old", it.previous))
        }
    }
    .toString().toByteArray()

internal fun decodeNote(id: String, bytes: ByteArray): Note {
    val j = JSONObject(String(bytes))
    val login = j.optJSONObject("login")?.let {
        Login(it.optString("url"), it.optString("user"), it.optString("pw"), it.optString("old"))
    }
    return Note(id, j.optString("t"), j.optString("b"), j.optLong("c"), j.optLong("u"), j.optBoolean("p"), login)
}

/**
 * When the text or the password last changed. Pinning doesn't count: importing from a browser compares
 * this date with the browser's, and a pinned entry would look newer than a password changed there.
 */
internal fun changedAt(old: Note?, new: Note, now: Long): Long =
    if (old != null && new == old.copy(pinned = new.pinned, updated = new.updated)) old.updated else now

class WrongPasswordException : Exception("Wrong password")

/** How the password is stretched into a key. Stored next to the vault so it can be raised later. */
data class KdfParams(val salt: ByteArray, val memoryKb: Int, val iterations: Int, val parallelism: Int) {
    fun toJson() = JSONObject()
        .put("alg", "argon2id")
        .put("salt", b64(salt))
        .put("m", memoryKb)
        .put("t", iterations)
        .put("p", parallelism)

    companion object {
        fun fresh() = KdfParams(Crypto.random(16), memoryKb = 64 * 1024, iterations = 3, parallelism = 1)
        fun fromJson(j: JSONObject): KdfParams {
            require(j.getString("alg") == "argon2id") { "Unknown key format" }
            return KdfParams(unb64(j.getString("salt")), j.getInt("m"), j.getInt("t"), j.getInt("p"))
        }
    }
}

/**
 * The crypto. Two layers:
 *  - a random 256-bit vault key encrypts every note (AES-256-GCM, fresh nonce each save);
 *  - your password, stretched with Argon2id (64 MB, 3 passes), encrypts the vault key.
 * Changing the password only re-wraps the vault key. Fingerprint unlock wraps the same
 * vault key a second time with a key that lives in the phone's secure hardware.
 */
object Crypto {
    private val rng = SecureRandom()
    private const val NONCE = 12
    private const val TAG_BITS = 128

    fun random(n: Int) = ByteArray(n).also { rng.nextBytes(it) }

    fun deriveKey(password: CharArray, p: KdfParams): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(p.salt)
            .withMemoryAsKB(p.memoryKb)
            .withIterations(p.iterations)
            .withParallelism(p.parallelism)
            .build()
        val gen = Argon2BytesGenerator()
        gen.init(params)
        val out = ByteArray(32)
        gen.generateBytes(password, out)
        return out
    }

    /** nonce || ciphertext+tag. [aad] binds the data to its place (a note can't be swapped for another). */
    fun seal(key: ByteArray, plain: ByteArray, aad: String): ByteArray {
        val nonce = random(NONCE)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        c.updateAAD(aad.toByteArray())
        return nonce + c.doFinal(plain)
    }

    fun open(key: ByteArray, sealed: ByteArray, aad: String): ByteArray {
        require(sealed.size > NONCE + 16) { "Damaged data" }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, sealed, 0, NONCE))
        c.updateAAD(aad.toByteArray())
        return c.doFinal(sealed, NONCE, sealed.size - NONCE)
    }

    const val WRAP_AAD = "safenotes-vault-key-v1"

    /** Unwraps a vault key with a password. Throws [WrongPasswordException] if it doesn't fit. */
    fun unwrap(password: CharArray, kdf: KdfParams, wrapped: ByteArray): ByteArray {
        val kek = deriveKey(password, kdf)
        try {
            return open(kek, wrapped, WRAP_AAD)
        } catch (e: AEADBadTagException) {
            throw WrongPasswordException()
        } finally {
            kek.fill(0)
        }
    }
}

internal fun b64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)
internal fun unb64(s: String): ByteArray = Base64.getDecoder().decode(s)

/**
 * The notes on disk, in the app's private storage:
 *   vault/header.json   salt, Argon2 settings, the wrapped vault key (and the fingerprint copy)
 *   vault/notes/<id>.note   one encrypted file per note
 * Nothing readable is ever written to disk.
 */
const val NOTE_FILE_AAD = "safenotes-note-file-v1"

class Vault(private val dir: File) {
    constructor(ctx: Context) : this(File(ctx.filesDir, "vault"))

    private val notesDir = File(dir, "notes")
    private val headerFile = File(dir, "header.json")

    /** The vault key while unlocked; wiped (zeroed) on lock. */
    private var key: ByteArray? = null

    val exists get() = headerFile.exists()
    val unlocked get() = key != null

    private fun header() = JSONObject(headerFile.readText())

    private fun writeHeader(j: JSONObject) {
        dir.mkdirs()
        atomicWrite(headerFile, j.toString().toByteArray())
    }

    private fun atomicWrite(f: File, bytes: ByteArray) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.outputStream().use { it.write(bytes); it.fd.sync() }
        if (!tmp.renameTo(f)) {
            f.delete()
            check(tmp.renameTo(f)) { "Couldn't save" }
        }
    }

    fun create(password: CharArray) {
        check(!exists) { "Vault already exists" }
        val vaultKey = Crypto.random(32)
        val kdf = KdfParams.fresh()
        val kek = Crypto.deriveKey(password, kdf)
        val wrapped = Crypto.seal(kek, vaultKey, Crypto.WRAP_AAD)
        kek.fill(0)
        notesDir.mkdirs()
        writeHeader(JSONObject().put("v", 1).put("kdf", kdf.toJson()).put("wrapped", b64(wrapped)))
        key = vaultKey
    }

    fun unlock(password: CharArray) {
        val h = header()
        key = Crypto.unwrap(password, KdfParams.fromJson(h.getJSONObject("kdf")), unb64(h.getString("wrapped")))
    }

    /** Unlock with a vault key that the fingerprint step already decrypted. */
    fun unlockWithKey(vaultKey: ByteArray) {
        require(vaultKey.size == 32)
        key = vaultKey
    }

    @Synchronized
    fun lock() {
        key?.fill(0)
        key = null
    }

    fun checkPassword(password: CharArray): Boolean = try {
        val h = header()
        Crypto.unwrap(password, KdfParams.fromJson(h.getJSONObject("kdf")), unb64(h.getString("wrapped"))).fill(0)
        true
    } catch (e: WrongPasswordException) {
        false
    }

    fun changePassword(newPassword: CharArray) {
        // Its own copy: stretching the password takes a second, and locking the app in that second wipes [key].
        // Wrapping the wiped key would make every note unreadable.
        val k = currentKey()
        val kdf = KdfParams.fresh()
        val wrapped = try {
            val kek = Crypto.deriveKey(newPassword, kdf)
            Crypto.seal(kek, k, Crypto.WRAP_AAD).also { kek.fill(0) }
        } finally {
            k.fill(0)
        }
        writeHeader(header().put("kdf", kdf.toJson()).put("wrapped", b64(wrapped)))
    }

    // ---- fingerprint copy of the vault key (encrypted by the hardware key in Biometrics) ----

    val bioBlob: ByteArray? get() = if (exists) header().optString("bio").takeIf { it.isNotEmpty() }?.let(::unb64) else null

    fun setBioBlob(blob: ByteArray?) {
        val h = header()
        if (blob == null) h.remove("bio") else h.put("bio", b64(blob))
        writeHeader(h)
    }

    /** A copy of the vault key, for the fingerprint step and for work that must survive a lock halfway. */
    @Synchronized
    fun currentKey(): ByteArray = key?.copyOf() ?: error("Locked")

    // ---- notes ----

    private fun aad(id: String) = "note:$id"

    fun loadAll(): List<Note> = load(key ?: error("Locked"))

    private fun load(k: ByteArray): List<Note> {
        return notesDir.listFiles { f -> f.name.endsWith(".note") }.orEmpty().mapNotNull { f ->
            val id = f.name.removeSuffix(".note")
            runCatching { decodeNote(id, Crypto.open(k, f.readBytes(), aad(id))) }.getOrNull()
        }
    }

    fun save(n: Note) = write(key ?: error("Locked"), n)

    /** Saves many at once. Works on its own copy of the key, so locking the app halfway can't damage anything. */
    fun saveAll(list: List<Note>) {
        val k = currentKey()
        try {
            list.forEach { write(k, it) }
        } finally {
            k.fill(0)
        }
    }

    private fun write(k: ByteArray, n: Note) {
        notesDir.mkdirs()
        atomicWrite(File(notesDir, "${n.id}.note"), Crypto.seal(k, encodeNote(n), aad(n.id)))
    }

    fun delete(id: String) {
        val f = File(notesDir, "$id.note")
        if (f.exists()) {
            // Overwrite before deleting, so the old ciphertext isn't simply left in free space.
            runCatching { f.writeBytes(Crypto.random(f.length().toInt())) }
            f.delete()
        }
    }

    fun newId(): String = UUID.randomUUID().toString()

    // ---- single-note files (.snote) from the short-lived per-note export: still open them ----

    /** True if [bytes] look like a single-note file rather than a full backup. */
    fun isNoteFile(bytes: ByteArray): Boolean =
        runCatching { JSONObject(String(bytes)).optString("type") == "safenotes-note" }.getOrDefault(false)

    /** Opens a .snote file with its password and adds it as a new note. Returns the note. */
    fun importNoteFile(bytes: ByteArray, filePassword: CharArray): Note {
        val j = JSONObject(String(bytes))
        require(j.optString("type") == "safenotes-note") { "That isn't a Safe Notes note file" }
        val kdf = KdfParams.fromJson(j.getJSONObject("kdf"))
        val k = Crypto.deriveKey(filePassword, kdf)
        val plain = try {
            Crypto.open(k, unb64(j.getString("data")), NOTE_FILE_AAD)
        } catch (e: javax.crypto.AEADBadTagException) {
            throw WrongPasswordException()
        } finally {
            k.fill(0)
        }
        val now = System.currentTimeMillis()
        // Always a new note (new id), so opening the same file twice never overwrites anything.
        val n = decodeNote(newId(), plain).copy(updated = now)
        saveAll(listOf(n))
        return n
    }

    // ---- backup: the same encrypted files bundled into one file. Still locked by the password. ----

    /**
     * All notes in one file, locked with the app password (no extra password to remember).
     * The notes stay exactly as encrypted on the phone, bundled with the password-wrapped key.
     * The fingerprint copy is never included, so the file only opens with the password.
     */
    fun exportBackup(): ByteArray {
        val h = header()
        val notes = JSONArray()
        notesDir.listFiles { f -> f.name.endsWith(".note") }.orEmpty().forEach { f ->
            notes.put(JSONObject().put("id", f.name.removeSuffix(".note")).put("data", b64(f.readBytes())))
        }
        return JSONObject()
            .put("type", "safenotes-backup").put("v", 1)
            .put("kdf", h.getJSONObject("kdf")).put("wrapped", h.getString("wrapped"))
            .put("notes", notes)
            .toString().toByteArray()
    }

    /**
     * Reads a backup with the password it was made with. If there is no vault yet, the backup
     * becomes the vault (same password). Otherwise its notes are merged in (newer copy wins).
     * Returns how many notes were added or updated.
     */
    fun importBackup(bytes: ByteArray, backupPassword: CharArray): Int {
        val j = JSONObject(String(bytes))
        require(j.optString("type") == "safenotes-backup") { "That isn't a Safe Notes backup" }
        val kdf = KdfParams.fromJson(j.getJSONObject("kdf"))
        val wrapped = unb64(j.getString("wrapped"))
        val backupKey = Crypto.unwrap(backupPassword, kdf, wrapped)
        val arr = j.getJSONArray("notes")
        val incoming = (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val id = o.getString("id")
            require(id.matches(Regex("[A-Za-z0-9-]{1,64}"))) { "Damaged backup" }
            runCatching { decodeNote(id, Crypto.open(backupKey, unb64(o.getString("data")), aad(id))) }.getOrNull()
        }
        if (!exists) {
            notesDir.mkdirs()
            writeHeader(JSONObject().put("v", 1).put("kdf", kdf.toJson()).put("wrapped", b64(wrapped)))
            key = backupKey
            saveAll(incoming)
            return incoming.size
        }
        backupKey.fill(0)
        // One copy of the key from start to end, so locking the app halfway can't make a note unreadable.
        val k = currentKey()
        try {
            val mine = load(k).associateBy { it.id }
            val newer = incoming.filter { note -> mine[note.id].let { it == null || note.updated > it.updated } }
            newer.forEach { write(k, it) }
            return newer.size
        } finally {
            k.fill(0)
        }
    }
}
