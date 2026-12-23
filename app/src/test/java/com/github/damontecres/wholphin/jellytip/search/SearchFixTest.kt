package com.github.damontecres.wholphin.jellytip.search

import com.github.damontecres.wholphin.jellytip.askchat.AskChat
import com.github.damontecres.wholphin.jellytip.askchat.ChatState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Search fixes 1-3, TV side: debounce, stale guard, qFixed / escalate, busy, relaxedYears. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class SearchFixTest {
    private fun answer(
        extra: String = "",
        groups: String = "[]",
    ) = SearchParse.answer("""{"q":"oscars contenders 2026","groups":$groups,"results":[]$extra}""")

    @Test
    fun typingWaitsAtLeast250ms() {
        assertTrue(SearchFix.DEBOUNCE_MS >= 250L)
    }

    @Test
    fun parsesQFixedAndEscalate() {
        val a = answer(""","qFixed":"oscar contenders 2026","escalate":{"to":"ask","q":"oscar contenders 2026"}""")
        assertEquals("oscar contenders 2026", a.qFixed)
        assertEquals(SearchEscalate("ask", "oscar contenders 2026"), a.escalate)
    }

    @Test
    fun oldServerAndJunkFieldsGiveNothing() {
        val old = answer()
        assertNull(old.qFixed)
        assertNull(old.escalate)
        val nulls = answer(""","qFixed":null,"escalate":null""")
        assertNull(nulls.qFixed)
        assertNull(nulls.escalate)
        assertNull(answer(""","qFixed":"  ","escalate":{"to":"ask","q":""}""").let { it.qFixed ?: it.escalate })
        assertNull(answer(""","escalate":{"to":"web","q":"x"}""").escalate)
    }

    @Test
    fun fixedWordsShownOnlyWhenTheyDiffer() {
        assertEquals("oscar contenders 2026", SearchFix.fixedFor("it's going to contenders 20-26", "oscar contenders 2026"))
        assertNull(SearchFix.fixedFor("Dune", "dune"))
        assertNull(SearchFix.fixedFor("dune", null))
    }

    @Test
    fun busyRetryPolicy() {
        assertEquals(3, ChatBusy.MAX_RETRIES)
        assertTrue(ChatBusy.shouldRetry(1))
        assertTrue(ChatBusy.shouldRetry(3))
        assertFalse(ChatBusy.shouldRetry(4))
        assertEquals(2_000L, ChatBusy.retryDelayMs(2000))
        assertEquals(2_000L, ChatBusy.retryDelayMs(null))
        assertEquals(500L, ChatBusy.retryDelayMs(0))
        assertEquals(5_000L, ChatBusy.retryDelayMs(60_000))
    }

    private fun chatJson(
        extra: String,
        notes: String = "[]",
    ) = """{"v":1,"rev":1,"mode":"fallback","reply":"","chips":[],"cards":[],"notes":$notes,"sources":["library"]$extra}"""

    @Test
    fun parsesBusyChatAnswerWithNoCards() {
        val r = AskChat.parseResponse(chatJson(""","busy":true,"retryAfterMs":2000,"note_codes":["llm_busy"]"""))!!
        assertTrue(r.busy)
        assertEquals(2000, r.retryAfterMs)
        assertTrue(r.cards.isEmpty())
        // the note code alone (no busy flag) with no cards is busy too
        assertTrue(AskChat.parseResponse(chatJson(""","note_codes":["llm_busy"]"""))!!.busy)
        // a normal answer is not
        val ok = AskChat.parseResponse(chatJson(""))!!
        assertFalse(ok.busy)
        assertNull(ok.retryAfterMs)
    }

    @Test
    fun givingUpOnBusyShowsBusyErrorAndRetryResendsTheSameTurn() {
        val issued = AskChat.submitText(ChatState(), "oscars contenders 2026")!!
        val e = AskChat.applyBusy(issued.state, issued.state.rev).state
        assertEquals(com.github.damontecres.wholphin.jellytip.askchat.ChatError.Busy, e.error)
        assertNull(e.pending)
        assertTrue(e.cards.isEmpty())
        val again = AskChat.retry(e)!!
        assertEquals(issued.body, again.body)
        // an answer for an older rev changes nothing
        assertEquals(issued.state, AskChat.applyBusy(issued.state, issued.state.rev + 5).state)
    }

    @Test
    fun relaxedYearsSurfaceAsANote() {
        val r = AskChat.parseResponse(chatJson(""","relaxedYears":{"from":[2026,2027],"to":[2024,2027]}"""))!!
        assertEquals(RelaxedYears(2026 to 2027, 2024 to 2027), r.relaxedYears)
        val n = r.notes.single { it.code == "relaxed_years" }
        assertEquals("No matches for 2026\u20132027, so this looks at 2024\u20132027.", n.text)
        // the server's own note is kept, not doubled
        val own = AskChat.parseResponse(chatJson(""","relaxedYears":{"from":[2026,2026],"to":[2025,2026]}""", notes = """[{"text":"Widened the years.","code":"relaxed_years"}]"""))!!
        assertEquals(1, own.notes.count { it.code == "relaxed_years" })
        assertEquals("Widened the years.", own.notes.single { it.code == "relaxed_years" }.text)
        assertNull(AskChat.parseResponse(chatJson(""))!!.relaxedYears)
        assertNull(RelaxedYears.parse(JSONObject("""{"relaxedYears":{"from":[2026],"to":[1,2]}}""")))
    }
}
