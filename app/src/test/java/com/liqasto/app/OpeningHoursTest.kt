package com.liqasto.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class OpeningHoursTest {
    // 2026-12-28 is a Monday, so the day of the month maps to: 28 Mo, 29 Tu, 30 We, 31 Th
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute)
    private fun status(hours: String, now: LocalDateTime) = OpeningHours.parse(hours)!!.statusAt(now)
    private fun open(until: LocalDateTime) = OpenStatus.Open(until)
    private fun closed(until: LocalDateTime?) = OpenStatus.Closed(until)

    @Test fun ordinaryWeek() {
        val hours = "Mo-Fr 10:00-20:00; Sa 10:00-15:00; Su off"
        assertEquals(open(at(28, 20)), status(hours, at(28, 10)))
        assertEquals(open(at(28, 20)), status(hours, at(28, 19, 59)))
        assertEquals(closed(at(29, 10)), status(hours, at(28, 20)))
        assertEquals(closed(at(28, 10)), status(hours, at(28, 9, 59)))
        assertEquals(closed(at(28, 10)), status(hours, at(26, 15))) // Saturday to Monday
        assertEquals(closed(at(28, 10)), status(hours, at(27, 12))) // Sunday
    }

    @Test fun pastMidnight() {
        assertEquals(open(at(29, 2)), status("Mo 18:00-02:00", at(28, 23)))
        assertEquals(open(at(29, 2)), status("Mo 18:00-02:00", at(29, 1)))
        assertEquals(open(at(29, 2)), status("Mo 18:00-26:00", at(29, 1)))
        assertEquals(open(at(29, 2)), status("Mo 18:00-24:00; Tu 00:00-02:00", at(28, 23)))
        assertEquals(open(at(28, 3)), status("Su 18:00-03:00", at(28, 1)))
    }

    @Test fun lunchBreakAndAlwaysOpen() {
        assertEquals(closed(at(28, 14)), status("Mo-Su 10:00-13:00,14:00-19:00", at(28, 13, 30)))
        assertEquals(OpenStatus.AlwaysOpen, status("24/7", at(28, 3)))
        assertEquals(OpenStatus.AlwaysOpen, status("Mo-Su 00:00-24:00", at(28, 3)))
        assertEquals(closed(null), status("Mo-Su off", at(28, 12)))
    }

    @Test fun ruleVariants() {
        assertEquals(open(at(28, 20)), status("10:00-20:00", at(28, 12)))
        assertEquals(open(at(28, 20)), status("Mo-Su,PH 10:00-20:00", at(28, 12)))
        assertEquals(open(at(28, 20)), status("Mo-Sa 10:00-20:00; PH off", at(28, 12)))
        assertEquals(closed(at(28, 10)), status("Mo-Sa 10:00-20:00; Su,PH off", at(27, 12)))
        assertEquals(closed(at(29, 10)), status("Mo-Su 10:00-20:00; Mo off", at(28, 12)))
        assertEquals(open(at(26, 15)), status("Mo-Fr 10:00-20:00, Sa 10:00-15:00", at(26, 12)))
        assertEquals(open(at(28, 20)), status("Sa-Mo 10:00-20:00", at(28, 12)))
    }

    @Test fun openEnded() {
        val since = OpenStatus.OpenEnded(at(28, 18))
        assertEquals(closed(at(28, 18)), status("Mo-Su 18:00+", at(28, 17)))
        assertEquals(since, status("Mo-Su 18:00+", at(28, 18)))
        assertEquals(since, status("Mo-Su 18:00+", at(29, 4)))
        assertEquals(closed(at(29, 18)), status("Mo-Su 18:00+", at(29, 5)))
        assertEquals(OpenStatus.Open(at(29, 2), orLater = true), status("Mo-Su 18:00-02:00+", at(28, 23)))
        assertEquals(since, status("Mo-Su 18:00-02:00+", at(29, 3)))
        assertEquals(OpenStatus.OpenEnded(at(27, 16)), status("Mo-Sa 17:00+, Su 16:00+", at(27, 16)))
        assertNull(OpeningHours.parse("Mo-Su 18:00"))
    }

    @Test fun refusesToGuess() {
        for (text in listOf(
            "", "PH off", "Apr-Sep 10:00-20:00", "sunrise-sunset", "nonsense",
            "Mo-Fr 10:00-20:00 \"by appointment\"", "Mo[1] 10:00-12:00", "Mo-Fr 10:75-20:00",
        )) assertNull(text, OpeningHours.parse(text))
        assertNotNull(OpeningHours.parse("Mo-Fr 10:00-20:00;"))
    }
}
