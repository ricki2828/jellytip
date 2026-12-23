package com.github.damontecres.wholphin.jellytip.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SportBoardRulesTest {
    private val r = SportBoardRules
    private val sg = ZoneId.of("Asia/Singapore")
    private val b1042 = SportBoardFixtures.board("thu-1042")
    private val b1100 = SportBoardFixtures.board("thu-1100")
    private val lakers = b1042.row.first()

    private fun keys(l: List<BoardGame>) = l.map { it.key }

    // ---------- words ----------

    @Test
    fun tagsSayOnlyWhatIsKnown() {
        val now = b1042.now
        assertEquals("In 18 min", r.tag(lakers, now, sg))
        assertEquals("Live now", r.tag(b1042.row.first { it.state == "live" && it.sure }, now, sg))
        assertEquals("On now", r.tag(b1042.row.first { it.state == "live" && !it.sure }, now, sg))
        // Our clock passed the start before the next answer: on now, never "Live now"
        assertEquals("On now", r.tag(lakers.copy(sure = true), lakers.start + 5, sg))
        assertEquals("Today 11:00 am", r.tag(lakers, lakers.start - 7200, sg))
        assertEquals("No longer listed", r.tag(lakers.copy(gone = true), now, sg))
        val replay = b1042.section(BoardSectionId.Replays).items.first()
        assertTrue(r.tag(replay, now, sg) in setOf("Highlights", "Replay"))
    }

    @Test
    fun daysAreThePersonsDays() {
        assertEquals("Thu 11:00 am", r.dayTime(lakers.start, lakers.start - 86_400, sg))
        assertEquals("Wed 7:00 pm", r.dayTime(lakers.start, lakers.start - 86_400, ZoneId.of("America/Los_Angeles")))
        assertEquals("Thu 24 Dec 11:00 am", r.dayTime(lakers.start, lakers.start - 8 * 86_400, sg))
    }

    @Test
    fun awayTeamFirstWhenTheTitleSaysSo() {
        assertEquals("Denver Nuggets", r.sides(lakers)!!.first.name)
        assertEquals("Nuggets at Lakers", r.shortTitle(lakers))
        val blazers = b1042.row.first { it.title.startsWith("Portland") }
        assertEquals("Trail Blazers", r.teamLabel(blazers.away!!, "nba"))
    }

    @Test
    fun freshnessIsHonestAboutAge() {
        assertEquals("12 games on now · updated just now", r.freshness(12, 5))
        assertEquals("1 game on now · updated 3 min ago", r.freshness(1, 200))
        assertEquals("No games on now · updated just now", r.freshness(0, 0))
        assertEquals("Last updated 11 min ago", r.freshness(12, 700))
        assertEquals("Updated 1 min ago", r.freshness(null, 60))
        // The list's own age counts, and the device clock is never compared with the server's
        assertEquals(4L + 30L, r.age(b1042, 1_000_000, 1_030_000))
    }

    @Test
    fun aGameThatStartedCountsAsOn() {
        assertEquals(17, r.liveCount(b1042, b1042.now))
        assertTrue(r.liveCount(b1042, lakers.start + 1)!! > 17)
        assertNull(r.liveCount(b1042.copy(liveTotal = null), b1042.now))
    }

    @Test
    fun noScoresAndNoDashesAnywhere() {
        for (b in listOf(b1042, b1100, SportBoardFixtures.board("thu-1930"), SportBoardFixtures.board("wed-now"))) {
            val words =
                b.byKey.values.flatMap { listOf(r.tag(it, b.now, sg), r.subLine(it, b.now, sg), r.meta(it)) } +
                    r.page(b, b.now, 0).flatMap { s -> s.lines.filterIsInstance<BoardLine.Group>().map { r.groupText(it) } }
            assertTrue(words.none { '\u2014' in it || '\u2013' in it })
        }
    }

    // ---------- order ----------

    @Test
    fun theServersOrderIsKept() {
        assertEquals(keys(b1042.row), keys(r.row(b1042, b1042.now, 0)))
        assertEquals(keys(b1042.row).drop(1), keys(r.row(b1042, b1042.now, 0) { it.star }))
    }

    @Test
    fun aGameMovesToLiveWhenItsStartPasses() {
        val now = lakers.start + 5
        val page = r.page(b1042, now, 0)
        assertTrue(page[0].lines.any { it.key == lakers.key })
        assertFalse(page[1].lines.any { it.key == lakers.key })
        assertEquals(page.flatMap { s -> s.lines.map { it.key } }.toSet().size, page.sumOf { it.lines.size })
        assertEquals(BoardAct.Watch, r.act(lakers, now))
        assertEquals(BoardAct.Remind, r.act(lakers, b1042.now))
    }

    @Test
    fun foldedLeaguesStandAfterTheirGamesAndCountTheRest() {
        val live = r.page(b1042, b1042.now, 0)[0]
        val at = live.lines.indexOfFirst { it is BoardLine.Group }
        assertEquals("nba", (live.lines[at - 1] as BoardLine.Game).game.leagueKey)
        val g = live.lines[at] as BoardLine.Group
        assertEquals("NBA: ${12 - g.shown} more games on", r.groupText(g))
    }

    /** Every replay the heading counts can be reached: sent, in a league's line, or in "N more replays". */
    @Test
    fun theReplaysThatWereNotSentHaveALine() {
        for (name in listOf("thu-1042", "thu-1100", "thu-1930", "wed-now", "full-games")) {
            val b = SportBoardFixtures.board(name)
            val s = b.section(BoardSectionId.Replays)
            val folded = s.groups.map { it.key }.toSet()
            assertEquals(name, s.total, s.groups.sumOf { it.count } + s.items.count { it.leagueKey !in folded })
            val last = r.page(b, b.now, 0)[3].lines.last() as BoardLine.Group
            assertEquals(BOARD_REST, last.group.key)
            assertEquals("${s.groups.last().count} more replays", r.groupText(last))
            assertTrue(BoardSectionId.entries.minus(BoardSectionId.Replays).none { id -> b.section(id).groups.any { it.key == BOARD_REST } })
        }
        val b = SportBoardFixtures.board("full-games")
        val s = b.section(BoardSectionId.Replays)
        val nba = s.items.first().copy(key = "x1", leagueKey = s.groups.first().key)
        val other = nba.copy(key = "x2", leagueKey = "other")
        val none = nba.copy(key = "x3", leagueKey = null)
        val open = OpenLeague(BoardSectionId.Replays, BOARD_REST, "Replays", listOf(nba, other, none))
        assertEquals(listOf("x2", "x3"), r.openGames(open, b, b.now, 0)?.map { it.key })
        assertEquals(listOf("x3"), r.openGames(open, b, b.now, 0) { it.key == "x2" }?.map { it.key })
        assertEquals(3, r.openGames(open.copy(key = "nba"), b, b.now, 0)?.size)
        assertNull(r.openGames(open.copy(games = null), b, b.now, 0))
        assertFalse("it can be one of the rest", r.left(other, b, b.now))
    }

    @Test
    fun aLiveGameRunsOverItsGuideTimeWhileTheListIsFresh() {
        val g = b1042.row.first { it.state == "live" }
        assertFalse(r.isOver(g, g.stop + 60, 30))
        assertTrue(r.isOver(g, g.stop + 60, 700))
        assertTrue(r.isOver(lakers, lakers.stop, 30))
    }

    // ---------- holding still under the focus ----------

    @Test
    fun theRowHoldsWhileFocusedAndTakesTheNewOrderAfter() {
        val before = b1042.row
        val next = b1100.row
        val held = r.hold(before, next, true, b1100.byKey)
        assertEquals(keys(before), keys(held))
        // same places, newest words
        assertEquals("live", held.first().state)
        assertTrue(held.filter { it.key !in b1100.byKey }.all { it.gone && r.act(it, b1100.now) == BoardAct.None })
        assertEquals(keys(next), keys(r.hold(held, next, false, b1100.byKey)))
    }

    @Test
    fun thePageHoldsTheFocusedSectionAndAllAboveIt() {
        val a = r.page(b1042, b1042.now, 0)
        val n = r.page(b1100, b1100.now, 0)
        val focused = a[1].lines[2].key
        val held = r.holdPage(a, n, focused, b1100.byKey)
        assertEquals(a[0].lines.map { it.key }, held[0].lines.map { it.key })
        assertEquals(a[1].lines.map { it.key }, held[1].lines.map { it.key }.take(a[1].lines.size))
        val all = held.flatMap { s -> s.lines.map { it.key } }
        assertEquals("no key twice", all.size, all.toSet().size)
        assertEquals(n, r.holdPage(held, n, null, b1100.byKey))
    }

    @Test
    fun aSectionThatEmptiesKeepsItsFocusedGame() {
        val a = r.page(b1042, b1042.now, 0)
        val empty = SportBoardFixtures.board("empty")
        val focused = a[1].lines[0].key
        val held = r.holdPage(a, r.page(empty, empty.now, 0), focused, empty.byKey)
        assertEquals("No longer listed", r.tag((held[1].lines[0] as BoardLine.Game).game, empty.now, sg))
        assertEquals(focused, held[1].lines[0].key)
    }

    @Test
    fun aGameThatOnlyFoldedIsNotCalledGone() {
        val g = b1042.section(BoardSectionId.Later).items[1] // an NBA game; at 11:00 it is one of "NBA: more games on"
        assertFalse(g.key in b1100.byKey)
        assertFalse(r.left(g, b1100, b1100.now))
        assertTrue("over", r.left(g, b1100, g.stop))
        assertTrue("no such league on the board", r.left(g.copy(leagueKey = "x"), b1100, b1100.now))
        // Home's answer: a full row may just have pushed it out
        val home = SportBoardFixtures.board("thu-1042-home")
        assertFalse(r.left(g, home, home.now))
        assertTrue(r.left(g, home.copy(row = home.row.take(3)), home.now))
        val held = r.hold(listOf(g), b1100.row, true, b1100.byKey) { r.left(it, b1100, b1100.now) }
        assertEquals("On now", r.tag(held.single(), b1100.now, sg))
    }

    @Test
    fun olderSectionsAreNotCountedTwice() {
        // Kept from an earlier full answer; the server's newer total already has the games that started before it
        val merged = b1042.copy(now = lakers.start + 60, liveTotal = 19)
        assertEquals(19, r.liveCount(merged, merged.now))
    }

    // ---------- finished games ----------

    private val full = SportBoardFixtures.board("full-games")
    private val done = full.section(BoardSectionId.Replays).items.first { it.full }

    @Test
    fun aFinishedGameStaysAndPlaysFromItsStart() {
        assertTrue(done.stop < full.now)
        assertFalse(r.isOver(done, full.now, 0))
        assertFalse(r.isOn(done, full.now))
        assertEquals(BoardAct.Watch, r.act(done, full.now))
        val lines = r.page(full, full.now, 0)[3].lines
        assertEquals(done.key, lines.first().key)
        assertEquals("Full game", r.tag(done, full.now, sg))
        assertTrue(r.subLine(done, full.now, sg).endsWith("result hidden"))
        // One channel, the one with its guide row: the next one would play what is on there now
        val f = r.toFixture(done.copy(channels = done.channels + b1042.row[1].channels), full.now)
        assertEquals(listOf(done.channels[0].id), f.channels.map { it.id })
        assertEquals(done.slotStart to done.slotStop, f.channels[0].start to f.channels[0].stop)
        assertNull(SportFixtures.liveMatchId(f, f.channels[0]))
        // Held under the focus after it folded into its league
        assertFalse(r.left(done, full, full.now))
    }

    @Test
    fun aFinishedGameNothingCanPlayIsOnlyThereForItsScore() {
        val g = done.copy(channels = emptyList(), slotStart = null, slotStop = null, matchId = "m")
        assertEquals(BoardAct.None, r.act(g, full.now))
        assertTrue(r.subLine(g, full.now, sg).endsWith("not available to watch"))
        assertEquals("post", r.toMatch(g, full.now)?.status)
        assertEquals("Lakers 101, Nuggets 99", scoreText("Lakers", "101", "Nuggets", "99", null))
    }

    // ---------- when to ask ----------

    @Test
    fun asksEveryMinuteOrJustAfterTheNextStart() {
        val g = lakers.copy(start = b1042.now + 20)
        val b = SportBoard(b1042.now, b1042.now, false, listOf(g), 0, null)
        assertEquals(22_000L, r.nextAskIn(b, 0))
        assertEquals(60_000L, r.nextAskIn(b.copy(row = listOf(g.copy(start = b.now + 500))), 0))
        assertEquals(5_000L, r.nextAskIn(b.copy(row = listOf(g.copy(start = b.now + 1))), 0))
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 40_000L, 60_000L), (1..5).map { r.nextAskIn(null, it) })
        assertEquals(60_000L, r.nextAskIn(b, 1))
    }

    // ---------- to the existing pieces ----------

    @Test
    fun anUnknownGameNeverCarriesAMatchId() {
        val g = lakers.copy(fid = null, matchId = null)
        assertNull(SportFixtures.liveMatchId(r.toFixture(g, g.start + 5), r.toFixture(g, g.start + 5).channels.first()))
        assertNull(r.toMatch(g, g.start))
        assertEquals(g.channels.map { it.id }, r.toFixture(g, g.start).channels.map { it.id })
    }

    @Test
    fun remindersAreFiledUnderTheEventKey() {
        val u = r.toUpcoming(lakers)
        assertEquals(lakers.eventKey, u.key)
        assertEquals("r9", r.reminderId(lakers, listOf(u.copy(reminderId = "r9"))))
        assertNull(r.reminderId(lakers.copy(reminderId = "old"), emptyList()))
        assertEquals("old", r.reminderId(lakers.copy(reminderId = "old"), null))
    }

    @Test
    fun homeShowsTheRowOnlyWhenTheBoardHasGames() {
        assertNull(homeSport(SportBoardState(SportBoardMode.Legacy, b1042), true))
        assertNull(homeSport(SportBoardState(), false))
        assertEquals(false, homeSport(SportBoardState(), true))
        assertNull(homeSport(SportBoardState(SportBoardMode.Board, null, failed = true), true))
        assertEquals(true, homeSport(SportBoardState(SportBoardMode.Board, b1042), true))
        assertEquals(false, homeSport(SportBoardState(SportBoardMode.Board, SportBoardFixtures.board("empty")), true))
    }
}
