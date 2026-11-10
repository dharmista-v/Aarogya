package com.example.aarogya.data

import kotlin.math.roundToInt

/**
 * Carbohydrates, protein and dietary fibre in grams for a portion. Only Gemini estimates these, so
 * foods from the food list or on-device models have none (null on [FoodEntry.macros]).
 */
data class Macros(val carbs: Double, val protein: Double, val fiber: Double) {
    operator fun plus(o: Macros) = Macros(carbs + o.carbs, protein + o.protein, fiber + o.fiber)

    fun scaled(f: Double) = Macros(carbs * f, protein * f, fiber * f)

    /** Short form for a food row: "C 40g · P 12g · Fibre 5g". */
    fun short(): String = "C ${carbs.g()}g · P ${protein.g()}g · Fibre ${fiber.g()}g"

    /** Portion edits scale the nutrients with the calories, since both come from the same estimate. */
    fun rescaled(oldKcal: Double, newKcal: Double): Macros = if (oldKcal > 0) scaled(newKcal / oldKcal) else this

    companion object {
        val ZERO = Macros(0.0, 0.0, 0.0)
        private fun Double.g(): String = roundToInt().toString()
    }
}

/** Nutrient totals for a set of foods, and how many of them had nutrient estimates. */
data class MacroTotals(val macros: Macros, val foodsWith: Int, val foods: Int) {
    val complete: Boolean get() = foodsWith == foods

    companion object {
        /** Classified foods only; null when none of them has nutrient estimates. */
        fun of(foods: List<FoodEntry>): MacroTotals? {
            val done = foods.filter { it.status == FoodStatus.DONE }
            val with = done.mapNotNull { it.macros }
            if (with.isEmpty()) return null
            return MacroTotals(with.fold(Macros.ZERO, Macros::plus), with.size, done.size)
        }

        /** Average per day over days that had any nutrient estimates. */
        fun dailyAverage(days: List<DayTotals>): Pair<Macros, Int>? {
            val with = days.mapNotNull { it.macros?.macros }
            if (with.isEmpty()) return null
            return with.fold(Macros.ZERO, Macros::plus).scaled(1.0 / with.size) to with.size
        }
    }
}
