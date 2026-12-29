package com.github.damontecres.wholphin.jellytip.stage

import com.github.damontecres.wholphin.jellytip.JellytipLetterboxd
import com.github.damontecres.wholphin.jellytip.JellytipScore
import com.github.damontecres.wholphin.jellytip.iptv.FxItem
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules.SlotKind
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules.Target
import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipTonightTimelineRules.Slot
import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipTonightTimelineRules.Timeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.OffsetDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class JellytipStageRulesTest {
    private val nz = ZoneId.of("Pacific/Auckland")

    private fun at(iso: String) = OffsetDateTime.parse(iso).toInstant().toEpochMilli()

    private val now = at("2026-12-02T20:30:00+13:00")

    private val liveGame = Slot.Game("Home v Away", "2026-12-02T20:15:00+13:00", "Kick-off 8:15 pm", inProgress = false, endsAtApprox = "2026-12-02T22:05:00+13:00")
    private val laterGame = Slot.Game("Later v Game", "2026-12-02T21:40:00+13:00", "Kick-off 9:40 pm", inProgress = false, endsAtApprox = "2026-12-02T23:30:00+13:00")
    private val filmA = Slot.Film("0123456789abcdef0123456789abcdef", "Film A", 1981, 122, "2026-12-02T23:58:00+13:00")
    private val filmB = Slot.Film("fedcba9876543210fedcba9876543210", "Film B", null, 105, "2026-12-02T23:52:00+13:00")
    private val filmC = Slot.Film("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "Film C", 2000, 90, "2026-12-02T23:00:00+13:00")

    private fun slots(vararg s: Slot) = JellytipStageRules.slots(Timeline(false, s.toList()), nz, now)

    /** The one way a length is written, the same as the web's. */
    @Test
    fun oneLengthFormat() {
        assertEquals("49m", JellytipStageRules.runtime(49))
        assertEquals("1h 5m", JellytipStageRules.runtime(65))
        assertEquals("2h", JellytipStageRules.runtime(120))
        assertEquals(null, JellytipStageRules.runtime(0))
        assertEquals(null, JellytipStageRules.runtime(null))
    }

    @Test
    fun threeSlotsLiveFitsAlternate() {
        val out = slots(filmA, liveGame, filmB)
        assertEquals(listOf(SlotKind.LIVE_NOW, SlotKind.FITS, SlotKind.ALTERNATE), out.map { it.kind })
        assertEquals(listOf("LIVE NOW", "UP NEXT · FITS BEDTIME", "ALTERNATE"), out.map { it.label })
        assertEquals("8:15 – 10:05 pm", out[0].time)
        assertNull("a started game has no kick-off sub line", out[0].sub)
        assertEquals(Target.Game(liveGame.title, liveGame.startsAt), out[0].target)
        assertEquals("Film A (1981)", out[1].title)
        assertEquals("until 11:58 pm", out[1].time)
        assertEquals("2h 2m", out[1].sub)
        assertEquals(Target.Film(filmA.itemId), out[1].target)
        assertEquals("no year: title alone", "Film B", out[2].title)
    }

    @Test
    fun laterGameAfterFilmsAndCapAtThree() {
        val out = slots(laterGame, filmA, filmB, liveGame)
        assertEquals(3, out.size)
        assertEquals(listOf("g:Home v Away|2026-12-02T20:15:00+13:00", "f:" + filmA.itemId, "f:" + filmB.itemId), out.map { it.key })
        val withLater = slots(laterGame, filmA)
        assertEquals(listOf(SlotKind.FITS, SlotKind.LATER), withLater.map { it.kind })
        assertEquals("Kick-off 9:40 pm", withLater[1].sub)
        assertEquals("films are at most two (the timeline's alternatives)", 2, slots(filmA, filmB, filmC).size)
    }

    /** Ricki 23-Dec: a morning game must not read "tonight", and no bedtime talk before 5 pm. */
    @Test
    fun morningWords() {
        val morning = at("2026-12-02T10:42:00+13:00")
        val eleven = Slot.Game("Nuggets v Lakers", "2026-12-02T11:00:00+13:00", null, inProgress = false, endsAtApprox = "2026-12-02T14:00:00+13:00")
        val film = filmA.copy(endsBy = "2026-12-02T12:50:00+13:00")
        val out = JellytipStageRules.slots(Timeline(false, listOf(eleven, laterGame, film)), nz, morning)
        assertEquals(listOf("UP NEXT", "LATER TODAY", "LATER TONIGHT"), out.map { it.label })
    }

    /** Home has the Sport row: the games are there, films and the journey stay as they were. */
    @Test
    fun withoutGamesOnlyTheyLeave() {
        val t = Timeline(false, listOf(filmA, liveGame, filmB, laterGame))
        val live = listOf(JellytipStageRules.LiveGame("fx1", "Penrith", "Warriors", kickoffSec = now / 1000 - 600))
        val journey = JellytipStageRules.ActiveJourney("j", "Noir", "Laura", 2, 5)
        val out = JellytipStageRules.slots(t, nz, now, live, journey, withGames = false)
        assertTrue(out.none { it.target is Target.Game || it.kind == SlotKind.LIVE_NOW || it.kind == SlotKind.LATER })
        assertEquals(JellytipStageRules.slots(Timeline(false, listOf(filmA, filmB)), nz, now, emptyList(), journey), out)
        assertEquals(emptyList<JellytipStageRules.Slot>(), JellytipStageRules.slots(Timeline(false, listOf(liveGame)), nz, now, live, null, withGames = false))
    }

    @Test
    fun oneSlotAndEmpty() {
        assertEquals(1, slots(filmA).size)
        assertEquals(emptyList<JellytipStageRules.Slot>(), JellytipStageRules.slots(null, nz, now))
        assertEquals(emptyList<JellytipStageRules.Slot>(), JellytipStageRules.slots(Timeline(true, listOf(filmA)), nz, now))
        val ended = Slot.Film("bbbb", "Over", null, 90, "2026-12-02T20:00:00+13:00")
        assertTrue("an ended slot is dropped", slots(ended).isEmpty())
    }

    @Test
    fun rangeAcrossMidnightKeepsBothSuffixes() {
        assertEquals("11:15 pm – 1:05 am", JellytipStageRules.range("2026-12-02T23:15:00+13:00", "2026-12-03T01:05:00+13:00", nz))
        assertEquals("start alone without an end", "8:15 pm", JellytipStageRules.range("2026-12-02T20:15:00+13:00", null, nz))
        assertNull(JellytipStageRules.range(null, "2026-12-02T20:15:00+13:00", nz))
    }

    @Test
    fun restoreKeyFallsBackToFirst() {
        val out = slots(liveGame, filmA)
        assertEquals(out[1].key, JellytipStageRules.restoreKey(out, out[1].key))
        assertEquals(out[0].key, JellytipStageRules.restoreKey(out, "gone"))
        assertNull(JellytipStageRules.restoreKey(emptyList(), "x"))
    }

    @Test
    fun criticStripMonochromeMarks() {
        fun s(
            source: String,
            v: Double,
            max: Double? = null,
        ) = JellytipScore(source, source, v, max, null, null)
        val out = JellytipStageRules.scores(listOf(s("imdb", 7.4), s("rt_critic", 96.0), s("letterboxd", 4.1, 5.0), s("metacritic", 78.4), s("rt_audience", 88.0), s("trakt", 80.0)))
        assertEquals(listOf("IMDB", "RT", "LB", "MC", "AUD"), out.map { it.mark })
        assertEquals(listOf("7.4", "96%", "4.1", "78", "88%"), out.map { it.value })
        assertEquals("LB out of 10 scaled to 5", "4.1", JellytipStageRules.scores(listOf(s("letterboxd", 8.2, 10.0))).single().value)
    }

    @Test
    fun goldPillIsHisOwnRating() {
        fun lb(
            r: Double?,
            liked: Boolean = false,
        ) = JellytipLetterboxd(r, liked, emptyList(), false, null)
        assertEquals("★ 4.5 You", JellytipStageRules.mine(lb(4.5)))
        assertEquals("★ 4 You ♥", JellytipStageRules.mine(lb(4.0, liked = true)))
        assertNull(JellytipStageRules.mine(lb(null)))
        assertNull(JellytipStageRules.mine(null))
    }

    @Test
    fun metaAndEyebrow() {
        assertEquals("TONIGHT'S PICK", JellytipStageRules.eyebrow(""))
        assertEquals("BECAUSE YOU LOVED HEAT", JellytipStageRules.eyebrow("Because you loved Heat"))
        assertEquals(listOf("1981", "2h 2m"), JellytipStageRules.meta(1981, 122, null))
        assertEquals("48m", JellytipStageRules.runtime(48))
        assertNull(JellytipStageRules.runtime(0))
        assertEquals("Ends at 10:32 pm", JellytipStageRules.endsAt(now, 122 * 60_000L, nz))
        assertNull(JellytipStageRules.endsAt(now, null, nz))
        assertEquals("Resume", JellytipStageRules.playLabel(true, 1000))
        assertEquals("Watch", JellytipStageRules.playLabel(false, 0))
    }

    // ---- Carousel slides kept by the ribbon (owner 16-Dec) ----

    private val kickoff = at("2026-12-02T20:15:00+13:00") / 1000
    private val fx = JellytipStageRules.LiveGame("fx1", "Home", "Away", kickoffSec = kickoff, league = "NRL")
    private val journey = JellytipStageRules.ActiveJourney("jv1", "The Road to Heat", "Thief", seen = 3, total = 6)

    @Test
    fun carouselLiveGameFirstAndTheTimelinesCopyDropped() {
        val out = JellytipStageRules.slots(Timeline(false, listOf(filmA, liveGame, filmB)), nz, now, listOf(fx))
        assertEquals(listOf("m:fx1", "f:" + filmA.itemId, "f:" + filmB.itemId), out.map { it.key })
        assertEquals(SlotKind.LIVE_NOW, out[0].kind)
        assertEquals("Home v Away", out[0].title)
        assertEquals("Kick-off 8:15 pm", out[0].time)
        assertEquals("NRL", out[0].sub)
        assertEquals(Target.Match("fx1"), out[0].target)
    }

    @Test
    fun liveGamesWithoutATimeline() {
        // Timeline 404 / kids / not loaded: the carousel's live game still has its place
        val out = JellytipStageRules.slots(null, nz, now, listOf(fx))
        assertEquals(listOf("m:fx1"), out.map { it.key })
        assertEquals(emptyList<JellytipStageRules.Slot>(), JellytipStageRules.slots(null, nz, now))
    }

    @Test
    fun sameGameNeedsBothTeamsAndAKickoffNearby() {
        assertTrue(JellytipStageRules.sameGame(liveGame, fx))
        assertTrue("short names count", JellytipStageRules.sameGame(Slot.Game("HOM v AWY", null, null, true), fx.copy(home = "Home Town", away = "Away Town", homeShort = "HOM", awayShort = "AWY")))
        assertFalse("one team only", JellytipStageRules.sameGame(Slot.Game("Home v Other", null, null, true), fx))
        assertFalse("part of a word is not the team", JellytipStageRules.sameGame(Slot.Game("Homers v Away", null, null, true), fx))
        assertFalse("same teams, another day", JellytipStageRules.sameGame(liveGame.copy(startsAt = "2026-12-05T20:15:00+13:00"), fx))
    }

    @Test
    fun sameGameWithFixtureStyleNames() {
        // Fixtures send full names and often no short ones; the timeline titles by nickname
        val nrl = JellytipStageRules.LiveGame("fx2", "Penrith Panthers", "New Zealand Warriors", homeShort = null, awayShort = null, kickoffSec = kickoff, league = "NRL")
        assertTrue(JellytipStageRules.sameGame(Slot.Game("Panthers v Warriors", "2026-12-02T20:15:00+13:00", null, true), nrl))
        assertTrue("either order, 'vs'", JellytipStageRules.sameGame(Slot.Game("Warriors vs Panthers", null, null, true), nrl))
        assertTrue("full names", JellytipStageRules.sameGame(Slot.Game("Penrith Panthers v New Zealand Warriors", null, null, false), nrl))
        assertFalse("other opponent", JellytipStageRules.sameGame(Slot.Game("Panthers v Storm", null, null, true), nrl))
        val epl = JellytipStageRules.LiveGame("fx3", "Manchester United", "Arsenal", homeShort = "MUN", awayShort = "ARS", kickoffSec = kickoff)
        assertTrue(JellytipStageRules.sameGame(Slot.Game("Manchester United v Arsenal", null, null, true), epl))
        assertFalse("another United", JellytipStageRules.sameGame(Slot.Game("Newcastle United v Arsenal", null, null, true), epl))
        // The dedupe in the slots: one slot for the game, the carousel's (it plays)
        val out = JellytipStageRules.slots(Timeline(false, listOf(Slot.Game("Panthers v Warriors", "2026-12-02T20:15:00+13:00", null, true), filmA)), nz, now, listOf(nrl))
        assertEquals(listOf("m:fx2", "f:" + filmA.itemId), out.map { it.key })
    }

    @Test
    fun journeyOnlyWhenASlotIsFreeAfterLiveAndFilms() {
        val full = JellytipStageRules.slots(Timeline(false, listOf(filmA, filmB)), nz, now, listOf(fx), journey)
        assertEquals(listOf("m:fx1", "f:" + filmA.itemId, "f:" + filmB.itemId), full.map { it.key })
        val free = JellytipStageRules.slots(Timeline(false, listOf(filmA, laterGame)), nz, now, emptyList(), journey)
        assertEquals("journey before games later tonight", listOf("f:" + filmA.itemId, "j:jv1", "g:Later v Game|2026-12-02T21:40:00+13:00"), free.map { it.key })
        val j = free[1]
        assertEquals("CONTINUE JOURNEY", j.label)
        assertEquals("Thief", j.title)
        assertEquals("3 of 6 seen", j.time)
        assertEquals("The Road to Heat", j.sub)
        assertEquals(Target.Journey("jv1"), j.target)
        assertEquals(listOf("j:jv1"), JellytipStageRules.slots(null, nz, now, emptyList(), journey).map { it.key })
        assertEquals("blank film title: no slot", emptyList<String>(), JellytipStageRules.slots(null, nz, now, emptyList(), journey.copy(nowTitle = " ")).map { it.key })
    }

    private fun fxItem(
        fid: String,
        home: String,
        away: String,
        kickoffSec: Long = kickoff,
        status: String = "in",
        homeShort: String? = null,
        awayShort: String? = null,
    ) = FxItem(
        fid = fid,
        league = "NRL",
        leagueKey = "nrl",
        sport = "rugby",
        home = home,
        away = away,
        homeId = null,
        awayId = null,
        homeShort = homeShort,
        awayShort = awayShort,
        homeLogo = null,
        awayLogo = null,
        kickoff = kickoffSec,
        status = status,
        stage = null,
        score = null,
        significance = 0.0,
        rank = null,
        favourite = false,
        autoRecord = false,
        channels = emptyList(),
        best = null,
        reminderId = null,
        recordingId = null,
        matchId = null,
    )

    @Test
    fun matchFixtureByTitleAndTeamNames() {
        val startsAtMs = at("2026-12-02T20:15:00+13:00")
        val f = fxItem("fx1", "Penrith Panthers", "New Zealand Warriors", kickoffSec = kickoff)
        assertEquals(f, JellytipStageRules.matchFixture("Penrith Panthers v New Zealand Warriors", startsAtMs, listOf(f)))
        assertEquals(
            "case-insensitive team names in title",
            f,
            JellytipStageRules.matchFixture("NRL: new zealand warriors vs penrith panthers", startsAtMs, listOf(f)),
        )
        assertEquals(
            "nickname match",
            f,
            JellytipStageRules.matchFixture("Panthers v Warriors", startsAtMs, listOf(f)),
        )
    }

    @Test
    fun matchFixtureReturnsNullOnNoMatchOrFarKickoff() {
        val startsAtMs = at("2026-12-02T20:15:00+13:00")
        val other = fxItem("fx1", "Storm", "Titans", kickoffSec = kickoff)
        val tooFar = fxItem("fx2", "Home", "Away", kickoffSec = kickoff + 4 * 3600L)
        assertNull(JellytipStageRules.matchFixture("Home v Away", startsAtMs, listOf(other, tooFar)))
        assertNull(JellytipStageRules.matchFixture(" ", startsAtMs, listOf(other)))
    }

    @Test
    fun matchFixturePicksCloserKickoff() {
        val startsAtMs = at("2026-12-02T20:15:00+13:00")
        val farther = fxItem("fxFar", "Home", "Away", kickoffSec = kickoff + 45 * 60L)
        val closer = fxItem("fxNear", "Home", "Away", kickoffSec = kickoff + 15 * 60L)
        assertEquals(closer, JellytipStageRules.matchFixture("Home v Away", startsAtMs, listOf(farther, closer)))
    }

    @Test
    fun playableNowRefusesFinishedAndFarFutureGames() {
        val now = kickoff * 1000L
        val soon = 5 * 60_000L
        assertEquals(true, JellytipStageRules.playableNow(fxItem("a", "H", "A", status = "in"), now, soon))
        assertEquals(false, JellytipStageRules.playableNow(fxItem("b", "H", "A", status = "post"), now, soon))
        assertEquals(false, JellytipStageRules.playableNow(fxItem("c", "H", "A", kickoffSec = kickoff + 2 * 3600L, status = "pre"), now, soon))
        assertEquals(true, JellytipStageRules.playableNow(fxItem("d", "H", "A", kickoffSec = kickoff + 120L, status = "pre"), now, soon))
    }
}
