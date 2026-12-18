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
    fun typingWaitsAtLeast250msAndSubmitDoesNot() {
        assertTrue(SearchFix.DEBOUNCE_MS >= 250L)
        assertEquals(SearchFix.DEBOUNCE_MS, SearchFix.debounceMs(immediate = false, submit = false))
        assertEquals(0L, SearchFix.debounceMs(immediate = false, submit = true))
        assertEquals(0L, SearchFix.debounceMs(immediate = true, submit = false))
    }

    @Test
    fun onlyTheNewestRequestMayWrite() {
        val g = LatestRequest()
        val a = g.next()
        assertTrue(g.isCurrent(a))
        val b = g.next()
        assertFalse(g.isCurrent(a)) // late answer for old words: dropped
        assertTrue(g.isCurrent(b))
        g.invalidate()
        assertFalse(g.isCurrent(b))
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
        assertEquals("Showing results for \"oscar contenders 2026\"", SearchFix.statusLine("x", "oscar contenders 2026"))
        assertEquals("Showing matches for \"dune\"", SearchFix.statusLine(" dune ", null))
    }

    @Test
    fun escalatesOnlyASubmittedEmptyAnswerTheServerFlagged() {
        val flagged = answer(""","escalate":{"to":"ask","q":"oscars contenders 2026"}""")
        assertEquals("oscars contenders 2026", SearchFix.escalationFor(flagged, submit = true))
        assertNull(SearchFix.escalationFor(flagged, submit = false)) // typing never spends a chat turn
        assertNull(SearchFix.escalationFor(answer(), submit = true)) // server did not ask for it
        assertNull(SearchFix.escalationFor(null, submit = true))
        val hit = answer(""","escalate":{"to":"ask","q":"x"}""", groups = """[{"type":"films","total":1,"items":[{"id":"11111111-1111-1111-1111-111111111111"}]}]""")
        assertFalse(hit.isEmpty)
        assertNull(SearchFix.escalationFor(hit, submit = true)) // hits: never escalate
    }

    @Test
    fun escalateSendsOnceFromPlainResultsOnly() {
        val s0 = FindUi()
        val (s1, e1) = FindFlow.escalate(s0, " oscars contenders 2026 ")
        assertEquals("oscars contenders 2026", e1.chat)
        assertEquals(FindMode.BOTH, s1.view)
        assertTrue(s1.chatSent)
        // the same words again, a chat already on screen, or a decision in flight: nothing
        assertNull(FindFlow.escalate(s1, "oscars contenders 2026").second.chat) // view is BOTH
        assertNull(FindFlow.escalate(s1.copy(view = FindMode.SEARCH), "Oscars Contenders 2026").second.chat) // same words, back on results: once only
        assertNull(FindFlow.escalate(s0.copy(view = FindMode.CHAT), "q").second.chat)
        assertNull(FindFlow.escalate(s0.copy(deciding = true), "q").second.chat)
        assertNull(FindFlow.escalate(s0, "  ").second.chat)
    }

    @Test
    fun justSearchDoesNotReEscalateUntilANewSubmit() {
        val (esc, _) = FindFlow.escalate(FindUi(), "oscars contenders 2026")
        val (back, _) = FindFlow.searchChip(esc, "oscars contenders 2026")
        assertEquals(FindMode.SEARCH, back.view)
        // the server's escalate.q may differ from the words in the box: still nothing
        assertNull(FindFlow.escalate(back, "oscar contenders 2026").second.chat)
        // a new submit clears it
        val (sub, _) = FindFlow.submit(back, "best of 2026", 0L)
        assertFalse(sub.suppressEscalate)
        assertNull(sub.escalatedQ)
        // find failed (null decision) -> plain search path may escalate again
        val (fallback, _) = FindFlow.decided(sub, sub.seq, "best of 2026", null, 0L)
        assertEquals("best of 2026", FindFlow.escalate(fallback, "best of 2026").second.chat)
    }

    @Test
    fun findBodyTopLevelQFixedAndEscalateAreParsed() {
        val j = """{"v":1,"id":"f_1","mode":"search","p":0.9,"why":"x","qFixed":"oscar contenders 2026","escalate":{"to":"ask","q":"oscar contenders 2026"},"search":{"q":"a","groups":[],"results":[]}}"""
        val d = FindParse.decision(j) { SearchParse.answer(it) }!!
        assertEquals("oscar contenders 2026", d.qFixed)
        assertEquals(SearchEscalate("ask", "oscar contenders 2026"), d.escalate)
        val old = FindParse.decision("""{"id":"f","mode":"search","search":{"q":"a","groups":[]}}""") { SearchParse.answer(it) }!!
        assertNull(old.qFixed)
        assertNull(old.escalate)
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
        assertEquals("Chat is busy, try again.  ›", FindText.bothChip(false, false, "x", 3, busy = true))
        assertEquals("Asking Chat about this…", FindText.bothChip(false, true, null, 0, busy = true))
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
