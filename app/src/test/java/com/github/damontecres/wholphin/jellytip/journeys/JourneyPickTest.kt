package com.github.damontecres.wholphin.jellytip.journeys

import android.content.Context
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.JellyfinUser
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.household.Household
import com.github.damontecres.wholphin.jellytip.household.HouseholdPerson
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import com.github.damontecres.wholphin.jellytip.household.JellytipHouseholdService
import com.github.damontecres.wholphin.jellytip.iptv.IptvProgress
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules
import com.github.damontecres.wholphin.services.FavoriteWatchManager
import com.github.damontecres.wholphin.services.ImageUrlService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.nav.Destination
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.jellyfin.sdk.model.api.ImageType
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import kotlin.random.Random

/** The film a journey offers: the rule ([JourneyPick]), the visit's one answer ([JourneyPicks]), and that the film shown is the one played. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JourneyPickTest {
    private fun film(
        id: Int,
        seen: Boolean = false,
        skipped: Boolean = false,
        source: JvSource = JvSource.LIBRARY,
        resume: Boolean = false,
        resumeAt: Long? = null,
        iptv: IptvVodItem? = null,
    ) = JvStep(id, id, "Film $id", 2000, 100, null, null, source, "%032x".format(id), iptv, seen, false, skipped, "x://poster$id", "x://art$id", resume, resumeAt)

    private fun films(n: Int) = (1..n).map { film(it) }

    private fun journey(
        steps: List<JvStep>,
        id: String = "cur:harbour",
    ) = JvJourney(JvSummary(id, "curated", "Harbours", true, "active", 0, steps.size, steps.size, null, null, 0, "Film 1", null), null, null, steps)

    private var user: String? = "anna"
    private var now = 1_000_000L
    private val prefs by lazy { ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("jv-pick-test", Context.MODE_PRIVATE) }

    /** An app start: the visit's films are gone, what was offered before is still on the device. */
    private fun start(seed: Int = 7) = JourneyPicks(prefs, { user }, Random(seed)) { now }

    private fun JourneyPicks.ask(
        steps: List<JvStep>,
        saved: List<String>? = null,
    ) = offer(user, journey(steps), saved).pick

    /** Away from Home for [min] minutes and back. */
    private fun JourneyPicks.away(min: Int) {
        homeLeft()
        now += min * 60_000L
        homeShown()
    }

    @Before
    fun setUp() {
        prefs.edit().clear().commit()
    }

    @After
    fun tearDown() {
        unmockkObject(JellytipApi.Companion)
        Dispatchers.resetMain()
    }

    // ---- the rule ----

    @Test
    fun `every film comes up over many visits`() {
        val offered = (1..60).map { start(it).ask(films(8)) }
        assertEquals((1..8).map { "tmdb:$it" }.toSet(), offered.toSet())
    }

    @Test
    fun `a film offered lately does not come back`() {
        val offered = (1..80).map { start(it).ask(films(9))!! }
        // 9 films: not one of the last 4
        offered.windowed(5).forEach { assertEquals("offered again too soon: $it", 5, it.toSet().size) }
        // Two films left: they take turns
        prefs.edit().clear().commit()
        val two = (1..20).map { start(it).ask(films(2))!! }
        two.windowed(2).forEach { assertNotEquals(it[0], it[1]) }
    }

    @Test
    fun `a started film goes first, the newest of several`() {
        val steps = films(8).map { if (it.n == 3) it.copy(resume = true, resumeAt = 100) else if (it.n == 6) it.copy(resume = true, resumeAt = 200) else it }
        repeat(20) { assertEquals("tmdb:6", start(it).ask(steps)) }
        // Without a time: the first of them
        val noTime = films(8).map { if (it.n == 3 || it.n == 6) it.copy(resume = true) else it }
        repeat(20) { assertEquals("tmdb:3", start(it).ask(noTime)) }
        // Started during the visit: goes on with that one
        val picks = start()
        assertNotEquals("tmdb:6", picks.ask(films(8).map { if (it.n == 6) it.copy(skipped = true) else it }))
        assertEquals("tmdb:6", picks.ask(steps))
        // Seen since: not offered
        assertNotEquals("tmdb:6", start().ask(steps.map { if (it.n == 6) it.copy(seen = true) else it }))
    }

    @Test
    fun `only the server says a film was started`() {
        assertTrue("an older server says nothing", (1..40).map { start(it).ask(films(6)) }.toSet().size > 1)
        // A place the TV has itself may be months old: it does not hold the journey on that film
        val copy = IptvVodItem(id = "p1:m:4", kind = "movie", tmdbId = 4, title = "Film 4", year = 2000, quality = emptyList(), poster = null, backdrop = null, overview = "", rating = null, providerName = null, progress = IptvProgress(1800.0, 6000.0, false))
        val old = films(6).map { if (it.n == 4) film(4, source = JvSource.IPTV, iptv = copy) else it }
        assertTrue((1..40).map { start(it).ask(old) }.toSet().size > 1)
    }

    @Test
    fun `a started film goes before the visit's film and his own order`() {
        val picks = start()
        val first = picks.ask(films(6))!!
        val other = if (first == "tmdb:4") 5 else 4
        val started = films(6).map { it.copy(resume = it.n == other) }
        assertEquals("tmdb:$other", picks.ask(started))
        assertEquals("tmdb:$other", picks.ask(started, listOf("tmdb:6", "tmdb:1", "tmdb:2", "tmdb:3", "tmdb:4", "tmdb:5")))
    }

    @Test
    fun `films seen since take no place among the last offered`() {
        // Offered lately, oldest first: 1 to 4. Then 3 and 4 were watched: of the 6 left, 1 and 2 were still offered lately
        prefs.edit().putString("offered.anna.cur:harbour", """["tmdb:1","tmdb:2","tmdb:3","tmdb:4"]""").commit()
        val steps = films(8).map { it.copy(seen = it.n == 3 || it.n == 4) }
        val saved = prefs.getString("offered.anna.cur:harbour", null)
        repeat(40) {
            prefs.edit().putString("offered.anna.cur:harbour", saved).commit()
            assertTrue(start(it).ask(steps) !in setOf("tmdb:1", "tmdb:2"))
        }
        val kept = JourneyOrder.decode(prefs.getString("offered.anna.cur:harbour", null))!!
        assertEquals(listOf("tmdb:1", "tmdb:2"), kept.take(2))
        assertEquals(3, kept.size)
    }

    @Test
    fun `his own order is followed, not shuffled`() {
        val his = listOf("tmdb:5", "tmdb:2", "tmdb:1", "tmdb:3", "tmdb:4", "tmdb:6")
        repeat(20) { assertEquals("tmdb:5", start(it).ask(films(6), his)) }
        val seen = films(6).map { if (it.n == 5) it.copy(seen = true) else it }
        repeat(20) { assertEquals("tmdb:2", start(it).ask(seen, his)) }
        assertTrue("following his order offers nothing at random", prefs.all.isEmpty())
    }

    @Test
    fun `one film, only skipped films, none left`() {
        val one = films(5).map { it.copy(seen = it.n != 4) }
        repeat(5) { assertEquals("tmdb:4", start(it).ask(one)) }
        // Skipped ones only when nothing else is left
        val mixed = films(4).map { it.copy(skipped = it.n <= 2) }
        assertEquals(setOf("tmdb:3", "tmdb:4"), (1..20).map { start(it).ask(mixed) }.toSet())
        val skipped = films(4).map { it.copy(seen = it.n > 2, skipped = it.n <= 2) }
        assertEquals(setOf("tmdb:1", "tmdb:2"), (1..20).map { start(it).ask(skipped) }.toSet())
        // Not here: never offered
        val here = listOf(film(1, source = JvSource.GETTABLE), film(2, source = JvSource.MISSING), film(3))
        repeat(5) { assertEquals("tmdb:3", start(it).ask(here)) }
        assertNull(start().ask(films(4).map { it.copy(seen = true) }))
    }

    // ---- the visit ----

    @Test
    fun `the film stays for the visit and changes after a long time away`() {
        val picks = start()
        picks.homeShown()
        val first = picks.ask(films(12))
        repeat(30) { assertEquals(first, picks.ask(films(12))) }
        repeat(5) {
            picks.away(29)
            assertEquals("29 minutes away", first, picks.ask(films(12)))
        }
        val visit = picks.visit.value
        picks.away(31)
        assertEquals("Home asks again", visit + 1, picks.visit.value)
        assertNotEquals("a new visit", first, picks.ask(films(12)))
    }

    @Test
    fun `seen or skipped meanwhile, another film is offered at once`() {
        val picks = start()
        val first = picks.ask(films(6))
        val seen = films(6).map { if ("tmdb:${it.n}" == first) it.copy(seen = true) else it }
        val second = picks.ask(seen)
        assertNotEquals(first, second)
        val skipped = seen.map { if ("tmdb:${it.n}" == second) it.copy(skipped = true) else it }
        val third = picks.ask(skipped)
        assertTrue(third != null && third != first && third != second)
        assertEquals("and that one stays", third, picks.ask(skipped))
    }

    @Test
    fun `each person has their own film and their own time away`() {
        val picks = start()
        val base = journey(films(12)).summary
        picks.homeShown()
        val annas = picks.ask(films(12))
        assertEquals(annas, picks.slide(base)?.nowKey)
        user = "ben"
        picks.homeShown()
        assertNull("nothing of Anna's on Ben's Home", picks.slide(base))
        assertNull(picks.of(base.id))
        assertNull(picks.card(base).nowTitle)
        // Ben has seen every film but one: his film, and Anna's stays hers
        assertEquals("tmdb:12", picks.ask(films(12).map { it.copy(seen = it.n < 12) }))
        now += 20 * 60_000L
        user = "anna"
        picks.homeShown()
        assertEquals(annas, picks.slide(base)?.nowKey)
        assertEquals("20 minutes away", annas, picks.ask(films(12)))
        user = "ben"
        picks.homeShown()
        now += 40 * 60_000L
        user = "anna"
        picks.homeShown()
        assertNull("40 minutes away: a new visit", picks.of(base.id))
        assertEquals(setOf("offered.anna.cur:harbour", "offered.ben.cur:harbour"), prefs.all.keys)
        // Nobody known yet: the journey's own order, nothing kept
        user = null
        assertEquals("tmdb:1", picks.offer(null, journey(films(12), "cur:other"), null).pick)
        assertNull(picks.slide(base))
        assertEquals(2, prefs.all.size)
    }

    // ---- what the lines say ----

    @Test
    fun `progress counts the seen films wherever they are`() {
        val steps = films(10).map { it.copy(seen = it.n == 5 || it.n == 9) }
        val picks = start()
        picks.ask(steps)
        val s = picks.slide(journey(steps).summary)!!
        assertEquals("2 of 10 seen", JourneysV1.progressLabel(s))
        assertEquals("HARBOURS · 2 OF 10 SEEN", JourneysV1.kicker(s.title, s.done, s.total))
        assertEquals("2 of 10 seen", JellytipStageRules.journeySlot(JellytipStageRules.ActiveJourney(s.id, s.title, s.nowTitle!!, s.done, s.total)).time)
        assertEquals("10 films · 8 unseen ready · 2 watched", JourneyChoice.counts(JourneyChoice.groups(steps, null)))
        // The picture is the offered film's too
        assertEquals("x://art" + s.nowKey!!.removePrefix("tmdb:"), s.backdrop)
    }

    @Test
    fun `a card names no film until its steps are here`() {
        val picks = start()
        val base = journey(films(5)).summary
        assertEquals("Film 1", base.nowTitle)
        assertNull(picks.card(base).nowTitle)
        assertNull("nor does Home", picks.slide(base))
        val key = picks.ask(films(5))!!
        assertEquals("Film " + key.removePrefix("tmdb:"), picks.card(base).nowTitle)
    }

    // ---- the film shown is the film played (real service, holder and view models; the server answers from [server]) ----

    private val anna = UUID.randomUUID()
    private val ben = UUID.randomUUID()
    private var signedIn: UUID = anna
    private val server = HashMap<String, List<JvStep>>()
    private val sent = mutableListOf<String>()
    private val went = mutableListOf<Destination>()
    private val nav = mockk<NavigationManager>(relaxed = true)
    private var onAsk: () -> Unit = {}

    /** The server refuses what is sent; and the row of each journey ("yours" unless said otherwise). */
    private var refuses = false

    /** No answer to a journey asked for. */
    private var offline = false
    private val inStart = mutableSetOf<String>()
    private val images =
        mockk<ImageUrlService> {
            every { getItemImageUrl(any<UUID>(), any<ImageType>(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } answers { "lib://" + firstArg<UUID>() }
        }

    private fun answer(id: String): JSONObject {
        val steps = server.getValue(id)
        return JSONObject()
            .put("id", id)
            .put("title", "Harbours")
            .put("status", "active")
            .put("done", steps.count { it.seen })
            .put("total", steps.size)
            .put("nowIndex", 0)
            .put("nowTitle", "Film 1")
            .put(
                "steps",
                JSONArray(
                    steps.map {
                        JSONObject().put("n", it.n).put("tmdbId", it.tmdbId).put("title", it.title).put("source", "library").put("itemId", it.itemId).put("seen", it.seen).put("skipped", it.skipped).put("resume", it.resume)
                    },
                ),
            )
    }

    private fun service(): Pair<JellytipJourneysV1Service, JellytipApi> {
        val api = mockk<JellytipApi>(relaxed = true)
        every { api.currentUserKey() } answers { "token-$signedIn" }
        coEvery { api.companionBase() } returns "https://api.example"
        coEvery { api.libraryResumeMsOrNull(any()) } returns 0L
        coEvery { api.userCall(any(), any(), any(), any(), any()) } answers {
            val path = firstArg<String>()
            val body = secondArg<String?>()
            when {
                body != null -> {
                    synchronized(sent) { sent += path.substringAfterLast('/') + " " + body }
                    val o = JSONObject(body)
                    if (!refuses && o.optString("type") == "skip") {
                        val id = java.net.URLDecoder.decode(path.substringBeforeLast('/').substringAfterLast('/'), "UTF-8")
                        server[id] = server.getValue(id).map { if (it.tmdbId == o.getInt("tmdbId")) it.copy(skipped = true) else it }
                    }
                    if (refuses) 500 to "" else 200 to "{}"
                }
                offline -> null
                path == "v1/journeys" ->
                    200 to
                        JSONObject()
                            .put("active", "cur:harbour")
                            .put("journeys", JSONArray(server.keys.sorted().map { answer(it) }))
                            .put("rows", JSONObject().put("yours", JSONArray(server.keys.sorted() - inStart)).put("start", JSONArray(inStart.sorted())))
                            .toString()
                else -> {
                    val out = 200 to answer(java.net.URLDecoder.decode(path.substringAfterLast('/'), "UTF-8")).toString()
                    onAsk()
                    out
                }
            }
        }
        val people = mockk<ServerRepository>(relaxed = true)
        every { people.currentUser } answers { JellyfinUser(id = signedIn, name = null, serverId = UUID(0, 1), accessToken = null) }
        JourneyMarks.clear()
        val app = ApplicationProvider.getApplicationContext<Context>()
        app.getSharedPreferences(JellytipJourneyOrderStore.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        every { nav.navigateToChecked(any(), any()) } answers {
            went += firstArg<Destination>()
            true
        }
        every { nav.navigateTo(any(), any()) } answers { went += firstArg<Destination>() }
        mockkObject(JellytipApi.Companion)
        every { JellytipApi.shared } returns api
        return JellytipJourneysV1Service(api, app, JellytipJourneyOrderStore(app, people), images, watch) to api
    }

    /** Library films marked watched; [watch] fails while the server [refuses]. */
    private val markedInLibrary = mutableListOf<UUID>()
    private val watch =
        mockk<FavoriteWatchManager> {
            coEvery { setWatched(any(), any()) } answers {
                if (refuses) throw IllegalStateException("refused")
                synchronized(markedInLibrary) { markedInLibrary += firstArg<UUID>() }
                JourneyMarks.note(JellytipApi.shared!!.currentUserKey(), firstArg<UUID>().toString(), secondArg())
                mockk(relaxed = true)
            }
        }
    private var household = JvPeople(null, null)
    private val householdService: JellytipHouseholdService =
        mockk<JellytipHouseholdService> {
            coEvery { people() } answers { listOfNotNull(household.id?.let { HouseholdPerson(Household.hex(it), household.name!!) }) }
            coEvery { seen(any()) } answers { household.seen }
        }

    private fun pathModel(
        service: JellytipJourneysV1Service,
        api: JellytipApi,
    ) = JellytipJourneyV1ViewModel(service, api, nav, householdService)

    private fun played(key: String?) = Destination.Playback(UUID(0, key!!.removePrefix("tmdb:").toLong()), 0L)

    @Test
    fun `Home, the Journeys page and the path page show one film, and Play plays it`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server["cur:harbour"] = films(12)
        val (service, api) = service()
        repeat(6) { round ->
            went.clear()
            val hub = JellytipJourneysV1ViewModel(service, api, nav)
            hub.load()
            val hero = hub.state.value.hero!!
            val home = service.picks.slide(journey(films(12)).summary)!!
            val path = pathModel(service, api)
            path.load("cur:harbour")
            val onPath = (path.state.value.load as JvLoad.Ok).value
            val shown = home.nowKey
            assertNotNull(shown)
            assertEquals("hero", shown, hero.pick)
            assertEquals("card", home.nowTitle, hub.card(hero.summary).nowTitle)
            assertEquals("path page", shown, onPath.pick)

            playTonight(home, CoroutineScope(Dispatchers.Unconfined), nav)
            hub.play(hero, JourneyOrder.tonightOrig(hero)!!)
            // The page opens with that film large, and its Play plays it
            assertEquals("large on the path page", shown, JourneyChoice.startKey(onPath, JourneyChoice.groups(onPath.steps, null), null))
            path.play(onPath, JourneyOrder.tonightOrig(onPath)!!)
            assertEquals("round $round", listOf(played(shown), played(shown), played(shown)), went)
            hub.viewModelScope.cancel()
            path.viewModelScope.cancel()
            // The film was watched: the next round offers another
            server["cur:harbour"] = server.getValue("cur:harbour").map { if ("tmdb:${it.n}" == shown) it.copy(seen = true) else it }
        }
    }

    @Test
    fun `pictures are the offered film's or none`() {
        // The server's pictures are its first unseen film's
        val base = journey(films(3)).summary.copy(poster = "first poster", backdrop = "first art")
        val picks = start()
        assertNull("steps not here: no poster of some film", picks.card(base).poster)
        assertEquals("a journey not started keeps its cover", "first poster", picks.card(base.copy(status = "none")).poster)
        // The offered film has no pictures: none, not the first film's
        val bare = films(3).map { if (it.n == 3) it.copy(poster = null, backdrop = null) else it.copy(seen = true) }
        picks.offer("anna", journey(bare).copy(summary = base), null)
        assertNull(picks.card(base).poster)
        assertNull(picks.slide(base)!!.backdrop)
        // A library film without TMDB art has its own backdrop from the library
        server["cur:harbour"] = films(4)
        val (service, _) = service()
        runBlocking { service.journey("cur:harbour") }
        val home = service.picks.slide(base)!!
        assertEquals("lib://" + UUID(0, home.nowKey!!.removePrefix("tmdb:").toLong()), home.backdrop)
    }

    @Test
    fun `the cards of all his journeys name their film`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        listOf("cur:harbour", "cur:rail", "cur:tide").forEach { server[it] = films(6) }
        val (service, api) = service()
        val hub = JellytipJourneysV1ViewModel(service, api, nav)
        hub.load()
        val cards = (hub.state.value.home as JvLoad.Ok).value.journeys.values.map { hub.card(it) }
        assertEquals(3, cards.size)
        cards.forEach { assertEquals("Film " + it.nowKey!!.removePrefix("tmdb:"), it.nowTitle) }
        hub.viewModelScope.cancel()
    }

    @Test
    fun `Home never plays a film its button did not name`() {
        server["cur:harbour"] = films(6)
        val (service, _) = service()
        runBlocking { service.journey("cur:harbour") }
        val home = service.picks.slide(journey(films(6)).summary)!!
        // Seen on the phone since: the journey's page, not some other film
        server["cur:harbour"] = films(6).map { if ("tmdb:${it.n}" == home.nowKey) it.copy(seen = true) else it }
        playTonight(home, CoroutineScope(Dispatchers.Unconfined), nav)
        assertEquals(listOf<Destination>(Destination.JellytipJourney("cur:harbour", v1 = true)), went)
        // Another one started elsewhere: the film named still plays
        went.clear()
        server["cur:harbour"] = films(6).map { it.copy(resume = "tmdb:${it.n}" != home.nowKey) }
        playTonight(home, CoroutineScope(Dispatchers.Unconfined), nav)
        assertEquals(listOf<Destination>(played(home.nowKey)), went)
    }

    @Test
    fun `Skip puts another film everywhere at once, also a started one, and a skip that was not saved is put back`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        for (refused in listOf(false, true)) {
            refuses = refused
            sent.clear()
            // He gave film 4 up: it holds the journey until he skips it
            server["cur:harbour"] = films(6).map { it.copy(resume = it.n == 4) }
            val (real, api) = service()
            val service = spyk(real)
            val path = pathModel(service, api)
            path.load("cur:harbour")

            fun onPath() = (path.state.value.load as JvLoad.Ok).value
            assertEquals("tmdb:4", onPath().pick)
            val next = path.skip(onPath(), 3)
            assertNotNull(next)
            assertTrue("another film", next != "tmdb:4")
            if (!refused) {
                assertEquals(next, onPath().pick)
                assertEquals("Home too", next, service.picks.slide(journey(films(6)).summary)?.nowKey)
            }
            verify(timeout = 5_000) { service.toast(if (refused) "Couldn't save that. Try again." else "Skipped Film 4") }
            assertEquals(listOf("event " + JSONObject().put("type", "skip").put("tmdbId", 4)), synchronized(sent) { sent.toList() })
            // The server's own answer afterwards says the same
            val until = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < until && onPath().steps[3].skipped == refused) Thread.sleep(20)
            assertEquals(!refused, onPath().steps[3].skipped)
            assertEquals(if (refused) "tmdb:4" else next, onPath().pick)
            path.viewModelScope.cancel()
        }
    }

    @Test
    fun `skipping the last film says so`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server["cur:harbour"] = films(3).map { it.copy(seen = it.n == 1) }
        val (real, api) = service()
        val service = spyk(real)
        val path = pathModel(service, api)
        path.load("cur:harbour")

        fun onPath() = (path.state.value.load as JvLoad.Ok).value
        for (toast in listOf(null, "That was the last one. Skipped films can come up again.")) {
            val at = JourneyOrder.tonightOrig(onPath())!!
            val title = onPath().steps[at].title
            path.skip(onPath(), at)
            verify(timeout = 5_000) { service.toast(toast ?: "Skipped $title") }
        }
        assertNotNull("one is offered again", onPath().pick)
        path.viewModelScope.cancel()
    }

    @Test
    fun `an answer from before a skip does not bring the film back`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server["cur:harbour"] = films(6)
        val (real, api) = service()
        val service = spyk(real)
        val sending = CompletableDeferred<Boolean>()
        coEvery { service.skip(any(), any()) } coAnswers { sending.await() }
        val path = pathModel(service, api)
        path.load("cur:harbour")

        fun onPath() = (path.state.value.load as JvLoad.Ok).value
        val first = JourneyOrder.tonightOrig(onPath())!!
        val next = path.skip(onPath(), first)
        path.pause()
        path.load("cur:harbour") // back from a details page while the skip is on its way
        assertTrue(onPath().steps[first].skipped)
        assertEquals(next, onPath().pick)
        path.viewModelScope.cancel()
    }

    /** A path page whose Play waits for the saved place until [place] is completed. */
    private fun waitingPath(place: CompletableDeferred<Long?>): JellytipJourneyV1ViewModel {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server["cur:harbour"] = films(6)
        val (service, api) = service()
        coEvery { api.libraryResumeMsOrNull(any()) } coAnswers { place.await() }
        return pathModel(service, api).also { it.load("cur:harbour") }
    }

    private fun JellytipJourneyV1ViewModel.shown() = (state.value.load as JvLoad.Ok).value

    /** The journey is told of a play after the film opened, from another thread. */
    private fun plays() = synchronized(sent) { sent.filter { it.contains("\"play\"") } }

    @Test
    fun `Skip while Play still waits for the saved place, the film does not start`() {
        // The film he pressed Play on, and another one: either way he went on choosing
        for (skipped in listOf(2, 4)) {
            went.clear()
            sent.clear()
            val place = CompletableDeferred<Long?>()
            val path = waitingPath(place)
            path.play(path.shown(), 2)
            path.skip(path.shown(), skipped)
            place.complete(0L)
            assertEquals("skipped film ${skipped + 1}", emptyList<Destination>(), went)
            Thread.sleep(200)
            assertEquals(emptyList<String>(), plays())
            path.viewModelScope.cancel()
        }
    }

    @Test
    fun `after a Skip the next film plays at once, not only when the old wait is over`() {
        val place = CompletableDeferred<Long?>()
        val path = waitingPath(place)
        path.play(path.shown(), 2)
        path.skip(path.shown(), 2)
        path.play(path.shown(), 3)
        place.complete(0L)
        assertEquals(listOf<Destination>(played("tmdb:4")), went)
        path.viewModelScope.cancel()
    }

    @Test
    fun `without a Skip the film starts when its place is there, also after a second OK`() {
        val place = CompletableDeferred<Long?>()
        val path = waitingPath(place)
        path.play(path.shown(), 2)
        path.play(path.shown(), 2) // does nothing
        assertEquals(emptyList<Destination>(), went)
        place.complete(0L)
        assertEquals(listOf<Destination>(played("tmdb:3")), went)
        path.viewModelScope.cancel()
    }

    @Test
    fun `a second OK does not hide the waiting Play from Skip`() {
        val place = CompletableDeferred<Long?>()
        val path = waitingPath(place)
        path.play(path.shown(), 2)
        path.play(path.shown(), 2)
        path.skip(path.shown(), 2)
        place.complete(0L)
        assertEquals(emptyList<Destination>(), went)
        path.viewModelScope.cancel()
    }

    // ---- Mark watched, and who is watching ----

    private fun until(check: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end && !check()) Thread.sleep(20)
    }

    @Test
    fun `Mark watched moves the film at once and an older answer does not bring it back`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server["cur:harbour"] = films(6)
        val (real, api) = service()
        val service = spyk(real)
        val path = pathModel(service, api)
        path.load("cur:harbour")
        val at = JourneyOrder.tonightOrig(path.shown())!!
        val title = path.shown().steps[at].title
        path.markWatched(path.shown(), at)
        assertTrue("at once", path.shown().steps[at].seen)
        assertNotEquals("Home offers another", "tmdb:${at + 1}", service.picks.slide(journey(films(6)).summary)?.nowKey)
        verify(timeout = 5_000) { service.toast("Marked $title as watched") }
        assertEquals(listOf(UUID(0, at + 1L)), synchronized(markedInLibrary) { markedInLibrary.toList() })
        // The server keeps its library answer for a minute: still unseen there
        path.pause()
        path.load("cur:harbour")
        assertTrue("an old answer", path.shown().steps[at].seen)
        assertEquals(listOf(at), path.shown().steps.indices.filter { path.shown().steps[it].seen })
        path.viewModelScope.cancel()
    }

    /** He leaves the page within the minute the server keeps its old answer: nobody offers the film again. */
    @Test
    fun `a marked film stays watched on a page opened again, and taking the mark back shows at once`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server["cur:harbour"] = films(3)
        val (real, api) = service()
        val service = spyk(real)
        val path = pathModel(service, api)
        path.load("cur:harbour")
        val at = JourneyOrder.tonightOrig(path.shown())!!
        val offered = path.markWatched(path.shown(), at)
        assertEquals("the film Home has now", service.picks.slide(journey(films(3)).summary)?.nowKey, offered)
        verify(timeout = 5_000) { service.toast(any()) }
        path.viewModelScope.cancel()
        val again = pathModel(service, api)
        again.load("cur:harbour")
        assertTrue("opened again", again.shown().steps[at].seen)
        assertNotEquals("tmdb:${at + 1}", again.shown().pick)
        // The wrong film: he sets it back on its own page
        JourneyMarks.note(api.currentUserKey(), UUID(0, at + 1L).toString(), false)
        again.load("cur:harbour")
        until { !again.shown().steps[at].seen }
        assertTrue("taken back", !again.shown().steps[at].seen)
        again.viewModelScope.cancel()
    }

    @Test
    fun `his own mark counts until the server agrees, or the minute is over, and for him only`() {
        val st = film(7)
        JourneyMarks.note("anna", st.itemId!!, true)
        assertTrue(JourneyMarks.over("anna", listOf(st)).single().seen)
        assertTrue(!JourneyMarks.over("ben", listOf(st)).single().seen)
        // The server has it: a later "unseen" is a newer word
        JourneyMarks.over("anna", listOf(st.copy(seen = true)))
        assertTrue(!JourneyMarks.over("anna", listOf(st)).single().seen)
        JourneyMarks.note("anna", st.itemId!!, true)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(JourneyMarks.HOLDS_MS))
        assertTrue(!JourneyMarks.over("anna", listOf(st)).single().seen)
    }

    @Test
    fun `a mark that was not saved is put back and said`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server["cur:harbour"] = films(6)
        val (real, api) = service()
        val service = spyk(real)
        val path = pathModel(service, api)
        path.load("cur:harbour")
        refuses = true
        path.markWatched(path.shown(), 2)
        verify(timeout = 5_000) { service.toast("Couldn't save that. Try again.") }
        until { !path.shown().steps[2].seen }
        assertTrue("back with the unseen ones", !path.shown().steps[2].seen)
        // And it can be tried again
        refuses = false
        path.markWatched(path.shown(), 2)
        verify(timeout = 5_000) { service.toast("Marked Film 3 as watched") }
        assertTrue(path.shown().steps[2].seen)
        path.viewModelScope.cancel()
    }

    /** No connection: the save fails and so does the question what the server has. The film must not stay among the watched ones. */
    @Test
    fun `a mark that was not saved is put back without the server's answer`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server["cur:harbour"] = films(6)
        val (real, api) = service()
        val service = spyk(real)
        val path = pathModel(service, api)
        path.load("cur:harbour")
        refuses = true
        offline = true
        path.markWatched(path.shown(), 2)
        verify(timeout = 5_000) { service.toast("Couldn't save that. Try again.") }
        until { !path.shown().steps[2].seen }
        assertTrue("back with the unseen ones", !path.shown().steps[2].seen)
        path.viewModelScope.cancel()
    }

    @Test
    fun `an IPTV film is marked by its own route, a series and a film not here not at all`() {
        val (service, _) = service()
        val vod = IptvVodItem(id = "p1:m:7", kind = "movie", tmdbId = 7, title = "Signal Road", year = 2019, quality = emptyList(), poster = null, backdrop = null, overview = "", rating = null, providerName = null, progress = null)
        val st = film(7, source = JvSource.IPTV, iptv = vod).copy(itemId = null)
        assertTrue(runBlocking { service.markWatched(st) })
        assertEquals(listOf("played " + JSONObject().put("id", "p1:m:7").put("played", true)), synchronized(sent) { sent.toList() })
        refuses = true
        assertEquals(false, runBlocking { service.markWatched(st) })
        assertTrue(JourneyChoice.canMarkWatched(st))
        assertTrue(listOf(st.copy(iptv = vod.copy(kind = "series")), st.copy(seen = true), film(8, source = JvSource.GETTABLE), film(9, source = JvSource.MISSING)).none { JourneyChoice.canMarkWatched(it) })
    }

    @Test
    fun `Mark watched while Play still waits for the saved place, the film does not start`() {
        val place = CompletableDeferred<Long?>()
        val path = waitingPath(place)
        path.play(path.shown(), 2)
        path.markWatched(path.shown(), 2)
        place.complete(0L)
        assertEquals(emptyList<Destination>(), went)
        path.viewModelScope.cancel()
    }

    @Test
    fun `the page knows who is watching, and nothing of the others when that can't be read`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server["cur:harbour"] = films(3)
        val me = Household.hex(anna.toString())
        household = JvPeople(me, "Bo")
        val (service, api) = service()
        val path = pathModel(service, api)
        path.load("cur:harbour")
        assertEquals(JvPeople(me, "Bo", null), path.state.value.people)
        val seen = HouseholdSeen(listOf(HouseholdPerson(me, "Bo"), HouseholdPerson("e1", "Eli")), mapOf(me to emptySet(), "e1" to emptySet()), mapOf("e1" to setOf(2)))
        household = JvPeople(me, "Bo", seen)
        path.load("cur:harbour")
        assertEquals(seen, path.state.value.people?.seen)
        path.viewModelScope.cancel()
    }

    @Test
    fun `the journey is there when nothing can be read about the people`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server["cur:harbour"] = films(3)
        coEvery { householdService.people() } throws IllegalStateException("no database")
        coEvery { householdService.seen(any()) } throws IllegalStateException("no database")
        val (service, api) = service()
        val path = pathModel(service, api)
        path.load("cur:harbour")
        assertEquals(JvPeople(Household.hex(anna.toString()), null, null), path.state.value.people)
        assertEquals(3, path.shown().steps.size)
        path.viewModelScope.cancel()
    }

    @Test
    fun `Skip is for a film that could be offered`() {
        val st = film(1)
        assertTrue(JourneysV1.canSkip(st))
        assertTrue(listOf(st.copy(seen = true), st.copy(skipped = true), st.copy(source = JvSource.GETTABLE), st.copy(tmdbId = null)).none { JourneysV1.canSkip(it) })
    }

    @Test
    fun `a journey opened from another row is asked again when its count moved`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        listOf("cur:harbour", "cur:rail").forEach { server[it] = films(6) }
        inStart += "cur:rail"
        val (service, api) = service()
        runBlocking { service.journey("cur:rail") }
        val offered = service.picks.of("cur:rail")!!.key!!
        // He watched that film from Movies meanwhile
        server["cur:rail"] = films(6).map { it.copy(seen = "tmdb:${it.n}" == offered) }
        val hub = JellytipJourneysV1ViewModel(service, api, nav)
        hub.load()
        val card = hub.card((hub.state.value.home as JvLoad.Ok).value.journeys.getValue("cur:rail"))
        assertEquals(1, card.done)
        assertTrue("not the film just seen", card.nowKey != null && card.nowKey != offered)
        hub.viewModelScope.cancel()
    }

    @Test
    fun `playing another film skips nothing`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server["cur:harbour"] = films(5)
        val (service, api) = service()
        val hub = JellytipJourneysV1ViewModel(service, api, nav)
        hub.load()
        val hero = hub.state.value.hero!!
        val other = hero.steps.indices.last { it != JourneyOrder.tonightOrig(hero) }
        hub.play(hero, other)
        val until = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < until && synchronized(sent) { sent.isEmpty() }) Thread.sleep(20)
        assertEquals(listOf("event " + JSONObject().put("type", "play").put("tmdbId", other + 1)), synchronized(sent) { sent.toList() })
        assertEquals("the offered film stays", hero.pick, service.picks.of("cur:harbour")?.key)
        hub.viewModelScope.cancel()
    }

    @Test
    fun `a new order on the path page changes the film everywhere, a reset keeps it`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server["cur:harbour"] = films(6)
        val (service, api) = service()
        val hub = JellytipJourneysV1ViewModel(service, api, nav)
        hub.load()
        val path = pathModel(service, api)
        path.load("cur:harbour")

        fun onPath() = (path.state.value.load as JvLoad.Ok).value.pick
        val first = if (onPath() == "tmdb:4") "tmdb:5" else "tmdb:4"
        path.saveOrder(listOf(first) + (1..6).map { "tmdb:$it" }.filter { it != first })
        assertEquals(first, onPath())
        assertEquals(first, service.picks.slide(journey(films(6)).summary)?.nowKey)
        hub.load(again = true)
        assertEquals(first, hub.state.value.hero?.pick)
        path.saveOrder(null)
        assertEquals("stays for the visit", first, onPath())
        assertEquals(first, service.picks.slide(journey(films(6)).summary)?.nowKey)
        hub.viewModelScope.cancel()
        path.viewModelScope.cancel()
    }

    @Test
    fun `an answer that arrives after a profile switch is not used`() {
        server["cur:harbour"] = films(6)
        val (service, _) = service()
        onAsk = { signedIn = ben }
        assertEquals(JvLoad.Failed(null), runBlocking { service.journey("cur:harbour") })
        assertNull("nothing for Ben", service.picks.slide(journey(films(6)).summary))
        signedIn = anna
        assertNull("nor for Anna", service.picks.slide(journey(films(6)).summary))
    }

    @Test
    fun `the path page starts afresh for another person`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server["cur:harbour"] = films(6)
        val (service, api) = service()
        val path = pathModel(service, api)
        path.load("cur:harbour")
        path.lastKey = "tmdb:2"
        path.saveOrder(listOf("tmdb:6", "tmdb:1"))
        signedIn = ben
        server["cur:harbour"] = films(6).map { it.copy(seen = it.n != 3) }
        path.load("cur:harbour")
        assertNull(path.lastKey)
        assertNull("Anna's order", path.state.value.order)
        assertEquals("tmdb:3", (path.state.value.load as JvLoad.Ok).value.pick)
        path.viewModelScope.cancel()
    }

    /** One place picks: a screen that chose for itself would show another film than Play starts. */
    @Test
    fun `only the holder picks`() {
        val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val pickers = main.walkTopDown().filter { it.extension == "kt" && it.readText().contains("JourneyPick.choose(") }.map { it.name }.toList()
        assertEquals(listOf("JourneyPick.kt"), pickers)
        val readers = main.resolve("com/github/damontecres/wholphin/jellytip/journeys").listFiles()!!.filter { it.readText().contains(Regex("""indexOfFirst \{ !it(\.step)?\.seen""")) }
        assertEquals("a first-unseen rule of its own", emptyList<File>(), readers.filter { it.name != "JourneysV1.kt" && it.name != "Journeys.kt" })
    }
}
