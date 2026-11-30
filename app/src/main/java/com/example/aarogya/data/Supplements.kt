package com.example.aarogya.data

import java.time.LocalDate

/** A supplement with a daily reminder at [minutes] past midnight (tracking time zone). */
data class Supplement(
    val id: Long = 0,
    val name: String,
    /** Free text, e.g. "1 tablet" or "500 mg"; empty when not given. */
    val dose: String = "",
    val minutes: Int,
    val enabled: Boolean = true,
)

/** One supplement taken on [day]. */
data class SupplementDose(val supplementId: Long, val day: LocalDate, val time: Long)

/** A supplement on a given day: whether it was taken and how often over the last [Adherence.DAYS] days. */
data class SupplementDay(val supplement: Supplement, val takenAt: Long?, val adherence: Adherence)

data class Adherence(val taken: Int, val days: Int) {
    val label: String get() = "$taken/$days days"

    companion object {
        const val DAYS = 7

        /**
         * Doses in the [DAYS] days ending on [day], counting only days since the supplement was added
         * (a supplement added yesterday isn't "missed" for the week before).
         */
        fun of(doses: List<SupplementDose>, day: LocalDate, addedOn: LocalDate): Adherence {
            val start = maxOf(day.minusDays(DAYS - 1L), addedOn)
            val days = if (start > day) 1 else (day.toEpochDay() - start.toEpochDay() + 1).toInt()
            val taken = doses.map { it.day }.distinct().count { it in start..day }
            return Adherence(taken, days)
        }
    }
}
