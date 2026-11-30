package com.example.aarogya

import com.example.aarogya.data.Adherence
import com.example.aarogya.data.SupplementDose
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class SupplementTest {
    private val day = LocalDate.of(2026, 11, 29)
    private fun dose(daysAgo: Long) = SupplementDose(1, day.minusDays(daysAgo), 0)

    @Test
    fun countsDaysTakenInTheLastWeek() {
        val a = Adherence.of(listOf(dose(0), dose(1), dose(3), dose(9)), day, addedOn = day.minusDays(30))
        assertEquals(Adherence(3, 7), a)
        assertEquals("3/7 days", a.label)
    }

    @Test
    fun newSupplementOnlyCountsDaysSinceItWasAdded() {
        assertEquals(Adherence(1, 2), Adherence.of(listOf(dose(0)), day, addedOn = day.minusDays(1)))
        assertEquals(Adherence(0, 1), Adherence.of(emptyList(), day, addedOn = day))
    }
}
