package com.github.damontecres.wholphin.jellytip

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Locale

class JellytipClockTest {
    @Test
    fun twelveHoursLowerCaseNoLeadingZero() {
        mapOf(
            "00:00" to "12:00 am",
            "00:05" to "12:05 am",
            "09:07" to "9:07 am",
            "11:59" to "11:59 am",
            "12:00" to "12:00 pm",
            "12:30" to "12:30 pm",
            "13:00" to "1:00 pm",
            "19:40" to "7:40 pm",
            "23:59" to "11:59 pm",
        ).forEach { (at, shown) -> assertEquals(at, shown, JellytipClock.text(LocalTime.parse(at))) }
    }

    /** "h:mm a" prints "PM", "pm", "p.m." or other digits by locale; this never moves. */
    @Test
    fun theSameInEveryLocale() {
        val before = Locale.getDefault()
        try {
            listOf("en-US", "en-GB", "en-NZ", "en-AU", "de-DE", "ja-JP", "ar-EG", "tr-TR").forEach {
                Locale.setDefault(Locale.forLanguageTag(it))
                assertEquals(it, "7:40 pm", JellytipClock.text(LocalTime.of(19, 40)))
                assertEquals(it, "STARTS 7:40 pm", JellytipClock.lowerSuffix("STARTS 7:40 PM"))
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun fromSecondsAndMillisInAZone() {
        val at = OffsetDateTime.parse("2026-12-26T19:40:00+13:00").toEpochSecond()
        assertEquals("7:40 pm", JellytipClock.ofSec(at, ZoneId.of("Pacific/Auckland")))
        assertEquals("6:40 am", JellytipClock.ofSec(at, ZoneId.of("UTC")))
        assertEquals("7:40 pm", JellytipClock.ofMs(at * 1000 + 59_999, ZoneId.of("Pacific/Auckland")))
    }

    @Test
    fun aRangeSaysBothHalves() {
        val start = LocalDateTime.parse("2026-12-26T23:30")
        assertEquals("11:30 pm – 12:30 am", JellytipClock.range(start, start.plusHours(1)))
    }

    /** Jellyfin's own Live TV pages: the weekday only when it is not today, the date on a search result. */
    @Test
    fun anotherDayIsNamed() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val start = LocalDateTime.parse("2026-12-26T23:30")
            val end = start.plusHours(1)
            assertEquals("11:30 pm", JellytipClock.onDay(start, start.toLocalDate()))
            assertEquals("Sat 11:30 pm", JellytipClock.onDay(start, start.toLocalDate().minusDays(1)))
            assertEquals("11:30 pm – 12:30 am", JellytipClock.range(start, end, start.toLocalDate()))
            assertEquals("Sat 11:30 pm – 12:30 am", JellytipClock.range(start, end, start.toLocalDate().plusDays(1)))
            assertEquals("Sat 26 Dec, 11:30 pm – 12:30 am", JellytipClock.dated(start, end))
        } finally {
            Locale.setDefault(before)
        }
    }

    /** Lines set in capitals keep the lower case suffix, and only that. */
    @Test
    fun capitalsKeepTheSuffixLowerCase() {
        assertEquals("STARTS SAT 7:40 pm", JellytipClock.lowerSuffix("STARTS SAT 7:40 PM"))
        assertEquals("STARTS 11:05 am · IN 35 MIN", JellytipClock.lowerSuffix("STARTS 11:05 AM · IN 35 MIN"))
        assertEquals("Q2 12:40", JellytipClock.lowerSuffix("Q2 12:40"))
        assertEquals("5:00 AMBER", JellytipClock.lowerSuffix("5:00 AMBER"))
        assertEquals("PM", JellytipClock.lowerSuffix("PM"))
    }
}
