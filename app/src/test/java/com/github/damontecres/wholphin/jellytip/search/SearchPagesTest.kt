package com.github.damontecres.wholphin.jellytip.search

import com.github.damontecres.wholphin.jellytip.discover.RequestState
import com.github.damontecres.wholphin.jellytip.search.SearchJson.channel
import com.github.damontecres.wholphin.jellytip.search.SearchJson.channelItem
import com.github.damontecres.wholphin.jellytip.search.SearchJson.collection
import com.github.damontecres.wholphin.jellytip.search.SearchJson.discover
import com.github.damontecres.wholphin.jellytip.search.SearchJson.episode
import com.github.damontecres.wholphin.jellytip.search.SearchJson.grouped
import com.github.damontecres.wholphin.jellytip.search.SearchJson.iptv
import com.github.damontecres.wholphin.jellytip.search.SearchJson.library
import com.github.damontecres.wholphin.jellytip.search.SearchJson.list
import com.github.damontecres.wholphin.jellytip.search.SearchJson.o
import com.github.damontecres.wholphin.jellytip.search.SearchJson.person
import com.github.damontecres.wholphin.jellytip.search.SearchJson.programme
import com.github.damontecres.wholphin.jellytip.search.SearchJson.section
import com.github.damontecres.wholphin.jellytip.search.SearchJson.today
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Search page's groups: from the new server, from today's, merged, and for a kid. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class SearchPagesTest {
    private val adult = SearchRights(limited = false, admin = false)
    private val admin = SearchRights(limited = false, admin = true)
    private val kid = SearchRights(limited = true, admin = true)

    private fun PageItem.name(): String =
        when (this) {
            is PageItem.Title -> r.title
            is PageItem.Episode -> e.title
            is PageItem.Programme -> o.title
            is PageItem.Channel -> c.channel.name
            is PageItem.Person -> r.title
            is PageItem.Collection -> r.title
            is PageItem.Listed -> l.name
        }

    private fun SearchPage.names(): List<Pair<GroupType, List<String>>> = groups.map { g -> g.type to g.items.map { it.name() } }

    private fun SearchPage.keys(): List<String> = listOfNotNull(best?.key) + groups.flatMap { g -> g.items.map { it.key } }

    private fun assertUniqueKeys(p: SearchPage) = assertEquals("a repeated key crashes the row", p.keys().distinct(), p.keys())

    private val everything =
        arrayOf(
            section("ready", library(2, "Salt Harbour Nights"), episode(30, 2, 3, "The Salt"), episode(30, 2, 4, "The Harbour"), iptv(31, "Harbour Lights")),
            section("live", programme(1, "Salt Cup", -30), channelItem(9, "Harbour Sport 9")),
            section("get", discover(40, "Salt Road")),
            section("people", person(50, "Ana Salt")),
            section("more", collection(60, "Salt Trilogy"), list("salt", "Best of Salt")),
        )

    // ---- the new server ----

    @Test
    fun sectionsInTheOrderGiven() {
        val p = SearchPages.toPage(grouped("salt", *everything, best = library(1, "Salt")), "salt", adult)
        assertEquals("Salt", p.best?.r?.title)
        assertEquals(
            listOf(
                GroupType.READY to listOf("Salt Harbour Nights", "The Salt", "The Harbour", "Harbour Lights"),
                GroupType.LIVE to listOf("Salt Cup", "Harbour Sport 9"),
                GroupType.GET to listOf("Salt Road"),
                GroupType.PEOPLE to listOf("Ana Salt"),
                GroupType.MORE to listOf("Salt Trilogy", "Best of Salt"),
            ),
            p.names(),
        )
        assertUniqueKeys(p)
        val live = SearchPages.toPage(grouped("salt fc", everything[1], everything[0]), "salt fc", adult)
        assertEquals(listOf(GroupType.LIVE, GroupType.READY), live.groups.map { it.type })
        assertNull(live.best)
    }

    @Test
    fun twoEpisodesOfOneShowAreTwoCards() {
        val p = SearchPages.toPage(grouped("salt", everything[0]), "salt", adult)
        assertEquals(2, p.groups.single().items.count { it is PageItem.Episode })
        assertEquals("Salt Harbour · S2 E3", SearchWords.episodeLine((p.groups.single().items[1] as PageItem.Episode).e))
        assertUniqueKeys(p)
    }

    @Test
    fun getItOnlyWhenTheServerSaysSo() {
        val no = SearchPages.toPage(grouped("salt", *everything, canGet = false), "salt", admin)
        assertFalse(no.canGet)
        assertFalse("an admin too: the server decides", no.groups.any { it.type == GroupType.GET })
        assertTrue(SearchPages.toPage(grouped("salt", *everything, canGet = true), "salt", adult).groups.any { it.type == GroupType.GET })
    }

    @Test
    fun aTitleUnderTheWrongHeadingIsDropped() {
        val p = SearchPages.toPage(grouped("salt", section("ready", discover(40, "Salt Road"), library(2, "Salt Nights")), canGet = false), "salt", adult)
        assertEquals(listOf(GroupType.READY to listOf("Salt Nights")), p.names())
    }

    // ---- merging ----

    @Test
    fun aLaterAnswerOnlyAdds() {
        val quick = SearchPages.toPage(grouped("salt", section("ready", library(2, "Salt Nights"), library(3, "Salt Days")), section("people", person(50, "Ana Salt"))), "salt", adult)
        val full =
            SearchPages.toPage(
                grouped(
                    "salt",
                    section("live", programme(1, "Salt Cup", -30)),
                    section("ready", iptv(31, "Salt Lights"), library(3, "Salt Days"), library(2, "Salt Nights")),
                    section("get", discover(40, "Salt Road")),
                    section("people", person(51, "Bo Salt"), person(50, "Ana Salt")),
                    best = library(1, "Salt"),
                ),
                "salt",
                adult,
            )
        val p = SearchPages.merge(quick, full)
        assertNull("nothing appears over what is on screen", p.best)
        assertEquals(
            listOf(
                GroupType.READY to listOf("Salt Nights", "Salt Days", "Salt", "Salt Lights"),
                GroupType.PEOPLE to listOf("Ana Salt", "Bo Salt"),
                GroupType.LIVE to listOf("Salt Cup"),
                GroupType.GET to listOf("Salt Road"),
            ),
            p.names(),
        )
        assertEquals("the keys on screen are the same ones", quick.keys(), p.keys().filter { it in quick.keys() })
        assertUniqueKeys(p)
        assertEquals("the same answer again changes nothing", p, SearchPages.merge(p, full))
    }

    @Test
    fun aTitleUnderGetItThatTurnsOutToBeHereStaysInPlaceAndPlays() {
        val quick = SearchPages.toPage(grouped("salt", section("get", discover(40, "Salt Road"), discover(41, "Salt Lane"))), "salt", adult)
        val p = SearchPages.merge(quick, SearchPages.toPage(grouped("salt", section("ready", iptv(40, "Salt Road"))), "salt", adult))
        assertEquals(quick.keys(), p.keys())
        assertTrue((p.groups.single().items[0] as PageItem.Title).r.isPlayable)
        // and the same copy once more is still one card
        val again = SearchPages.merge(p, SearchPages.toPage(grouped("salt", section("ready", iptv(40, "Salt Road"))), "salt", adult))
        assertEquals(p, again)
    }

    @Test
    fun aFollowUpDoesNotRepeatWhatIsHereUnderGetIt() {
        val cur = SearchPages.toPage(grouped("salt", best = library(40, "Salt Road")), "salt", adult)
        val p = SearchPages.merge(cur, SearchPages.toPage(grouped("salt", section("get", discover(40, "Salt Road"))), "salt", adult))
        assertEquals(listOf(cur.best!!.key), p.keys())
        assertTrue(p.best!!.r.isPlayable)
    }

    @Test
    fun aNewerRequestStateShowsInPlace() {
        val cur = SearchPages.toPage(grouped("salt", section("get", discover(40, "Salt Road"))), "salt", adult)
        val p = SearchPages.merge(cur, SearchPages.toPage(grouped("salt", section("get", discover(40, "Salt Road", requested = o("state" to "downloading", "progress" to 64)))), "salt", adult))
        val r = (p.groups.single().items.single() as PageItem.Title).r
        assertEquals("Downloading 64%", SearchWords.getWord(r))
    }

    // ---- Get it ----

    @Test
    fun getWords() {
        fun word(
            r: JSONObject,
            now: RequestState? = null,
        ) = SearchWords.getWord(SearchParse.result(r)!!, now)
        assertEquals("Get it", word(discover(1, "Salt")))
        assertEquals("Get the original", word(discover(1, "Salt", original = true)))
        assertEquals("Requested", word(discover(1, "Salt", requested = o("state" to "requested", "progress" to null))))
        assertEquals("Downloading 0%", word(discover(1, "Salt", requested = o("state" to "downloading", "progress" to 0))))
        assertEquals("asked for a moment ago, back on the page", "Requested", word(discover(1, "Salt"), RequestState("requested")))
        assertEquals("nothing known about it", "Get it", word(discover(1, "Salt"), RequestState("none")))
    }

    @Test
    fun theOriginalStandsBesideItsDub() {
        val said = SearchPages.toPage(grouped("salt", section("ready", iptv(40, "Salt Road", lang = "de")), section("get", discover(40, "Salt Road", original = true))), "salt", adult)
        // today's server does not say so
        val worked = SearchPages.toPage(today("salt", listOf(iptv(40, "Salt Road", lang = "de"), discover(40, "Salt Road"))), "salt", admin)
        // and the title that is not here may come in a later answer
        val late =
            SearchPages.merge(
                SearchPages.toPage(today("salt", listOf(iptv(40, "Salt Road", lang = "de"))), "salt", admin),
                SearchPages.toPage(today("salt", listOf(discover(40, "Salt Road"))), "salt", admin),
            )
        for (p in listOf(said, worked, late)) {
            val get = p.groups.single { it.type == GroupType.GET }.items.single() as PageItem.Title
            assertEquals("Get the original", SearchWords.getWord(get.r))
            assertUniqueKeys(p)
        }
        val german = SearchPages.toPage(today("salt", listOf(iptv(40, "Salt Road", lang = "de", originalLang = true), discover(40, "Salt Road"))), "salt", admin)
        assertFalse("a German film in German is the original", german.groups.any { it.type == GroupType.GET })
    }

    // ---- today's server ----

    @Test
    fun todaysAnswerMakesTheSameGroups() {
        val a =
            today(
                "salt",
                listOf(library(1, "Salt"), iptv(31, "Salt Lights"), person(50, "Ana Salt"), discover(40, "Salt Road"), collection(60, "Salt Trilogy"), library(2, "Salt Nights")),
                live = listOf(programme(1, "Salt Cup", -30)),
                channels = listOf(channel(9, "Harbour Sport 9")),
            )
        val p = SearchPages.toPage(a, "salt", admin)
        assertEquals("Salt", p.best?.r?.title)
        assertEquals(
            listOf(
                GroupType.READY to listOf("Salt Lights", "Salt Nights"),
                GroupType.LIVE to listOf("Salt Cup", "Harbour Sport 9"),
                GroupType.GET to listOf("Salt Road"),
                GroupType.PEOPLE to listOf("Ana Salt"),
                GroupType.MORE to listOf("Salt Trilogy"),
            ),
            p.names(),
        )
        assertUniqueKeys(p)
        assertFalse("not an admin: today's rule", SearchPages.toPage(a, "salt", adult).groups.any { it.type == GroupType.GET })
    }

    @Test
    fun todaysLiveFirstIsObeyedAndOnlyGuessedWhenAbsent() {
        val live = listOf(programme(1, "Salt FC v Harbour", -30))
        val films = listOf(library(1, "Salt"))
        val yes = SearchPages.toPage(today("salt", films, live, liveFirst = true), "salt", admin)
        assertEquals(GroupType.LIVE, yes.groups.first().type)
        assertNull(yes.best)
        val sport: JSONObject.() -> Unit = { getJSONObject("parsed").getJSONObject("filters").put("sport", "Soccer") }
        val no = SearchPages.toPage(today("salt", films, live, liveFirst = false, extra = sport), "salt", admin)
        assertEquals("Salt", no.best?.r?.title)
        assertEquals(GroupType.LIVE, SearchPages.toPage(today("salt", films, live, extra = sport), "salt", admin).groups.first().type)
        assertEquals("no live TV found: nothing to put first", "Salt", SearchPages.toPage(today("salt", films, liveFirst = true), "salt", admin).best?.r?.title)
    }

    @Test
    fun oneTitleInTwoPlacesIsOneCard() {
        val a =
            today("salt road", listOf(library(40, "Salt Road", year = 2011), iptv(41, "Salt Road", year = 2011, tmdb = null))) {
                put("groups", JSONArray().put(section("discover", o("tmdbId" to 40, "mediaType" to "movie", "title" to "Salt Road", "year" to 2011))))
            }
        val p = SearchPages.toPage(a, "salt road", admin)
        assertEquals("library", p.best?.r?.source)
        assertTrue(p.groups.isEmpty())
    }

    @Test
    fun onlyAStrongMatchLeads() {
        assertTrue(SearchPages.strong("The Salt Road", listOf("salt road")))
        assertTrue(SearchPages.strong("Salt Road", listOf("salt")))
        assertFalse("three letters are too few", SearchPages.strong("Salt Road", listOf("sal")))
        assertFalse(SearchPages.strong("A Long Salt Road", listOf("salt")))
        assertNull(SearchPages.toPage(today("salt", listOf(library(1, "A Long Salt Road"))), "salt", admin).best)
    }

    /** Real answers of today's server (names replaced), saved in phase 1b. */
    @Test
    fun capturedAnswers() {
        val captured = JSONObject(javaClass.classLoader!!.getResourceAsStream("jellytip/phase1b-server-captured.json")!!.bufferedReader().readText())

        fun page(
            name: String,
            words: String,
            rights: SearchRights = admin,
        ) = SearchPages.toPage(SearchParse.answer(captured.getJSONObject(name).toString()), words, rights).also { assertUniqueKeys(it) }

        val best = page("search_legacy_flags_off", "dune part two")
        assertEquals("library", best.best?.r?.source)
        assertEquals("listed twice by the server, shown once", 1, best.groups.single { it.type == GroupType.GET }.items.size)
        assertEquals("iptv", page("search_funny_games_admin", "funny games").best?.r?.source)
        assertEquals(listOf(GroupType.GET), page("search_discover_only_admin", "marty supreme").groups.map { it.type })
        assertTrue(page("search_discover_only_admin", "marty supreme", adult).isEmpty)
        val asked = page("search_discover_requested_admin", "marty supreme").groups.single().items.map { SearchWords.getWord((it as PageItem.Title).r) }
        assertEquals(listOf("Requested", "Downloading 64%"), asked)
        assertTrue(page("search_xyzzy", "xyzzy").isEmpty)
        assertEquals(1, page("search_nearmiss_nonadmin", "crimsn falcn", adult).nearMiss.size)
        assertTrue(page("search_legacy_flags_off", "dune part two", kid).groups.none { it.type == GroupType.GET })
    }

    // ---- kids ----

    @Test
    fun aKidNeverGetsMoreWhateverTheServerSends() {
        val sent =
            grouped(
                "salt",
                section("live", programme(1, "Salt Cup", -30), channelItem(9, "Harbour Sport 9")),
                section("ready", library(2, "Salt Nights"), library(3, "Harbour Days", via = "person"), library(4, "Harbour Dusk", via = "topic")),
                section("get", discover(40, "Salt Road")),
                section("people", person(50, "Ana Salt")),
                best = library(1, "Salt"),
                canGet = true,
            )
        val p = SearchPages.toPage(sent, "salt", kid)
        assertFalse(p.canGet)
        assertEquals("Salt", p.best?.r?.title)
        assertEquals(listOf(GroupType.READY to listOf("Salt Nights"), GroupType.PEOPLE to listOf("Ana Salt")), p.names())
        val old = today("salt", listOf(library(1, "Salt"), discover(40, "Salt Road")), listOf(programme(1, "Salt Cup", -30)), listOf(channel(9, "Harbour Sport 9")), liveFirst = true)
        val q = SearchPages.toPage(old, "salt", kid)
        assertFalse(q.canGet)
        assertTrue("$q", q.groups.none { it.type == GroupType.GET || it.type == GroupType.LIVE })
    }

    @Test
    fun wordsUnderTheCards() {
        assertEquals("2019 · Film", SearchWords.titleLine(SearchParse.result(library(1, "Salt"))!!))
        assertEquals("2019 · 3 seasons", SearchWords.titleLine(SearchParse.result(library(1, "Salt", kind = "series"))!!))
        assertEquals("Play", SearchWords.playWord("library"))
        assertEquals("Watch", SearchWords.playWord("iptv"))
        val p = SearchPages.toPage(grouped("salt", *everything, best = library(1, "Salt")), "salt", adult)
        assertEquals(1, SearchPages.positionOf(p, p.best!!.key))
        assertEquals(2, SearchPages.positionOf(p, p.groups[0].items[0].key))
        assertEquals(0, SearchPages.positionOf(p, "none"))
    }
}
