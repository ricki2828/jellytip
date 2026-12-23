package com.github.damontecres.wholphin.jellytip

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The one way a clock time is shown to a person: "7:40 pm" (12 hours, lower case, one plain space, no leading zero). Written
 * out by hand because "h:mm a" prints "PM", "pm" or "p.m." depending on the locale and the platform version. Pure (tested).
 * For the screen only: never a key, a request or something to parse.
 */
object JellytipClock {
    fun text(time: LocalTime): String {
        val h = if (time.hour % 12 == 0) 12 else time.hour % 12
        return "$h:${time.minute.toString().padStart(2, '0')} ${if (time.hour < 12) "am" else "pm"}"
    }

    fun ofSec(
        epochSec: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = text(Instant.ofEpochSecond(epochSec).atZone(zone).toLocalTime())

    fun ofMs(
        epochMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = text(Instant.ofEpochMilli(epochMs).atZone(zone).toLocalTime())

    /** "7:00 pm – 8:30 pm". */
    fun range(
        start: LocalDateTime,
        end: LocalDateTime,
    ): String = "${text(start.toLocalTime())} – ${text(end.toLocalTime())}"

    /** The range with its weekday in front when it does not start on [today]: "Sat 7:00 pm – 8:30 pm". */
    fun range(
        start: LocalDateTime,
        end: LocalDateTime,
        today: LocalDate,
    ): String = "${onDay(start, today)} – ${text(end.toLocalTime())}"

    /** "7:40 pm" on [today], "Sat 7:40 pm" on another day. */
    fun onDay(
        at: LocalDateTime,
        today: LocalDate,
    ): String = (if (at.toLocalDate() == today) "" else day("EEE", at) + " ") + text(at.toLocalTime())

    /** The range with its date: "Sat 26 Dec, 7:00 pm – 8:30 pm". */
    fun dated(
        start: LocalDateTime,
        end: LocalDateTime,
    ): String = "${day("EEE d MMM", start)}, ${range(start, end)}"

    private fun day(
        pattern: String,
        at: LocalDateTime,
    ): String = at.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))

    private val UPPER = Regex("(?<=\\d:\\d\\d )[AP]M\\b")

    /** Puts "am" / "pm" back to lower case in a line that was set in capitals ("STARTS 7:40 pm"). */
    fun lowerSuffix(capitals: String): String = UPPER.replace(capitals) { if (it.value == "AM") "am" else "pm" }
}
