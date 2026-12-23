package com.github.damontecres.wholphin.jellytip

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** BEFORE branch only: a stand-in that prints the old 24-hour text, so the new tests compile and fail against the old behaviour. */
object JellytipClock {
    fun text(time: LocalTime): String = "${time.hour.toString().padStart(2, '0')}:${time.minute.toString().padStart(2, '0')}"

    fun ofSec(
        epochSec: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = text(Instant.ofEpochSecond(epochSec).atZone(zone).toLocalTime())

    fun ofMs(
        epochMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = text(Instant.ofEpochMilli(epochMs).atZone(zone).toLocalTime())

    fun range(
        start: LocalDateTime,
        end: LocalDateTime,
    ): String = "${text(start.toLocalTime())} – ${text(end.toLocalTime())}"

    fun range(
        start: LocalDateTime,
        end: LocalDateTime,
        today: LocalDate,
    ): String = range(start, end)

    fun onDay(
        at: LocalDateTime,
        today: LocalDate,
    ): String = text(at.toLocalTime())

    fun dated(
        start: LocalDateTime,
        end: LocalDateTime,
    ): String = range(start, end)

    fun lowerSuffix(capitals: String): String = capitals
}
