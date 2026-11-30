package com.example.aarogya

import com.example.aarogya.data.DayTotals
import com.example.aarogya.data.FoodDb
import com.example.aarogya.data.HealthChat
import com.example.aarogya.data.HealthSnapshot
import com.example.aarogya.data.SleepDay
import com.example.aarogya.data.SleepEntry
import com.example.aarogya.data.hoursMinutes
import com.example.aarogya.whoop.WhoopParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

class SleepTest {
    private val zone = ZoneId.of("America/Chicago")

    @Test
    fun parsesScoredSleepDatedByWakeUp() {
        val json = """{"records":[
          {"id":"a1","start":"2026-11-29T05:10:00.000Z","end":"2026-11-29T12:40:00.000Z","nap":false,"score_state":"SCORED",
           "score":{"stage_summary":{"total_in_bed_time_milli":27000000,"total_awake_time_milli":1800000,"total_light_sleep_time_milli":12600000,
             "total_slow_wave_sleep_time_milli":6300000,"total_rem_sleep_time_milli":6300000,"disturbance_count":9},
             "sleep_needed":{"baseline_milli":27000000,"need_from_sleep_debt_milli":900000,"need_from_recent_strain_milli":300000,"need_from_recent_nap_milli":0},
             "respiratory_rate":15.2,"sleep_performance_percentage":89,"sleep_consistency_percentage":80,"sleep_efficiency_percentage":93.3}},
          {"id":"a2","start":"2026-11-28T20:00:00.000Z","end":"2026-11-28T20:30:00.000Z","nap":true,"score_state":"PENDING_SCORE"}
        ],"next_token":null}"""
        val page = WhoopParser.sleeps(json, zone)
        assertEquals(1, page.items.size) // the unscored nap is skipped
        val s = page.items.single()
        assertEquals(LocalDate.of(2026, 11, 29), s.day) // woke at 6:40 AM Chicago time
        assertEquals("7h 00m", hoursMinutes(s.asleepMs))
        assertEquals(89.0, s.performance!!, 0.01)
        assertEquals(28_200_000L, s.neededMs)
        assertEquals(9, s.disturbances)
        assertNull(page.nextToken)
    }

    private fun entry(id: String, day: LocalDate, hours: Double, nap: Boolean = false, perf: Double? = 90.0) = SleepEntry(
        id, day, 0, 0, nap, 0, 0, (hours * 3_600_000 / 2).toLong(), (hours * 3_600_000 / 4).toLong(), (hours * 3_600_000 / 4).toLong(), perf,
    )

    @Test
    fun longestNightIsTheNightAndTheRestAreNaps() {
        val d = LocalDate.of(2026, 11, 29)
        val day = SleepDay.of(listOf(entry("n", d, 6.5), entry("p", d, 0.5, nap = true))).single()
        assertEquals("n", day.night!!.id)
        assertEquals("7h 00m", hoursMinutes(day.totalAsleepMs))
        assertEquals(6.5 * 3_600_000, SleepDay.averageMs(listOf(day))!!.toDouble(), 1.0)
    }

    @Test
    fun chatAnswersSleepAndGivesTheModelEachDay() {
        val today = LocalDate.of(2026, 11, 29)
        val s = HealthSnapshot(
            today = today, goal = 2000, todayFoods = emptyList(), todayIn = 0.0, todayOut = null, burnSource = "WHOOP",
            recent = listOf(DayTotals(today.minusDays(1), 1800.0, 0.0, whoopKcal = 2300.0)),
            restingBurn = 0, overall = null, topFoods = emptyList(), byCategory = emptyList(), weights = null,
            foodTable = File("src/main/assets/foods.csv").inputStream().use { FoodDb.load(it) }.foods,
            sleep = SleepDay.of(listOf(entry("y", today.minusDays(1), 6.0, perf = 70.0), entry("t", today, 7.5))),
        )
        val answer = HealthChat.answer("How did I sleep last night?", s)!!
        assertTrue(answer, answer.startsWith("Last night you slept 7h 30m (sleep performance 90%)."))
        assertTrue(answer, answer.contains("averaged 6h 45m"))
        val context = HealthChat.context(s)
        assertTrue(context, context.contains("Sat 28 Nov: ate 1,800 kcal, burned 2,300 kcal, deficit 500, slept 6h 00m (performance 70%)."))
        assertTrue(context, context.contains("Today: no food logged, slept 7h 30m"))
        assertTrue(context, context.contains("Average sleep over the last 7 nights: 6h 45m."))
    }

    @Test
    fun nutrientQuestionsAreAnsweredWithNutrients() {
        val today = LocalDate.of(2026, 11, 29)
        val food = com.example.aarogya.data.FoodEntry(day = today, time = 0, meal = com.example.aarogya.data.Meal.LUNCH, name = "Dal", grams = 200.0,
            kcal = 230.0, photo = null, source = "gemini", macros = com.example.aarogya.data.Macros(30.0, 12.0, 8.0))
        val s = HealthSnapshot(
            today = today, goal = 2000, todayFoods = listOf(food), todayIn = 230.0, todayOut = null, burnSource = "WHOOP",
            recent = emptyList(), restingBurn = 0, overall = null, topFoods = emptyList(), byCategory = emptyList(), weights = null,
            foodTable = emptyList(),
        )
        val a = HealthChat.answer("What are my carbs and protein today?", s)!!
        assertTrue(a, a.startsWith("Today so far: 30 g carbs, 12 g protein and 8 g fibre."))
    }
}
