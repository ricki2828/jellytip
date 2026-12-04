package com.github.damontecres.wholphin.jellytip.home

import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.iptv.FxChannel
import com.github.damontecres.wholphin.jellytip.iptv.FxItem
import com.github.damontecres.wholphin.jellytip.journeys.JvSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class HeroCarouselTest {
    private val now = 1_800_000_000L

    private fun fx(fid: String) =
        FxItem(
            fid, "Rugby Test", "rugby", "rugby", "New Zealand", "England", null, null, "NZL", "ENG", null, null,
            now - 1200, "in", null, null, 1.0, 1.0, true, false,
            listOf(FxChannel("c1", "Sky Sport 1", null, null, null, 1.0, false, false, now - 1800, now + 5400, true, null)),
            "c1", null, null, "m$fid",
        )

    @Test
    fun oneLiveGameAtMostLeadsTheSlides() {
        // Five live games of his: only the top pick is a slide (no games carousel inside the hero)
        val s = JellytipHeroCarousel.slides(listOf(fx("a"), fx("b"), fx("c"), fx("d"), fx("e")), emptyList())
        assertEquals(listOf("m:a"), s.map { it.key })
        assertTrue(JellytipHeroCarousel.slides(emptyList(), emptyList()).isEmpty())
    }

    private fun title(id: String) = HeroSlide.Title(BaseItem(com.github.damontecres.wholphin.test.movie(id = java.util.UUID.nameUUIDFromBytes(id.toByteArray())), false), "New release")

    private fun jv(id: String) = JvSummary(id, "list", id, false, "active", 0, 3, 3, null, null, 0, "Heat", null)

    @Test
    fun journeyComesAfterTheFirstTwoMixSlidesNeverFirst() {
        val mix = listOf(title("a"), title("b"), title("c"), title("d"))
        val keys = { s: List<HeroSlide> -> s.map { it.key.substringBefore(':') } }
        // game, two mix slides, the journey, the rest
        assertEquals(listOf("m", "t", "t", "j", "t", "t"), keys(JellytipHeroCarousel.slides(listOf(fx("g")), mix, jv("j1"))))
        assertEquals(listOf("t", "t", "j", "t", "t"), keys(JellytipHeroCarousel.slides(emptyList(), mix, jv("j1"))))
        // a short mix: after what there is; no mix: alone; no journey: unchanged
        assertEquals(listOf("t", "j"), keys(JellytipHeroCarousel.slides(emptyList(), mix.take(1), jv("j1"))))
        assertEquals(listOf("t", "t", "j"), keys(JellytipHeroCarousel.slides(emptyList(), mix.take(2), jv("j1"))))
        assertEquals(listOf("j"), keys(JellytipHeroCarousel.slides(emptyList(), emptyList(), jv("j1"))))
        assertEquals(listOf("m"), keys(JellytipHeroCarousel.slides(listOf(fx("g")), emptyList(), null)))
        assertEquals(listOf("t", "t", "t", "t"), keys(JellytipHeroCarousel.slides(emptyList(), mix, null)))
    }

    @Test
    fun beforeTheHeroTurnsTheFirstSlideShowsAfterItTheSlideOnScreenStays() {
        val mix = listOf(title("a"), title("b"), title("c"))
        val withJourney = JellytipHeroCarousel.slides(listOf(fx("g")), mix, jv("j1"))
        // the journey was the only slide, then the rest arrived: not turned yet = first slide (the game / first mix slide)
        assertEquals(0, JellytipHeroCarousel.keep(withJourney, "j:j1", 0, rotated = false))
        // after a turn the journey on screen keeps its place
        assertEquals(3, JellytipHeroCarousel.keep(withJourney, "j:j1", 0, rotated = true))
        assertEquals(0, JellytipHeroCarousel.keep(emptyList(), null, 0, rotated = false))
    }

    @Test
    fun aSettledSlideNeverSwapsWhenAGameArrivesLate() {
        val mix = listOf(title("a"), title("b"), title("c"))
        // resting on film a's buttons (or pressed Play and came Back): the flag is set, so the game in front does not take over
        val withGame = JellytipHeroCarousel.slides(listOf(fx("g")), mix, null)
        val a = mix[0].key // a title's key carries its item id, not the short name
        assertEquals(a, withGame[JellytipHeroCarousel.keep(withGame, a, 0, rotated = true)].key)
        // cold start (nothing settled yet): the game that arrives leads
        assertEquals("m:g", withGame[JellytipHeroCarousel.keep(withGame, a, 0, rotated = false)].key)
    }

    @Test
    fun rightWrapsLeftAtTheFirstSlideIsNotTaken() {
        // Right on the last button: next, and from the last slide back to the first
        assertEquals(1, JellytipHeroCarousel.arrow(0, 3, right = true))
        assertEquals(0, JellytipHeroCarousel.arrow(2, 3, right = true))
        // Left on the first button: previous, but on the first slide Left keeps its old job (null = not consumed)
        assertEquals(1, JellytipHeroCarousel.arrow(2, 3, right = false))
        assertNull(JellytipHeroCarousel.arrow(0, 3, right = false))
        // One slide (or none): the arrows are the buttons' own
        assertNull(JellytipHeroCarousel.arrow(0, 1, right = true))
        assertNull(JellytipHeroCarousel.arrow(0, 0, right = false))
    }

    @Test
    fun stepWraps() {
        assertEquals(0, JellytipHeroCarousel.step(4, 5, 1))
        assertEquals(4, JellytipHeroCarousel.step(0, 5, -1))
        assertEquals(0, JellytipHeroCarousel.step(3, 0, 1))
    }

    @Test
    fun aRebuildKeepsTheSlideOnScreen() {
        val g = HeroSlide.Match(fx("b"))
        val x = HeroSlide.Match(fx("x"))
        val y = HeroSlide.Match(fx("y"))
        // The slide on screen moved (a game slide came or went in front of it): it keeps its place by key
        assertEquals(0, JellytipHeroCarousel.keep(listOf(g, y), "m:b", 1))
        assertEquals(2, JellytipHeroCarousel.keep(listOf(x, y, g), "m:b", 0))
        val after = listOf<HeroSlide>(g)
        // The slide on screen is gone: same place, clamped
        assertEquals(0, JellytipHeroCarousel.keep(after, "m:zzz", 5))
        assertEquals(0, JellytipHeroCarousel.keep(emptyList(), "m:b", 3))
    }

    @Test
    fun pausesOnlyWhenHeIsBusyOrAway() {
        assertFalse(JellytipHeroCarousel.paused(buttonsHeld = false, trailerWithSound = false, resumed = true, pageFocused = true))
        assertTrue(JellytipHeroCarousel.paused(buttonsHeld = true, trailerWithSound = false, resumed = true, pageFocused = true))
        assertTrue(JellytipHeroCarousel.paused(buttonsHeld = false, trailerWithSound = true, resumed = true, pageFocused = true))
        assertTrue(JellytipHeroCarousel.paused(buttonsHeld = false, trailerWithSound = false, resumed = false, pageFocused = true))
        // Focus in the nav drawer / a dialog
        assertTrue(JellytipHeroCarousel.paused(buttonsHeld = false, trailerWithSound = false, resumed = true, pageFocused = false))
    }

    @Test
    fun mixTakesOneFromEachSourceInTurn() {
        val out =
            JellytipHeroCarousel.interleave(
                listOf("New" to listOf(1, 2, 3, 4, 5, 6), "Added" to listOf(10, 1, 11), "Top" to listOf(20)),
                id = { it },
                ok = { it != 3 },
                start = 0,
            )
        // Round robin, each id once (1 already taken from "New"), at most PER_SOURCE (4) per source, filtered
        assertEquals(listOf("New" to 1, "Added" to 10, "Top" to 20, "New" to 2, "Added" to 11, "New" to 4, "New" to 5), out)
    }

    @Test
    fun aDifferentSourceLeadsEachDayAndTheMixIsCapped() {
        val sources = listOf("A" to listOf(1), "B" to listOf(2), "C" to listOf(3))
        assertEquals(2, JellytipHeroCarousel.interleave(sources, { it }, { true }, start = 1).first().second)
        assertEquals(3, JellytipHeroCarousel.interleave(sources, { it }, { true }, start = 5).first().second)
        val many = (0 until 10).map { s -> "S$s" to (0 until 4).map { s * 10 + it } }
        assertEquals(JellytipHeroCarousel.MAX_SLIDES, JellytipHeroCarousel.interleave(many, { it }, { true }, 0).size)
        assertTrue(JellytipHeroCarousel.interleave(emptyList<Pair<String, List<Int>>>(), { it }, { true }, 0).isEmpty())
    }

    @Test
    fun serverRowKickersMatchTheWeb() {
        assertEquals("New release", JellytipHeroCarousel.rowKicker("x", "New releases"))
        assertEquals("Just added", JellytipHeroCarousel.rowKicker("fresh", "Fresh in"))
        assertEquals("Trending", JellytipHeroCarousel.rowKicker("x", "Trending this week"))
        assertEquals("Highly rated", JellytipHeroCarousel.rowKicker("awards", "Oscar winners"))
        assertNull(JellytipHeroCarousel.rowKicker("perso", "Continue watching"))
    }
}
