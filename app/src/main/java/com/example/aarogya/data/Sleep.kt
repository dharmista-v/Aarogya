package com.example.aarogya.data

import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * One WHOOP sleep (a night or a nap). [day] is the date you woke up, in the tracking time zone, so
 * "last night's sleep" belongs to today. Stage times are milliseconds.
 */
data class SleepEntry(
    val id: String,
    val day: LocalDate,
    val start: Long,
    val end: Long,
    val nap: Boolean,
    val inBedMs: Long,
    val awakeMs: Long,
    val lightMs: Long,
    val deepMs: Long,
    val remMs: Long,
    /** WHOOP's sleep performance: hours slept against hours needed, in percent. */
    val performance: Double? = null,
    val efficiency: Double? = null,
    val consistency: Double? = null,
    val respiratoryRate: Double? = null,
    val neededMs: Long? = null,
    val disturbances: Int? = null,
) {
    val asleepMs: Long get() = lightMs + deepMs + remMs
}

/** A day's sleep: the main night plus any naps. */
data class SleepDay(val day: LocalDate, val night: SleepEntry?, val naps: List<SleepEntry>) {
    val totalAsleepMs: Long get() = (night?.asleepMs ?: 0) + naps.sumOf { it.asleepMs }

    companion object {
        /** Groups by day; the longest non-nap sleep is the night (WHOOP may split a night in two). */
        fun of(entries: List<SleepEntry>): List<SleepDay> = entries.groupBy { it.day }.toSortedMap().map { (day, list) ->
            val nights = list.filter { !it.nap }
            SleepDay(day, nights.maxByOrNull { it.asleepMs }, list.filter { it.nap } + (nights - setOfNotNull(nights.maxByOrNull { it.asleepMs })))
        }

        /** Average time asleep per night over days that have a night, or null. */
        fun averageMs(days: List<SleepDay>): Long? = days.mapNotNull { it.night?.asleepMs }.takeIf { it.isNotEmpty() }?.average()?.toLong()
    }
}

/** "7h 05m" */
fun hoursMinutes(ms: Long): String {
    val minutes = (ms / 60_000.0).roundToInt()
    return "%dh %02dm".format(minutes / 60, minutes % 60)
}
