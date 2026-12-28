package com.liqasto.app

import java.time.LocalDateTime

sealed interface OpenStatus {
    object AlwaysOpen : OpenStatus
    data class Open(val until: LocalDateTime) : OpenStatus

    /** [opensAt] is null when the store has no opening hours in the coming week. */
    data class Closed(val opensAt: LocalDateTime?) : OpenStatus
}

/**
 * A weekly schedule read from OpenStreetMap text such as "Mo-Fr 10:00-20:00; Sa 10:00-15:00; Su off".
 * [week] holds the opening periods of Monday to Sunday, in minutes after that day's midnight.
 * A period that runs past midnight ends after minute 1440.
 */
class OpeningHours private constructor(private val week: List<List<Period>>) {

    private data class Period(val start: Int, val end: Int)

    fun statusAt(now: LocalDateTime): OpenStatus {
        val midnight = now.toLocalDate().atStartOfDay()
        val minute = now.hour * 60 + now.minute

        // Lay the days out on one timeline, starting yesterday to catch late closing times.
        val periods = (-1..8).flatMap { offset ->
            val day = Math.floorMod(now.dayOfWeek.value - 1 + offset, DAYS.size)
            week[day].map { Period(it.start + offset * DAY, it.end + offset * DAY) }
        }.sortedBy { it.start }

        // Join periods that touch, such as 20:00-24:00 followed by 00:00-02:00.
        val merged = mutableListOf<Period>()
        for (period in periods) {
            val last = merged.lastOrNull()
            if (last != null && period.start <= last.end) {
                merged[merged.lastIndex] = Period(last.start, maxOf(last.end, period.end))
            } else {
                merged += period
            }
        }

        val current = merged.find { minute >= it.start && minute < it.end }
        if (current != null) {
            if (current.end - minute >= 7 * DAY) return OpenStatus.AlwaysOpen
            return OpenStatus.Open(midnight.plusMinutes(current.end.toLong()))
        }
        val next = merged.find { it.start > minute }
        return OpenStatus.Closed(next?.let { midnight.plusMinutes(it.start.toLong()) })
    }

    companion object {
        private const val DAY = 24 * 60
        private val DAYS = listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")
        private const val D = "(?:Mo|Tu|We|Th|Fr|Sa|Su|PH|SH)"

        private val RULE = Regex("""($D(?:\s*[-,]\s*$D)*)?\s*:?\s*(.*)""")
        private val TIME = Regex("""(\d{1,2}):(\d{2})\s*-\s*(\d{1,2}):(\d{2})""")

        // A comma that starts a new rule: "Mo-Fr 10:00-20:00, Sa 10:00-15:00"
        private val NEW_RULE_COMMA = Regex("""(?<=\d|off|closed)\s*,\s*(?=$D)""")

        /**
         * Returns null for anything not fully understood (seasons, sunset, comments...), because
         * no answer is better than a wrong one. Public and school holidays are ignored.
         */
        fun parse(text: String): OpeningHours? {
            val week = MutableList(DAYS.size) { emptyList<Period>() }
            var understoodAny = false
            for (rule in text.replace('–', '-').replace(NEW_RULE_COMMA, ";").split(";")) {
                if (rule.isBlank()) continue
                val (dayText, timeText) = RULE.matchEntire(rule.trim())?.destructured ?: return null
                val days = if (dayText.isEmpty()) DAYS.indices.toList() else parseDays(dayText) ?: return null
                val periods = parseTimes(timeText.trim()) ?: return null
                for (day in days) week[day] = periods // later rules replace earlier ones
                if (days.isNotEmpty()) understoodAny = true
            }
            return if (understoodAny) OpeningHours(week) else null
        }

        private fun parseDays(text: String): List<Int>? = text.split(",").flatMap { part ->
            val ends = part.trim().split("-").map { it.trim() }
            if (ends.size == 1 && ends[0] in setOf("PH", "SH")) return@flatMap emptyList()
            val first = DAYS.indexOf(ends.first())
            val last = DAYS.indexOf(ends.last())
            if (ends.size > 2 || first < 0 || last < 0) return null
            (0..Math.floorMod(last - first, DAYS.size)).map { (first + it) % DAYS.size }
        }

        private fun parseTimes(text: String): List<Period>? = when (text) {
            "off", "closed" -> emptyList()
            "24/7" -> listOf(Period(0, DAY))
            else -> text.split(",").map { part ->
                val (h1, m1, h2, m2) = TIME.matchEntire(part.trim())?.destructured ?: return null
                val start = h1.toInt() * 60 + m1.toInt()
                val end = h2.toInt() * 60 + m2.toInt()
                if (start > DAY || end > 2 * DAY || m1.toInt() > 59 || m2.toInt() > 59) return null
                Period(start, if (end <= start) end + DAY else end)
            }
        }
    }
}
