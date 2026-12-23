package com.github.damontecres.wholphin.jellytip.search

import com.github.damontecres.wholphin.jellytip.search.SearchJson.discover
import com.github.damontecres.wholphin.jellytip.search.SearchJson.grouped
import com.github.damontecres.wholphin.jellytip.search.SearchJson.iptv
import com.github.damontecres.wholphin.jellytip.search.SearchJson.library
import com.github.damontecres.wholphin.jellytip.search.SearchJson.programme
import com.github.damontecres.wholphin.jellytip.search.SearchJson.section
import com.github.damontecres.wholphin.jellytip.search.SearchJson.today
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** When Search asks, what it asks, and what it keeps. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class SearchRunTest {
    private data class Call(
        val q: String,
        val types: String?,
        val submit: Boolean,
        val at: Long,
    )

    private val calls = mutableListOf<Call>()
    private var rights = SearchRights(limited = false, admin = true)

    private fun TestScope.search(answer: suspend (Call) -> Asked): SearchRun =
        SearchRun(
            backgroundScope,
            { q, types, submit ->
                val c = Call(q, types, submit, currentTime)
                calls += c
                answer(c)
            },
            { rights },
        )

    private fun ok(a: SearchAnswer) = Asked.Ok(a)

    private fun SearchRun.titles(): List<String> {
        val p = state.value.page ?: return emptyList()
        return listOfNotNull(p.best?.r?.title) + p.groups.flatMap { g -> g.items.filterIsInstance<PageItem.Title>().map { it.r.title } }
    }

    @Test
    fun quickWhileTypingThenTheFullSearchOnceItRests() =
        runTest {
            val run = search { ok(grouped(it.q, section("ready", library(1, "Salt")))) }
            run.setWords("sa")
            advanceTimeBy(100)
            run.setWords("sal")
            advanceTimeBy(100)
            run.setWords("salt ")
            advanceTimeBy(5_000)
            assertEquals(listOf(Call("salt", null, false, 450), Call("salt", null, true, 800)), calls)
            run.setWords("salt")
            advanceTimeBy(5_000)
            assertEquals("the same words ask nothing", 2, calls.size)
            assertFalse(run.state.value.busy)
            run.setWords("s")
            assertNull(run.state.value.page)
            assertEquals(2, calls.size)
        }

    @Test
    fun aFullSearchIsNotSentForWordsStillBeingTyped() =
        runTest {
            val run = search { ok(grouped(it.q)) }
            for (n in 2..8) {
                run.setWords("saltroad".take(n))
                advanceTimeBy(400)
            }
            assertTrue("$calls", calls.none { it.submit })
            advanceTimeBy(1_000)
            assertEquals(listOf("saltroad"), calls.filter { it.submit }.map { it.q })
        }

    @Test
    fun answersForOlderWordsAreDroppedEvenWhenTheCallCannotBeStopped() =
        runTest {
            val run =
                search { c ->
                    if (c.q == "salt") withContext(NonCancellable) { delay(3_000) } else delay(100)
                    ok(grouped(c.q, section("ready", library(c.q.length, c.q))))
                }
            run.setWords("salt")
            advanceTimeBy(700)
            run.setWords("harbour")
            advanceTimeBy(10_000)
            assertEquals("harbour", run.state.value.shown)
            assertEquals(listOf("harbour"), run.titles())
        }

    @Test
    fun aLaterAnswerIsMergedNotSwapped() =
        runTest {
            val run =
                search { c ->
                    ok(if (c.submit) grouped(c.q, section("ready", iptv(3, "Salt Lights"), library(1, "Salt"))) else grouped(c.q, section("ready", library(1, "Salt"), library(2, "Salt Nights"))))
                }
            run.setWords("salt")
            advanceTimeBy(5_000)
            assertEquals(listOf("Salt", "Salt Nights", "Salt Lights"), run.titles())
        }

    @Test
    fun eachPendingPartIsAskedOnceWhicheverAnswerNamesIt() =
        runTest {
            val all = listOf("live", "iptv", "discover")
            val run = search { c -> ok(grouped(c.q, pending = if (c.submit) all + "wider" else all)) }
            run.setWords("salt")
            advanceTimeBy(20_000)
            assertEquals(
                listOf(
                    Call("salt", null, false, 250),
                    Call("salt", null, true, 600),
                    Call("salt", "discover", false, 900),
                    Call("salt", "iptv", false, 1_600),
                    Call("salt", "live,channels", false, 2_100),
                    Call("salt", null, true, 2_100),
                ),
                calls.sortedWith(compareBy({ it.at }, { it.submit })),
            )
            assertFalse(run.state.value.busy)
        }

    @Test
    fun aPartNamedOnlyByTheQuickAnswerIsStillAsked() =
        runTest {
            val run = search { c -> ok(if (c.types == "iptv") grouped(c.q, section("ready", iptv(3, "Salt Lights"))) else grouped(c.q, pending = if (c.submit) emptyList() else listOf("iptv"))) }
            run.setWords("salt")
            advanceTimeBy(20_000)
            assertEquals(1, calls.count { it.types == "iptv" })
            assertEquals(listOf("Salt Lights"), run.titles())
        }

    @Test
    fun aLostQuickAnswerMeansIptvIsAskedForOnce() =
        runTest {
            val run = search { c -> if (!c.submit && c.types == null) Asked.Failed else ok(grouped(c.q)) }
            run.setWords("salt")
            advanceTimeBy(20_000)
            assertEquals(listOf("iptv"), calls.mapNotNull { it.types })
        }

    @Test
    fun aFailureSaysSoAndKeepsTheLastResults() =
        runTest {
            var up = true
            val run = search { c -> if (up) ok(grouped(c.q, section("ready", library(1, "Salt")))) else Asked.Failed }
            run.setWords("salt")
            advanceTimeBy(5_000)
            up = false
            run.setWords("harbour")
            advanceTimeBy(5_000)
            assertTrue(run.state.value.failed)
            assertEquals("salt", run.state.value.shown)
            assertEquals(listOf("Salt"), run.titles())
            assertFalse("a failure is not an empty answer", run.state.value.nothing)
            up = true
            calls.clear()
            run.retry()
            assertTrue("the message stays until something comes", run.state.value.failed && run.state.value.busy)
            advanceTimeBy(5_000)
            assertFalse(run.state.value.failed)
            assertEquals("harbour", run.state.value.shown)
            assertTrue(calls.first().submit)
        }

    @Test
    fun aSearchThatNeverAnswersFails() =
        runTest {
            val run = search { awaitCancellation() }
            run.setWords("salt")
            advanceTimeBy(5_000)
            assertTrue(run.state.value.busy)
            advanceTimeBy(6_000)
            assertTrue(run.state.value.failed)
            assertFalse(run.state.value.busy)
        }

    @Test
    fun whenOnlyTheFullSearchFailsTheQuickOnesFindsStand() =
        runTest {
            val run = search { c -> if (c.submit) Asked.Failed else ok(grouped(c.q, section("ready", library(1, "Salt")))) }
            run.setWords("salt")
            advanceTimeBy(20_000)
            assertFalse(run.state.value.failed)
            assertTrue(run.state.value.partial)
            assertEquals(listOf("Salt"), run.titles())
        }

    @Test
    fun nothingFoundOnlyOnceEverythingHasAnswered() =
        runTest {
            val run = search { c -> ok(grouped(c.q, pending = if (c.submit) listOf("wider") else emptyList())) }
            run.setWords("zzxq")
            advanceTimeBy(700)
            assertFalse(run.state.value.nothing)
            advanceTimeBy(5_000)
            assertTrue(run.state.value.nothing)
        }

    @Test
    fun aServerWithoutSearchHandsOver() =
        runTest {
            val run = search { Asked.Missing }
            run.setWords("salt")
            advanceTimeBy(5_000)
            assertTrue(run.state.value.missing)
            assertEquals(1, calls.size)
        }

    @Test
    fun saidOrPickedWordsGoAtOnce() =
        runTest {
            val run = search { ok(grouped(it.q)) }
            run.setWords("salt", now = true)
            runCurrent()
            assertEquals(1, calls.size)
        }

    @Test
    fun aKidIsNeverAskedForMore() =
        runTest {
            rights = SearchRights(limited = true, admin = false)
            val run = search { c -> ok(today(c.q, listOf(library(1, "Salt"), discover(40, "Salt Road")), listOf(programme(1, "Salt Cup", -30)), pending = listOf("live", "discover", "wider", "iptv"))) }
            run.setWords("salt")
            advanceTimeBy(20_000)
            assertEquals(listOf(SearchRun.LIMITED_TYPES, "iptv"), calls.map { it.types })
            assertTrue(calls.none { it.submit })
            assertEquals(listOf("Salt"), run.titles())
            assertFalse(run.state.value.busy)
            calls.clear()
            run.retry()
            advanceTimeBy(20_000)
            assertTrue("$calls", calls.none { it.submit })
        }

    @Test
    fun nothingFoundUnderOtherRightsStays() =
        runTest {
            val run = search { c -> ok(grouped(c.q, section("ready", library(1, "Salt")), section("get", discover(40, "Salt Road")))) }
            run.setWords("salt")
            advanceTimeBy(5_000)
            assertEquals(listOf("Salt", "Salt Road"), run.titles())
            rights = SearchRights(limited = true, admin = false)
            run.rightsChanged()
            assertNull(run.state.value.page)
            advanceTimeBy(5_000)
            assertEquals(listOf("Salt"), run.titles())
        }
}
