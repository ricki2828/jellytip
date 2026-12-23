package com.github.damontecres.wholphin.jellytip.iptv

import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipDayPart
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** One line of the Sport page. [key] is the line's identity in the list and for focus. */
sealed interface BoardLine {
    val key: String

    data class Game(
        val game: BoardGame,
    ) : BoardLine {
        override val key get() = game.key
    }

    data class Group(
        val section: BoardSectionId,
        val group: BoardGroup,
        /** Its games already listed above it. */
        val shown: Int,
    ) : BoardLine {
        override val key get() = "group:${section.key}:${group.key}"
    }
}

data class BoardPageSection(
    val id: BoardSectionId,
    val lines: List<BoardLine>,
    val total: Int,
)

enum class BoardAct { Watch, Remind, None }

/**
 * The sport board's words, order and "hold still" rules. Pure; the same words as the web (web/src/lib/sportBoard.ts). What
 * is live comes from the server's `state` and `sure`; the device clock makes the words and only fills the gap between a start
 * and the next answer (such a game says "On now", never "Live now"). Tested in SportBoardRulesTest.
 */
object SportBoardRules {
    const val POLL_MS = 60_000L

    /** After a start, so the server's clock has passed it too. */
    private const val START_SLACK_MS = 2_000L
    const val MIN_GAP_MS = 5_000L

    /** Older than this, the count is not to be trusted: only the age is said. */
    const val OLD_S = 600L

    // ---------- when to ask ----------

    /** Milliseconds from an answer (or a failure) to the next ask: 60 s, or just after the next start when that is sooner. */
    fun nextAskIn(
        board: SportBoard?,
        failures: Int,
    ): Long {
        if (failures > 0) return if (board != null) POLL_MS else (MIN_GAP_MS shl (failures - 1).coerceIn(0, 4)).coerceAtMost(POLL_MS)
        board ?: return POLL_MS
        val next = board.byKey.values.map { it.start }.filter { it > board.now }.minOrNull() ?: return POLL_MS
        return ((next - board.now) * 1000 + START_SLACK_MS).coerceIn(MIN_GAP_MS, POLL_MS)
    }

    // ---------- a game now ----------

    fun isOn(
        g: BoardGame,
        now: Long,
    ): Boolean = !g.gone && !g.full && (g.state == "live" || (g.start <= now && now < g.stop))

    /** The server said live and is sure. */
    fun isSure(g: BoardGame): Boolean = g.state == "live" && g.sure

    /** Finished as far as this device can tell. A live game is only dropped by our clock when the list is old: games run over. */
    fun isOver(
        g: BoardGame,
        now: Long,
        ageS: Long,
    ): Boolean = !g.full && now >= g.stop && (g.state != "live" || ageS > OLD_S)

    fun canRemind(g: BoardGame): Boolean = g.fid != null || g.matchId != null || (g.eventKey != null && g.channels.isNotEmpty())

    /** What the button on a game does. None = the row only opens the sheet. */
    fun act(
        g: BoardGame,
        now: Long,
    ): BoardAct =
        when {
            g.gone -> BoardAct.None
            g.full -> if (fromStart(g, now)) BoardAct.Watch else BoardAct.None
            isOn(g, now) -> if (g.channels.isNotEmpty()) BoardAct.Watch else BoardAct.None
            g.replay || g.start <= now -> BoardAct.None
            canRemind(g) -> BoardAct.Remind
            else -> BoardAct.None
        }

    // ---------- words ----------

    private val clockFmt = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
    private val dayFmt = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)
    private val dateFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

    fun clock(
        s: Long,
        zone: ZoneId,
    ): String = clockFmt.format(Instant.ofEpochSecond(s).atZone(zone)).lowercase(Locale.ENGLISH)

    /** "Today 4:15 pm" / "Sat 6:30 am"; from a week away the date is said too. */
    fun dayTime(
        start: Long,
        now: Long,
        zone: ZoneId,
    ): String {
        val d = Instant.ofEpochSecond(start).atZone(zone)
        val days = ChronoUnit.DAYS.between(Instant.ofEpochSecond(now).atZone(zone).toLocalDate(), d.toLocalDate())
        val day =
            when (days) {
                0L -> "Today"
                in 1L..6L -> dayFmt.format(d)
                else -> dateFmt.format(d)
            }
        return "$day ${clock(start, zone)}"
    }

    /** Whole minutes to the start, rounded up; null when it is not within the hour. */
    fun minutesTo(
        start: Long,
        now: Long,
    ): Long? = (start - now).takeIf { it in 1..3600 }?.let { (it + 59) / 60 }

    fun tag(
        g: BoardGame,
        now: Long,
        zone: ZoneId,
    ): String =
        when {
            g.gone -> "No longer listed"
            g.replay -> g.note ?: "Replay"
            isOn(g, now) -> if (isSure(g)) "Live now" else "On now"
            else -> minutesTo(g.start, now)?.let { "In $it min" } ?: dayTime(g.start, now, zone)
        }

    fun sectionTitle(
        id: BoardSectionId,
        now: Long,
        zone: ZoneId,
    ): String =
        when (id) {
            BoardSectionId.Live -> "Live now"
            BoardSectionId.Later -> if (JellytipDayPart.at(now * 1000, zone) == JellytipDayPart.TONIGHT) "Later tonight" else "Later today"
            BoardSectionId.Week -> "This week"
            BoardSectionId.Replays -> "Replays"
        }

    private val US_LEAGUES = setOf("nba", "wnba", "nfl", "mlb", "nhl")
    private val TWO_WORDS = Regex("""(?:trail blazers|red sox|white sox|blue jays|maple leafs|red wings|blue jackets|golden knights)$""", RegexOption.IGNORE_CASE)

    /** What a team is called on a card: the server's short name, else a US-league team's nickname ("Nuggets"), else its name. */
    fun teamLabel(
        t: BoardTeam,
        leagueKey: String?,
    ): String =
        t.short
            ?: if (leagueKey !in US_LEAGUES) t.name else TWO_WORDS.find(t.name)?.value ?: t.name.substringAfterLast(' ')

    /** The two sides in the order the title says them ("A at B": away first); null for a race, golf and the like. */
    fun sides(g: BoardGame): Pair<BoardTeam, BoardTeam>? {
        val h = g.home ?: return null
        val a = g.away ?: return null
        return if (g.title.startsWith(a.name, ignoreCase = true)) a to h else h to a
    }

    /** The title with short names when it is exactly the two sides; any other title as sent. */
    fun shortTitle(g: BoardGame): String {
        val (a, b) = sides(g) ?: return g.title
        val word = listOf("v", "at").firstOrNull { g.title == "${a.name} $it ${b.name}" } ?: return g.title
        return "${teamLabel(a, g.leagueKey)} $word ${teamLabel(b, g.leagueKey)}"
    }

    /** The code on a crest without a logo: the server's short code, "LAL" from three words, else the first three letters. */
    fun code(t: BoardTeam): String {
        t.short?.takeIf { it.length <= 3 }?.let { return it.uppercase(Locale.ENGLISH) }
        val w = t.name.replace(Regex("""[^\p{L}\p{N}\s]"""), "").split(Regex("""\s+""")).filter { it.isNotEmpty() }
        return (if (w.size > 2) w.take(3).joinToString("") { it.take(1) } else w.firstOrNull().orEmpty().take(3)).uppercase(Locale.ENGLISH)
    }

    /** A channel's name without the country mark in front ("|NZ| SKY SPORTS 1" -> "SKY SPORTS 1"). */
    fun cleanChannel(name: String): String = name.replace(Regex("""^\s*\|[A-Z]{2,3}\|+\s*"""), "").trim().ifEmpty { name }

    /** The best channel's name when it reads as one; null for an event's or a team's own feed, named after the game. */
    fun channelLabel(g: BoardGame): String? {
        val c = g.channels.firstOrNull() ?: return null
        if (c.event == true) return null
        if (listOfNotNull(g.home, g.away).any { c.name.contains(teamLabel(it, g.leagueKey), ignoreCase = true) }) return null
        return cleanChannel(c.name).takeIf { it.isNotEmpty() && it.length <= 28 && '|' !in it }
    }

    private fun what(g: BoardGame): String? = g.stage ?: g.league

    /** The quiet line on a Home card. */
    fun meta(g: BoardGame): String = what(g) ?: channelLabel(g) ?: ""

    /** The line under a title on the Sport page. */
    fun subLine(
        g: BoardGame,
        now: Long,
        zone: ZoneId,
    ): String {
        val at = clock(g.start, zone)
        val when_ = dayTime(g.start, now, zone)
        return when {
            g.gone -> listOf(what(g), "No longer listed")
            g.full -> listOf(what(g), g.note, when_, if (g.channels.isEmpty()) "not available to watch" else "result hidden")
            g.replay -> if (g.start > now) listOf(g.note ?: "Replay", when_, channelLabel(g)) else listOf(g.note ?: "Replay", channelLabel(g) ?: "result hidden")
            isOn(g, now) ->
                listOf(
                    what(g),
                    if (now - g.start in 0..59) "just started" else "started $at",
                    if (isSure(g)) null else "from the TV guide",
                    if (g.channels.isEmpty()) "no channel yet" else null,
                )
            else -> {
                val m = minutesTo(g.start, now)
                val today = when_.startsWith("Today")
                listOf(
                    what(g),
                    if (m != null) "$at, in $m min" else if (today) at else when_,
                    if (g.channels.isEmpty()) "no channel yet" else if (m == null) channelLabel(g) else null,
                )
            }
        }.filterNotNull().joinToString(" · ")
    }

    private fun plural(
        n: Long,
        word: String,
    ) = "$n $word${if (n == 1L) "" else "s"}"

    private fun ago(s: Long): String =
        when {
            s < 60 -> "just now"
            s < 3600 -> "${s / 60} min ago"
            s < 86_400 -> "${plural(s / 3600, "hour")} ago"
            else -> "${plural(s / 86_400, "day")} ago"
        }

    /** Seconds since the list was made: its age when the server answered plus the time since. Never this clock against the server's. */
    fun age(
        board: SportBoard,
        receivedAtMs: Long,
        nowMs: Long,
    ): Long = (board.now - board.updatedAt).coerceAtLeast(0) + ((nowMs - receivedAtMs) / 1000).coerceAtLeast(0)

    /** "12 games on now · updated 1 min ago"; over 10 min old only the age. [liveNow] null = not known. */
    fun freshness(
        liveNow: Int?,
        ageS: Long,
    ): String =
        when {
            ageS > OLD_S -> "Last updated ${ago(ageS)}"
            liveNow == null -> "Updated ${ago(ageS)}"
            else -> (if (liveNow > 0) "${plural(liveNow.toLong(), "game")} on now" else "No games on now") + " · updated ${ago(ageS)}"
        }

    /** Games on now: the server's total, plus those our clock has started since the answer. */
    fun liveCount(
        board: SportBoard,
        now: Long,
    ): Int? = board.liveTotal?.let { t -> t + board.byKey.values.count { !it.replay && it.state != "live" && it.start > board.now && isOn(it, now) } }

    fun groupText(line: BoardLine.Group): String {
        val n = (line.group.count - line.shown).coerceAtLeast(1)
        val word = if (line.section == BoardSectionId.Replays) "replay" else "game"
        if (line.group.key == BOARD_REST) return plural(n.toLong(), "more $word")
        return "${line.group.label}: ${plural(n.toLong(), "more $word")}${if (line.section == BoardSectionId.Live) " on" else ""}"
    }

    /** What an empty section says; null = the section is left out. */
    fun emptyText(
        id: BoardSectionId,
        board: SportBoard,
        now: Long,
        zone: ZoneId,
    ): String? {
        if (id != BoardSectionId.Live) return null
        val next =
            (board.section(BoardSectionId.Later).items + board.section(BoardSectionId.Week).items)
                .filter { it.yours && it.start > now }
                .minByOrNull { it.start }
        return "No games on right now." + (next?.let { " Next: ${shortTitle(it)}, ${dayTime(it.start, now, zone)}." } ?: "")
    }

    // ---------- order, and holding still under the focus ----------

    fun row(
        board: SportBoard,
        now: Long,
        ageS: Long,
        hidden: (BoardGame) -> Boolean = { false },
    ): List<BoardGame> = board.row.filterNot { isOver(it, now, ageS) || hidden(it) }

    /** The page's four sections (an empty one has no lines). A game whose start has passed since the answer moves to Live now. */
    fun page(
        board: SportBoard,
        now: Long,
        ageS: Long,
        hidden: (BoardGame) -> Boolean = { false },
    ): List<BoardPageSection> {
        val seen = HashSet<String>()
        val placed = BoardSectionId.entries.associateWith { ArrayList<BoardGame>() }
        for (id in BoardSectionId.entries) {
            for (g in board.section(id).items) {
                if (isOver(g, now, ageS) || hidden(g) || !seen.add(g.key)) continue
                val to = if ((id == BoardSectionId.Later || id == BoardSectionId.Week) && isOn(g, now)) BoardSectionId.Live else id
                placed.getValue(to) += g
            }
        }
        return BoardSectionId.entries.map { id ->
            val lines = ArrayList<BoardLine>(placed.getValue(id).map { BoardLine.Game(it) })
            for (gr in board.section(id).groups) {
                val at = lines.indexOfLast { it is BoardLine.Game && it.game.leagueKey == gr.key }
                val shown = lines.count { it is BoardLine.Game && it.game.leagueKey == gr.key }
                lines.add(if (at < 0) lines.size else at + 1, BoardLine.Group(id, gr, shown))
            }
            val moved = placed.getValue(id).size - board.section(id).items.size
            BoardPageSection(id, lines, (board.section(id).total + moved).coerceAtLeast(placed.getValue(id).size))
        }
    }

    /** An opened line's list. The rest of the replays leaves out the leagues that have a line of their own, and what is [hidden]. */
    fun openGames(
        open: OpenLeague,
        board: SportBoard?,
        now: Long,
        ageS: Long,
        hidden: (BoardGame) -> Boolean = { false },
    ): List<BoardGame>? {
        val games = open.games?.filterNot { isOver(it, now, ageS) } ?: return null
        if (open.key != BOARD_REST) return games
        val folded = board?.section(open.section)?.groups.orEmpty().map { it.key }
        return games.filterNot { it.leagueKey in folded || hidden(it) }
    }

    /** The server's cap on Home's row: a game missing from a full row may only have been pushed out of it. */
    private const val ROW_MAX = 12

    /**
     * A held game the newest answer does not name: has it really left? Not when it can be one of a folded league's games, or
     * was only pushed out of a full row; it then keeps its last known words.
     */
    fun left(
        g: BoardGame,
        board: SportBoard?,
        now: Long,
    ): Boolean {
        board ?: return false
        if (!g.full && now >= g.stop) return true
        if (board.sections == null) return board.row.size < ROW_MAX
        return board.sections.values.none { s -> s.groups.any { it.key == g.leagueKey || (it.key == BOARD_REST && g.replay) } }
    }

    /**
     * Home's row under the focus: while it is held nothing moves, joins or leaves; each card only takes its newest words and
     * state, and a game that left the board keeps its place as [BoardGame.gone]. The new order is taken once focus has left.
     */
    fun hold(
        shown: List<BoardGame>,
        next: List<BoardGame>,
        held: Boolean,
        anywhere: Map<String, BoardGame>,
        left: (BoardGame) -> Boolean = { true },
    ): List<BoardGame> {
        if (!held || shown.isEmpty()) return next
        val new = next.associateBy { it.key }
        return shown.map { new[it.key] ?: anywhere[it.key] ?: it.copy(gone = left(it)) }
    }

    /**
     * The page under the focus: the section with the focused line and those above it hold (as [hold]); games new to the focused
     * section join at its end, which moves nothing. Sections below it take the new order at once, less what is held above.
     */
    fun holdPage(
        shown: List<BoardPageSection>,
        next: List<BoardPageSection>,
        focusedKey: String?,
        anywhere: Map<String, BoardGame>,
        left: (BoardGame) -> Boolean = { true },
    ): List<BoardPageSection> {
        val at = if (focusedKey == null) -1 else shown.indexOfFirst { s -> s.lines.any { it.key == focusedKey } }
        if (at < 0) return next
        val held = shown.take(at + 1).flatMap { s -> s.lines.map { it.key } }.toSet()
        return next.mapIndexed { i, n ->
            if (i > at) return@mapIndexed n.copy(lines = n.lines.filterNot { it.key in held })
            val new = n.lines.associateBy { it.key }
            val kept =
                shown[i].lines.map { line ->
                    when (line) {
                        is BoardLine.Group -> new[line.key] ?: line
                        is BoardLine.Game -> new[line.key] ?: BoardLine.Game(anywhere[line.key] ?: line.game.copy(gone = left(line.game)))
                    }
                }
            n.copy(lines = if (i == at) kept + n.lines.filterNot { it.key in held } else kept)
        }
    }

    // ---------- to the pieces that already exist ----------

    /** The programme behind a game on its first channel, playable from the start: on now when the server said so, or a finished "Full game". */
    fun fromStart(
        g: BoardGame,
        now: Long,
    ): Boolean =
        !g.gone && (g.full || (!g.replay && isOn(g, now) && g.startOver)) &&
            g.channels.isNotEmpty() && g.slotStart != null && g.slotStop != null && g.slotStop > g.slotStart

    /**
     * The fixture [launchFixture] plays: the server's channel order kept (no quality, so nothing re-sorts it), and a match id
     * only when the game has a real one (status "in"); a replay or an unknown game carries none.
     */
    fun toFixture(
        g: BoardGame,
        now: Long,
    ): FxItem {
        val real = !g.replay && isOn(g, now) && (g.matchId != null || g.fid != null)
        return FxItem(
            fid = g.fid ?: g.matchId ?: "board:${g.key}",
            league = g.league,
            leagueKey = g.leagueKey,
            sport = g.sportName ?: g.sport,
            home = g.title,
            away = "",
            homeId = g.home?.teamId,
            awayId = g.away?.teamId,
            homeShort = g.home?.short,
            awayShort = g.away?.short,
            homeLogo = g.home?.logo,
            awayLogo = g.away?.logo,
            kickoff = g.start,
            status = if (real) "in" else if (g.full) "post" else "pre",
            stage = g.stage,
            score = null,
            significance = 0.0,
            rank = null,
            favourite = g.star,
            autoRecord = false,
            channels =
                // A finished game: only the channel whose guide row it is. Another one would play what is on there now
                g.channels.take(if (g.full) 1 else Int.MAX_VALUE).mapIndexed { i, c ->
                    FxChannel(
                        id = c.id,
                        name = cleanChannel(c.name),
                        num = c.num,
                        logo = c.logo,
                        quality = null,
                        confidence = 1.0,
                        maybe = false,
                        dormant = false,
                        start = if (i == 0) g.slotStart else null,
                        stop = if (i == 0) g.slotStop else null,
                        startOver = i == 0 && g.startOver,
                        autoRecord = false,
                        lastFailAt = g.fails[c.id],
                    )
                },
            best = g.channels.firstOrNull()?.id,
            reminderId = g.reminderId,
            recordingId = g.recordingId,
            matchId = g.matchId,
        )
    }

    /** What [JellytipReminders] takes. The key is the event key (the server's), never the board's own. */
    fun toUpcoming(g: BoardGame): IptvUpcoming {
        val ch = g.channels.firstOrNull()
        val start = g.slotStart ?: g.start
        return IptvUpcoming(
            key = g.eventKey ?: ch?.let { "${it.id}@$start" } ?: "board:${g.key}",
            title = g.title,
            league = g.league,
            favourite = g.yours,
            start = start,
            stop = (g.slotStop ?: g.stop).coerceAtLeast(start + 60),
            kind = null,
            channel = ch ?: IptvChannel("", "", null, "", null, "", null, 0, false),
            alternateChannels = g.channels.drop(1),
            recordable = g.recordable,
            recordingId = g.recordingId,
            reminderId = g.reminderId,
            sportName = g.sportName,
            startsAt = g.start,
            fid = g.fid,
            matchId = g.matchId,
            noStream = ch == null,
        )
    }

    /** The reminder this game has: the loaded list wins (it knows adds and removes), else what the board said. */
    fun reminderId(
        g: BoardGame,
        list: List<IptvUpcoming>?,
    ): String? {
        list ?: return g.reminderId
        val u = toUpcoming(g)
        return list.firstOrNull { (g.reminderId != null && it.reminderId == g.reminderId) || it.sameGame(u) }?.reminderId
    }

    /** Match info; null without a match id. */
    fun toMatch(
        g: BoardGame,
        now: Long,
    ): IptvMatch? {
        val id = g.matchId ?: g.fid ?: return null

        fun side(t: BoardTeam?) = t?.let { MatchTeam(name = it.name, short = it.short, logo = it.logo, record = null, color = it.color, teamId = it.teamId) }
        return IptvMatch(
            id = id,
            league = g.league,
            leagueKey = g.leagueKey,
            home = side(g.home),
            away = side(g.away),
            startsAt = g.start,
            venue = null,
            status = if (isOn(g, now)) "in" else if (g.full) "post" else "pre",
            inferred = false,
            score = null,
        )
    }
}
