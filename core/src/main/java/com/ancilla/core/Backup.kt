package com.ancilla.core

import android.content.Context
import android.net.Uri
import com.ancilla.seed.DbKey
import com.ancilla.seed.LeafDb
import com.ancilla.seed.SecureDb
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Encrypted cable backup. One tap writes every part's data, re-encrypted with a password
 * only you know, into a single file you save (for example to Downloads) and copy to a computer
 * over a USB cable. Nothing is uploaded anywhere. Restore it on a new or repaired phone.
 */
object Backup {
    private fun q(s: String) = "'" + s.replace("'", "''") + "'"

    private fun loadAll(ctx: Context) {
        for (id in Seeds.ALL) SeedRuntime.brain(ctx, id)
        LeafDb.get(ctx)
        People.mentioned(ctx, "")
    }

    fun export(ctx: Context, password: String, out: Uri): String {
        if (password.length < 8) return "Use a password of at least 8 characters."
        loadAll(ctx)
        val dir = File(ctx.cacheDir, "backup").apply { deleteRecursively(); mkdirs() }
        val dbs = synchronized(SecureDb.all) { SecureDb.all.toList() }.distinctBy { it.fileName }
        for (db in dbs) {
            val dest = File(dir, db.fileName)
            val w = db.writableDatabase
            w.execSQL("ATTACH DATABASE ${q(dest.absolutePath)} AS bk KEY ${q(password)}")
            try {
                w.rawQuery("SELECT sqlcipher_export('bk')", arrayOf<String>()).use { it.moveToFirst() }
            } finally {
                w.execSQL("DETACH DATABASE bk")
            }
        }
        val meta = JSONObject().put("app", "Leaf").put("made", System.currentTimeMillis()).put("files", dbs.size)
        ctx.contentResolver.openOutputStream(out)?.use { os ->
            ZipOutputStream(os).use { z ->
                z.putNextEntry(ZipEntry("leaf-backup.json")); z.write(meta.toString().toByteArray()); z.closeEntry()
                for (f in dir.listFiles().orEmpty()) {
                    z.putNextEntry(ZipEntry("db/${f.name}"))
                    f.inputStream().use { it.copyTo(z) }
                    z.closeEntry()
                }
            }
        } ?: return "Couldn't write the backup file."
        dir.deleteRecursively()
        return "Backup saved (${dbs.size} encrypted databases). Copy it to your computer over a cable and keep the password safe."
    }

    /** Re-key a backup to this phone and stage it; it takes over the next time Leaf starts. */
    fun restore(ctx: Context, password: String, input: Uri): String {
        val incoming = File(ctx.cacheDir, "restore-in").apply { deleteRecursively(); mkdirs() }
        var sawMeta = false
        ctx.contentResolver.openInputStream(input)?.use { ins ->
            ZipInputStream(ins).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    if (e.name == "leaf-backup.json") sawMeta = true
                    if (e.name.startsWith("db/") && !e.name.contains("..")) {
                        File(incoming, e.name.removePrefix("db/")).outputStream().use { z.copyTo(it) }
                    }
                    e = z.nextEntry
                }
            }
        } ?: return "Couldn't open that file."
        if (!sawMeta) return "That doesn't look like a Leaf backup."
        val staged = File(ctx.filesDir, "restore").apply { deleteRecursively(); mkdirs() }
        val w = LeafDb.get(ctx).writableDatabase
        val deviceKey = DbKey.text(ctx)
        for (f in incoming.listFiles().orEmpty()) {
            val dest = File(staged, f.name)
            try {
                w.execSQL("ATTACH DATABASE ${q(f.absolutePath)} AS src KEY ${q(password)}")
                w.execSQL("ATTACH DATABASE ${q(dest.absolutePath)} AS dst KEY ${q(deviceKey)}")
                w.rawQuery("SELECT sqlcipher_export('dst', 'src')", arrayOf<String>()).use { it.moveToFirst() }
            } catch (e: Exception) {
                staged.deleteRecursively()
                return "Wrong password, or the file is damaged."
            } finally {
                try { w.execSQL("DETACH DATABASE src") } catch (e: Exception) { }
                try { w.execSQL("DETACH DATABASE dst") } catch (e: Exception) { }
            }
        }
        incoming.deleteRecursively()
        return "Backup checked and ready. Close Leaf completely (swipe it away) and open it again to finish restoring."
    }

    /** Called at start-up, before any database opens: move a staged restore into place. */
    fun finishPendingRestore(ctx: Context) {
        val staged = File(ctx.filesDir, "restore")
        val files = staged.listFiles().orEmpty()
        if (files.isEmpty()) return
        for (f in files) {
            val target = ctx.getDatabasePath(f.name)
            target.parentFile?.mkdirs()
            for (suffix in listOf("", "-wal", "-shm", "-journal")) File(target.path + suffix).delete()
            f.copyTo(target, overwrite = true)
        }
        staged.deleteRecursively()
    }
}
