package com.seedling.leaf

import android.app.Activity
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.ancilla.core.Chat
import com.ancilla.core.People
import com.ancilla.seed.Ai
import com.ancilla.seed.LeafDb
import com.ancilla.seed.SecureDb
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.io.File

/** Debug builds only: times the slow things in Leaf. Driven by .github/scripts/perf.py, which reads the log. */
class PerfActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val what = intent.getStringExtra("what") ?: "status"
        Thread {
            try { runBlocking { run(what) } } catch (e: Throwable) { Log.e(TAG, "$what failed", e) }
            Log.i(TAG, "$what done")
            if (!intent.getBooleanExtra("stay", false)) runOnUiThread { finish() }
        }.start()
    }

    private fun say(name: String, v: Any) = Log.i(TAG, "$name=$v")
    private inline fun ms(block: () -> Unit): Long { val t = SystemClock.elapsedRealtime(); block(); return SystemClock.elapsedRealtime() - t }
    private fun written(): Long = try {
        File("/proc/self/io").readLines().first { it.startsWith("write_bytes") }.substringAfter(':').trim().toLong()
    } catch (e: Exception) { -1 }

    private suspend fun run(what: String) {
        when (what) {
            // What Today waits for: all five parts answering, from a cold start.
            "status" -> {
                say("status_ms", ms { runBlocking { Seeds.ALL.map { id -> async(Dispatchers.IO) { SeedRuntime.statusPayload(SeedRuntime.brain(this@PerfActivity, id)) } }.awaitAll() } })
                say("status_since_start_ms", SystemClock.uptimeMillis() - Process.getStartUptimeMillis())
                say("status_cpu_ms", Process.getElapsedCpuTime())
            }
            // The first touch of every encrypted database, one after another.
            "opens" -> {
                for (id in Seeds.ALL) SeedRuntime.brain(this, id)
                LeafDb.get(this); People.mentioned(this, "")
                var total = 0L
                for (db in synchronized(SecureDb.all) { SecureDb.all.toList() }) {
                    val t = ms { db.readableDatabase.rawQuery("SELECT COUNT(*) FROM sqlite_schema", arrayOf<String>()).use { it.moveToFirst() } }
                    total += t; say("open_${db.fileName}_ms", t)
                }
                say("opens_total_ms", total)
            }
            // One half-hourly background run.
            "tick" -> {
                val core = SeedRuntime.brain(this, Seeds.CORE).store
                for (id in Seeds.ALL) SeedRuntime.brain(this, id).store.putNum("lastTick", 1)
                val cpu = Process.getElapsedCpuTime(); val io = written()
                say("tick_ms", ms {
                    SeedRuntime.tickNow(this)
                    val end = SystemClock.elapsedRealtime() + 60_000
                    while (core.getLong("lastTick") == 1L && SystemClock.elapsedRealtime() < end) Thread.sleep(20)
                    Thread.sleep(1000)
                } - 1000)
                say("tick_cpu_ms", Process.getElapsedCpuTime() - cpu)
                say("tick_cpu_with_start_ms", Process.getElapsedCpuTime())
                say("tick_written_kb", (written() - io) / 1024)
            }
            // Needs a model file in place. Two questions, so the second shows the time without loading.
            "ask" -> for (i in 1..2) {
                say("ask${i}_ms", ms { say("ask${i}_reply", Chat.answer(this, "What should I do about the jasper?").text.take(80).replace('\n', ' ')) })
                say("ask${i}_backend", Ai.backendUsed + " " + (Ai.lastError ?: ""))
            }
        }
    }

    private companion object { const val TAG = "LeafPerf" }
}
