package com.github.damontecres.wholphin.jellytip.tonighttl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/*
 * "Today" or "Tonight": the word for a moment, in the device's own zone. Same rules and test table as the web
 * (web/src/lib/dayPart.ts). Tonight = 5 pm to 5 am.
 */
object JellytipDayPart {
    const val TODAY = "Today"
    const val TONIGHT = "Tonight"
    private const val EVENING_H = 17
    private const val MORNING_H = 5

    /** The clock (tests fix it). */
    @Volatile
    var clock: () -> Long = System::currentTimeMillis

    fun at(
        ms: Long,
        zone: ZoneId,
    ): String {
        val h = Instant.ofEpochMilli(ms).atZone(zone).hour
        return if (h >= EVENING_H || h < MORNING_H) TONIGHT else TODAY
    }

    /** Milliseconds until the word changes (always > 0). */
    fun msToChange(
        ms: Long,
        zone: ZoneId,
    ): Long {
        val t = Instant.ofEpochMilli(ms).atZone(zone)
        val day = if (t.hour >= EVENING_H) t.toLocalDate().plusDays(1) else t.toLocalDate()
        val hour = if (t.hour >= EVENING_H || t.hour < MORNING_H) MORNING_H else EVENING_H
        return Duration.between(t, day.atTime(hour, 0).atZone(zone)).toMillis().coerceAtLeast(1L)
    }

    /** A game that has not started, by ITS start: an 11 am game is never "LATER TONIGHT". */
    fun laterLabel(
        startsAtMs: Long?,
        zone: ZoneId,
    ): String =
        when {
            startsAtMs == null -> "COMING UP"
            at(startsAtMs, zone) == TONIGHT -> "LATER TONIGHT"
            else -> "LATER TODAY"
        }

    /** The first film: bedtime only means something in the evening. */
    fun fitsLabel(
        nowMs: Long,
        zone: ZoneId,
    ): String = if (at(nowMs, zone) == TONIGHT) "UP NEXT · FITS BEDTIME" else "UP NEXT"
}

/** The longest one sleep: a box that slept wakes with an old timer, so look again at least this often. */
private const val MAX_WAIT_MS = 5 * 60_000L

/** "Today" / "Tonight" now; changes by itself at 5 am and 5 pm, and at once when the app comes back. */
@Composable
fun rememberJellytipDayPart(): String {
    fun now() = JellytipDayPart.at(JellytipDayPart.clock(), ZoneId.systemDefault())
    var part by remember { mutableStateOf(now()) }
    LifecycleResumeEffect(Unit) {
        part = now()
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(JellytipDayPart.msToChange(JellytipDayPart.clock(), ZoneId.systemDefault()).coerceIn(1_000L, MAX_WAIT_MS))
            part = now()
        }
    }
    return part
}
