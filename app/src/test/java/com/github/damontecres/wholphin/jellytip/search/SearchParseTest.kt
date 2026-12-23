package com.github.damontecres.wholphin.jellytip.search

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

        val iptvGroup = a.groups.first { it.type == "iptv" }.iptv.single()
        assertEquals("de", iptvGroup.lang)
        assertEquals(true, iptvGroup.originalLang)
    }

    @Test
    fun parsesNearMissFromRealServerResponse() {
        val raw = captured.getJSONObject("search_nearmiss_nonadmin").toString()
        val a = SearchParse.answer(raw)
        assertFalse(a.nonEnFallback)
        assertTrue(a.isEmpty)
        assertEquals(listOf(SearchNearMiss(title = "Crimson Falcon", year = 2022, kind = "film")), a.nearMiss)
    }

    @Test
    fun discoverOnlyResponseHasNoTopHit() {
        val raw = captured.getJSONObject("search_discover_only_admin").toString()
        val a = SearchParse.answer(raw)
        assertFalse(a.nonEnFallback)
        assertEquals(1, a.results?.size)
        assertEquals("discover", a.results!!.single().source)
        assertNull("discover-only answer must never expose a discover top hit", a.top)
    }

    @Test
    fun xyzzyZeroResults() {
        val raw = captured.getJSONObject("search_xyzzy").toString()
        val a = SearchParse.answer(raw)
        assertTrue(a.isEmpty)
        assertFalse(a.nonEnFallback)
        assertTrue(a.nearMiss.isEmpty())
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
    fun parsesDiscoverRequestedObjectFromRealServerResponse() {
        val raw = captured.getJSONObject("search_discover_requested_admin").toString()
        val a = SearchParse.answer(raw)
        assertNull("discover-only answer must drop discover top hit", a.top)
        assertEquals(2, a.results?.size)
        val reqItem = a.results!![0]
        val dlItem = a.results!![1]
        assertEquals("requested", reqItem.requested)
        assertEquals("downloading", dlItem.requested)

        // in_library object, null, and legacy string fallback all parse cleanly
        val inLib = SearchParse.result(JSONObject("""{"kind":"film","source":"discover","tmdbId":1,"title":"A","requested":{"state":"in_library"}}"""))!!
        assertEquals("in_library", inLib.requested)
        val unreq = SearchParse.result(JSONObject("""{"kind":"film","source":"discover","tmdbId":2,"title":"B","requested":null}"""))!!
        assertNull(unreq.requested)
        val strFallback = SearchParse.result(JSONObject("""{"kind":"film","source":"discover","tmdbId":3,"title":"C","requested":"requested"}"""))!!
        assertEquals("requested", strFallback.requested)
    }

    @Test
    fun topHitNeverSelectsDiscoverPromotesFirstNonDiscoverResult() {
        val raw = captured.getJSONObject("search_mixed_discover_top_admin").toString()
        // Confirm server payload actually put discover in `top`
        assertEquals("discover", JSONObject(raw).getJSONObject("top").getString("source"))

        val a = SearchParse.answer(raw)
        assertNotNull(a.top)
        assertEquals("library", a.top!!.source)
        assertEquals("The Supreme Marty Chronicles", a.top!!.title)
        // Discover items remain available in the discover group below library results
        val discGroup = a.rankedGroups.first { it.type == "discover" }
        assertEquals(2, discGroup.discover.size)
        assertEquals(991003, discGroup.discover[0].tmdbId)
    }
}
