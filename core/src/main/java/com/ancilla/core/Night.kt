package com.ancilla.core

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.ancilla.seed.NightLog
import com.ancilla.seed.Policy
import com.ancilla.seed.Rhythm
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * One piece of the night's work. [run] returns true when it is finished, or false if it stopped early
 * because [Sitting.go] said so; it is then called again later and must carry on from what it saved.
 */
class NightStep(val key: String, val run: suspend (Sitting) -> Boolean)

/**
 * One stretch of overnight work. Android stops any background job after about ten minutes, so Leaf
 * works in shorter sittings and puts things down tidily between two questions to the model.
 */
class Sitting(private val ctx: Context, private val needScreenOff: Boolean) {
    private val until = System.currentTimeMillis() + LENGTH_MS
    private val power = ctx.getSystemService(PowerManager::class.java)
    /** Why the sitting should end, once it should. */
    var why: String? = null
        private set

    /** Ask before starting anything long. Throws if Android has already stopped the job. */
    suspend fun go(): Boolean {
        currentCoroutineContext().ensureActive()
        why = when {
            System.currentTimeMillis() >= until -> "a short rest"
            Policy.paused(ctx) -> "you paused Leaf"
            power != null && power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE -> "phone was warm"
            needScreenOff && power?.isInteractive == true -> "you were using the phone"
            else -> null
        }
        return why == null
    }

    companion object { const val LENGTH_MS = 8 * 60_000L }
}

/**
 * The nightly cycle. It normally runs while the phone charges and lies idle. If a night is cut short
 * it carries on from the step it was on, and a night that was missed is caught up the next time the
 * phone charges with its screen off. What's finished is written down, so nothing is done twice.
 */
class NightWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        // An earlier run may still be waiting for the model's last answer; let it finish first.
        if (!lock.tryLock()) return Result.retry()
        try { return work() } finally { lock.unlock() }
    }

    private suspend fun work(): Result {
        val app = applicationContext
        val catchUp = inputData.getBoolean(CATCH_UP, false)
        val now = LocalDateTime.now()
        val core = SeedRuntime.brain(app, Seeds.CORE) as CoreBrain
        if (core.store.get("started") == null || Policy.paused(app)) return Result.success()
        if (Rhythm.betweenNights(now)) return Result.success()
        if (catchUp && !Rhythm.canCatchUp(now)) return Result.success() // at night the other job does it, once the phone is idle

        val night = Rhythm.nightOf(now)
        var log = open(core, night)
        if (log.finished) return Result.success()
        val sitting = Sitting(app, needScreenOff = catchUp)
        if (!sitting.go()) return Result.retry()

        fun save(l: NightLog) { log = l; core.store.put(KEY, l.encode()) }
        save(log.sitDown())
        for (step in core.nightSteps(night)) {
            if (step.key in log.done) continue
            try {
                if (!sitting.go()) { save(log.pause(sitting.why ?: "")); return Result.retry() }
                save(log.begin(step.key))
                if (log.closed >= GIVE_UP_AFTER) {
                    core.journal("Overnight: skipped \"${step.key}\" tonight, because Leaf was closed ${log.closed} times while doing it.")
                    save(log.complete(step.key))
                    continue
                }
                val finished = try { onStep?.invoke(step.key); step.run(sitting) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    core.journal("Overnight problem in ${step.key}: ${e.message ?: e.javaClass.simpleName}")
                    true
                }
                if (!finished) { save(log.pause(sitting.why ?: "")); return Result.retry() }
                save(log.complete(step.key))
            } catch (e: CancellationException) {
                save(log.pause(stoppedBecause()))
                throw e // Android runs the job again when it can; it starts at this step.
            }
        }
        save(log.finish(System.currentTimeMillis()))
        core.journal("Overnight work for $night finished in ${log.story()}.")
        return Result.success()
    }

    /** Tonight's log so far, or a new one. A night that never got finished is noted in the journal. */
    private fun open(core: CoreBrain, night: LocalDate): NightLog {
        val last = NightLog.decode(core.store.get(KEY))
        if (last?.night == night) return last
        if (last != null && !last.finished) core.journal("Overnight work for ${last.night} wasn't finished: ${last.done.size} steps done in ${last.story()}.")
        if (last == null) {
            // Before this log existed, only the date of the last run was kept. Don't redo that night.
            val old = try { LocalDate.parse(core.store.get("night:done")) } catch (e: Exception) { null }
            core.store.delete("night:done")
            if (old != null && !old.isBefore(night)) return NightLog(night).finish(System.currentTimeMillis()).also { core.store.put(KEY, it.encode()) }
        }
        return NightLog(night)
    }

    private fun stoppedBecause(): String = if (Build.VERSION.SDK_INT < 31) "Android stopped it" else when (stopReason) {
        WorkInfo.STOP_REASON_TIMEOUT -> "Android's time limit"
        WorkInfo.STOP_REASON_CONSTRAINT_CHARGING -> "charger unplugged"
        WorkInfo.STOP_REASON_CONSTRAINT_DEVICE_IDLE -> "phone picked up"
        WorkInfo.STOP_REASON_QUOTA, WorkInfo.STOP_REASON_APP_STANDBY, WorkInfo.STOP_REASON_BACKGROUND_RESTRICTION -> "Android's battery limits"
        WorkInfo.STOP_REASON_DEVICE_STATE -> "phone was warm or busy"
        else -> "Android stopped it"
    }

    companion object {
        const val KEY = "night:log"
        private const val CATCH_UP = "catchUp"
        private const val GIVE_UP_AFTER = 3
        /** Raise this whenever the two jobs below change, so phones that already have them take the new ones. */
        private const val PLAN = "2"
        private val lock = Mutex()
        /** Only for the background check in debug builds, which watches the steps and slows one down. */
        @Volatile var onStep: (suspend (String) -> Unit)? = null

        fun schedule(ctx: Context) {
            val wm = WorkManager.getInstance(ctx)
            val st = Policy.store(ctx)
            val policy = if (st.get("night:plan") == PLAN) ExistingPeriodicWorkPolicy.KEEP else ExistingPeriodicWorkPolicy.UPDATE
            // Android refuses a job that needs an idle phone if it also sets its own waiting time between tries.
            val idle = Constraints.Builder().setRequiresCharging(true).setRequiresDeviceIdle(true).build()
            wm.enqueueUniquePeriodicWork("leaf-night", policy,
                PeriodicWorkRequestBuilder<NightWorker>(3, TimeUnit.HOURS).setConstraints(idle).build())
            // For nights when the phone never lay idle on the charger for long enough.
            val charging = Constraints.Builder().setRequiresCharging(true).build()
            wm.enqueueUniquePeriodicWork("leaf-night-catch-up", policy,
                PeriodicWorkRequestBuilder<NightWorker>(2, TimeUnit.HOURS).setConstraints(charging)
                    .setBackoffCriteria(BackoffPolicy.LINEAR, 5, TimeUnit.MINUTES)
                    .setInputData(workDataOf(CATCH_UP to true)).build())
            st.put("night:plan", PLAN)
        }
    }
}
