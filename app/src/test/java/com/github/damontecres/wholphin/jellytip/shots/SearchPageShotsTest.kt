package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.damontecres.wholphin.jellytip.search.PageItem
import com.github.damontecres.wholphin.jellytip.search.RunState
import com.github.damontecres.wholphin.jellytip.search.SearchActions
import com.github.damontecres.wholphin.jellytip.search.SearchAnswer
import com.github.damontecres.wholphin.jellytip.search.SearchContent
import com.github.damontecres.wholphin.jellytip.search.SearchHelp
import com.github.damontecres.wholphin.jellytip.search.SearchIdle
import com.github.damontecres.wholphin.jellytip.search.SearchJson.channelItem
import com.github.damontecres.wholphin.jellytip.search.SearchJson.collection
import com.github.damontecres.wholphin.jellytip.search.SearchJson.discover
import com.github.damontecres.wholphin.jellytip.search.SearchJson.grouped
import com.github.damontecres.wholphin.jellytip.search.SearchJson.iptv
import com.github.damontecres.wholphin.jellytip.search.SearchJson.library
import com.github.damontecres.wholphin.jellytip.search.SearchJson.list
import com.github.damontecres.wholphin.jellytip.search.SearchJson.o
import com.github.damontecres.wholphin.jellytip.search.SearchJson.person
import com.github.damontecres.wholphin.jellytip.search.SearchJson.programme
import com.github.damontecres.wholphin.jellytip.search.SearchJson.section
import com.github.damontecres.wholphin.jellytip.search.SearchJson.today
import com.github.damontecres.wholphin.jellytip.search.SearchPages
import com.github.damontecres.wholphin.jellytip.search.SearchParse
import com.github.damontecres.wholphin.jellytip.search.SearchRights
import com.github.damontecres.wholphin.jellytip.search.SearchRows
import com.github.damontecres.wholphin.jellytip.search.SearchStage
import com.github.damontecres.wholphin.jellytip.search.SearchView
import com.github.damontecres.wholphin.jellytip.search.focusedTag
import com.github.damontecres.wholphin.jellytip.search.hold
import com.github.damontecres.wholphin.jellytip.search.press
import com.github.damontecres.wholphin.jellytip.search.upcomingOf
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Search page in each of its states. Every title, person and channel is made up. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class SearchPageShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private val adult = SearchRights(limited = false, admin = true)

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private fun shot(
        name: String,
        view: SearchView,
        keys: List<Key> = emptyList(),
        lands: String? = null,
    ) {
        compose.setContent { SearchStage { SearchContent(view, SearchActions()) } }
        compose.waitForIdle()
        keys.forEach { compose.press(it) }
        if (lands != null) assertEquals(lands, compose.focusedTag())
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/search-page-$name.png")
    }

    private fun down(times: Int) = List(times) { Key.DirectionDown }

    private fun view(
        words: String,
        a: SearchAnswer,
        rights: SearchRights = adult,
    ) = SearchView(text = words, limited = rights.limited, run = RunState(words = words, shown = words, page = SearchPages.toPage(a, words, rights)), reminders = set(a))

    /** One reminder: the second programme of the answer. */
    private fun set(a: SearchAnswer) =
        (a.sections.orEmpty().flatMap { it.items }.filterIsInstance<PageItem.Programme>().map { it.o } + a.live)
            .filter { it.start > System.currentTimeMillis() / 1000 }
            .take(1)
            .map { upcomingOf(it).copy(reminderId = "r1") }

    private val ready =
        section(
            "ready",
            library(2, "Storm Watch", 2019, "series"),
            iptv(3, "The Long Storm", 2014),
            library(4, "Storm Riders", 2016, "series"),
            iptv(5, "Storm Light", 2021, lang = "de"),
            library(6, "A Very Long Title About a Storm at Sea", 2003),
            library(7, "Storm Harbour", 1998),
            library(8, "Eye of the Storm", 2008),
        )
    private val live = section("live", programme(1, "Storm v Harbour", -30), programme(2, "Storm Chasers", 26 * 60), channelItem(3, "Storm TV"))
    private val get =
        section(
            "get",
            discover(20, "Storm Road", 2024),
            discover(21, "Stormfront", 2022, requested = o("state" to "downloading", "progress" to 64)),
            discover(22, "Storm House", 2020, requested = o("state" to "requested", "progress" to null)),
            discover(5, "Storm Light", 2021, original = true),
        )
    private val people = section("people", person(30, "Ana Storm"), person(31, "Bo Storm"))
    private val more = section("more", collection(40, "Storm Trilogy"), list("storms", "Best storms at sea"))
    private val storm by lazy { view("storm", grouped("storm", ready, live, get, people, more, best = library(1, "Storm", 2009))) }

    private fun titles(vararg names: String) = names.mapIndexed { i, n -> PageItem.Title(SearchParse.result(library(700 + i, n, 2025 - i))!!) }

    @Test
    fun idle() {
        val on = SearchPages.toPage(grouped("x", section("live", programme(1, "Harbour Tonight", -20), programme(2, "Rovers v City", -50), programme(3, "The Quiet Kitchen", -10))), "x", adult).groups.single().items
        shot("idle", SearchView(idle = SearchIdle(on, titles("Glass Harbour", "Nine Lanterns", "The Orchard", "Low Tide", "Paper Moon Road", "Kestrel"), listOf("storm", "ana storm", "harbour sport"))))
    }

    @Test
    fun results() = shot("results", storm, down(1), lands = "storm|best/play")

    @Test
    fun resultsGetIt() = shot("results-get-it", storm, down(4), lands = "storm|get/film:discover:20")

    @Test
    fun resultsEnd() {
        compose.setContent { SearchStage { SearchContent(storm, SearchActions()) } }
        compose.waitForIdle()
        assertEquals(SearchRows.HELPER, compose.hold(Key.DirectionDown).last())
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/search-page-results-end.png")
    }

    @Test
    fun sport() =
        shot(
            "sport",
            view("storm rugby", grouped("storm rugby", section("live", programme(1, "Storm v Harbour", -30), programme(4, "Storm v Rovers", 90), programme(5, "Storm v City", 30 * 60), channelItem(3, "Harbour Sport 3")), section("ready", library(50, "Season of Storm", 2018, "series"), iptv(51, "Storm: The Final", 2020)))),
            down(1),
        )

    @Test
    fun sportRemind() =
        shot(
            "sport-remind",
            view("storm rugby", grouped("storm rugby", section("live", programme(4, "Storm v Rovers", 90), programme(5, "Storm v City", 30 * 60), programme(1, "Storm v Harbour", -30)))),
            listOf(Key.DirectionDown, Key.DirectionRight),
        )

    @Test
    fun nothing() =
        shot(
            "nothing",
            view("stromm lihgt", SearchParse.answer("""{"q":"stromm lihgt","groups":[],"results":[],"nearMiss":[{"title":"Storm Light","year":2021,"kind":"film"}]}""")),
            down(1),
        )

    @Test
    fun failure() = shot("failure", storm.copy(text = "harbour", run = storm.run.copy(words = "harbour", failed = true)), down(1), lands = "search-retry")

    @Test
    fun helper() {
        val asked = view("a lighthouse keeper in a storm", grouped("a lighthouse keeper in a storm", section("ready", library(60, "The Keeper", 2017))))
        shot("helper", asked.copy(help = SearchHelp(open = true, reply = "Films about lonely lighthouses", cards = titles("The Lamp Room", "Rock Island", "Fog Signal", "Keeper of the Light", "Tidewater"))), down(3))
    }

    @Test
    fun kids() =
        shot(
            "kids",
            view("storm", grouped("storm", ready, live, get, people, best = library(1, "Storm", 2009)), SearchRights(limited = true, admin = false)),
            down(2),
        )

    @Test
    fun todaysServer() =
        shot(
            "todays-server",
            view(
                "storm",
                today(
                    "storm",
                    listOf(library(1, "Storm", 2009), library(2, "Storm Watch", 2019, "series"), iptv(3, "The Long Storm", 2014), discover(20, "Storm Road", 2024), person(30, "Ana Storm")),
                    live = listOf(programme(1, "Storm v Harbour", -30)),
                    channels = listOf(com.github.damontecres.wholphin.jellytip.search.SearchJson.channel(3, "Storm TV")),
                ),
            ),
            down(2),
        )
}
