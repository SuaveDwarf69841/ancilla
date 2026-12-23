package com.ancilla.seed

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteOpenHelper
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * An encrypted database (SQLCipher). Every part's files are scrambled on disk with a key
 * that only this app on this phone can unlock, so even a copy of the files is unreadable.
 */
abstract class SecureDb(ctx: Context, val fileName: String, val schema: Int) :
    SQLiteOpenHelper(ctx.applicationContext, fileName, OpenKey.get(ctx, fileName) ?: DbKey.get(ctx), null, schema, 0, null, null, true) {
    private val app = ctx.applicationContext

    init {
        synchronized(all) { all.add(this) }
    }

    /** Many small changes saved to storage as one, which is quicker and easier on the battery. */
    fun <T> together(block: () -> T): T {
        val w = writableDatabase
        w.beginTransaction()
        try { return block().also { w.setTransactionSuccessful() } } finally { w.endTransaction() }
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        OpenKey.learn(app, fileName)
    }

    companion object {
        /** Every open database, so the encrypted backup can find them all. */
        val all = ArrayList<SecureDb>()
    }
}

/**
 * The database key: 32 random bytes (used as 64 hex characters), stored only in wrapped (encrypted) form. The wrapping key
 * lives in the phone's Android Keystore hardware and can never be read out or copied, so the
 * stored blob is useless anywhere else. It sits in no-backup storage and never leaves the phone.
 */
object DbKey {
    private const val ALIAS = "leaf-db-wrap"
    private const val FILE = "leaf-db.key"
    @Volatile private var key: ByteArray? = null

    fun get(ctx: Context): ByteArray = key ?: synchronized(this) {
        key ?: load(ctx.applicationContext).also { key = it }
    }

    /** The same key as text, for attaching databases during backup and restore. */
    fun text(ctx: Context): String = String(get(ctx), Charsets.US_ASCII)

    private fun load(ctx: Context): ByteArray {
        System.loadLibrary("sqlcipher")
        val f = File(ctx.noBackupFilesDir, FILE)
        if (f.exists()) {
            val blob = f.readBytes()
            return patiently {
                // Never make a new wrapping key here: it would replace the only one that opens this file, for good.
                val wrap = savedWrapKey() ?: throw IllegalStateException("The phone's key store didn't hand back Leaf's key")
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, wrap, GCMParameterSpec(128, blob, 0, 12))
                c.doFinal(blob, 12, blob.size - 12)
            }
        }
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val fresh = raw.joinToString("") { "%02x".format(it) }.toByteArray(Charsets.US_ASCII)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, savedWrapKey() ?: newWrapKey())
        val tmp = File(ctx.noBackupFilesDir, "$FILE.tmp")
        // Safely on storage before any database uses it: data written with a key that wasn't kept can't be opened again.
        FileOutputStream(tmp).use { it.write(c.iv + c.doFinal(fresh)); it.fd.sync() }
        if (!tmp.renameTo(f)) throw IOException("Couldn't save Leaf's key")
        return fresh
    }

    /** The key store can be busy for a moment, most often just after the phone starts. */
    private fun <T> patiently(block: () -> T): T {
        repeat(3) { try { return block() } catch (e: Exception) { Thread.sleep(200) } }
        return block()
    }

    private fun savedWrapKey(): SecretKey? =
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(ALIAS, null) as? SecretKey

    private fun newWrapKey(): SecretKey {
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }
}

/**
 * Opens the databases quickly. Given the device key as a passphrase, SQLCipher repeats a hash
 * 256,000 times for every connection to every database, which is most of the wait when Leaf starts
 * and most of the work in a background check. That step only stretches weak passwords; the device
 * key is already random. So its result is worked out once per file, saved in encrypted form, and
 * handed to SQLCipher directly. The files themselves don't change.
 *
 * A saved key belongs to the salt at the start of a file, not to its name, and is checked against
 * the file before use. Anything unexpected (a new file, a restored one) means the passphrase is used.
 */
object OpenKey {
    private const val FILE = "leaf-db.open"
    private const val KEEP = 60
    private var saved: LinkedHashMap<String, ByteArray>? = null
    private val worker by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "leaf-open-key").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    }

    /** The ready-made key for this file, or null if there isn't one that fits it. */
    fun get(ctx: Context, fileName: String): ByteArray? = try {
        val page = firstPage(ctx, fileName)
        val key = page?.let { synchronized(this) { load(ctx)[SqlCipherKey.salt(it).hex()] } }
        if (page != null && key != null && SqlCipherKey.opens(page, key)) "x'${key.hex()}'".toByteArray(Charsets.US_ASCII) else null
    } catch (e: Exception) { null }

    /** Work out and save this file's key if that hasn't been done, a little later and out of the way. */
    fun learn(ctx: Context, fileName: String) {
        worker.schedule({
            try {
                val page = firstPage(ctx, fileName)
                if (page != null && get(ctx, fileName) == null) {
                    val key = SqlCipherKey.derive(DbKey.get(ctx), SqlCipherKey.salt(page))
                    if (SqlCipherKey.opens(page, key)) synchronized(this) {
                        load(ctx)[SqlCipherKey.salt(page).hex()] = key
                        store(ctx)
                    }
                }
            } catch (e: Exception) { /* the passphrase still works; try again next time */ }
        }, 10, TimeUnit.SECONDS)
    }

    private fun firstPage(ctx: Context, fileName: String): ByteArray? {
        val f = ctx.getDatabasePath(fileName)
        if (f.length() < SqlCipherKey.PAGE) return null
        return ByteArray(SqlCipherKey.PAGE).also { b -> RandomAccessFile(f, "r").use { it.readFully(b) } }
    }

    // The saved keys are locked with a key made from the device key, which only the Keystore can unwrap.
    private fun lock(ctx: Context) = SecretKeySpec(MessageDigest.getInstance("SHA-256").run { update("leaf-open-keys".toByteArray()); digest(DbKey.get(ctx)) }, "AES")

    private fun load(ctx: Context): LinkedHashMap<String, ByteArray> = saved ?: LinkedHashMap<String, ByteArray>().also { m ->
        val f = File(ctx.noBackupFilesDir, FILE)
        if (f.exists()) try {
            val blob = f.readBytes()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, lock(ctx), GCMParameterSpec(128, blob, 0, 12))
            val o = JSONObject(String(c.doFinal(blob, 12, blob.size - 12), Charsets.US_ASCII))
            for (k in o.keys()) m[k] = o.getString(k).unhex()
        } catch (e: Exception) { m.clear() }
        saved = m
    }

    private fun store(ctx: Context) {
        val m = saved ?: return
        while (m.size > KEEP) m.remove(m.keys.first())
        val o = JSONObject()
        for ((k, v) in m) o.put(k, v.hex())
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, lock(ctx))
        val tmp = File(ctx.noBackupFilesDir, "$FILE.tmp")
        tmp.writeBytes(c.iv + c.doFinal(o.toString().toByteArray(Charsets.US_ASCII)))
        tmp.renameTo(File(ctx.noBackupFilesDir, FILE))
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private fun String.unhex() = ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

/** How SQLCipher 4 turns a passphrase into a key, with its default settings, and how it signs a page. */
object SqlCipherKey {
    const val PAGE = 4096
    private const val SALT = 16
    private const val SIGNATURE = 64
    private const val ROUNDS = 256_000

    fun salt(page: ByteArray): ByteArray = page.copyOf(SALT)

    fun derive(passphrase: ByteArray, salt: ByteArray, rounds: Int = ROUNDS): ByteArray {
        val mac = Mac.getInstance("HmacSHA512").apply { init(SecretKeySpec(passphrase, "HmacSHA512")) }
        mac.update(salt)
        var u = mac.doFinal(byteArrayOf(0, 0, 0, 1))
        val out = u.copyOf()
        for (i in 1 until rounds) {
            u = mac.doFinal(u)
            for (j in out.indices) out[j] = (out[j].toInt() xor u[j].toInt()).toByte()
        }
        return out.copyOf(32)
    }

    /** True if [key] is the one the file starting with [page] was written with, judged by the page's own signature. */
    fun opens(page: ByteArray, key: ByteArray): Boolean {
        val signSalt = salt(page).map { (it.toInt() xor 0x3a).toByte() }.toByteArray()
        val mac = Mac.getInstance("HmacSHA512").apply { init(SecretKeySpec(derive(key, signSalt, 2), "HmacSHA512")) }
        mac.update(page, SALT, PAGE - SALT - SIGNATURE)
        return MessageDigest.isEqual(mac.doFinal(byteArrayOf(1, 0, 0, 0)), page.copyOfRange(PAGE - SIGNATURE, PAGE))
    }
}
