package com.ancilla.seed

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import net.zetetic.database.sqlcipher.SQLiteOpenHelper
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * An encrypted database (SQLCipher). Every part's files are scrambled on disk with a key
 * that only this app on this phone can unlock, so even a copy of the files is unreadable.
 */
abstract class SecureDb(ctx: Context, val fileName: String, val schema: Int) :
    SQLiteOpenHelper(ctx.applicationContext, fileName, DbKey.get(ctx), null, schema, 0, null, null, true) {
    init {
        synchronized(all) { all.add(this) }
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
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, blob, 0, 12))
            return c.doFinal(blob, 12, blob.size - 12)
        }
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val fresh = raw.joinToString("") { "%02x".format(it) }.toByteArray(Charsets.US_ASCII)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, wrapKey())
        val tmp = File(ctx.noBackupFilesDir, "$FILE.tmp")
        tmp.writeBytes(c.iv + c.doFinal(fresh))
        tmp.renameTo(f)
        return fresh
    }

    private fun wrapKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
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
