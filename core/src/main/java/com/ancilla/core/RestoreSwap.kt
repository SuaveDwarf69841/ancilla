package com.ancilla.core

import java.io.File
import java.io.IOException

/**
 * Puts restored databases in place of the current ones without ever losing both.
 *
 * Folders under [home], each one a step of the restore:
 *  - restore-checking: copies still being checked. Never used; thrown away at the next start.
 *  - restore-ready:    checked copies you said yes to. Swapped in at the next start.
 *  - restore-undo:     what Leaf had before, kept until the restored data has opened properly.
 *
 * Every step is a rename, and every step can be repeated, so if the phone dies part-way the
 * next start either finishes the swap or puts everything back.
 */
class RestoreSwap(private val databases: File, home: File, private val move: (File, File) -> Boolean = { a, b -> a.renameTo(b) }) {
    val checking = File(home, "restore-checking")
    private val ready = File(home, "restore-ready")
    private val undo = File(home, "restore-undo")

    enum class Start { NOTHING, TRY_NEW, PUT_BACK }

    /** An empty folder to check a backup in. */
    fun prepare(): File {
        checking.deleteRecursively()
        if (!checking.mkdirs()) throw IOException("Couldn't make room to check the backup.")
        return checking
    }

    /** You said yes: from here on the checked copies are used at the next start. */
    fun commit() {
        ready.deleteRecursively()
        rename(checking, ready)
    }

    /**
     * At start-up, before any database opens. After [Start.TRY_NEW], open everything and then
     * call [keep] or [putBack]. If neither happens (Leaf died trying), the next start puts it back.
     */
    fun start(): Start {
        checking.deleteRecursively()
        if (ready.isDirectory) return try {
            swap(); Start.TRY_NEW
        } catch (e: IOException) {
            putBack(); Start.PUT_BACK
        }
        if (undo.isDirectory) { putBack(); return Start.PUT_BACK }
        return Start.NOTHING
    }

    private fun swap() {
        undo.mkdirs(); databases.mkdirs()
        for (f in ready.listFiles().orEmpty().sortedBy { it.name }) {
            val live = File(databases, f.name)
            val none = File(undo, f.name + NONE)
            if (!live.exists() && !File(undo, f.name).exists() && !none.exists() && !none.createNewFile()) throw IOException("Couldn't note ${f.name}")
            // The main file goes last, so whatever is beside it in the databases folder always belongs to it.
            for (s in SIDE + "") File(live.path + s).let { if (it.exists()) rename(it, File(undo, it.name)) }
            rename(f, live)
        }
        if (!ready.delete()) throw IOException("Couldn't finish the swap")
    }

    /** The restored data opened: let go of what was there before. */
    fun keep() {
        checking.deleteRecursively()
        rename(undo, checking)
        checking.deleteRecursively()
    }

    /** Back to exactly what Leaf had before the restore. */
    fun putBack() {
        if (ready.isDirectory) { checking.deleteRecursively(); rename(ready, checking) }
        for (old in undo.listFiles().orEmpty().filter { f -> SIDE.none { f.name.endsWith(it) } }) {
            val live = File(databases, old.name.removeSuffix(NONE))
            for (s in SIDE) File(live.path + s).delete()
            if (old.name.endsWith(NONE)) { live.delete(); old.delete() } else rename(old, live)
        }
        // Only once every main file is home: what's left belongs beside them.
        for (side in undo.listFiles().orEmpty()) rename(side, File(databases, side.name))
        undo.delete()
        checking.deleteRecursively()
    }

    private fun rename(from: File, to: File) {
        if (!move(from, to)) throw IOException("Couldn't move ${from.name}")
    }

    private companion object {
        const val NONE = ".none"
        val SIDE = listOf("-wal", "-shm", "-journal")
    }
}
