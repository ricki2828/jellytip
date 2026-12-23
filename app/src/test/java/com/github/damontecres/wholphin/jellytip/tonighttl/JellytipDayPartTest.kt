package com.github.damontecres.wholphin.jellytip.tonighttl

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneId

/** The word for the time of day: the same table as web/test/dayPart.test.ts. */
class JellytipDayPartTest {
    private val sg = ZoneId.of("Asia/Singapore")

    private fun at(hm: String) = OffsetDateTime.parse("2026-12-23T$hm:00+08:00").toInstant().toEpochMilli()

    @Test
    fun wordForTheTime() {
        val table = listOf("00:00" to "Tonight", "04:59" to "Tonight", "05:00" to "Today", "10:42" to "Today", "16:59" to "Today", "17:00" to "Tonight", "23:59" to "Tonight")
        for ((hm, want) in table) assertEquals(hm, want, JellytipDayPart.at(at(hm), sg))
    }

    @Test
    fun changesAtFive() {
        assertEquals(60_000L, JellytipDayPart.msToChange(at("16:59"), sg))
        assertEquals(12 * 3_600_000L, JellytipDayPart.msToChange(at("17:00"), sg))
        assertEquals(19_800_000L, JellytipDayPart.msToChange(at("23:30"), sg))
        assertEquals(60_000L, JellytipDayPart.msToChange(at("04:59"), sg))
        assertEquals(12 * 3_600_000L, JellytipDayPart.msToChange(at("05:00"), sg))
    }

    @Test
    fun gamesByTheirOwnStart() {
        assertEquals("LATER TODAY", JellytipDayPart.laterLabel(at("11:00"), sg))
        assertEquals("LATER TONIGHT", JellytipDayPart.laterLabel(at("20:00"), sg))
        assertEquals("COMING UP", JellytipDayPart.laterLabel(null, sg))
        assertEquals("UP NEXT", JellytipDayPart.fitsLabel(at("10:42"), sg))
        assertEquals("UP NEXT · FITS BEDTIME", JellytipDayPart.fitsLabel(at("20:00"), sg))
    }
}
