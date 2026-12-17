package com.github.damontecres.wholphin.jellytip.search

import com.github.damontecres.wholphin.jellytip.cards.JellytipTech
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Phase 1b search parsing & recovery tests (spec-1b.md §4.3 & §4.4).
 * Uses REAL JSON responses captured directly from the live companion server code paths
 * (resources/jellytip/phase1b-server-captured.json).
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class SearchParseTest {
    private val captured: JSONObject by lazy {
        JSONObject(javaClass.classLoader!!.getResourceAsStream("jellytip/phase1b-server-captured.json")!!.bufferedReader().readText())
    }

    @Test
    fun parsesNonEnFallbackLangAndOriginalLangFromRealServerResponse() {
        val raw = captured.getJSONObject("search_funny_games_admin").toString()
        val a = SearchParse.answer(raw)
        assertTrue(a.nonEnFallback)
        assertTrue(a.nearMiss.isEmpty())
        assertEquals(2, a.results?.size)

        val iptv = a.results!!.first { it.source == "iptv" }
        assertEquals("de", iptv.lang)
        assertEquals(true, iptv.originalLang)
        assertEquals("Funny Games", iptv.title)
        assertEquals(1997, iptv.year)
        assertEquals("DE", SearchRules.resultBadge(iptv))
        assertEquals("On IPTV · German original", SearchRules.nonEnIptvSubtitle(iptv))
        assertFalse(SearchRules.nonEnIptvSubtitle(iptv).lowercase().contains("sub"))

        val iptvGroup = a.groups.first { it.type == "iptv" }.iptv.single()
        assertEquals("de", iptvGroup.lang)
        assertEquals(true, iptvGroup.originalLang)

        assertTrue(SearchRules.isRecoveryAnswer(a))
        val rec = SearchRules.recoveryItems(a, "funny games")
        // Exact order: non-EN IPTV -> Ask Chat -> Get it -> Clear (first focus NEVER on Get it)
        assertEquals(4, rec.size)
        assertTrue(rec[0] is SearchRecoveryItem.NonEnIptv)
        assertTrue(rec[1] is SearchRecoveryItem.AskChat)
        assertTrue(rec[2] is SearchRecoveryItem.GetIt)
        assertTrue(rec[3] is SearchRecoveryItem.Clear)
    }

    @Test
    fun parsesNearMissFromRealServerResponse() {
        val raw = captured.getJSONObject("search_nearmiss_nonadmin").toString()
        val a = SearchParse.answer(raw)
        assertFalse(a.nonEnFallback)
        assertTrue(a.isEmpty)
        assertEquals(listOf(SearchNearMiss(title = "Crimson Falcon", year = 2022, kind = "film")), a.nearMiss)

        assertTrue(SearchRules.isRecoveryAnswer(a))
        val rec = SearchRules.recoveryItems(a, "Crimsn Falcn")
        // Exact order: Ask Chat -> NearMiss -> Clear
        assertEquals(3, rec.size)
        assertTrue(rec[0] is SearchRecoveryItem.AskChat)
        assertEquals(SearchNearMiss("Crimson Falcon", 2022, "film"), (rec[1] as SearchRecoveryItem.NearMiss).item)
        assertTrue(rec[2] is SearchRecoveryItem.Clear)
    }

    @Test
    fun discoverOnlyResponseRoutesToRecoveryAndFirstFocusIsNeverGetIt() {
        val raw = captured.getJSONObject("search_discover_only_admin").toString()
        val a = SearchParse.answer(raw)
        assertFalse(a.nonEnFallback)
        assertEquals(1, a.results?.size)
        assertEquals("discover", a.results!!.single().source)
        assertTrue(SearchRules.isRecoveryAnswer(a))

        val rec = SearchRules.recoveryItems(a, "Marty Supreme")
        // Order: Ask Chat -> Get it -> Clear; index 0 is NEVER GetIt
        assertEquals(3, rec.size)
        assertTrue(rec[0] is SearchRecoveryItem.AskChat)
        assertTrue(rec[1] is SearchRecoveryItem.GetIt)
        assertEquals(991003, (rec[1] as SearchRecoveryItem.GetIt).title.tmdbId)
        assertTrue(rec[2] is SearchRecoveryItem.Clear)
    }

    @Test
    fun xyzzyZeroResultsHasFocusableRecoveryActionsAndZeroDeadEnds() {
        val raw = captured.getJSONObject("search_xyzzy").toString()
        val a = SearchParse.answer(raw)
        assertTrue(a.isEmpty)
        assertFalse(a.nonEnFallback)
        assertTrue(a.nearMiss.isEmpty())
        assertTrue(SearchRules.isRecoveryAnswer(a))

        val rec = SearchRules.recoveryItems(a, "xyzzy nonexistent movie 1999")
        assertEquals(2, rec.size)
        assertTrue(rec[0] is SearchRecoveryItem.AskChat)
        assertEquals("xyzzy nonexistent movie 1999", (rec[0] as SearchRecoveryItem.AskChat).query)
        assertTrue(rec[1] is SearchRecoveryItem.Clear)
    }

    @Test
    fun legacyServerResponseOmitting1bFieldsDefaultsSafely() {
        val raw = captured.getJSONObject("search_legacy_flags_off").toString()
        val a = SearchParse.answer(raw)
        assertFalse(a.nonEnFallback)
        assertTrue(a.nearMiss.isEmpty())
        assertNotNull(a.top)
        assertEquals("Dune: Part Two", a.top!!.title)
        assertEquals("library", a.top!!.source)
        assertNull(a.top!!.lang)
        assertNull(a.top!!.originalLang)
        assertFalse(SearchRules.isRecoveryAnswer(a))
        assertEquals("4K", SearchRules.resultBadge(a.top!!, setOf(JellytipTech.UHD)))
        assertNull(SearchRules.resultBadge(a.top!!, emptySet()))
    }

    @Test
    fun submitParamAddedOnlyOnSubmitFallbackNeverWhileTyping() {
        val typing = SearchRules.searchPath("funny games", limit = 12, submit = false)
        assertFalse(typing.contains("submit=1"))
        assertEquals("v1/search?q=funny+games&limit=12", typing)

        val submitted = SearchRules.searchPath("funny games", limit = 12, submit = true)
        assertTrue(submitted.endsWith("&submit=1"))
        assertEquals("v1/search?q=funny+games&limit=12&submit=1", submitted)

        val pendingSubmitted = SearchRules.searchPath("funny games", limit = 12, types = "discover", submit = true)
        assertEquals("v1/search?q=funny+games&limit=12&types=discover&submit=1", pendingSubmitted)
    }

    @Test
    fun recoveryOrderWithAllFiveItemTypes() {
        val deIptv =
            SearchResult(
                kind = "film",
                source = "iptv",
                title = "Funny Games",
                year = 1997,
                iptvId = "p1:m:10234",
                lang = "de",
                originalLang = true,
            )
        val disc =
            SearchResult(
                kind = "film",
                source = "discover",
                title = "Funny Games",
                year = 2007,
                tmdbId = 8461,
                requested = "requested",
            )
        val a =
            SearchAnswer(
                q = "funny games",
                text = "funny games",
                chips = emptyList(),
                groups = emptyList(),
                pending = emptyList(),
                results = listOf(deIptv, disc),
                top = deIptv,
                nonEnFallback = true,
                nearMiss = listOf(SearchNearMiss("Funny Girl", 1968, "film")),
            )
        val rec = SearchRules.recoveryItems(a, "funny games")
        assertEquals(5, rec.size)
        assertTrue(rec[0] is SearchRecoveryItem.NonEnIptv)
        assertTrue(rec[1] is SearchRecoveryItem.AskChat)
        assertTrue(rec[2] is SearchRecoveryItem.NearMiss)
        assertTrue(rec[3] is SearchRecoveryItem.GetIt)
        assertEquals("requested", (rec[3] as SearchRecoveryItem.GetIt).requested)
        assertTrue(rec[4] is SearchRecoveryItem.Clear)
        assertEquals("Requested", SearchRules.resultBadge(disc))
    }
}
