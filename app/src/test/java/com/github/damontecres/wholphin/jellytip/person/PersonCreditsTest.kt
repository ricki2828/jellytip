package com.github.damontecres.wholphin.jellytip.person

import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.discover.JellytipDiscoverService
import com.github.damontecres.wholphin.jellytip.discover.RequestState
import com.github.damontecres.wholphin.jellytip.person.PersonJson.credits
import com.github.damontecres.wholphin.jellytip.person.PersonJson.iptv
import com.github.damontecres.wholphin.jellytip.person.PersonJson.missing
import com.github.damontecres.wholphin.jellytip.person.PersonJson.new
import com.github.damontecres.wholphin.jellytip.person.PersonJson.old
import com.github.damontecres.wholphin.jellytip.search.SearchJson.o
import com.github.damontecres.wholphin.jellytip.search.getPage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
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
import java.util.UUID

/** What a person's page reads from the server, what its cards say, and when it asks again. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class PersonCreditsTest {
    private fun PersonCredits.names() = iptv.map { it.title } to missing.map { it.title }

    // ---- parsing ----

    @Test
    fun `both IPTV lists, then what is missing`() {
        val c = new(listOf(iptv(1, "Salt")), listOf(iptv(2, "Salt Harbour", "series"), iptv(5, "Kestrel")), listOf(missing(3, "Storm Road", role = "Director"), missing(4, "Low Tide", kind = "series")), total = 57).credits()
        assertEquals(listOf("Salt", "Salt Harbour", "Kestrel") to listOf("Storm Road", "Low Tide"), c.names())
        assertEquals(57, c.missingTotal)
        assertTrue(c.canGet && c.sorted && !c.pending)
        assertEquals("2019 · Film\nDirector", PersonWords.line(c.missing[0]))
        assertEquals("2019 · Series\nActor", PersonWords.line(c.missing[1]))
        assertEquals("movie:3", c.missing[0].getPage()?.title?.key)
        assertEquals("tv:4", c.missing[1].getPage()?.title?.key)
    }

    @Test
    fun `an older server or a kid - nothing new on the page`() {
        val c = old(iptv(1, "Salt")).credits()
        assertEquals(listOf("Salt") to emptyList<String>(), c.names())
        assertFalse(c.sorted || c.canGet || c.pending)
        assertEquals(PersonCredits(), JSONObject().credits())
        assertFalse("still looking, but no new page", old(pending = true).credits().sorted)
    }

    @Test
    fun `nothing is called missing while the server is still looking`() {
        val c = new(missing = listOf(missing(3, "Storm Road")), pending = true).credits()
        assertTrue(c.pending && c.sorted)
        assertEquals(emptyList<Any>(), c.missing)
        assertEquals(0, c.missingTotal)
        assertTrue(new(missing = null, pending = true).credits().pending)
    }

    @Test
    fun `only a true canGet is the right to get titles`() {
        for (v in listOf(false, "true", 1, null, o())) assertFalse("$v", new(canGet = v).credits().canGet)
        assertFalse("absent", new().apply { remove("canGet") }.credits().canGet)
        assertTrue(new(canGet = true).credits().canGet)
    }

    @Test
    fun `junk is left out`() {
        val a =
            new(
                films = listOf(iptv(1, "Salt"), iptv(1, "Salt again"), o("title" to "No id")),
                missing =
                    listOf(
                        missing(3, "Storm Road"),
                        missing(3, "Storm Road twice"),
                        missing(3, "Storm Road, the series", kind = "series"),
                        missing(0, "No number"),
                        missing(5, "A person", kind = "person"),
                        o("kind" to "film", "tmdbId" to 6),
                        missing(7, "Odd picture").put("posterUrl", "file:///x.jpg"),
                    ),
                total = "many",
            )
        a.getJSONObject("missing").getJSONArray("items").put("words").put(JSONObject.NULL).put(12)
        val c = a.credits()
        assertEquals(listOf("Salt") to listOf("Storm Road", "Storm Road, the series", "Odd picture"), c.names())
        assertEquals("never fewer than there are cards", 3, c.missingTotal)
        assertNull(c.missing.last().posterUrl)
        for (m in listOf<Any>("none", JSONArray(), 3, JSONObject.NULL, o("items" to "none", "total" to 9))) {
            val none = new().put("missing", m).credits()
            assertEquals("$m", emptyList<Any>() to 0, none.missing to none.missingTotal)
        }
        assertEquals(emptyList<Any>(), new().put("iptv", "none").credits().iptv)
    }

    @Test
    fun `a title with a library copy is not in the IPTV row`() {
        val c = new(films = listOf(iptv(9001, "Salt").put("libraryId", "0".repeat(31) + "1"), iptv(2, "Low Tide"))).credits()
        assertEquals(listOf("Low Tide"), c.iptv.map { it.title })
    }

    // ---- the word on a card ----

    private fun card(
        state: String? = null,
        progress: Int? = null,
    ) = new(missing = listOf(missing(3, "Storm Road", state = state, progress = progress))).credits().missing.single()

    @Test
    fun `with the right to get titles - Get it, or how far it has come`() {
        fun word(
            state: String?,
            progress: Int? = null,
            now: RequestState? = null,
        ) = PersonWords.word(true, card(state, progress), now)
        assertEquals("Get it", word(null))
        assertEquals("Get it", word("something new"))
        assertEquals("Requested", word("requested"))
        assertEquals("Downloading 40%", word("downloading", 40))
        assertEquals("Downloading", word("downloading"))
        assertEquals("Downloading", word("downloading", 400))
        assertEquals("In library", word("in_library"))
        assertEquals("the app knows better", "Requested", word(null, now = RequestState("requested")))
        assertEquals("Downloading 80%", word("downloading", 40, RequestState("downloading", 80)))
    }

    @Test
    fun `without it there is never an offer`() {
        assertNull(PersonWords.word(false, card(), null))
        assertNull(PersonWords.word(false, card("something new"), null))
        assertNull("not from the app's own notes either", PersonWords.word(false, card(), RequestState("none")))
        assertEquals("Requested", PersonWords.word(false, card("requested"), null))
        assertEquals("Downloading 40%", PersonWords.word(false, card("downloading", 40), null))
    }

    // ---- a later answer ----

    @Test
    fun `a later answer moves nothing and never calls a shown title missing`() {
        val first = new(films = listOf(iptv(1, "Salt"), iptv(2, "Low Tide")), missing = null, pending = true).credits()
        val next = new(films = listOf(iptv(9, "Kestrel"), iptv(1, "Salt")), missing = listOf(missing(2, "Low Tide"), missing(1, "Salt", kind = "series"), missing(3, "Storm Road")), total = 12).credits()
        val c = next.after(first)
        assertEquals(listOf("Salt", "Low Tide", "Kestrel") to listOf("Salt", "Storm Road"), c.names())
        assertEquals(11, c.missingTotal)
    }

    @Test
    fun `a title of which only a dub plays stays under both, and its button says so`() {
        val dub = listOf(iptv(1, "Salt"), iptv(2, "Low Tide"))
        val c = new(dub, missing = listOf(missing(1, "Salt").put("original", true), missing(2, "Low Tide"))).credits().after(PersonCredits())
        assertEquals(listOf("Salt", "Low Tide") to listOf("Salt"), c.names())
        assertEquals(1, c.missingTotal)
        assertEquals("Get the original", PersonWords.word(true, c.missing.single(), null))
        assertEquals("Requested", PersonWords.word(true, c.missing.single(), RequestState("requested")))
        assertNull(PersonWords.word(false, c.missing.single(), null))
    }

    @Test
    fun `when the rights are gone nothing of the fuller answer stays`() {
        val full = new(more = listOf(iptv(2, "Salt Harbour", "series")), missing = null, pending = true).credits()
        assertEquals(listOf("Salt") to emptyList<String>(), old(iptv(1, "Salt")).credits().after(full).names())
    }

    @Test
    fun `an older server's later answer replaces the first`() {
        val first = old(iptv(1, "Salt"), iptv(2, "Low Tide"), pending = true).credits()
        val c = old(iptv(9, "Kestrel"), iptv(1, "Salt")).credits().after(first)
        assertEquals(listOf("Kestrel", "Salt") to emptyList<String>(), c.names())
    }

    // ---- asking again ----

    private val looking = new(films = listOf(iptv(1, "Salt")), missing = null, pending = true).credits()
    private val known = new(films = listOf(iptv(1, "Salt")), missing = listOf(missing(3, "Storm Road"))).credits()

    @Test
    fun `it asks again with growing pauses until everything is known`() =
        runTest {
            val at = mutableListOf<Long>()
            val run = PersonCreditsRun { at += currentTime; if (at.size < 4) looking else known }
            run.watch()
            assertEquals(listOf(0L, 5_000L, 15_000L, 35_000L), at)
            assertEquals(listOf("Storm Road"), run.credits.value.missing.map { it.title })
            run.watch()
            assertEquals("known: Back asks nothing", 4, at.size)
        }

    @Test
    fun `it gives up in the end, and then says nothing about what it doesn't know`() =
        runTest {
            var asked = 0
            val run = PersonCreditsRun { asked++; looking }
            run.watch()
            assertEquals(1 + PersonCreditsRun.RETRIES, asked)
            assertFalse(run.credits.value.pending)
            assertEquals(listOf("Salt") to emptyList<String>(), run.credits.value.names())
        }

    @Test
    fun `after giving up each visit asks once more, at once`() =
        runTest {
            var asked = 0
            var answer: PersonCredits? = looking
            val run = PersonCreditsRun { asked++; answer }
            run.watch()
            val gaveUpAt = currentTime
            for ((visit, a) in listOf(looking, null, known, known).withIndex()) {
                answer = a
                run.watch()
                // Known on the third visit: the fourth asks nothing
                assertEquals("visit $visit", 1 + PersonCreditsRun.RETRIES + minOf(visit + 1, 3), asked)
                assertFalse("visit $visit", run.credits.value.pending)
            }
            assertEquals("without a pause", gaveUpAt, currentTime)
            assertEquals(known.names(), run.credits.value.names())
        }

    @Test
    fun `one plain answer in between drops titles but does not end the asking`() =
        runTest {
            val plain = old(iptv(1, "Salt")).credits()
            val seen = mutableListOf<PersonCredits>()
            val answers = ArrayDeque(listOf(looking, plain, known))
            lateinit var run: PersonCreditsRun
            run =
                PersonCreditsRun {
                    seen += run.credits.value
                    answers.removeFirst()
                }
            run.watch()
            assertEquals(3, seen.size)
            assertFalse("the plain answer was on the page", seen[2].sorted)
            assertEquals(known.names(), run.credits.value.names())
        }

    @Test
    fun `leaving stops it, coming back goes on`() =
        runTest {
            var asked = 0
            val run = PersonCreditsRun { asked++; looking }
            val page = launch { run.watch() }
            advanceTimeBy(6_000)
            page.cancel()
            assertEquals(2, asked)
            advanceTimeBy(600_000)
            assertEquals("nobody is looking", 2, asked)
            run.watch()
            assertEquals("the same number in all", 1 + PersonCreditsRun.RETRIES, asked)
        }

    @Test
    fun `no answer is the page as it was, one lost on the way changes nothing`() =
        runTest {
            var asked = 0
            val none = PersonCreditsRun { asked++; null }
            none.watch()
            assertEquals(1, asked)
            assertEquals(PersonCredits(), none.credits.value)

            val answers = ArrayDeque(listOf(looking, null, known))
            val run = PersonCreditsRun { answers.removeFirst() }
            run.watch()
            assertEquals(known.names(), run.credits.value.names())
        }

    // ---- the page's own model ----

    private val id = UUID.fromString("00000000-0000-0000-0000-0000000000aa")
    private val asked = mutableListOf<String>()
    private val discover = mockk<JellytipDiscoverService>(relaxed = true) { every { statuses } returns MutableStateFlow(mapOf("movie:3" to RequestState("requested"))) }

    private fun model(
        code: Int,
        body: String,
    ): JellytipPersonViewModel {
        val api =
            mockk<JellytipApi>(relaxed = true) {
                coEvery { userCall(any(), any(), any(), any(), any()) } answers {
                    asked += firstArg<String>()
                    code to body
                }
                coEvery { companionBase() } returns "http://localhost"
            }
        return JellytipPersonViewModel(api, discover, id)
    }

    @Test
    fun `the model asks for this person, and brings only its own older notes up to date`() =
        runTest {
            val m = model(200, new(missing = listOf(missing(3, "Storm Road"), missing(4, "Low Tide"))).toString())
            m.watch()
            assertEquals(listOf("v1/people/$id/credits"), asked)
            assertEquals(2, m.credits.value.missing.size)
            coVerify(exactly = 1) { discover.refreshStatuses(match { t -> t.map { it.key } == listOf("movie:3") }) }
        }

    @Test
    fun `without the right to get titles nothing is asked about requests`() =
        runTest {
            model(200, new(missing = listOf(missing(3, "Storm Road")), canGet = false).toString()).watch()
            coVerify(exactly = 0) { discover.refreshStatuses(any()) }
        }

    @Test
    fun `an error or a page that is no JSON is the page as it was`() =
        runTest {
            for ((code, body) in listOf(404 to "{}", 500 to "", 200 to "<html>")) {
                val m = model(code, body)
                m.watch()
                assertEquals("$code", PersonCredits(), m.credits.value)
            }
        }
}
