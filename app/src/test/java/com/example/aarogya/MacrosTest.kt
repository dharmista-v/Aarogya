package com.example.aarogya

import com.example.aarogya.data.DayTotals
import com.example.aarogya.data.FoodEntry
import com.example.aarogya.data.FoodStatus
import com.example.aarogya.data.MacroTotals
import com.example.aarogya.data.Macros
import com.example.aarogya.data.Meal
import com.example.aarogya.gemini.GeminiItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class MacrosTest {
    private val day = LocalDate.of(2026, 11, 3)
    private fun food(kcal: Double, macros: Macros?, status: FoodStatus = FoodStatus.DONE) =
        FoodEntry(day = day, time = 0, meal = Meal.LUNCH, name = "x", grams = null, kcal = kcal, photo = null, source = "gemini", status = status, macros = macros)

    @Test fun geminiItemNutrientsFollowTheCount() {
        val item = PlateItem.fromGemini(1, GeminiItem("Roti", "2 rotis", 80.0, 240.0, Macros(40.0, 7.0, 4.0)))
        assertEquals(Macros(40.0, 7.0, 4.0), item.macros)
        assertEquals(Macros(60.0, 10.5, 6.0), item.withQuantity(3.0).macros)
        assertEquals(Macros(20.0, 3.5, 2.0), item.withKcal(120.0).macros) // edited calories scale them too
        assertNull(PlateItem.fromGemini(2, GeminiItem("Tea", "1 cup", null, 30.0)).macros)
    }

    @Test fun dayTotalsCountOnlyFoodsWithEstimates() {
        val t = MacroTotals.of(listOf(food(300.0, Macros(40.0, 10.0, 5.0)), food(200.0, Macros(20.0, 15.0, 2.0)), food(100.0, null), food(0.0, null, FoodStatus.PENDING)))!!
        assertEquals(MacroTotals(Macros(60.0, 25.0, 7.0), foodsWith = 2, foods = 3), t)
        assertEquals("C 60g · P 25g · Fibre 7g", t.macros.short())
        assertNull(MacroTotals.of(listOf(food(100.0, null))))
    }

    @Test fun dailyAverageSkipsDaysWithoutData() {
        val days = listOf(
            DayTotals(day, 1800.0, 0.0, macros = MacroTotals(Macros(200.0, 60.0, 20.0), 3, 3)),
            DayTotals(day.plusDays(1), 2000.0, 0.0),
            DayTotals(day.plusDays(2), 1900.0, 0.0, macros = MacroTotals(Macros(100.0, 80.0, 30.0), 2, 2)),
        )
        assertEquals(Macros(150.0, 70.0, 25.0) to 2, MacroTotals.dailyAverage(days))
    }

    @Test fun commonFoodAddsOneServingThatCanBeCounted() {
        val c = com.example.aarogya.data.CommonFood(name = "Vanilla latte", grams = 350.0, kcal = 160.0, macros = Macros(20.0, 8.0, 0.0), source = "gemini")
        val item = PlateItem.fromCommon(1, c)
        assertEquals(160.0, item.kcal, 0.01)
        assertEquals("serving", item.unit)
        val two = item.withQuantity(2.0)
        assertEquals(320.0, two.kcal, 0.01)
        assertEquals(700.0, two.grams, 0.01)
        assertEquals(Macros(40.0, 16.0, 0.0), two.macros)
    }
}
