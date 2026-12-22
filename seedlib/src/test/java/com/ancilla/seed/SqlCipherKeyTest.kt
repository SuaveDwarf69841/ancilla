package com.ancilla.seed

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks the quick way of opening a database against a small one made by SQLCipher itself with a passphrase. */
class SqlCipherKeyTest {
    private val page = javaClass.getResourceAsStream("/sqlcipher-sample.db")!!.readBytes().copyOf(SqlCipherKey.PAGE)
    private val passphrase = "ab".repeat(32).toByteArray()

    @Test fun derivesTheKeySqlCipherUses() {
        assertTrue(SqlCipherKey.opens(page, SqlCipherKey.derive(passphrase, SqlCipherKey.salt(page))))
    }

    @Test fun refusesAKeyThatDoesntFit() {
        val right = SqlCipherKey.derive(passphrase, SqlCipherKey.salt(page))
        // Another file's salt (a restored database), a wrong passphrase, and a damaged page.
        assertFalse(SqlCipherKey.opens(page, SqlCipherKey.derive(passphrase, ByteArray(16) { 7 })))
        assertFalse(SqlCipherKey.opens(page, SqlCipherKey.derive("cd".repeat(32).toByteArray(), SqlCipherKey.salt(page))))
        assertFalse(SqlCipherKey.opens(page.copyOf().also { it[100] = (it[100] + 1).toByte() }, right))
    }
}
