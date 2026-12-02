package com.github.damontecres.wholphin.jellytip.recap

import com.github.damontecres.wholphin.jellytip.recap.JellytipRecapRules as R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class JellytipRecapRulesTest {
    private val full =
        """{"month":"2026-11","tz":"UTC","partial":false,"frozen":true,"capped":false,"enough":true,"titles":28,"films":19,"episodes":19,"shows":9,
           "hours":57.0,"hoursApprox":true,"hoursText":"about 57 hours","rewatchesCounted":false,"laterRewatchesMissing":false,
           "topShow":{"title":"Show A","episodes":9,"itemId":"abc","tmdbId":123},"topDirector":{"name":"Dir B","films":2},
           "topGenre":{"name":"Drama","titles":11},"thumbs":{"up":6,"down":0},"journeysFinished":0,
           "favourite":{"media":"movie","title":"Film C","year":2025,"tmdbId":9,"itemId":null,"reason":"thumbsUp"},"sources":{"library":21,"iptv":7}}"""

    private fun recap(body: String = full) = (R.parse(200, body) as R.Load.Ok).recap

    @Test
    fun parsesAFullMonth() {
        val r = recap()
        assertTrue(r.enough)
        assertEquals(19, r.films)
        assertEquals("about 57 hours", r.hoursText)
        assertEquals("Show A", r.topShow?.title)
        assertEquals("abc", r.topShow?.itemId)
        assertEquals("Dir B" to 2, r.topDirector)
        assertEquals("Drama", r.topGenre)
        assertNull("a JSON null item id is no id", r.favourite?.itemId)
        assertEquals(9, r.favourite?.tmdbId)
    }

    @Test
    fun notEnoughAndNullFacets() {
        val r = recap("""{"month":"2026-11","partial":false,"capped":false,"enough":false,"titles":2,"minTitles":3}""")
        assertFalse(r.enough)
        assertNull(r.topShow)
        assertNull(r.favourite)
        assertEquals("Not enough watched this month to make a recap yet.", R.NOT_ENOUGH)
        assertFalse("not enough: no Home card", R.homeCardVisible(LocalDate.of(2026, 12, 2), r))
    }

    @Test
    fun answerMeanings() {
        assertEquals(R.Load.NotFound, R.parse(404, null))
        assertEquals("503 is a failure, not missing", R.Load.Error, R.parse(503, """{"error":"x"}"""))
        assertEquals(R.Load.Error, R.parse(null, null))
        assertEquals(R.Load.Error, R.parse(200, "garbage"))
        assertEquals(R.Load.Error, R.parse(200, """{"enough":true}"""))
        assertEquals("Couldn't load your month. Try again.", R.LOAD_FAILED)
    }

    @Test
    fun homeCardWindow() {
        val r = recap()
        assertTrue("2 Dec: last month is 2026-11", R.homeCardVisible(LocalDate.of(2026, 12, 2), r))
        assertTrue(R.homeCardVisible(LocalDate.of(2026, 12, 7), r))
        assertFalse("day 8: no card", R.homeCardVisible(LocalDate.of(2026, 12, 8), r))
        assertFalse("another month's recap", R.homeCardVisible(LocalDate.of(2027, 1, 3), r))
        assertFalse(R.homeCardVisible(LocalDate.of(2026, 12, 2), null))
        assertFalse("a partial answer never makes a card", R.homeCardVisible(LocalDate.of(2026, 12, 2), r.copy(partial = true)))
        assertTrue(R.mayAskForCard(LocalDate.of(2026, 12, 1)))
        assertFalse(R.mayAskForCard(LocalDate.of(2026, 12, 15)))
    }

    @Test
    fun monthsAndLabels() {
        val today = LocalDate.of(2026, 1, 3)
        assertEquals(YearMonth.of(2025, 12), R.lastCompleteMonth(today))
        assertEquals("2025-12", R.monthParam(R.lastCompleteMonth(today)))
        assertEquals("December 2025", R.monthLabel(YearMonth.of(2025, 12), today))
        assertEquals("January", R.monthLabel(YearMonth.of(2026, 1), today))
        assertEquals("Your November on Jellytip", R.cardTitle(YearMonth.of(2026, 11), LocalDate.of(2026, 12, 2)))
        assertEquals(YearMonth.of(2025, 11), R.earlier(YearMonth.of(2025, 12), today))
        assertNull("not before 2020-01", R.earlier(YearMonth.of(2020, 1), today))
        assertNull("not past this month", R.later(YearMonth.of(2026, 1), today))
        assertEquals(YearMonth.of(2026, 1), R.later(YearMonth.of(2025, 12), today))
    }

    @Test
    fun linesAndNotes() {
        val r = recap()
        assertEquals("19 films · 19 episodes · about 57 hours", R.cardLine(r))
        val f = R.facts(r)
        assertEquals(listOf("Watched", "Watched", "Time", "Most-watched show", "Top genre", "Most-watched director", "Your thumbs", "A favourite of the month"), f.map { it.label })
        assertEquals("About 57 hours", f.first { it.label == "Time" }.value)
        assertEquals("Show A (9 episodes)", f.first { it.label == "Most-watched show" }.value)
        assertEquals("6 up, 0 down", f.first { it.label == "Your thumbs" }.value)
        assertEquals("abc", f.first { it.label == "Most-watched show" }.open?.itemId)
        assertEquals("favourite opens by tmdb when it has no item id", 9, f.last().open?.tmdbId)
        assertTrue(R.notes(r).isEmpty())
        assertEquals(listOf(R.LATER_REWATCHES), R.notes(r.copy(laterRewatchesMissing = true)))
        assertEquals(listOf(R.LATER_REWATCHES, R.CAPPED), R.notes(r.copy(laterRewatchesMissing = true, capped = true)))
        assertEquals("Titles you have rewatched since may be missing.", R.LATER_REWATCHES)
        assertEquals("This is a busy month: showing the most recent titles.", R.CAPPED)
        assertEquals("So far this month", R.kicker(r.copy(partial = true), YearMonth.of(2026, 12), LocalDate.of(2026, 12, 9)))
        assertEquals("November", R.kicker(r, YearMonth.of(2026, 11), LocalDate.of(2026, 12, 9)))
    }

    @Test
    fun singularInParentheses() {
        val r = recap().copy(topShow = R.Show("S", 1, "abc", null), topDirector = "D" to 1)
        val f = R.facts(r)
        assertEquals("S (1 episode)", f.first { it.label == "Most-watched show" }.value)
        assertEquals("D (1 film)", f.first { it.label == "Most-watched director" }.value)
        assertEquals("1 film", R.facts(r.copy(films = 1)).first().value)
    }

    @Test
    fun hoursAlwaysAbout() {
        val r = recap().copy(hoursText = "less than an hour")
        assertEquals("Less than an hour", R.facts(r).first { it.label == "Time" }.value)
        assertEquals("1 film · 1 episode · less than an hour", R.cardLine(r.copy(films = 1, episodes = 1)))
    }

    @Test
    fun answersForAPreviousPersonAreDropped() {
        assertTrue(R.stillSamePerson("1", "1"))
        assertFalse(R.stillSamePerson("1", "2"))
        assertFalse(R.stillSamePerson("", ""))
    }
}
