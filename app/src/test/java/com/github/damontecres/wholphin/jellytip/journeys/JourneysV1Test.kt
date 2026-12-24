package com.github.damontecres.wholphin.jellytip.journeys

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Journeys v1 (spec ~/ai/state/fleet/jellytip-journeys-v1-spec.md) against resources/jellytip/journeys-v1-fixture.json. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class JourneysV1Test {
    private val base = "https://api.example"

    private val fixture by lazy {
        JSONObject(javaClass.classLoader!!.getResourceAsStream("jellytip/journeys-v1-fixture.json")!!.bufferedReader().readText())
    }

    private fun home() = JourneysV1.home(fixture.getJSONObject("home").toString(), base)!!

    private fun journey() = JourneysV1.journey(fixture.getJSONObject("journey").toString(), base)!!

    /** The step offered to someone who follows the journey's own order. */
    private fun inOrder(steps: List<JvStep>): Int? =
        JourneyOrder.keys(steps).indexOf(JourneyPick.choose(steps, JourneyOrder.keys(steps), null, emptyList(), kotlin.random.Random(1))).takeIf { it >= 0 }

    @Test
    fun parsesHomeRowsInOrderAndDropsBadEntries() {
        val h = home()
        assertEquals("cur:road-to-heat", h.active)
        assertEquals(8, h.journeys.size) // the entry without an id is dropped
        assertEquals(listOf("cur:road-to-heat", "l:sight-and-sound", "d:240"), h.yours) // unknown id dropped
        // An id already in "yours" is not drawn again in "start"
        assertEquals(listOf("cur:neo-noir-6", "cur:kurosawa-to-leone"), h.start)
        assertEquals(listOf("f:87359", "d:1223"), h.finish)
        assertEquals(1763900000L, h.builtAt)
        val s = h.journeys.getValue("cur:road-to-heat")
        assertTrue(s.curated)
        assertEquals(2, s.nowIndex)
        assertEquals("Thief", s.nowTitle)
        assertEquals("https://image.tmdb.org/t/p/w1280/thief.jpg", s.backdrop)
        assertNull(h.journeys.getValue("cur:all-done").nowIndex)
        assertNull(h.journeys.getValue("d:240").poster)
    }

    @Test
    fun activeMustBeAKnownJourney() {
        val o = fixture.getJSONObject("home")
        o.put("active", "cur:gone")
        assertNull(JourneysV1.home(o.toString(), base)!!.active)
    }

    @Test
    fun unreadableBodiesAreNull() {
        assertNull(JourneysV1.home("not json", base))
        assertNull(JourneysV1.home("{}", base))
        assertNull(JourneysV1.journey("{\"steps\":[]}", base))
    }

    @Test
    fun parsesStepsAndSources() {
        val j = journey()
        assertEquals(6, j.steps.size) // a step without a title is dropped
        assertEquals("R", j.maxRating)
        assertEquals(JvSource.LIBRARY, j.steps[0].source)
        assertEquals(JvSource.IPTV, j.steps[1].source)
        assertEquals("v:p1:m:9001", j.steps[1].iptv?.id)
        // Library ids compare dashless, lower case
        assertEquals("0000000000000000000000000000000b", j.steps[2].itemId)
        assertEquals(JvSource.GETTABLE, j.steps[3].source)
        assertTrue(j.steps[4].rewatch)
        assertNull(j.steps[5].why)
        assertEquals(JvSource.MISSING, j.steps[5].source)
    }

    @Test
    fun playableSourceWithoutItsIdIsNotPlayable() {
        val lib = JourneysV1.step(JSONObject("""{"n":1,"title":"A","source":"library","itemId":null}"""), base)!!
        assertEquals(JvSource.MISSING, lib.source)
        val iptv = JourneysV1.step(JSONObject("""{"n":1,"title":"A","source":"iptv","iptv":null}"""), base)!!
        assertEquals(JvSource.MISSING, iptv.source)
    }

    @Test
    fun tonightIsFirstUnseenPlayableAndGetItIsTheGap() {
        val steps = journey().steps
        assertEquals(2, inOrder(steps))
        assertEquals(3, JourneysV1.getIndex(steps))
        assertEquals(
            listOf(JvDot.DONE, JvDot.DONE, JvDot.NOW, JvDot.GAP, JvDot.NEXT, JvDot.GAP),
            steps.indices.map { JourneysV1.dot(steps, it, inOrder(steps)) },
        )
    }

    @Test
    fun missingEarlierStepOffersTheNextPlayable() {
        val steps = journey().steps
        // Thief seen: Manhunter can't play yet, so tonight is Heat, and Get it still points at Manhunter
        val after = steps.mapIndexed { i, s -> if (i == 2) s.copy(seen = true) else s }
        assertEquals(4, inOrder(after))
        assertEquals(3, JourneysV1.getIndex(after))
        assertEquals(JvDot.GAP, JourneysV1.dot(after, 3, inOrder(after)))
    }

    @Test
    fun skippedStepIsPassedOver() {
        val steps = journey().steps.mapIndexed { i, s -> if (i == 2) s.copy(skipped = true) else s }
        assertEquals(4, inOrder(steps))
        assertEquals(JvDot.SKIPPED, JourneysV1.dot(steps, 2, inOrder(steps)))
    }

    @Test
    fun everyPlayableStepSkippedOffersTheFirstSkippedAgain() {
        val steps = journey().steps.map { if (!it.seen && it.source.playable) it.copy(skipped = true) else it }
        // Thief (2) and Heat (4) both skipped: Thief again, drawn as tonight
        assertEquals(2, inOrder(steps))
        assertEquals(JvDot.NOW, JourneysV1.dot(steps, 2, inOrder(steps)))
        assertEquals(JvDot.SKIPPED, JourneysV1.dot(steps, 4, inOrder(steps)))
    }

    @Test
    fun allSeenHasNoTonight() {
        val steps = journey().steps.map { it.copy(seen = true) }
        assertNull(inOrder(steps))
        assertNull(JourneysV1.getIndex(steps))
    }

    @Test
    fun kickerMetaAndProgress() {
        assertEquals("THE ROAD TO HEAT · 2 OF 6 SEEN", JourneysV1.kicker("The road to Heat", 2, 6))
        val thief = journey().steps[2]
        assertEquals("2 h 2 m · ★ 7.4 · Library", JourneysV1.meta(thief))
        assertEquals("2 h 20 m · ★ 7.9 · IPTV", JourneysV1.meta(journey().steps[1]))
        assertEquals("45 m", JourneysV1.runtime(45))
        assertEquals("2 h", JourneysV1.runtime(120))
        assertNull(JourneysV1.runtime(null))
        val s = home().journeys.getValue("cur:road-to-heat")
        assertEquals("2 of 6 seen", JourneysV1.progressLabel(s))
        assertEquals(2f / 6, JourneysV1.progress(s), 0.001f)
        assertEquals(0f, JourneysV1.progress(s.copy(total = 0)), 0f)
    }

    @Test
    fun pathWindowFitsLongJourneys() {
        assertEquals(JourneysV1.PathWindow(0, 5, 0, 0), JourneysV1.window(6, 2, max = 6))
        // 99 steps, tonight is #42: one before it, then the next ones
        val w = JourneysV1.window(99, 41)
        assertEquals(JourneysV1.PathWindow(40, 44, 40, 54), w)
        // Near the end the window slides back to stay full
        assertEquals(JourneysV1.PathWindow(94, 98, 94, 0), JourneysV1.window(99, 98))
        // At the start
        assertEquals(JourneysV1.PathWindow(0, 4, 0, 94), JourneysV1.window(99, 0))
        // Finished: the last steps
        assertEquals(JourneysV1.PathWindow(94, 98, 94, 0), JourneysV1.window(99, null))
        assertEquals(-1, JourneysV1.window(0, null).to)
    }

    @Test
    fun refetchKeepsCardsInPlace() {
        assertEquals(listOf("a", "b", "c", "d"), JourneysV1.stable(listOf("a", "b", "c"), listOf("c", "a", "d", "b")))
        assertEquals(listOf("a", "c"), JourneysV1.stable(listOf("a", "b", "c"), listOf("c", "a")))
        val old = home()
        val fresh = old.copy(yours = old.yours.reversed(), start = listOf("cur:kurosawa-to-leone"))
        val merged = JourneysV1.stable(old, fresh)
        assertEquals(old.yours, merged.yours)
        assertEquals(listOf("cur:kurosawa-to-leone"), merged.start)
        assertEquals(fresh, JourneysV1.stable(null, fresh))
    }

    @Test
    fun onlyA404IsMissingAndOnlyFastApisOwnMeansNoRoute() {
        assertTrue(JourneysV1.isNotFound(404))
        assertFalse(JourneysV1.isNotFound(500))
        assertFalse(JourneysV1.isNotFound(null))
        assertTrue(JourneysV1.isRouteMissing(404, """{"detail":"Not Found"}"""))
        assertFalse(JourneysV1.isRouteMissing(404, """{"error":"no such journey"}"""))
        assertFalse(JourneysV1.isRouteMissing(503, """{"detail":"x"}"""))
        assertFalse(JourneysV1.isRouteMissing(401, """{"error":"user_required"}"""))
        assertEquals(2_000L, JourneysV1.backoffMs(0))
        assertEquals(60_000L, JourneysV1.backoffMs(9))
    }

    private fun res(name: String) = javaClass.classLoader!!.getResourceAsStream("jellytip/$name")!!.bufferedReader().readText()

    /** Real answers from the staged server (23-Nov, live data; art skipped in that harness). */
    @Test
    fun parsesTheLivePayloads() {
        val h = JourneysV1.home(res("journeys-v1-live-list-20261123.json"), base)!!
        assertEquals(80, h.journeys.size)
        assertEquals(40, h.start.size)
        assertEquals(20, h.finish.size)
        assertTrue(h.yours.isEmpty())
        assertNull(h.active)
        val j = JourneysV1.journey(res("journeys-v1-live-detail-20261123.json"), base)!!
        assertEquals(7, j.steps.size)
        // The IPTV step is only {id, kind}: still playable from IPTV
        assertEquals(JvSource.IPTV, j.steps[2].source)
        assertEquals("11dd6d87:m:1635672", j.steps[2].iptv?.id)
        // Tonight agrees with the server's nowIndex
        assertEquals(j.summary.nowIndex, inOrder(j.steps))
        // The gettable step is seen (Letterboxd): nothing to get
        assertNull(JourneysV1.getIndex(j.steps))
    }

    @Test
    fun kidsHomeHasOnlyWhatTheServerSent() {
        val h = JourneysV1.home(fixture.getJSONObject("kidsHome").toString(), base)!!
        assertNull(h.activeSummary)
        assertEquals(listOf("cur:ghibli-first", "f:10194"), h.start)
        assertFalse(h.isEmpty)
    }

    // ---- 23-Nov: Get it on any gettable step; Play is the way in ----

    @Test
    fun whatOkDoesOnEachStep() {
        val j = journey() // Samouraï lib, Cercle iptv, Thief lib, Manhunter gettable, Heat lib, Collateral missing
        val acts = j.steps.map { JourneysV1.stepAction(it, admin = true) }
        assertEquals(listOf(JvStepAction.PLAY, JvStepAction.PLAY, JvStepAction.PLAY, JvStepAction.GET, JvStepAction.PLAY, JvStepAction.NONE), acts)
        assertEquals("a non-admin can't get", JvStepAction.NONE, JourneysV1.stepAction(j.steps[3], admin = false))
        assertEquals("Not in the library or on TV, and it can't be fetched", JourneysV1.missingReason(j.steps[5]))
        assertNull(JourneysV1.missingReason(j.steps[0]))
    }

    @Test
    fun getBodyNamesTheChosenStep() {
        val j = journey()
        val b = JSONObject(JourneysV1.getBody(j.steps, 3))
        assertEquals(3, b.getInt("index"))
        assertEquals(j.steps[3].tmdbId, b.getInt("tmdbId"))
        assertEquals("no step = the server's next missing one", "{}", JourneysV1.getBody(j.steps, null))
        assertEquals("out of range = {}", "{}", JourneysV1.getBody(j.steps, 99))
    }

    @Test
    fun askFeedback() {
        assertEquals("Get it", JourneysV1.askLabel(null))
        assertEquals("Asking…", JourneysV1.askLabel(JvAsk(JvAskState.ASKING)))
        val q = JourneysV1.ask(JvGet.Queued(500))
        assertEquals(JvAskState.QUEUED, q.state)
        assertEquals("On its way", JourneysV1.askLabel(q))
        val b = JourneysV1.ask(JvGet.Refused("Daily request limit reached"))
        assertEquals("Blocked", JourneysV1.askLabel(b))
        assertEquals("the 409 reason is shown as is", "Daily request limit reached", JourneysV1.askText(b))
    }

    @Test
    fun pathButtonsPlayStartsNoPauseConfusion() {
        // not started: Play is the way in, no Start, no Pause
        assertEquals(listOf(JvBtn.PLAY, JvBtn.DROP), JourneysV1.pathButtons("none", canPlay = true, confirmingDrop = false))
        // started: Remove (progress kept) instead of Pause
        assertEquals(listOf(JvBtn.PLAY, JvBtn.REMOVE, JvBtn.DROP), JourneysV1.pathButtons("active", canPlay = true, confirmingDrop = false))
        assertEquals(listOf(JvBtn.PLAY, JvBtn.ADD_BACK, JvBtn.DROP), JourneysV1.pathButtons("paused", canPlay = true, confirmingDrop = false))
        assertEquals(listOf(JvBtn.PLAY, JvBtn.ADD_BACK), JourneysV1.pathButtons("dropped", canPlay = true, confirmingDrop = false))
        assertEquals("finished: nothing to start or drop", emptyList<JvBtn>(), JourneysV1.pathButtons("done", canPlay = false, confirmingDrop = false))
        assertEquals("drop only behind a confirm", listOf(JvBtn.DROP_CONFIRM, JvBtn.DROP_CANCEL), JourneysV1.pathButtons("active", canPlay = true, confirmingDrop = true))
        assertEquals("▶  Play: Thief", JourneysV1.btnLabel(JvBtn.PLAY, "Thief"))
        assertEquals("Remove from my journeys", JourneysV1.btnLabel(JvBtn.REMOVE, null))
    }

    @Test
    fun yourJourneyLineOnlyOnceItsYours() {
        assertEquals("Your journey: The road to Heat · 2 of 6 seen", JourneysV1.yourJourneyLine("The road to Heat", "active", 4, 2, 6))
        assertEquals("Your journey: X · every step seen", JourneysV1.yourJourneyLine("X", "active", null, 4, 4))
        assertNull(JourneysV1.yourJourneyLine("X", "none", 0, 0, 4))
        assertNull(JourneysV1.yourJourneyLine("X", "paused", 0, 0, 4))
    }

    @Test
    fun playNeverStartsAFinishedOrAlreadyActiveJourney() {
        assertTrue(JourneysV1.startsOnPlay("none"))
        assertTrue(JourneysV1.startsOnPlay("paused"))
        assertTrue(JourneysV1.startsOnPlay("dropped"))
        assertFalse(JourneysV1.startsOnPlay("active"))
        assertFalse("replaying a finished journey must not send start", JourneysV1.startsOnPlay("done"))
    }

    @Test
    fun playingAnotherFilmThanTheOfferedOneSkipsNothing() {
        val steps = journey().steps
        val now = inOrder(steps)!!
        val later = steps.indices.first { it > now && steps[it].tmdbId != null && steps[it].source.playable }
        val playId = steps[later].tmdbId!!
        assertEquals(listOf(JourneysV1.Signal.Start, JourneysV1.Signal.Play(playId)), JourneysV1.playSignals("none", steps, later))
        assertEquals(listOf(JourneysV1.Signal.Play(playId)), JourneysV1.playSignals("active", steps, later))
        assertEquals("finished: no start", listOf(JourneysV1.Signal.Play(steps[now].tmdbId!!)), JourneysV1.playSignals("done", steps, now))
    }

    @Test
    fun startedComesFromTheServerAndMayBeMissing() {
        fun st(more: String) = JourneysV1.step(JSONObject("""{"n":1,"title":"A","source":"library","itemId":"ab"$more}"""), base)!!
        assertTrue(st(""","resume":true,"resumeAt":1766540000""").resume)
        assertEquals(1766540000L, st(""","resume":true,"resumeAt":1766540000""").resumeAt)
        assertFalse("an older server says nothing", st("").resume)
        assertNull(st("").resumeAt)
        assertNull(st(""","resume":true,"resumeAt":null""").resumeAt)
    }

    @Test
    fun getFailureIsTryAgainAndQueuedIsNotAskedTwice() {
        val e = JourneysV1.ask(JvGet.Failed("Couldn't reach the server. Try again."))
        assertEquals(JvAskState.ERROR, e.state)
        assertEquals("Try again", JourneysV1.askLabel(e))
        assertEquals("Couldn't reach the server. Try again.", JourneysV1.askText(e))
        assertTrue(JourneysV1.canAsk(null))
        assertTrue(JourneysV1.canAsk(e))
        assertTrue(JourneysV1.canAsk(JvAsk(JvAskState.BLOCKED, "cap")))
        assertFalse(JourneysV1.canAsk(JvAsk(JvAskState.ASKING)))
        assertFalse("already queued: no re-ask", JourneysV1.canAsk(JvAsk(JvAskState.QUEUED)))
    }

    @Test
    fun statusAfterAnAction() {
        assertEquals("active", JourneysV1.statusAfter("start"))
        assertEquals("paused", JourneysV1.statusAfter("pause"))
        assertEquals("dropped", JourneysV1.statusAfter("drop"))
        assertEquals("Couldn't save that. Try again.", JourneysV1.TOAST_NOT_SAVED)
    }

    @Test
    fun heroArtIsNeverAnotherFilms() {
        val sum = journey().summary.copy(backdrop = "first unseen film's")
        val st = journey().steps[0].copy(backdrop = null, iptv = null)
        assertNull("no art of its own: the plain background", JourneysV1.heroArt(st, sum))
        assertEquals("step", JourneysV1.heroArt(st.copy(backdrop = "step"), sum))
        val iptv = journey().steps[1].iptv!!.copy(backdrop = "copy")
        assertEquals("copy", JourneysV1.heroArt(st.copy(iptv = iptv), sum))
        assertEquals("no step: the journey's", "first unseen film's", JourneysV1.heroArt(null, sum))
    }

    @Test
    fun iptvSeriesStepOpensItsPageNotAPlay() {
        val st = journey().steps.first { it.iptv != null }
        val film = st.copy(iptv = st.iptv!!.copy(kind = "movie"))
        val series = st.copy(iptv = st.iptv!!.copy(kind = "series"))
        assertFalse(JourneysV1.opensSeriesPage(film))
        assertTrue(JourneysV1.opensSeriesPage(series))
        assertFalse("a library step is never a series page", JourneysV1.opensSeriesPage(series.copy(source = JvSource.LIBRARY)))
    }
}
