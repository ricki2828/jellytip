package com.github.damontecres.wholphin.jellytip.stage

import com.github.damontecres.wholphin.jellytip.JellytipLetterboxd
import com.github.damontecres.wholphin.jellytip.JellytipScore
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules.SlotKind
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules.Target
import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipTonightTimelineRules.Slot
import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipTonightTimelineRules.Timeline
import org.junit.Assert.assertEquals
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

    @Test
    fun threeSlotsLiveFitsAlternate() {
        val out = slots(filmA, liveGame, filmB)
        assertEquals(listOf(SlotKind.LIVE_NOW, SlotKind.FITS, SlotKind.ALTERNATE), out.map { it.kind })
        assertEquals(listOf("LIVE NOW", "UP NEXT · FITS BEDTIME", "ALTERNATE"), out.map { it.label })
        assertEquals("8:15 – 10:05 pm", out[0].time)
        assertNull("a started game has no kick-off sub line", out[0].sub)
        assertEquals(Target.Game, out[0].target)
        assertEquals("Film A (1981)", out[1].title)
        assertEquals("until 11:58 pm", out[1].time)
        assertEquals("2h 02m", out[1].sub)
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
        assertEquals(listOf("1981", "2h 02m"), JellytipStageRules.meta(1981, 122, null))
        assertEquals("48m", JellytipStageRules.runtime(48))
        assertNull(JellytipStageRules.runtime(0))
        assertEquals("Ends at 10:32 pm", JellytipStageRules.endsAt(now, 122 * 60_000L, nz))
        assertNull(JellytipStageRules.endsAt(now, null, nz))
        assertEquals("Resume", JellytipStageRules.playLabel(true, 1000))
        assertEquals("Watch", JellytipStageRules.playLabel(false, 0))
    }
}
