package com.github.damontecres.wholphin.jellytip.stage

import com.github.damontecres.wholphin.jellytip.JellytipLetterboxd
import com.github.damontecres.wholphin.jellytip.JellytipScore
import com.github.damontecres.wholphin.jellytip.iptv.FxItem
import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipDayPart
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
        /** Id of the vector source mark (JellytipSourceMarks) drawn in place of [mark]; null = the text label. */
        val markId: String? = null,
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
                    "imdb" -> Score("IMDB", num(v), "imdb")
                    "rt_critic" -> Score("RT", "${num(v)}%", if (v >= 60) "rt_fresh" else "rt_rotten")
                    "rt_audience" -> Score("AUD", "${num(v)}%", if (v >= 60) "aud_up" else "aud_tip")
                    "metacritic" -> Score("MC", v.coerceIn(0.0, 100.0).let { Math.round(it).toString() }, com.github.damontecres.wholphin.jellytip.mcId(Math.round(v.coerceIn(0.0, 100.0)).toInt()))
                    "letterboxd" -> Score("LB", String.format(Locale.ROOT, "%.1f", s.max?.takeIf { it > 0 }?.let { v / it * 5.0 } ?: v), com.github.damontecres.wholphin.jellytip.LB_MARK_ID)
                    "trakt" -> Score("TRK", "${num(v)}%", "trakt")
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

    enum class SlotKind { LIVE_NOW, LATER, FITS, ALTERNATE, JOURNEY }

    sealed interface Target {
        /** A timeline game: plays live when a matching fixture has a channel, else opens Game Centre. */
        data class Game(
            val title: String,
            val startsAt: String?,
        ) : Target

        /** A film: its details page. */
        data class Film(
            val itemId: String,
        ) : Target

        /** One of his live games from the hero carousel's data: the same OK as its old slide (Watch the best channel). */
        data class Match(
            val fid: String,
        ) : Target

        /** His active journey: the journey page. */
        data class Journey(
            val id: String,
        ) : Target
    }

    /** A live game the hero carousel had as a slide (his teams / followed leagues), as the ribbon needs it. */
    data class LiveGame(
        val fid: String,
        val home: String,
        val away: String,
        val homeShort: String? = null,
        val awayShort: String? = null,
        /** Epoch seconds. */
        val kickoffSec: Long,
        val league: String? = null,
    )

    /** The active journey the hero carousel had as a slide (tonight's step). */
    data class ActiveJourney(
        val id: String,
        val title: String,
        val nowTitle: String,
        /** 1-based step. */
        val step: Int,
        val total: Int,
    )

    const val CONTINUE = "CONTINUE JOURNEY"

    /** Within this of the fixture's kick-off, a timeline game with both teams in its title is the same game. */
    private const val SAME_GAME_S = 30 * 60L

    private fun norm(s: String?): String = s.orEmpty().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim()

    /** One side of a timeline title is this team: its full name or short name, either way round ("Panthers" is "Penrith Panthers"). */
    private fun isTeam(
        side: String,
        name: String,
        short: String?,
    ): Boolean {
        if (side.isEmpty()) return false
        return listOf(norm(name), norm(short)).filter { it.isNotEmpty() }.any { n -> n == side || " $n " in " $side " || " $side " in " $n " }
    }

    private val SIDES = Regex("\\s+(?:v|vs\\.?|@)\\s+", RegexOption.IGNORE_CASE)

    /**
     * The timeline's game [g] is the carousel game [f]: the timeline sends no match id or channel, so both teams named in its
     * title (full or short names, a nickname like "Panthers" counts for "Penrith Panthers"; either order) and, when it has a
     * start, a kick-off within half an hour.
     */
    fun sameGame(
        g: JellytipTonightTimelineRules.Slot.Game,
        f: LiveGame,
    ): Boolean {
        val parts = g.title.split(SIDES)
        val teams =
            if (parts.size == 2) {
                val a = norm(parts[0])
                val b = norm(parts[1])
                (isTeam(a, f.home, f.homeShort) && isTeam(b, f.away, f.awayShort)) || (isTeam(a, f.away, f.awayShort) && isTeam(b, f.home, f.homeShort))
            } else {
                val t = norm(g.title)
                fun inTitle(name: String, short: String?) = listOf(norm(name), norm(short)).any { it.isNotEmpty() && " $it " in " $t " }
                inTitle(f.home, f.homeShort) && inTitle(f.away, f.awayShort)
            }
        if (!teams) return false
        val start = JellytipTonightTimelineRules.ms(g.startsAt) ?: return true
        return kotlin.math.abs(start / 1000 - f.kickoffSec) <= SAME_GAME_S
    }

    /** Within this (1 h) of the timeline game's start, a cached fixture counts as the same game. */
    private const val MATCH_KICKOFF_MS = 60 * 60_000L

    private fun teamsMatch(
        title: String,
        normTitle: String,
        f: FxItem,
    ): Boolean {
        val h = norm(f.home)
        val a = norm(f.away)
        if (h.isEmpty() || a.isEmpty()) return false
        val padded = " $normTitle "
        if (" $h " in padded && " $a " in padded) return true
        val parts = title.split(SIDES)
        if (parts.size == 2) {
            val p0 = norm(parts[0])
            val p1 = norm(parts[1])
            return (isTeam(p0, f.home, f.homeShort) && isTeam(p1, f.away, f.awayShort)) ||
                (isTeam(p0, f.away, f.awayShort) && isTeam(p1, f.home, f.homeShort))
        }
        fun inTitle(
            name: String,
            short: String?,
        ) = listOf(norm(name), norm(short)).any { it.isNotEmpty() && " $it " in padded }
        return inTitle(f.home, f.homeShort) && inTitle(f.away, f.awayShort)
    }

    /**
     * Find the cached fixture matching a timeline game slot ([title], optional [startsAtMs]): normalized fixture title equal
     * to the slot title, or both teams in the title (case-insensitive), with kickoff within 3 h of [startsAtMs] when known.
     * When multiple fixtures match, picks the one whose kickoff is closest to [startsAtMs].
     */
    fun matchFixture(
        title: String,
        startsAtMs: Long?,
        fixtures: List<FxItem>,
    ): FxItem? {
        val want = norm(title)
        if (want.isEmpty()) return null
        val matches =
            fixtures.filter { f ->
                val textOk = norm(f.title) == want || teamsMatch(title, want, f)
                if (!textOk) return@filter false
                startsAtMs == null || kotlin.math.abs(f.kickoff * 1000L - startsAtMs) <= MATCH_KICKOFF_MS
            }
        return if (startsAtMs != null) {
            matches.minByOrNull { kotlin.math.abs(it.kickoff * 1000L - startsAtMs) }
        } else {
            matches.firstOrNull { it.status == "in" } ?: matches.firstOrNull()
        }
    }

    /** A matched fixture may be launched: not finished, and live or kicking off within [soonMs] of [nowMs]. */
    fun playableNow(
        f: FxItem,
        nowMs: Long,
        soonMs: Long,
    ): Boolean = f.status != "post" && (f.status == "in" || f.kickoff * 1000L <= nowMs + soonMs)

    private val clockFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

    private fun clockOf(
        epochSec: Long,
        zone: ZoneId,
    ): String = clockFmt.format(Instant.ofEpochSecond(epochSec).atZone(zone)).lowercase(Locale.ENGLISH)

    /** A carousel live game as a LIVE NOW slot: "Home v Away", "Kick-off 7:40 pm", the league. */
    fun liveSlot(
        f: LiveGame,
        zone: ZoneId,
    ): Slot =
        Slot(
            key = "m:" + f.fid,
            kind = SlotKind.LIVE_NOW,
            label = label(SlotKind.LIVE_NOW),
            time = "Kick-off " + clockOf(f.kickoffSec, zone),
            title = "${f.home} v ${f.away}",
            sub = f.league?.takeIf { it.isNotBlank() },
            target = Target.Match(f.fid),
        )

    /** The active journey as a slot: "CONTINUE JOURNEY", tonight's film, "Step n of m", the journey's name (fixed label: a long name ellipsized it). */
    fun journeySlot(j: ActiveJourney): Slot =
        Slot(
            key = "j:" + j.id,
            kind = SlotKind.JOURNEY,
            label = CONTINUE,
            time = "Step ${j.step} of ${j.total.coerceAtLeast(j.step)}",
            title = j.nowTitle,
            sub = j.title,
            target = Target.Journey(j.id),
        )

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

    /**
     * The ribbon is in Home this visit only when its data was there at Home's first composition and has not gone since
     * ([openSinceStart]), and is there [now]. Late (or gone-then-back) data never inserts it mid-visit: next visit.
     */
    fun ribbonThisVisit(
        openSinceStart: Boolean,
        now: Boolean,
    ): Boolean = openSinceStart && now

    fun label(kind: SlotKind): String =
        when (kind) {
            SlotKind.LIVE_NOW -> "LIVE NOW"
            SlotKind.LATER -> "LATER TONIGHT"
            SlotKind.FITS -> "UP NEXT · FITS BEDTIME"
            SlotKind.ALTERNATE -> "ALTERNATE"
            SlotKind.JOURNEY -> CONTINUE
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
        liveGames: List<LiveGame> = emptyList(),
        journey: ActiveJourney? = null,
        /** False when Home has the Sport row: the games are there, and only films and the journey stay here. */
        withGames: Boolean = true,
    ): List<Slot> {
        val tl = t?.takeIf { !it.empty }
        if (!withGames && liveGames.isNotEmpty()) return slots(t, zone, nowMs, emptyList(), journey, withGames = false)
        if (tl == null && liveGames.isEmpty() && journey == null) return emptyList()
        val live = tl?.let { JellytipTonightTimelineRules.live(it, nowMs) }
        // A timeline game that is one of the carousel's live games is drawn once (as the carousel's: it can play)
        val games = live?.takeIf { withGames }?.let { JellytipTonightTimelineRules.games(it) }.orEmpty().filter { g -> liveGames.none { sameGame(g, it) } }
        val films = live?.let { JellytipTonightTimelineRules.films(it) }.orEmpty()
        fun game(g: JellytipTonightTimelineRules.Slot.Game): Slot {
            val on = started(g, nowMs)
            return Slot(
                key = JellytipTonightTimelineRules.chipKey(g),
                kind = if (on) SlotKind.LIVE_NOW else SlotKind.LATER,
                label = if (on) label(SlotKind.LIVE_NOW) else JellytipDayPart.laterLabel(JellytipTonightTimelineRules.ms(g.startsAt), zone),
                time = range(g.startsAt, g.endsAtApprox, zone),
                title = g.title,
                sub = g.timeNote?.takeIf { !on },
                target = Target.Game(g.title, g.startsAt),
            )
        }
        val out = mutableListOf<Slot>()
        // Priority (owner 16-Dec): live games (the carousel's first), the timeline's films, the journey, games later tonight
        liveGames.distinctBy { it.fid }.forEach { out += liveSlot(it, zone) }
        games.filter { started(it, nowMs) }.forEach { out += game(it) }
        films.forEachIndexed { i, f ->
            val kind = if (i == 0) SlotKind.FITS else SlotKind.ALTERNATE
            out +=
                Slot(
                    key = JellytipTonightTimelineRules.chipKey(f),
                    kind = kind,
                    label = if (kind == SlotKind.FITS) JellytipDayPart.fitsLabel(nowMs, zone) else label(kind),
                    time = JellytipTonightTimelineRules.clockText(f.endsBy, zone)?.let { "until $it" },
                    title = if (f.year != null) "${f.title} (${f.year})" else f.title,
                    sub = runtime(f.runtimeMin),
                    target = Target.Film(f.itemId),
                )
        }
        // No film for tonight's step (blank title) = no slot, never an empty title line
        if (journey != null && journey.nowTitle.isNotBlank() && out.size < MAX_SLOTS) out += journeySlot(journey)
        games.filter { !started(it, nowMs) }.forEach { out += game(it) }
        return out.take(MAX_SLOTS)
    }

    /** The slot focus returns to: the saved key while it is still there, else the first. */
    fun restoreKey(
        slots: List<Slot>,
        saved: String?,
    ): String? = slots.firstOrNull { it.key == saved }?.key ?: slots.firstOrNull()?.key
}
