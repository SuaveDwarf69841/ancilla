package com.ancilla.core

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.provider.DocumentsContract
import com.ancilla.seed.DbKey
import com.ancilla.seed.LeafDb
import com.ancilla.seed.SecureDb
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Encrypted backup to a file you choose. It holds every part's data, re-encrypted with a password
 * only you know, so it can be restored on a new or repaired phone. Nothing is uploaded anywhere.
 *
 * Restoring happens in two halves. [check] copies the backup into a side folder and proves that
 * every database in it opens, without touching what Leaf has now. Only after you confirm does
 * [replaceAndRestart] have the copies swapped in at the next start, by [RestoreSwap], which goes
 * back to the old data if the restored data won't open.
 */
object Backup {
    /** Something to tell the person, in their words. */
    class Problem(message: String) : Exception(message)

    private const val FORMAT = 2
    private const val META = "leaf-backup.json"
    private const val LAST = "backup:last"
    private const val DAMAGED = "This backup file is damaged or incomplete. Nothing in Leaf has changed."

    private fun swap(ctx: Context) = RestoreSwap(ctx.getDatabasePath("leaf.db").parentFile!!, ctx.filesDir)
    private fun work(ctx: Context, name: String) = File(ctx.cacheDir, name)
    private fun fresh(ctx: Context, name: String) = work(ctx, name).apply { deleteRecursively(); mkdirs() }
    private fun outcomeFile(ctx: Context) = File(ctx.filesDir, "restore-outcome.txt")

    /** Every database Leaf has, once all five parts are awake. */
    private fun databases(ctx: Context): List<SecureDb> {
        for (id in Seeds.ALL) SeedRuntime.brain(ctx, id)
        LeafDb.get(ctx)
        People.mentioned(ctx, "")
        return synchronized(SecureDb.all) { SecureDb.all.toList() }.distinctBy { it.fileName }
    }

    // ---- saving

    /** When you last saved a backup, or 0. */
    fun lastSaved(ctx: Context): Long = SeedRuntime.brain(ctx, Seeds.CORE).store.getLong(LAST)

    fun save(ctx: Context, password: String, out: Uri) {
        val dir = fresh(ctx, "backup")
        var writing = false
        try {
            val dbs = databases(ctx)
            for (db in dbs) {
                db.writableDatabase // makes sure the file is there and up to date
                copy(ctx.getDatabasePath(db.fileName), DbKey.text(ctx), File(dir, db.fileName), password) { it }
            }
            val now = System.currentTimeMillis()
            val meta = JSONObject().put("app", "Leaf").put("format", FORMAT).put("made", now).put("files", dbs.size)
            writing = true
            val stream = ctx.contentResolver.openOutputStream(out, "wt") ?: throw FileNotFoundException()
            ZipOutputStream(stream.buffered()).use { z ->
                z.putNextEntry(ZipEntry(META)); z.write(meta.toString().toByteArray()); z.closeEntry()
                for (db in dbs) {
                    z.putNextEntry(ZipEntry("db/${db.fileName}"))
                    File(dir, db.fileName).inputStream().use { it.copyTo(z) }
                    z.closeEntry()
                }
            }
            // Read it back from where it was saved: a backup that can't be read is worse than none.
            unpack(ctx, out, null, dbs.map { it.fileName }.toSet())
            SeedRuntime.brain(ctx, Seeds.CORE).store.putNum(LAST, now)
        } catch (e: Exception) {
            // Leave no half-written or empty file that looks like a backup, but never remove one that was there and is still whole.
            try { if (writing || empty(ctx, out)) DocumentsContract.deleteDocument(ctx.contentResolver, out) } catch (x: Exception) { }
            throw Problem(if (full(ctx)) NO_ROOM else "The backup couldn't be saved. Try again, or choose another folder.")
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun empty(ctx: Context, uri: Uri) = ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize == 0L } ?: false

    // ---- restoring

    /**
     * Copies a backup into the side folder, re-encrypted for this phone, and checks every database in it.
     * Leaf's own data isn't touched. Returns when the backup was made.
     */
    fun check(ctx: Context, password: String, input: Uri): Long {
        val incoming = fresh(ctx, "restore-in")
        try {
            val schemas = databases(ctx).associate { it.fileName to it.schema }
            val meta = unpack(ctx, input, incoming, schemas.keys)
            val staged = swap(ctx).prepare()
            for (f in incoming.listFiles().orEmpty()) copy(f, password, File(staged, f.name), DbKey.text(ctx)) { found ->
                // Backups from before the format was numbered left the version out.
                val v = if (found == 0 && meta.optInt("format", 1) < 2) (if (f.name == "leaf.db" || f.name == "people.db") 1 else 2) else found
                if (v < 1) throw Problem(DAMAGED)
                if (v > schemas.getValue(f.name)) throw Problem(NEWER)
                v
            }
            return meta.optLong("made")
        } catch (e: Exception) {
            cancel(ctx)
            throw e as? Problem ?: Problem(if (full(ctx)) NO_ROOM else DAMAGED)
        } finally {
            incoming.deleteRecursively()
        }
    }

    /** You decided not to go ahead. */
    fun cancel(ctx: Context) { swap(ctx).checking.deleteRecursively() }

    /** You confirmed: use the checked copies from the next start, and start again now. */
    fun replaceAndRestart(a: Activity) {
        swap(a).commit()
        a.startActivity(Intent(a, RestartActivity::class.java).putExtra(RestartActivity.PID, Process.myPid()))
    }

    /**
     * At start-up, before any database opens: finish a confirmed restore, or undo one that didn't work.
     * Returns false if the parts opened data that has since been put back, so they must be made again.
     */
    fun atStart(ctx: Context): Boolean {
        File(ctx.filesDir, "restore").deleteRecursively() // staged by older versions, which Leaf can't open
        for (d in listOf("backup", "restore-in")) work(ctx, d).deleteRecursively()
        val swap = swap(ctx)
        val step = swap.start()
        val swapped = step == RestoreSwap.Start.TRY_NEW
        when (step) {
            RestoreSwap.Start.NOTHING -> return true
            RestoreSwap.Start.PUT_BACK -> outcomeFile(ctx).writeText(UNDONE)
            RestoreSwap.Start.TRY_NEW -> try {
                for (db in databases(ctx)) db.writableDatabase.rawQuery("SELECT COUNT(*) FROM sqlite_master", arrayOf<String>()).use { it.moveToFirst() }
                swap.keep()
            } catch (e: Exception) {
                for (db in synchronized(SecureDb.all) { SecureDb.all.toList() }) try { db.close() } catch (x: Exception) { }
                swap.putBack()
                outcomeFile(ctx).writeText(UNDONE)
                return false
            }
        }
        if (swapped) {
            outcomeFile(ctx).writeText(RESTORED)
            // On a new phone nothing has asked Android for Leaf's regular background turn yet.
            val core = SeedRuntime.seedContext(ctx, Seeds.CORE)
            if (SeedRuntime.isStarted(core)) SeedRuntime.start(core)
        }
        return true
    }

    /** How the last restore went, told once. */
    fun outcome(ctx: Context): Pair<String, String>? {
        val f = outcomeFile(ctx)
        val how = try { f.readText() } catch (e: Exception) { return null }
        f.delete()
        return if (how == RESTORED) "Your backup is restored" to "Leaf is back to how it was when you saved it. On a new phone, load your models again and give Leaf the permissions it asks for."
        else "The restore didn't finish" to "Leaf put back everything it had before, so nothing is lost. Your backup file hasn't changed, and you can try again."
    }

    // ---- the file work

    /** Reads the whole zip, which also proves it is complete. Keeps the databases in [into], if given. */
    private fun unpack(ctx: Context, from: Uri, into: File?, known: Set<String>): JSONObject {
        var meta: JSONObject? = null
        val found = HashSet<String>()
        val stream = try { ctx.contentResolver.openInputStream(from) } catch (e: FileNotFoundException) { null } catch (e: SecurityException) { null }
        ZipInputStream((stream ?: throw Problem("Leaf couldn't open that file.")).buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val name = e.name.removePrefix("db/")
                if (e.name == META) meta = JSONObject(z.readBytes().toString(Charsets.UTF_8)).also { if (it.optInt("format", 1) > FORMAT) throw Problem(NEWER) }
                else if (meta == null || !e.name.startsWith("db/")) break
                else {
                    if (name !in known) throw Problem(NEWER)
                    if (into != null) File(into, name).outputStream().use { z.copyTo(it) } else z.copyTo(NOWHERE)
                    found.add(name)
                }
            }
        }
        val m = meta ?: throw Problem("That isn't a Leaf backup.")
        if (found.isEmpty() || found.size != m.optInt("files")) throw Problem(DAMAGED)
        return m
    }

    /**
     * A copy of one encrypted database under another key, checked after it is written. It uses its own
     * connection and reads one moment in time, so Leaf can carry on using the original.
     * [version] decides the copy's schema version, which SQLCipher's export leaves out.
     */
    private fun copy(from: File, fromKey: String, to: File, toKey: String, version: (Int) -> Int) {
        val flags = SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
        var things = 0L
        SQLiteDatabase.openDatabase(to.path, toKey, null, flags, null).use { db ->
            try {
                db.execSQL("ATTACH DATABASE ? AS src KEY ?", arrayOf<Any>(from.path, fromKey))
                things = db.number("SELECT COUNT(*) FROM src.sqlite_master")
            } catch (e: Exception) {
                throw Problem("That password doesn't open this backup. Nothing in Leaf has changed.")
            }
            val v = version(db.number("PRAGMA src.user_version").toInt())
            // A savepoint, not a transaction: Android's would lock the original against writing.
            db.execSQL("SAVEPOINT leafcopy")
            db.rawQuery("SELECT sqlcipher_export('main', 'src')", arrayOf<String>()).use { it.moveToFirst() }
            db.execSQL("RELEASE leafcopy")
            db.version = v
            db.execSQL("DETACH DATABASE src")
        }
        SQLiteDatabase.openDatabase(to.path, toKey, null, flags, null).use { db ->
            val ok = db.rawQuery("PRAGMA quick_check", arrayOf<String>()).use { it.moveToFirst() && it.getString(0) == "ok" }
            if (!ok || things == 0L || db.number("SELECT COUNT(*) FROM sqlite_master") != things) throw Problem(DAMAGED)
        }
    }

    private fun SQLiteDatabase.number(sql: String): Long = rawQuery(sql, arrayOf<String>()).use { it.moveToFirst(); it.getLong(0) }

    private fun full(ctx: Context) = ctx.filesDir.usableSpace < 50_000_000

    private val NOWHERE = object : java.io.OutputStream() {
        override fun write(b: Int) {}
        override fun write(b: ByteArray, off: Int, len: Int) {}
    }

    private const val RESTORED = "restored"
    private const val UNDONE = "undone"
    private const val NEWER = "This backup was made by a newer Leaf. Update Leaf first, then restore it. Nothing in Leaf has changed."
    private const val NO_ROOM = "The phone is almost full. Free some space and try again. Nothing in Leaf has changed."
}

/** Lives for a moment in its own process, to close Leaf completely and open it again after a restore. */
class RestartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val old = intent.getIntExtra(PID, -1)
        if (old > 0) Process.killProcess(old)
        startActivities(arrayOf(
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            Intent(this, SettingsActivity::class.java).putExtra(SettingsActivity.SECTION, "backup"),
        ))
        finish()
        Runtime.getRuntime().exit(0)
    }

    companion object { const val PID = "pid" }
}
