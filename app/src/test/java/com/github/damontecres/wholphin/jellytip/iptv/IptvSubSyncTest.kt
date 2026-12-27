package com.github.damontecres.wholphin.jellytip.iptv

import androidx.media3.common.C
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.coroutines.CoroutineContext

/**
 * Pure virtual-time tests for [IptvSubSyncController], [IptvSubSyncRules], [SubSyncReleaseGate], and menu rows.
 * Covers every one-connection, reopen-gate, cancel, abandon, error-classification, and eligibility rule.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IptvSubSyncTest {
    companion object {
        private val filmSubTarget = IptvSubTarget(item = "p1a2b3c4:m:401")
        private val epSubTarget = IptvSubTarget(item = "p1a2b3c4:e:811", series = "p1a2b3c4:s:77")
        private const val subIdA = "a1b2c3d4e5f60718"
        private const val jobIdA = "def5577bf025"
    }

    @Before
    fun resetAvailability() {
        IptvSubSyncAvailability.reset()
    }

    private fun jsonObj(s: String): JsonObject = Json.parseToJsonElement(s) as JsonObject

    private class Harness(
        val events: MutableList<String> = mutableListOf(),
        val appliedOffsets: MutableList<Long> = mutableListOf(),
        val notes: MutableList<String> = mutableListOf(),
        val reopenedOutcomes: MutableList<AutoMatchOutcome> = mutableListOf(),
        var unavailableCallbacks: Int = 0,
        var closeGate: CompletableDeferred<Unit>? = null,
        var closeError: Throwable? = null,
        var directStopGate: CompletableDeferred<Unit>? = null,
        var reopenGate: CompletableDeferred<Unit>? = null,
        var startHandler: suspend (String) -> IptvSubSyncHttp = {
            IptvSubSyncHttp(200, """{"ok":true,"jobId":"$jobIdA","state":"queued","canReopen":false,"reopenAfterMs":null}""")
        },
        var statusHandler: suspend (String) -> IptvSubSyncHttp = {
            IptvSubSyncHttp(200, """{"jobId":"$jobIdA","state":"running","progress":0.45,"etaSec":16,"canReopen":false,"reopenAfterMs":null}""")
        },
        var cancelHandler: suspend (String) -> IptvSubSyncHttp = {
            IptvSubSyncHttp(200, """{"jobId":"$jobIdA","state":"cancelled","ok":false,"error":"Auto-match was cancelled.","code":"cancelled","canReopen":true,"reopenAfterMs":0}""")
        },
    ) {
        val directStopItems = mutableListOf<String>()
        val startBodies = mutableListOf<String>()
        val statusCalls = mutableListOf<String>()
        val cancelCalls = mutableListOf<String>()

        val transport =
            object : IptvSubSyncTransport {
                override suspend fun directStop(item: String): IptvSubSyncHttp {
                    directStopItems += item
                    events += "directStop:$item"
                    directStopGate?.await()
                    return IptvSubSyncHttp(200, """{"ok":true,"released":true}""")
                }

                override suspend fun start(body: String): IptvSubSyncHttp {
                    startBodies += body
                    events += "start"
                    return startHandler(body)
                }

                override suspend fun status(jobId: String): IptvSubSyncHttp {
                    statusCalls += jobId
                    events += "status:$jobId"
                    return statusHandler(jobId)
                }

                override suspend fun cancel(jobId: String): IptvSubSyncHttp {
                    cancelCalls += jobId
                    events += "cancel:$jobId"
                    return cancelHandler(jobId)
                }
            }

        val adapter =
            object : IptvSubSyncAdapter {
                override suspend fun closeStream() {
                    events += "closeStream"
                    closeGate?.await()
                    closeError?.let { throw it }
                    events += "closeStreamDone"
                }

                override suspend fun reopenStream(outcome: AutoMatchOutcome) {
                    events += "reopen:${outcome.kind}"
                    reopenGate?.await()
                    events += "reopenDone:${outcome.kind}"
                    reopenedOutcomes += outcome
                }

                override fun applyOffset(offsetMs: Long) {
                    events += "applyOffset:$offsetMs"
                    appliedOffsets += offsetMs
                }

                override fun onNote(message: String) {
                    notes += message
                }

                override fun onUnavailable() {
                    unavailableCallbacks++
                }
            }
    }

    // ---------- 1. Transport shapes against server-subsync.py.txt and server-direct-stop.py.txt ----------

    @Test
    fun transportBodiesPathsAndServerSnapshotsMatchContract() {
        // Direct stop sends exact {"id": ...} required by server-direct-stop.py.txt (never {"device": ...})
        val stopObj = jsonObj(IptvSubSyncRules.directStopBody("p1a2b3c4:m:401"))
        assertEquals(setOf("id"), stopObj.keys)
        assertEquals("p1a2b3c4:m:401", stopObj["id"]?.jsonPrimitive?.content)

        // Film start body omits series; episode includes series; positionMs clamped to 0..86_400_000
        val filmBody = jsonObj(IptvSubSyncRules.startBody(filmSubTarget, subIdA, 90_000L))
        assertEquals("p1a2b3c4:m:401", filmBody["item"]?.jsonPrimitive?.content)
        assertNull(filmBody["series"])
        assertEquals(subIdA, filmBody["subId"]?.jsonPrimitive?.content)
        assertEquals("90000", filmBody["positionMs"]?.jsonPrimitive?.content)

        val epBody = jsonObj(IptvSubSyncRules.startBody(epSubTarget, subIdA, -500L))
        assertEquals("p1a2b3c4:e:811", epBody["item"]?.jsonPrimitive?.content)
        assertEquals("p1a2b3c4:s:77", epBody["series"]?.jsonPrimitive?.content)
        assertEquals("0", epBody["positionMs"]?.jsonPrimitive?.content)

        val clampedHigh = jsonObj(IptvSubSyncRules.startBody(filmSubTarget, subIdA, 999_999_999L))
        assertEquals(SUBSYNC_MAX_POS_MS.toString(), clampedHigh["positionMs"]?.jsonPrimitive?.content)

        // Path validation rejects bad jobIds
        assertEquals("v1/iptv/subs/sync/$jobIdA", IptvSubSyncRules.statusPath(jobIdA))
        assertEquals("v1/iptv/subs/sync/$jobIdA/cancel", IptvSubSyncRules.cancelPath(jobIdA))
        assertNull(IptvSubSyncRules.statusPath("../bad"))
        assertNull(IptvSubSyncRules.cancelPath("not12hex"))

        // Server done snapshot parsing
        val doneJson =
            """{"jobId":"$jobIdA","state":"done","ok":true,"canReopen":true,"reopenAfterMs":0,""" +
                """"result":{"ok":true,"offsetMs":13000,"confidence":0.99,"alreadySynced":false,"label":"Moved +13.0 s","subId":"$subIdA","saved":false}}"""
        val doneView = IptvSubSyncRules.parseJobView(200, doneJson)
        assertNotNull(doneView)
        assertEquals(AutoMatchServerState.DONE, doneView!!.state)
        assertTrue(doneView.canReopen)
        assertEquals(0L, doneView.reopenAfterMs)
        assertEquals(13_000L, doneView.result?.offsetMs)
        assertFalse(doneView.result!!.alreadySynced)

        // Missing canReopen defaults to false (unknown = wait)
        val unknownReopen = IptvSubSyncRules.parseJobView(200, """{"jobId":"$jobIdA","state":"done","ok":true}""")
        assertNotNull(unknownReopen)
        assertFalse(unknownReopen!!.canReopen)
    }

    // ---------- 2. One-connection rule: closeStream + direct/stop {id} BEFORE POST /subs/sync ----------

    @Test
    fun directPlayClosesStreamAndSendsDirectStopIdBeforeStartingSync() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val closeGate = CompletableDeferred<Unit>()
            val directStopGate = CompletableDeferred<Unit>()
            val h = Harness(closeGate = closeGate, directStopGate = directStopGate)
            h.statusHandler = {
                IptvSubSyncHttp(
                    200,
                    """{"jobId":"$jobIdA","state":"done","ok":true,"canReopen":true,"reopenAfterMs":0,""" +
                        """"result":{"ok":true,"offsetMs":1200,"confidence":0.97,"alreadySynced":false,"label":"Moved +1.2 s","subId":"$subIdA","saved":false}}""",
                )
            }
            val gate = SubSyncReleaseGate()
            val ctrl = IptvSubSyncController(h.transport, h.adapter, workScope, gate, nowMs = { testScheduler.currentTime })

            ctrl.start(AutoMatchRequest(filmSubTarget, subIdA, positionMs = 95_000L, direct = true))
            runCurrent()

            // Still inside closeStream: neither directStop nor start may be called yet
            assertEquals(AutoMatchPhase.CLOSING, ctrl.state.value.phase)
            assertTrue(gate.isHeld)
            assertTrue(h.directStopItems.isEmpty())
            assertTrue(h.startBodies.isEmpty())

            // Finish closeStream -> directStop starts with exact item id; start still waits
            closeGate.complete(Unit)
            runCurrent()
            assertEquals(listOf("p1a2b3c4:m:401"), h.directStopItems)
            assertTrue(h.startBodies.isEmpty())

            // Finish directStop -> POST /v1/iptv/subs/sync fires strictly after both
            directStopGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(
                listOf(
                    "closeStream",
                    "closeStreamDone",
                    "directStop:p1a2b3c4:m:401",
                    "start",
                    "status:$jobIdA",
                    "applyOffset:1200",
                    "reopen:MATCHED",
                    "reopenDone:MATCHED",
                ),
                h.events,
            )
            assertEquals(listOf(1_200L), h.appliedOffsets)
            assertEquals(listOf("Subtitles moved 1.2 s later"), h.notes)
            assertEquals(AutoMatchPhase.IDLE, ctrl.state.value.phase)
            assertFalse(gate.isHeld)
        }

    @Test
    fun proxiedPlaySkipsDirectStopAndWaitsForCloseStreamBeforeStart() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val closeGate = CompletableDeferred<Unit>()
            val h = Harness(closeGate = closeGate)
            h.statusHandler = {
                IptvSubSyncHttp(
                    200,
                    """{"jobId":"$jobIdA","state":"done","ok":true,"canReopen":true,"reopenAfterMs":0,""" +
                        """"result":{"ok":true,"offsetMs":-1200,"confidence":0.95,"alreadySynced":false,"label":"Moved -1.2 s","subId":"$subIdA","saved":false}}""",
                )
            }
            val ctrl = IptvSubSyncController(h.transport, h.adapter, workScope, nowMs = { testScheduler.currentTime })

            ctrl.start(AutoMatchRequest(epSubTarget, subIdA, positionMs = 42_000L, direct = false))
            runCurrent()
            assertTrue(h.startBodies.isEmpty())

            closeGate.complete(Unit)
            advanceUntilIdle()

            assertTrue(h.directStopItems.isEmpty())
            assertEquals(
                listOf("closeStream", "closeStreamDone", "start", "status:$jobIdA", "applyOffset:-1200", "reopen:MATCHED", "reopenDone:MATCHED"),
                h.events,
            )
            assertEquals(listOf("Subtitles moved 1.2 s earlier"), h.notes)
        }

    // ---------- 3. Reopen only when canReopen == true AND reopenAfterMs has elapsed ----------

    @Test
    fun reopensOnlyAfterCanReopenTrueAndReopenAfterMsElapsed() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val h = Harness()
            var poll = 0
            h.statusHandler = {
                poll++
                when (poll) {
                    1 -> IptvSubSyncHttp(200, """{"jobId":"$jobIdA","state":"running","progress":0.45,"etaSec":16,"canReopen":false,"reopenAfterMs":null}""")
                    2 -> IptvSubSyncHttp(200, """{"jobId":"$jobIdA","state":"settling","progress":0.92,"etaSec":2,"canReopen":false,"reopenAfterMs":null}""")
                    3 -> IptvSubSyncHttp(200, """{"jobId":"$jobIdA","state":"done","ok":true,"canReopen":false,"reopenAfterMs":800,"result":{"ok":true,"offsetMs":60,"confidence":0.98,"alreadySynced":true,"label":"In sync","subId":"$subIdA","saved":false}}""")
                    else -> IptvSubSyncHttp(200, """{"jobId":"$jobIdA","state":"done","ok":true,"canReopen":true,"reopenAfterMs":500,"result":{"ok":true,"offsetMs":60,"confidence":0.98,"alreadySynced":true,"label":"In sync","subId":"$subIdA","saved":false}}""")
                }
            }
            val ctrl = IptvSubSyncController(h.transport, h.adapter, workScope, nowMs = { testScheduler.currentTime })

            ctrl.start(AutoMatchRequest(filmSubTarget, subIdA, 60_000L))
            runCurrent()
            assertEquals(AutoMatchPhase.MATCHING, ctrl.state.value.phase)

            // Poll 1 at 1000 ms -> running 0.45, 16 s left
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(0.45f, ctrl.state.value.progress, 0.001f)
            assertEquals("About 16 seconds left", ctrl.state.value.etaText)
            assertTrue(h.reopenedOutcomes.isEmpty())

            // Poll 2 at 2000 ms -> settling
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals("Finishing up...", ctrl.state.value.etaText)
            assertTrue(h.reopenedOutcomes.isEmpty())

            // Poll 3 at 3000 ms -> done, but canReopen=false -> MUST NOT reopen yet
            advanceTimeBy(1_000L)
            runCurrent()
            assertTrue("canReopen=false must block reopen", h.reopenedOutcomes.isEmpty())

            // Poll 4 at 3800 ms -> done with canReopen=true, reopenAfterMs=500 -> MUST wait 500 ms
            advanceTimeBy(800L)
            runCurrent()
            assertEquals(AutoMatchPhase.SETTLING_REOPEN, ctrl.state.value.phase)
            assertTrue(h.reopenedOutcomes.isEmpty())

            advanceTimeBy(499L)
            runCurrent()
            assertTrue("must not reopen 1 ms before reopenAfterMs", h.reopenedOutcomes.isEmpty())

            advanceTimeBy(1L)
            runCurrent()
            assertEquals(1, h.reopenedOutcomes.size)
            assertEquals(listOf("Already in sync"), h.notes)
            assertEquals(listOf(60L), h.appliedOffsets)
            assertEquals(AutoMatchPhase.IDLE, ctrl.state.value.phase)
        }

    // ---------- 4. Unsure result leaves timing unchanged and shows server sentence ----------

    @Test
    fun unsureResultLeavesTimingUnchangedAndShowsServerSentence() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val serverSentence = "Couldn't match these subtitles confidently. Use subtitle timing instead."
            val h = Harness()
            h.statusHandler = {
                IptvSubSyncHttp(
                    200,
                    """{"jobId":"$jobIdA","state":"failed","ok":false,"error":"$serverSentence","code":"low_confidence","canReopen":true,"reopenAfterMs":0}""",
                )
            }
            val ctrl = IptvSubSyncController(h.transport, h.adapter, workScope, nowMs = { testScheduler.currentTime })

            ctrl.start(AutoMatchRequest(filmSubTarget, subIdA, 60_000L))
            advanceUntilIdle()

            assertTrue("timing must remain unchanged when unsure", h.appliedOffsets.isEmpty())
            assertEquals(listOf(serverSentence), h.notes)
            assertEquals(1, h.reopenedOutcomes.size)
            assertEquals(AutoMatchOutcomeKind.UNSURE, h.reopenedOutcomes.first().kind)
        }

    // ---------- 5. Lost network / unknown canReopen waits until 75 s cap, then tries once ----------

    @Test
    fun lostNetworkAndUnknownCanReopenWaitUntil75sThenTryReopenOnce() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val h = Harness()
            h.statusHandler = { IptvSubSyncHttp(0, null) }
            val ctrl = IptvSubSyncController(h.transport, h.adapter, workScope, nowMs = { testScheduler.currentTime })

            ctrl.start(AutoMatchRequest(filmSubTarget, subIdA, 60_000L))
            runCurrent()

            advanceTimeBy(74_999L)
            runCurrent()
            assertTrue("must not reopen before 75 s cap while status is unknown", h.reopenedOutcomes.isEmpty())

            advanceTimeBy(1L)
            runCurrent()
            assertEquals("must try reopen once at 75 s cap", 1, h.reopenedOutcomes.size)
            assertEquals(AutoMatchOutcomeKind.TIMEOUT, h.reopenedOutcomes.first().kind)
            assertEquals(AutoMatchPhase.IDLE, ctrl.state.value.phase)

            // Advancing further must not trigger a second reopen
            advanceTimeBy(10_000L)
            runCurrent()
            assertEquals(1, h.reopenedOutcomes.size)
        }

    @Test
    fun hungStartRequestStillHits75sWatchdogAndReopensOnce() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val neverReturns = CompletableDeferred<IptvSubSyncHttp>()
            val h = Harness()
            h.startHandler = { neverReturns.await() }
            val ctrl = IptvSubSyncController(h.transport, h.adapter, workScope, nowMs = { testScheduler.currentTime })

            ctrl.start(AutoMatchRequest(filmSubTarget, subIdA, 60_000L))
            runCurrent()
            assertEquals(AutoMatchPhase.STARTING, ctrl.state.value.phase)

            advanceTimeBy(74_999L)
            runCurrent()
            assertTrue(h.reopenedOutcomes.isEmpty())

            advanceTimeBy(1L)
            runCurrent()
            assertEquals(1, h.reopenedOutcomes.size)
            assertEquals(AutoMatchOutcomeKind.TIMEOUT, h.reopenedOutcomes.first().kind)
            assertEquals(AutoMatchPhase.IDLE, ctrl.state.value.phase)
        }

    // ---------- 6. Cancel waits for canReopen + reopenAfterMs before reopening ----------

    @Test
    fun cancelWaitsForServerSettleBeforeReopening() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val h = Harness()
            h.cancelHandler = {
                IptvSubSyncHttp(
                    200,
                    """{"jobId":"$jobIdA","state":"cancelled","ok":false,"error":"Auto-match was cancelled.","code":"cancelled","canReopen":false,"reopenAfterMs":1150}""",
                )
            }
            var statusAfterCancel = 0
            h.statusHandler = {
                statusAfterCancel++
                IptvSubSyncHttp(
                    200,
                    """{"jobId":"$jobIdA","state":"cancelled","ok":false,"error":"Auto-match was cancelled.","code":"cancelled","canReopen":true,"reopenAfterMs":0}""",
                )
            }
            val gate = SubSyncReleaseGate()
            val ctrl = IptvSubSyncController(h.transport, h.adapter, workScope, gate, nowMs = { testScheduler.currentTime })

            ctrl.start(AutoMatchRequest(filmSubTarget, subIdA, 60_000L))
            runCurrent()
            assertEquals(AutoMatchPhase.MATCHING, ctrl.state.value.phase)

            ctrl.cancel()
            runCurrent()
            assertEquals(listOf(jobIdA), h.cancelCalls)
            assertEquals(AutoMatchPhase.CANCELLING, ctrl.state.value.phase)
            assertTrue(gate.isHeld)
            assertTrue(h.reopenedOutcomes.isEmpty())

            advanceTimeBy(1_149L)
            runCurrent()
            assertTrue("must wait full 1150 ms settle before polling status", h.reopenedOutcomes.isEmpty())
            assertEquals(0, statusAfterCancel)

            advanceTimeBy(1L)
            runCurrent()
            assertEquals(1, statusAfterCancel)
            assertEquals(1, h.reopenedOutcomes.size)
            assertEquals(AutoMatchOutcomeKind.CANCELLED, h.reopenedOutcomes.first().kind)
            assertFalse(gate.isHeld)
        }

    @Test
    fun cancelDuringStartImmediatelyCancelsCreatedJobOnServer() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val startReply = CompletableDeferred<IptvSubSyncHttp>()
            val h = Harness()
            h.startHandler = { startReply.await() }
            val ctrl = IptvSubSyncController(h.transport, h.adapter, workScope, nowMs = { testScheduler.currentTime })

            ctrl.start(AutoMatchRequest(filmSubTarget, subIdA, 60_000L))
            runCurrent()
            assertEquals(AutoMatchPhase.STARTING, ctrl.state.value.phase)

            ctrl.cancel()
            runCurrent()
            assertEquals(AutoMatchPhase.CANCELLING, ctrl.state.value.phase)

            startReply.complete(IptvSubSyncHttp(200, """{"ok":true,"jobId":"$jobIdA","state":"queued","canReopen":false,"reopenAfterMs":null}"""))
            advanceUntilIdle()

            assertEquals(listOf(jobIdA), h.cancelCalls)
            assertEquals(1, h.reopenedOutcomes.size)
            assertEquals(AutoMatchOutcomeKind.CANCELLED, h.reopenedOutcomes.first().kind)
        }

    // ---------- 7. Abandon (leaving, Home/screen-off, starting another title, profile switch) ----------

    @Test
    fun abandonCancelsOnServerHoldsSharedGateUntilSettledAndNeverReopensOldPlayer() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val h = Harness()
            h.cancelHandler = {
                IptvSubSyncHttp(
                    200,
                    """{"jobId":"$jobIdA","state":"cancelled","ok":false,"code":"cancelled","canReopen":false,"reopenAfterMs":1200}""",
                )
            }
            h.statusHandler = {
                IptvSubSyncHttp(
                    200,
                    """{"jobId":"$jobIdA","state":"cancelled","ok":false,"code":"cancelled","canReopen":true,"reopenAfterMs":300}""",
                )
            }
            val gate = SubSyncReleaseGate()
            val ctrl = IptvSubSyncController(h.transport, h.adapter, workScope, gate, nowMs = { testScheduler.currentTime })

            ctrl.start(AutoMatchRequest(filmSubTarget, subIdA, 60_000L))
            runCurrent()

            // Simulate user leaving page / pressing Home / starting another title / switching profile
            ctrl.abandon()
            runCurrent()
            assertEquals(listOf(jobIdA), h.cancelCalls)
            assertTrue(gate.isHeld)

            var nextTitleOpened = false
            val nextTitleJob =
                workScope.launch {
                    gate.await()
                    nextTitleOpened = true
                }
            runCurrent()
            assertFalse("next title must wait while gate is held", nextTitleOpened)

            // Wait 1200 ms for status poll -> gets canReopen=true, reopenAfterMs=300
            advanceTimeBy(1_200L)
            runCurrent()
            assertFalse("must still wait reopenAfterMs=300 before releasing gate", nextTitleOpened)

            advanceTimeBy(299L)
            runCurrent()
            assertFalse(nextTitleOpened)

            advanceTimeBy(1L)
            runCurrent()
            assertTrue("next title unblocks once canReopen && reopenAfterMs elapsed", nextTitleOpened)
            assertFalse(gate.isHeld)
            assertTrue("abandoned match must NEVER reopen old player", h.reopenedOutcomes.isEmpty())
            assertTrue("abandoned match must NEVER apply offset", h.appliedOffsets.isEmpty())
            assertTrue("abandoned match must NEVER show toast/note", h.notes.isEmpty())
            nextTitleJob.join()
        }

    // ---------- 8. Error classification: 404 without code, 503 unavailable, 404 not_available ----------

    @Test
    fun startErrorsClassifyUnavailableCorrectlyAndNeverFlashRawNotFound() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)

            // Old server 404 without code (even with raw "not found") -> session unavailable + plain sentence
            val old404 = IptvSubSyncRules.classifyStartError(404, """{"error":"not found"}""")
            assertTrue(old404.unavailable)
            assertEquals(AUTO_MATCH_UNAVAILABLE_MESSAGE, old404.message)

            // 503 with code "unavailable" -> session unavailable
            val unavail503 =
                IptvSubSyncRules.classifyStartError(
                    503,
                    """{"ok":false,"error":"Auto-match isn't available on this server right now.","code":"unavailable"}""",
                )
            assertTrue(unavail503.unavailable)
            assertEquals(AUTO_MATCH_UNAVAILABLE_MESSAGE, unavail503.message)

            // 404 with code "not_available" (M3U episode) -> MUST NOT hide auto-match for the session!
            val notAvail404 =
                IptvSubSyncRules.classifyStartError(
                    404,
                    """{"ok":false,"error":"Stream not available for this title.","code":"not_available"}""",
                )
            assertFalse("404 not_available must not disable auto-match for the session", notAvail404.unavailable)
            assertEquals("Stream not available for this title.", notAvail404.message)

            // 409 conflict & 429 rate limit -> stay available, plain server sentence
            val conflict409 =
                IptvSubSyncRules.classifyStartError(
                    409,
                    """{"ok":false,"error":"Someone else is watching on this account right now. Try again in a bit.","code":"account_busy"}""",
                )
            assertFalse(conflict409.unavailable)
            assertTrue(conflict409.message.contains("Someone else is watching"))

            val rate429 =
                IptvSubSyncRules.classifyStartError(
                    429,
                    """{"ok":false,"error":"Too many timing matches this hour. Try again later.","code":"rate_limited"}""",
                )
            assertFalse(rate429.unavailable)
            assertTrue(rate429.message.contains("Too many timing matches"))

            // Controller marks unavailable on 503 unavailable and ignores subsequent start()
            val h = Harness()
            h.startHandler = {
                IptvSubSyncHttp(503, """{"ok":false,"error":"Auto-match isn't available on this server right now.","code":"unavailable"}""")
            }
            val ctrl = IptvSubSyncController(h.transport, h.adapter, workScope, nowMs = { testScheduler.currentTime })
            ctrl.start(AutoMatchRequest(filmSubTarget, subIdA, 60_000L))
            advanceUntilIdle()

            assertTrue(ctrl.state.value.unavailable)
            assertEquals(1, h.unavailableCallbacks)
            assertEquals(1, h.reopenedOutcomes.size)
            assertEquals(AutoMatchOutcomeKind.UNAVAILABLE, h.reopenedOutcomes.first().kind)

            // Second start is ignored while unavailable
            ctrl.start(AutoMatchRequest(filmSubTarget, subIdA, 60_000L))
            advanceUntilIdle()
            assertEquals(1, h.startBodies.size)
        }

    // ---------- 9. Menu rows & eligibility ----------

    @Test
    fun menuShowsAutoMatchUnderTimingOnlyForActiveFoundSubtitleOnFilmsAndEpisodes() {
        val embedded = listOf(IptvTracks.Option(C.TRACK_TYPE_TEXT, 2, 0, "Spanish", selected = false))

        // Active found sub on film/episode -> Auto-match timing right under Subtitle timing
        val withFound =
            IptvTrackColumns.subtitles(
                embedded,
                IptvTrackColumns.ExternalState(
                    supported = true,
                    trackLabel = "Harbour.Mist.2024.WEB-DL",
                    active = true,
                    offsetMs = 500L,
                ),
            )
        val timingIdx = withFound.indexOfFirst { it.key == IptvTrackColumns.KEY_TIMING }
        val autoIdx = withFound.indexOfFirst { it.key == IptvTrackColumns.KEY_AUTO_MATCH }
        assertTrue(timingIdx >= 0)
        assertEquals("Auto-match must sit directly under Subtitle timing", timingIdx + 1, autoIdx)
        assertEquals(AUTO_MATCH_ROW_TITLE, withFound[autoIdx].label)
        assertEquals(AUTO_MATCH_ROW_HINT, withFound[autoIdx].supporting)
        assertEquals(IptvTrackColumns.Action.AUTO_MATCH, withFound[autoIdx].action)

        // Hidden when found sub is off (Off or embedded)
        val inactive =
            IptvTrackColumns.subtitles(
                embedded,
                IptvTrackColumns.ExternalState(supported = true, trackLabel = "Harbour.Mist.2024.WEB-DL", active = false),
            )
        assertTrue(inactive.none { it.key == IptvTrackColumns.KEY_AUTO_MATCH })

        // Hidden when syncUnavailable = true
        val syncUnavailable =
            IptvTrackColumns.subtitles(
                embedded,
                IptvTrackColumns.ExternalState(
                    supported = true,
                    trackLabel = "Harbour.Mist.2024.WEB-DL",
                    active = true,
                    syncUnavailable = true,
                ),
            )
        assertTrue(syncUnavailable.any { it.key == IptvTrackColumns.KEY_TIMING })
        assertTrue(syncUnavailable.none { it.key == IptvTrackColumns.KEY_AUTO_MATCH })

        // Hidden for live, catch-up, recordings (supported = false)
        val liveCols = IptvTrackColumns.subtitles(embedded, IptvTrackColumns.ExternalState(supported = false, trackLabel = "X", active = true))
        assertTrue(liveCols.none { it.key == IptvTrackColumns.KEY_AUTO_MATCH })

        // canOffer matches the same rules
        assertTrue(IptvSubSyncRules.canOffer(filmSubTarget, subActive = true, subId = subIdA))
        assertFalse(IptvSubSyncRules.canOffer(null, subActive = true, subId = subIdA))
        assertFalse(IptvSubSyncRules.canOffer(filmSubTarget, subActive = false, subId = subIdA))
        assertFalse(IptvSubSyncRules.canOffer(filmSubTarget, subActive = true, subId = subIdA, syncUnavailable = true))
    }

    @Test
    fun secondStartWhileActiveIsIgnored() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val h = Harness()
            val ctrl = IptvSubSyncController(h.transport, h.adapter, workScope, nowMs = { testScheduler.currentTime })

            ctrl.start(AutoMatchRequest(filmSubTarget, subIdA, 30_000L))
            runCurrent()
            ctrl.start(AutoMatchRequest(filmSubTarget, subIdA, 30_000L))
            runCurrent()

            assertEquals(1, h.startBodies.size)
            ctrl.abandon()
            advanceUntilIdle()
        }

    // ---------- 10. Regression tests for review.md P1 & P3 fixes ----------

    @Test
    fun closeStreamFailureAbortsWithoutCallingServerReleasesGateAndShowsErrorNote() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val h = Harness(closeError = IllegalStateException("ExoPlayer release failed"))
            val gate = SubSyncReleaseGate()
            val ctrl = IptvSubSyncController(h.transport, h.adapter, workScope, gate, nowMs = { testScheduler.currentTime })

            ctrl.start(AutoMatchRequest(filmSubTarget, subIdA, positionMs = 60_000L, direct = true))
            advanceUntilIdle()

            assertTrue("server direct/stop must NOT be called when closeStream fails", h.directStopItems.isEmpty())
            assertTrue("server /subs/sync must NOT be called when closeStream fails", h.startBodies.isEmpty())
            assertTrue("reopenStream must NOT be called when closeStream failed", h.reopenedOutcomes.isEmpty())
            assertEquals(AutoMatchPhase.IDLE, ctrl.state.value.phase)
            assertFalse("release gate must not stay held after closeStream error", gate.isHeld)
            assertEquals(1, h.notes.size)
        }

    @Test
    fun cancelledActiveCoroutineOrScopeAlwaysReleasesGateAndResetsToIdle() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val waitScope = CoroutineScope(SupervisorJob() + dispatcher)
            val neverReturns = CompletableDeferred<IptvSubSyncHttp>()
            val h = Harness()
            h.startHandler = { neverReturns.await() }
            val gate = SubSyncReleaseGate()
            val ctrl = IptvSubSyncController(h.transport, h.adapter, workScope, gate, nowMs = { testScheduler.currentTime })

            ctrl.start(AutoMatchRequest(filmSubTarget, subIdA, positionMs = 60_000L))
            runCurrent()
            assertEquals(AutoMatchPhase.STARTING, ctrl.state.value.phase)
            assertTrue(gate.isHeld)

            var otherStreamOpened = false
            val waiter =
                waitScope.launch {
                    gate.await()
                    otherStreamOpened = true
                }
            runCurrent()
            assertFalse(otherStreamOpened)

            // Cancelling the controller's coroutine scope must immediately release the gate and reset to IDLE
            workScope.cancel()
            runCurrent()
            assertFalse("gate must never stay closed after cancelled coroutine", gate.isHeld)
            assertEquals(AutoMatchPhase.IDLE, ctrl.state.value.phase)
            assertTrue("other streams must unblock immediately when coroutine is cancelled", otherStreamOpened)
            waiter.join()

            // Even starting on an already-cancelled scope must never leave the gate held
            val deadScope = CoroutineScope(SupervisorJob() + dispatcher).also { it.cancel() }
            val ctrl2 = IptvSubSyncController(h.transport, h.adapter, deadScope, gate, nowMs = { testScheduler.currentTime })
            ctrl2.start(AutoMatchRequest(filmSubTarget, subIdA, positionMs = 60_000L))
            runCurrent()
            assertFalse("gate must never stay closed on already-cancelled scope", gate.isHeld)
            assertEquals(AutoMatchPhase.IDLE, ctrl2.state.value.phase)
        }

    @Test
    fun watchdogTimeoutAllowsSuspendingReopenStreamToCompleteAndResetToIdle() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val neverReturns = CompletableDeferred<IptvSubSyncHttp>()
            val reopenGate = CompletableDeferred<Unit>()
            val h = Harness(reopenGate = reopenGate)
            h.startHandler = { neverReturns.await() }
            val gate = SubSyncReleaseGate()
            val ctrl = IptvSubSyncController(h.transport, h.adapter, workScope, gate, nowMs = { testScheduler.currentTime })

            ctrl.start(AutoMatchRequest(filmSubTarget, subIdA, positionMs = 60_000L))
            runCurrent()

            advanceTimeBy(75_000L)
            runCurrent()
            assertEquals(AutoMatchPhase.REOPENING, ctrl.state.value.phase)
            assertFalse("gate must already be open before reopenStream", gate.isHeld)
            assertTrue("reopenStream must be entered on watchdog timeout", "reopen:TIMEOUT" in h.events)
            assertTrue(h.reopenedOutcomes.isEmpty())

            // Completing the suspending reopenStream must succeed (not self-cancelled by watchdogJob.cancel())
            reopenGate.complete(Unit)
            runCurrent()
            assertEquals(1, h.reopenedOutcomes.size)
            assertEquals(AutoMatchOutcomeKind.TIMEOUT, h.reopenedOutcomes.first().kind)
            assertEquals(AutoMatchPhase.IDLE, ctrl.state.value.phase)
        }

    @Test
    fun startYieldsBeforeCloseStreamSoPanelCanPaintFirst() {
        val queued = ArrayDeque<Runnable>()
        val mainImmediate =
            object : CoroutineDispatcher() {
                override fun isDispatchNeeded(context: CoroutineContext): Boolean = false

                override fun dispatch(
                    context: CoroutineContext,
                    block: Runnable,
                ) {
                    queued.addLast(block)
                }
            }
        val workScope = CoroutineScope(SupervisorJob() + mainImmediate)
        val h = Harness()
        h.startHandler = {
            IptvSubSyncHttp(
                200,
                """{"jobId":"$jobIdA","state":"done","ok":true,"canReopen":true,"reopenAfterMs":0,""" +
                    """"result":{"ok":true,"offsetMs":500,"confidence":0.95,"alreadySynced":false,"label":"+0.5 s","subId":"$subIdA","saved":false}}""",
            )
        }
        val gate = SubSyncReleaseGate()
        val ctrl = IptvSubSyncController(h.transport, h.adapter, workScope, gate, nowMs = { 0L })

        try {
            ctrl.start(AutoMatchRequest(filmSubTarget, subIdA, positionMs = 60_000L, direct = true))

            // Right after start() returns on Main.immediate, phase is CLOSING (panel can paint) and closeStream has NOT run yet
            assertEquals(AutoMatchPhase.CLOSING, ctrl.state.value.phase)
            assertTrue("closeStream must yield before running on Main.immediate", h.events.isEmpty())
            assertTrue("continuation must be queued via yield()", queued.isNotEmpty())

            // Draining queued Main runnables runs closeStream -> directStop -> start strictly in order
            while (queued.isNotEmpty()) {
                queued.removeFirst().run()
            }
            assertEquals(
                listOf("closeStream", "closeStreamDone", "directStop:p1a2b3c4:m:401", "start", "applyOffset:500", "reopen:MATCHED", "reopenDone:MATCHED"),
                h.events,
            )
            assertEquals(AutoMatchPhase.IDLE, ctrl.state.value.phase)
            assertFalse(gate.isHeld)
        } finally {
            workScope.cancel()
        }
    }
}
