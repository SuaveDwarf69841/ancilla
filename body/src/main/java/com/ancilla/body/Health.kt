package com.ancilla.body

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Reads daily totals from Health Connect. Samsung Health (and Galaxy Watch / Ring data)
 * flows into Health Connect once you allow it in Samsung Health's settings.
 * Read-only: Body never writes to Health Connect.
 */
object Health {
    const val BACKGROUND = "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"

    private val STEPS = HealthPermission.getReadPermission(StepsRecord::class)
    private val SLEEP = HealthPermission.getReadPermission(SleepSessionRecord::class)
    private val HEART = HealthPermission.getReadPermission(HeartRateRecord::class)
    private val RESTING = HealthPermission.getReadPermission(RestingHeartRateRecord::class)
    private val NUTRITION = HealthPermission.getReadPermission(NutritionRecord::class)
    private val EXERCISE = HealthPermission.getReadPermission(ExerciseSessionRecord::class)

    /** Not a daily metric: minutes after 6pm the evening before that the night's main sleep began. */
    const val SLEEP_ON = "sleep_on"

    val READ: Set<String> = setOf(STEPS, SLEEP, HEART, RESTING, NUTRITION, EXERCISE)
    val ALL: Set<String> = READ + BACKGROUND

    fun available(ctx: Context): Boolean =
        HealthConnectClient.getSdkStatus(ctx) == HealthConnectClient.SDK_AVAILABLE

    suspend fun readDay(client: HealthConnectClient, granted: Set<String>, date: LocalDate, zone: ZoneId): Map<String, Double> {
        val out = HashMap<String, Double>()
        val now = Instant.now()
        val start = date.atStartOfDay(zone).toInstant()
        val end = minOf(date.plusDays(1).atStartOfDay(zone).toInstant(), now)
        if (!end.isAfter(start)) return out

        val metrics = HashSet<AggregateMetric<*>>()
        if (STEPS in granted) metrics.add(StepsRecord.COUNT_TOTAL)
        if (HEART in granted) metrics.add(HeartRateRecord.BPM_AVG)
        if (RESTING in granted) metrics.add(RestingHeartRateRecord.BPM_AVG)
        if (NUTRITION in granted) { metrics.add(NutritionRecord.ENERGY_TOTAL); metrics.add(NutritionRecord.PROTEIN_TOTAL) }
        if (EXERCISE in granted) metrics.add(ExerciseSessionRecord.EXERCISE_DURATION_TOTAL)

        if (metrics.isNotEmpty()) {
            val r: AggregationResult = client.aggregate(AggregateRequest(metrics, TimeRangeFilter.between(start, end)))
            if (StepsRecord.COUNT_TOTAL in metrics) r[StepsRecord.COUNT_TOTAL]?.let { out["steps"] = it.toDouble() }
            if (HeartRateRecord.BPM_AVG in metrics) r[HeartRateRecord.BPM_AVG]?.let { out["hr_avg"] = it.toDouble() }
            if (RestingHeartRateRecord.BPM_AVG in metrics) r[RestingHeartRateRecord.BPM_AVG]?.let { out["rhr"] = it.toDouble() }
            if (NutritionRecord.ENERGY_TOTAL in metrics) r[NutritionRecord.ENERGY_TOTAL]?.let { e ->
                if (e.inKilocalories > 0) out["kcal"] = e.inKilocalories
            }
            if (NutritionRecord.PROTEIN_TOTAL in metrics) r[NutritionRecord.PROTEIN_TOTAL]?.let { m ->
                if (m.inGrams > 0) out["protein_g"] = m.inGrams
            }
            if (ExerciseSessionRecord.EXERCISE_DURATION_TOTAL in metrics) r[ExerciseSessionRecord.EXERCISE_DURATION_TOTAL]?.let { d ->
                out["exercise_min"] = d.toMinutes().toDouble()
            }
        }

        // Sleep belongs to the morning it ends: 6pm the evening before → 2pm on this date.
        if (SLEEP in granted) {
            val sStart = date.minusDays(1).atTime(18, 0).atZone(zone).toInstant()
            val sEnd = minOf(date.atTime(14, 0).atZone(zone).toInstant(), now)
            if (sEnd.isAfter(sStart)) {
                val r = client.aggregate(
                    AggregateRequest(setOf(SleepSessionRecord.SLEEP_DURATION_TOTAL), TimeRangeFilter.between(sStart, sEnd))
                )
                r[SleepSessionRecord.SLEEP_DURATION_TOTAL]?.let { d ->
                    if (!d.isZero) out["sleep_h"] = d.toMinutes() / 60.0
                }
                // When you fell asleep: the start of the night's longest session, as minutes after 6pm.
                // Body keeps it apart from the daily metrics (see BodyBrain.sync) so the wind-down can learn from it.
                try {
                    val longest = client.readRecords(ReadRecordsRequest(SleepSessionRecord::class, TimeRangeFilter.between(sStart, sEnd)))
                        .records.maxByOrNull { java.time.Duration.between(it.startTime, it.endTime) }
                    if (longest != null) out[SLEEP_ON] = java.time.Duration.between(sStart, longest.startTime).toMinutes().toDouble()
                } catch (e: Exception) { /* onset is a nice-to-have */ }
            }
        }
        return out
    }
}
