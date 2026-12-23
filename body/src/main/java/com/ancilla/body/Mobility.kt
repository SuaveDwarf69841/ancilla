package com.ancilla.body

import java.time.LocalDate

/**
 * A ten-minute stretch and mobility routine for rest days. Three routines rotate by day so it
 * doesn't get stale; each move is plain and needs no equipment.
 */
object Mobility {
    val ROUTINES = listOf(
        "Hips and back" to listOf("cat-cow ×10", "world's greatest stretch ×5 each side", "90/90 hip switches ×10", "deep squat hold 60 s", "child's pose 60 s"),
        "Shoulders and chest" to listOf("arm circles ×10 each way", "wall slides ×10", "doorway chest stretch 45 s each side", "thread the needle ×6 each side", "dead hang or band pull-aparts ×15"),
        "Legs and ankles" to listOf("leg swings ×10 each way", "couch stretch 45 s each side", "calf stretch against a wall 45 s each side", "ankle circles ×10 each way", "hamstring floss ×10 each side"),
    )

    fun forDay(date: LocalDate): Pair<String, List<String>> = ROUTINES[(date.toEpochDay() % ROUTINES.size).toInt()]

    fun line(date: LocalDate = LocalDate.now()): String {
        val (name, moves) = forDay(date)
        return "Rest day. Ten minutes of mobility ($name): ${moves.joinToString(", ")}."
    }
}
