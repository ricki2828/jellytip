package com.github.damontecres.wholphin.jellytip.stage

import com.github.damontecres.wholphin.jellytip.JellytipLetterboxd
import com.github.damontecres.wholphin.jellytip.JellytipScore
import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipTonightTimelineRules
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * System 2030 "Tonight's Stage" on Home (Evening Director hero + Living Night Ribbon). Pure: every line of text the stage
 * and the ribbon draw, from data the app already has (Tonight's pick special, the item, its extras, the tonight timeline).
 * Nothing here invents data: a missing field is left out. Tested in JellytipStageRulesTest.
 */
object JellytipStageRules {
    /** Eyebrow when the special sends no kicker. */
    const val DEFAULT_EYEBROW = "Tonight's pick"

    /** One monochrome critic mark: a muted small-caps source label and an ivory value. */
    data class Score(
        val mark: String,
        val value: String,
    )

    /** "TONIGHT'S PICK" (the special's own kicker when it has one). */
    fun eyebrow(kicker: String?): String = (kicker?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_EYEBROW).uppercase(Locale.ENGLISH)

    private fun num(v: Double): String = if (v == Math.floor(v) && !v.isInfinite()) v.toLong().toString() else String.format(Locale.ROOT, "%.1f", v)

    /** The critic strip, in server order, at most [max]: IMDb / RT / AUD / MC / LB (and Trakt); unknown sources by their label. */
    fun scores(
        scores: List<JellytipScore>,
        max: Int = 5,
    ): List<Score> =
        scores
            .mapNotNull { s ->
                val v = s.value
                if (v.isNaN()) return@mapNotNull null
                when (s.source) {
                    "imdb" -> Score("IMDB", num(v))
                    "rt_critic" -> Score("RT", "${num(v)}%")
                    "rt_audience" -> Score("AUD", "${num(v)}%")
                    "metacritic" -> Score("MC", v.coerceIn(0.0, 100.0).let { Math.round(it).toString() })
                    "letterboxd" -> Score("LB", String.format(Locale.ROOT, "%.1f", s.max?.takeIf { it > 0 }?.let { v / it * 5.0 } ?: v))
                    "trakt" -> Score("TRK", "${num(v)}%")
                    else -> s.label.takeIf { it.isNotBlank() }?.let { Score(it.uppercase(Locale.ENGLISH), num(v)) }
                }
            }.distinctBy { it.mark }
            .take(max)

    /** His own Letterboxd rating as the gold pill: "★ 4.5 You" (♥ added when liked); null = no rating and not liked. */
    fun mine(lb: JellytipLetterboxd?): String? {
        lb ?: return null
        val parts = mutableListOf<String>()
        lb.myRating?.takeIf { !it.isNaN() && it > 0 }?.let { parts += "★ ${stars(it)} You" }
        if (lb.liked) parts += "♥"
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    /** 4.5 -> "4.5", 4.0 -> "4", 0.5 -> "0.5" (the web's "★ 4.5 You"). */
    fun stars(r: Double): String = if (r == Math.floor(r)) r.toLong().toString() else String.format(Locale.ROOT, "%.1f", r)

    /** "2h 02m" / "48m"; null for an unknown length. */
    fun runtime(minutes: Int?): String? =
        when {
            minutes == null || minutes <= 0 -> null
            minutes < 60 -> "${minutes}m"
            else -> String.format(Locale.ROOT, "%dh %02dm", minutes / 60, minutes % 60)
        }

    private val clock: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

    /** "Ends at 11:58 pm" if started now; null without a length. */
    fun endsAt(
        nowMs: Long,
        remainingMs: Long?,
        zone: ZoneId,
    ): String? {
        val ms = remainingMs?.takeIf { it > 0 } ?: return null
        return "Ends at " + clock.format(Instant.ofEpochMilli(nowMs + ms).atZone(zone)).lowercase(Locale.ENGLISH)
    }

    /** The meta line: year · runtime · Ends at h:mm (missing parts left out). */
    fun meta(
        year: Int?,
        runtimeMin: Int?,
        endsAt: String?,
    ): List<String> = listOfNotNull(year?.takeIf { it > 0 }?.toString(), runtime(runtimeMin), endsAt)

    /** Play pill label, as the hero's Play button (Resume when started, Watch for a series page). */
    fun playLabel(
        playable: Boolean,
        resumeMs: Long,
    ): String = if (!playable) "Watch" else if (resumeMs > 0) "Resume" else "Play"

    // ---------------------------------------------------------------------------------------------------------------
    // Living Night Ribbon

    enum class SlotKind { LIVE_NOW, LATER, FITS, ALTERNATE }

    sealed interface Target {
        /** A game: the Game Centre (as the other upcoming-sport entries); never a player. */
        data object Game : Target

        /** A film: its details page. */
        data class Film(
            val itemId: String,
        ) : Target
    }

    data class Slot(
        /** Stable across refreshes (the timeline's chip key). */
        val key: String,
        val kind: SlotKind,
        val label: String,
        /** Time line under the title ("8:15 – 10:05 pm", "until 11:58 pm"); null = no readable time. */
        val time: String?,
        val title: String,
        /** One sub line from real fields only; null = none. */
        val sub: String?,
        val target: Target,
    )

    const val MAX_SLOTS = 3

    fun label(kind: SlotKind): String =
        when (kind) {
            SlotKind.LIVE_NOW -> "LIVE NOW"
            SlotKind.LATER -> "LATER TONIGHT"
            SlotKind.FITS -> "UP NEXT · FITS BEDTIME"
            SlotKind.ALTERNATE -> "ALTERNATE"
        }

    /** "8:15 – 10:05 pm" (one suffix when both share it), "8:15 pm – 12:10 am", or the start alone. */
    fun range(
        startIso: String?,
        endIso: String?,
        zone: ZoneId,
    ): String? {
        val s = JellytipTonightTimelineRules.clockText(startIso, zone) ?: return null
        val e = JellytipTonightTimelineRules.clockText(endIso, zone) ?: return s
        val sp = s.substringAfterLast(' ')
        val ep = e.substringAfterLast(' ')
        return if (sp == ep) "${s.substringBeforeLast(' ')} – $e" else "$s – $e"
    }

    private fun started(
        g: JellytipTonightTimelineRules.Slot.Game,
        nowMs: Long,
    ): Boolean = g.inProgress || (JellytipTonightTimelineRules.ms(g.startsAt)?.let { it <= nowMs } ?: false)

    /**
     * Up to three ribbon slots from the timeline at [nowMs]: games already on first (LIVE NOW), then the films (first = up next
     * and fits bedtime, second = alternate; the server sends only films that end before bedtime), then games later tonight.
     * Ended slots are dropped (the timeline's own expiry). Empty list = no ribbon.
     */
    fun slots(
        t: JellytipTonightTimelineRules.Timeline?,
        zone: ZoneId,
        nowMs: Long,
    ): List<Slot> {
        if (t == null || t.empty) return emptyList()
        val live = JellytipTonightTimelineRules.live(t, nowMs)
        val games = JellytipTonightTimelineRules.games(live)
        val films = JellytipTonightTimelineRules.films(live)
        fun game(g: JellytipTonightTimelineRules.Slot.Game): Slot {
            val on = started(g, nowMs)
            return Slot(
                key = JellytipTonightTimelineRules.chipKey(g),
                kind = if (on) SlotKind.LIVE_NOW else SlotKind.LATER,
                label = label(if (on) SlotKind.LIVE_NOW else SlotKind.LATER),
                time = range(g.startsAt, g.endsAtApprox, zone),
                title = g.title,
                sub = g.timeNote?.takeIf { !on },
                target = Target.Game,
            )
        }
        val out = mutableListOf<Slot>()
        games.filter { started(it, nowMs) }.forEach { out += game(it) }
        films.forEachIndexed { i, f ->
            val kind = if (i == 0) SlotKind.FITS else SlotKind.ALTERNATE
            out +=
                Slot(
                    key = JellytipTonightTimelineRules.chipKey(f),
                    kind = kind,
                    label = label(kind),
                    time = JellytipTonightTimelineRules.clockText(f.endsBy, zone)?.let { "until $it" },
                    title = if (f.year != null) "${f.title} (${f.year})" else f.title,
                    sub = runtime(f.runtimeMin),
                    target = Target.Film(f.itemId),
                )
        }
        games.filter { !started(it, nowMs) }.forEach { out += game(it) }
        return out.take(MAX_SLOTS)
    }

    /** The slot focus returns to: the saved key while it is still there, else the first. */
    fun restoreKey(
        slots: List<Slot>,
        saved: String?,
    ): String? = slots.firstOrNull { it.key == saved }?.key ?: slots.firstOrNull()?.key
}
