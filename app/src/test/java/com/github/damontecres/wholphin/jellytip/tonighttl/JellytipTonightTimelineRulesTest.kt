package com.github.damontecres.wholphin.jellytip.tonighttl

import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipTonightTimelineRules as R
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
@Config(manifest = Config.NONE, sdk = [30])
class JellytipTonightTimelineRulesTest {
    private val nz = ZoneId.of("Pacific/Auckland")
    private val body =
        """{"tonight":"2026-12-02","bedtime":"23:00","empty":false,"slots":[
          {"kind":"game","title":"Home v Away","startsAt":"2026-12-02T19:40:00+13:00","endsAtApprox":"2026-12-02T21:20:00+13:00","channelRef":"1:1","timeNote":"Kick-off 7:40 pm","timeSource":"fixture","inProgress":false},
          {"kind":"film","itemId":"0123456789abcdef0123456789abcdef","title":"Film A","year":2001,"runtimeMin":112,"startsAtSuggested":"2026-12-02T21:30:00+13:00","endsBy":"2026-12-02T23:22:00+13:00"},
          {"kind":"film","itemId":"fedcba9876543210fedcba9876543210","title":"Film B","year":null,"runtimeMin":90,"endsBy":"2026-12-02T23:00:00+13:00"},
          {"kind":"film","itemId":"aaaa","title":"Film C","runtimeMin":80},
          {"kind":"episode","itemId":"x","title":"Ep"}]}"""

    private fun ok(b: String = body) = (R.parse(200, b) as R.Load.Ok).timeline

    @Test
    fun parsesSlotsAndKeepsAlternativesToTwo() {
        val t = ok()
        assertEquals(1, R.games(t).size)
        assertEquals(listOf("Film A", "Film B"), R.films(t).map { it.title })
        assertNull("a JSON null year is no year", R.films(t)[1].year)
        assertEquals("episodes are left out", 4, t.slots.size)
    }

    @Test
    fun answerMeanings() {
        assertEquals(R.Load.NotFound, R.parse(404, null))
        assertEquals(R.Load.NotFound, R.parse(501, null))
        assertEquals("503 is not 'missing'", R.Load.Error, R.parse(503, """{"error":"x"}"""))
        assertEquals(R.Load.Error, R.parse(null, null))
        assertEquals(R.Load.Error, R.parse(200, "garbage"))
        assertEquals(R.Load.Error, R.parse(200, """{"empty":false}"""))
    }

    @Test
    fun visibility() {
        assertTrue(R.visible(true, ok()))
        assertFalse("unknown / kids rule: nothing", R.visible(false, ok()))
        assertFalse(R.visible(true, null))
        assertFalse(R.visible(true, ok("""{"tonight":"2026-12-02","bedtime":"23:00","empty":true,"slots":[]}""")))
        assertFalse("only an episode: nothing to show", R.visible(true, ok("""{"empty":false,"slots":[{"kind":"episode","itemId":"x","title":"Ep"}]}""")))
    }

    @Test
    fun lines() {
        val t = ok()
        assertEquals("Home v Away · Kick-off 7:40 pm", R.gameText(R.games(t)[0], nz))
        assertEquals("Home v Away · On now", R.gameText(R.games(t)[0].copy(inProgress = true), nz))
        assertEquals("Home v Away · at 7:40 pm", R.gameText(R.games(t)[0].copy(timeNote = null), nz))
        assertEquals("Home v Away", R.gameText(R.games(t)[0].copy(timeNote = null, startsAt = null), nz))
        assertEquals("device zone: 19:40 +13:00 is 6:40 am in London", "Home v Away · at 6:40 am", R.gameText(R.games(t)[0].copy(timeNote = null), ZoneId.of("Europe/London")))
        assertEquals("Then: Film A (2001) · 1 h 52 m · ends by 11:22 pm", R.filmText(R.films(t)[0], nz))
        assertEquals("Then: Film B · 1 h 30 m · ends by 11:00 pm", R.filmText(R.films(t)[1], nz))
        assertEquals("Then: Film C · 1 h 20 m", R.filmText(R.Slot.Film("a", "Film C", null, 80, null), nz))
        assertEquals("2 h", R.runtimeText(120))
        assertEquals("45 m", R.runtimeText(45))
        assertNull(R.runtimeText(0))
    }

    @Test
    fun badTimesDoNotThrow() {
        assertNull(R.clockText("not a time", nz))
        assertNull(R.clockText(null, nz))
    }

    @Test
    fun answersForAPreviousPersonAreDropped() {
        assertTrue(R.stillSamePerson("1", "1"))
        assertFalse(R.stillSamePerson("1", "2"))
        assertFalse(R.stillSamePerson("", ""))
    }

    private fun at(iso: String) = R.ms(iso)!!

    @Test
    fun chipsExpireAtTheirOwnEnd() {
        val t = R.Timeline(false, ok().slots.take(3)) // game, film A, film B
        // game 19:40 +13 (start + 3 h = 22:40 beats endsAtApprox 21:20); film A ends 23:22, film B 23:00
        assertEquals(3, R.live(t, at("2026-12-02T22:00:00+13:00")).slots.size)
        assertEquals("game over at 22:40", listOf("Film A", "Film B"), R.films(R.live(t, at("2026-12-02T22:41:00+13:00"))).map { it.title })
        assertEquals("film B over at 23:00", listOf("Film A"), R.films(R.live(t, at("2026-12-02T23:01:00+13:00"))).map { it.title })
        assertTrue(R.visible(true, t, at("2026-12-02T23:01:00+13:00")))
        assertFalse("everything over", R.visible(true, t, at("2026-12-02T23:30:00+13:00")))
        assertTrue(R.rowExpired(at("2026-12-02T23:30:00+13:00"), t))
        assertFalse(R.rowExpired(at("2026-12-02T22:00:00+13:00"), t))
    }

    @Test
    fun unreadableTimesAreIgnored() {
        val t = R.Timeline(false, listOf(R.Slot.Film("a", "F", null, 90, "nonsense")))
        assertEquals(1, R.live(t, Long.MAX_VALUE / 2).slots.size)
        assertFalse(R.rowExpired(Long.MAX_VALUE / 2, t))
        assertNull(R.nextChangeMs(t, 0))
    }

    @Test
    fun onePendingChangeAtATimeAndCapped() {
        val t = ok()
        // before kick-off: wakes at the kick-off (+1 s), capped at 15 minutes
        assertEquals(R.MAX_SLEEP_MS, R.nextChangeMs(t, at("2026-12-02T10:00:00+13:00")))
        assertEquals(61_000L, R.nextChangeMs(t, at("2026-12-02T19:39:00+13:00")))
        assertNull(R.nextChangeMs(t, at("2026-12-03T10:00:00+13:00")))
    }

    @Test
    fun startedGameReadsOnNowFromLocalTime() {
        val g = R.games(ok())[0]
        assertEquals("Home v Away \u00b7 Kick-off 7:40 pm", R.gameText(g, nz, at("2026-12-02T19:00:00+13:00")))
        assertEquals("Home v Away \u00b7 On now", R.gameText(g, nz, at("2026-12-02T19:41:00+13:00")))
    }

    @Test
    fun freshness() {
        assertTrue(R.fresh(1_000, 1_000 + 9 * 60_000))
        assertFalse(R.fresh(1_000, 1_000 + 10 * 60_000))
        assertFalse("a clock that went back is not fresh", R.fresh(5_000, 1_000))
    }

    @Test
    fun focusMovesToTheNearestChipThatStays() {
        val old = listOf("g1", "f1", "f2")
        assertEquals("f1", R.neighbour(old, "g1", listOf("f1", "f2")))
        assertEquals("f1", R.neighbour(old, "f2", listOf("g1", "f1")))
        assertEquals("tie goes to the later chip", "f2", R.neighbour(old, "f1", listOf("g1", "f2")))
        assertNull("nothing stays", R.neighbour(old, "f1", emptyList()))
        assertEquals("chip keys are stable", "f:abc", R.chipKey(R.Slot.Film("abc", "T", null, null, null)))
    }

    @Test
    fun duplicateChipKeysAreDropped() {
        val g = R.Slot.Game("Home v Away", "2026-12-02T19:40:00+13:00", null, false)
        val f = R.Slot.Film("abc", "F", null, 90, null)
        val t = R.Timeline(false, listOf(g, g.copy(timeNote = "other channel"), f, f.copy(title = "F again"), R.Slot.Film("def", "G", null, 90, null)))
        assertEquals(1, R.games(t).size)
        assertEquals(listOf("abc", "def"), R.films(t).map { it.itemId })
    }
}
