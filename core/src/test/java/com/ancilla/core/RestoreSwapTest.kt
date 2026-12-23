package com.ancilla.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Stops the restore at every single step, the way a dying phone would, and checks nothing is ever lost. */
class RestoreSwapTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var dbs: File
    private lateinit var home: File

    private class Died : RuntimeException()

    private val old = mapOf("a.db" to "old a", "a.db-wal" to "old a wal", "a.db-shm" to "old a shm", "b.db" to "old b", "other.db" to "not in the backup")
    private val new = mapOf("a.db" to "new a", "b.db" to "new b", "c.db" to "new c")
    private val restored = new + ("other.db" to "not in the backup")

    @Before fun setUp() = fresh()

    private fun fresh() {
        dbs = tmp.newFolder(); home = tmp.newFolder()
        for ((n, t) in old) File(dbs, n).writeText(t)
    }

    private fun now() = dbs.listFiles()!!.associate { it.name to it.readText() }
    private fun leftovers() = home.listFiles()!!.toList()

    private fun stage(r: RestoreSwap = RestoreSwap(dbs, home)) {
        val d = r.prepare()
        for ((n, t) in new) File(d, n).writeText(t)
    }

    /** A swap that dies, or is refused a rename, at step [n]. */
    private fun failing(n: Int, die: Boolean): RestoreSwap {
        var left = n
        return RestoreSwap(dbs, home) { a, b ->
            if (left-- == 0) { if (die) throw Died() else false } else a.renameTo(b)
        }
    }

    /** What Leaf's start-up does, with the restored data opening or not. */
    private fun startLeaf(r: RestoreSwap = RestoreSwap(dbs, home), opens: Boolean = true): RestoreSwap.Start {
        val s = r.start()
        if (s == RestoreSwap.Start.TRY_NEW) { File(dbs, "a.db-wal").writeText("wal of the new a"); if (opens) { File(dbs, "a.db-wal").delete(); r.keep() } else r.putBack() }
        return s
    }

    @Test fun nothingWaitingChangesNothing() {
        assertEquals(RestoreSwap.Start.NOTHING, startLeaf())
        assertEquals(old, now())
    }

    @Test fun checkedButNotConfirmedIsThrownAway() {
        stage()
        assertEquals(RestoreSwap.Start.NOTHING, startLeaf())
        assertEquals(old, now()); assertTrue(leftovers().isEmpty())
    }

    @Test fun confirmedIsSwappedInOnce() {
        stage(); RestoreSwap(dbs, home).commit()
        assertEquals(RestoreSwap.Start.TRY_NEW, startLeaf())
        assertEquals(restored, now()); assertTrue(leftovers().isEmpty())
        assertEquals(RestoreSwap.Start.NOTHING, startLeaf())
        assertEquals(restored, now())
    }

    @Test fun dataThatWontOpenIsPutBack() {
        stage(); RestoreSwap(dbs, home).commit()
        startLeaf(opens = false)
        assertEquals(old, now()); assertTrue(leftovers().isEmpty())
    }

    @Test fun dyingWhileTryingTheNewDataPutsTheOldBack() {
        stage(); RestoreSwap(dbs, home).commit()
        assertEquals(RestoreSwap.Start.TRY_NEW, RestoreSwap(dbs, home).start())
        File(dbs, "a.db-wal").writeText("half-written")
        assertEquals(RestoreSwap.Start.PUT_BACK, startLeaf())
        assertEquals(old, now()); assertTrue(leftovers().isEmpty())
    }

    /** Runs [act] with a failure at step 0, 1, 2… until it gets through, checking after each. */
    private fun atEveryStep(die: Boolean, act: (RestoreSwap) -> Unit, check: (Int) -> Unit) {
        for (n in 0..60) {
            fresh(); stage(); RestoreSwap(dbs, home).commit()
            var died = false
            try { act(failing(n, die)) } catch (e: Died) { died = true } catch (e: java.io.IOException) { died = true }
            check(n)
            if (!died && n > 20) return
        }
    }

    @Test fun dyingAtAnyStepLeavesOldOrNewNeverAMix() {
        for (opens in listOf(true, false)) atEveryStep(true, { startLeaf(it, opens) }) { n ->
            startLeaf(opens = opens); startLeaf()
            assertTrue("opens=$opens, died at step $n: ${now()}", now() == old || (opens && now() == restored))
            assertTrue("step $n left ${leftovers()}", leftovers().isEmpty())
        }
    }

    @Test fun dyingTwiceIsStillSafe() {
        for (first in 0..12) for (second in 0..12) {
            fresh(); stage(); RestoreSwap(dbs, home).commit()
            try { startLeaf(failing(first, true), opens = false) } catch (e: Died) { }
            try { startLeaf(failing(second, true), opens = false) } catch (e: Died) { }
            startLeaf(opens = false); startLeaf()
            assertEquals("died at $first then $second", old, now())
        }
    }

    @Test fun aRefusedRenameEndsWithTheOldData() {
        atEveryStep(false, { startLeaf(it) }) { n ->
            startLeaf(); startLeaf()
            assertTrue("refused at step $n: ${now()}", now() == old || now() == restored)
        }
    }
}
