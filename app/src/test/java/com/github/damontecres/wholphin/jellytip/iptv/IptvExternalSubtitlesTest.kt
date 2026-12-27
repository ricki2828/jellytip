package com.github.damontecres.wholphin.jellytip.iptv

import androidx.media3.common.C
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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
 * IPTV external subtitles (step 6 of design.md): WebVTT cue parsing, cue lookup with timing shift and remux start
 * offset, exact next-change scheduling, single-subtitle exclusivity in every order, menu rows, debounced save once,
 * episode change during pending answers, and /play restore.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class IptvExternalSubtitlesTest {
    private val film = IptvTarget("p1a2b3c4:m:401", "Harbour Mist", vodId = "p1a2b3c4:m:401")
    private val ep1 = IptvTarget("p1a2b3c4:e:811", "Lantern Cove S01E01", seriesId = "p1a2b3c4:s:77", episodeId = "p1a2b3c4:e:811")
    private val ep2 = IptvTarget("p1a2b3c4:e:812", "Lantern Cove S01E02", seriesId = "p1a2b3c4:s:77", episodeId = "p1a2b3c4:e:812")
    private val live = IptvTarget("p1a2b3c4:ch:7", "Harbour News")
    private val catchUp = IptvTarget("p1a2b3c4:ch:7", "Morning Bulletin", start = 1_700_000_000L, stop = 1_700_003_600L)
    private val recording = IptvTarget("rec-42", "Harbour Match", recordingId = "rec-42")

    private val subIdA = "a1b2c3d4e5f60718"
    private val subIdB = "b2c3d4e5f6071829"

    private val sampleVtt =
        "\uFEFFWEBVTT - Harbour Mist\r\n" +
            "\r\n" +
            "NOTE Generated clean subtitle\r\n" +
            "\r\n" +
            "2\r\n" +
            "00:00:10.000 --> 00:00:12.500 align:middle\r\n" +
            "<i>Quiet tide</i> &amp; fog\r\n" +
            "Price &lt; 10 &gt; 2\r\n" +
            "\r\n" +
            "00:02.000 --> 00:04.500\r\n" +
            "Escaped &lt;i&gt;literal&lt;/i&gt; tag\r\n" +
            "\r\n" +
            "00:00:15.000 --> 00:00:14.000\r\n" +
            "Invalid negative duration\r\n" +
            "\r\n" +
            "00:00:16.000 --> 00:00:18.000\r\n" +
            "   \r\n"

    private fun opt(
        type: Int,
        group: Int,
        label: String,
        selected: Boolean,
    ) = IptvTracks.Option(type, group, 0, label, selected)

    // ---------- 1. WebVTT cue parsing ----------

    @Test
    fun parsesServerWebVttWithItalicsEntitiesShortTimestampsAndDropsBadCues() {
        val cues = IptvVttParser.parse(sampleVtt)
        assertEquals(2, cues.size)

        // Sorted by startMs: 2.0 s cue comes before 10.0 s cue
        assertEquals(2_000L, cues[0].startMs)
        assertEquals(4_500L, cues[0].endMs)
        assertEquals("Escaped <i>literal</i> tag", cues[0].text)
        assertTrue("escaped &lt;i&gt; must not create an italic span", cues[0].italics.isEmpty())

        assertEquals(10_000L, cues[1].startMs)
        assertEquals(12_500L, cues[1].endMs)
        assertEquals("Quiet tide & fog\nPrice < 10 > 2", cues[1].text)
        assertEquals(listOf(ItalicSpan(0, 10)), cues[1].italics)
    }

    // ---------- 2. Cue lookup with timing shift and remux start offset ----------

    @Test
    fun findsCorrectCuesWithShiftAndRemuxStartOffset() {
        val index =
            IptvCueIndex(
                listOf(
                    TimedCue(10_000L, 12_000L, "Line one"),
                    TimedCue(11_000L, 13_000L, "Line two"),
                    TimedCue(610_000L, 612_000L, "After ten minutes"),
                ),
            )

        // Direct stream, no shift: start inclusive, end exclusive, overlapping cues in order
        assertTrue(index.evaluate(9_999L, offsetMs = 0L).active.isEmpty())
        assertEquals(listOf("Line one"), index.evaluate(10_000L, offsetMs = 0L).active.map { it.text })
        assertEquals(listOf("Line one", "Line two"), index.evaluate(11_500L, offsetMs = 0L).active.map { it.text })
        assertEquals(listOf("Line two"), index.evaluate(12_000L, offsetMs = 0L).active.map { it.text })
        assertTrue(index.evaluate(13_000L, offsetMs = 0L).active.isEmpty())

        // Positive shift (+2.0 s = subtitles later): [10s, 12s) moves to [12s, 14s)
        assertTrue(index.evaluate(11_500L, offsetMs = 2_000L).active.isEmpty())
        assertEquals(listOf("Line one"), index.evaluate(12_000L, offsetMs = 2_000L).active.map { it.text })
        assertEquals(listOf("Line one", "Line two"), index.evaluate(13_500L, offsetMs = 2_000L).active.map { it.text })

        // Negative shift (-1.5 s = subtitles earlier): [10s, 12s) moves to [8.5s, 10.5s)
        assertEquals(listOf("Line one"), index.evaluate(8_500L, offsetMs = -1_500L).active.map { it.text })
        assertEquals(listOf("Line one", "Line two"), index.evaluate(9_500L, offsetMs = -1_500L).active.map { it.text })

        // Repackaged / remuxed stream: playerPosition=10.5s + startOffset=600s -> item time 610.5s
        assertEquals(
            listOf("After ten minutes"),
            index.evaluate(playerPositionMs = 10_500L, offsetMs = 0L, startOffsetMs = 600_000L).active.map { it.text },
        )
        // Same remux with +1.0 s shift: 610.5s - 1s = 609.5s (not yet); 611.5s - 1s = 610.5s (active)
        assertTrue(index.evaluate(playerPositionMs = 10_500L, offsetMs = 1_000L, startOffsetMs = 600_000L).active.isEmpty())
        assertEquals(
            listOf("After ten minutes"),
            index.evaluate(playerPositionMs = 11_500L, offsetMs = 1_000L, startOffsetMs = 600_000L).active.map { it.text },
        )
    }

    // ---------- 3. Next change time & scheduler sleep ----------

    @Test
    fun computesExactNextChangeTimeAndStopsAfterLastCue() {
        val index =
            IptvCueIndex(
                listOf(
                    TimedCue(1_000L, 5_000L, "Long"),
                    TimedCue(2_000L, 3_000L, "Short"),
                    TimedCue(20_000L, 22_000L, "Later"),
                ),
            )

        // Before first cue -> waits to 1000 ms
        assertEquals(400L, index.evaluate(600L, 0L).nextChangeInMs)
        // Inside Long before Short starts -> waits to Short.start (2000 ms)
        assertEquals(1_000L, index.evaluate(1_000L, 0L).nextChangeInMs)
        // Inside both Long and Short -> waits to Short.end (3000 ms)
        assertEquals(800L, index.evaluate(2_200L, 0L).nextChangeInMs)
        // After Short ends, inside Long -> waits to Long.end (5000 ms)
        assertEquals(1_500L, index.evaluate(3_500L, 0L).nextChangeInMs)
        // Between Long and Later -> waits to Later.start (20000 ms); schedule caps long sleep at MAX_SLEEP_MS
        assertEquals(15_000L, index.evaluate(5_000L, 0L).nextChangeInMs)
        assertEquals(IptvCueSchedule.MAX_SLEEP_MS, IptvCueSchedule.delayMs(15_000L, playbackSpeed = 1f))
        // Speed 2x halves sleep duration
        assertEquals(500L, IptvCueSchedule.delayMs(1_000L, playbackSpeed = 2f))
        // After last cue -> null (nothing runs!)
        assertNull(index.evaluate(22_000L, 0L).nextChangeInMs)
        assertNull(IptvCueSchedule.delayMs(null))
    }

    // ---------- 4. One-at-a-time exclusivity in every order ----------

    @Test
    fun oneAtATimeRuleCoversEveryOrderIncludingLateEmbeddedTracks() {
        // 1. Embedded already on, then found subtitle activates -> disable embedded, render external only
        val extOverEmb = IptvSubExclusivity.resolve(externalActive = true, externalRestoring = false, embeddedSelected = true)
        assertEquals(IptvSubExclusivity.ActiveSource.EXTERNAL, extOverEmb.render)
        assertTrue(extOverEmb.disableEmbedded)
        assertFalse(extOverEmb.deactivateExternal)

        // 2. Found subtitle already on, no embedded -> render external, no redundant disable call
        val extAlone = IptvSubExclusivity.resolve(externalActive = true, externalRestoring = false, embeddedSelected = false)
        assertEquals(IptvSubExclusivity.ActiveSource.EXTERNAL, extAlone.render)
        assertFalse(extAlone.disableEmbedded)

        // 3. Found subtitle restoring from /play when a late embedded track appears -> hold embedded off, render nothing yet
        val lateDuringRestore = IptvSubExclusivity.resolve(externalActive = false, externalRestoring = true, embeddedSelected = true)
        assertEquals(IptvSubExclusivity.ActiveSource.NONE, lateDuringRestore.render)
        assertTrue(lateDuringRestore.disableEmbedded)

        // 4. Found subtitle on -> user picks an embedded track -> deactivate external, render embedded
        val userEmb = IptvSubExclusivity.resolve(externalActive = true, externalRestoring = false, embeddedSelected = false, userPickedEmbedded = true)
        assertEquals(IptvSubExclusivity.ActiveSource.EMBEDDED, userEmb.render)
        assertFalse(userEmb.disableEmbedded)
        assertTrue(userEmb.deactivateExternal)

        // 5. Found subtitle on -> user picks Off -> disable embedded & deactivate external, render nothing
        val userOffFromExt = IptvSubExclusivity.resolve(externalActive = true, externalRestoring = false, embeddedSelected = false, userPickedOff = true)
        assertEquals(IptvSubExclusivity.ActiveSource.NONE, userOffFromExt.render)
        assertTrue(userOffFromExt.disableEmbedded)
        assertTrue(userOffFromExt.deactivateExternal)

        // 6. Embedded on -> user picks Off -> disable embedded, render nothing
        val userOffFromEmb = IptvSubExclusivity.resolve(externalActive = false, externalRestoring = false, embeddedSelected = true, userPickedOff = true)
        assertEquals(IptvSubExclusivity.ActiveSource.NONE, userOffFromEmb.render)
        assertTrue(userOffFromEmb.disableEmbedded)
        assertFalse(userOffFromEmb.deactivateExternal)

        // 7. Embedded alone (no found sub) -> render embedded
        val embAlone = IptvSubExclusivity.resolve(externalActive = false, externalRestoring = false, embeddedSelected = true)
        assertEquals(IptvSubExclusivity.ActiveSource.EMBEDDED, embAlone.render)
        assertFalse(embAlone.disableEmbedded)

        // 8. Neither on -> render nothing
        val none = IptvSubExclusivity.resolve(externalActive = false, externalRestoring = false, embeddedSelected = false)
        assertEquals(IptvSubExclusivity.ActiveSource.NONE, none.render)
        assertFalse(none.disableEmbedded)
    }

    // ---------- 5. Menu rows for film / live / recording / catch-up / busy / unavailable ----------

    @Test
    fun menuRowsFollowOrderAndHideOptionsForLiveCatchUpRecordingsAndUnavailable() {
        // Eligible targets: only films and episodes
        assertEquals(IptvSubTarget("p1a2b3c4:m:401"), IptvSubRules.targetOf(film))
        assertEquals(IptvSubTarget("p1a2b3c4:e:811", "p1a2b3c4:s:77"), IptvSubRules.targetOf(ep1))
        assertNull(IptvSubRules.targetOf(live))
        assertNull(IptvSubRules.targetOf(catchUp))
        assertNull(IptvSubRules.targetOf(recording))

        val embedded = listOf(opt(C.TRACK_TYPE_TEXT, 2, "Spanish", false))

        // Film with found subtitle active + +0.5 s offset -> Off, stream's own, found one (✓), Get, More…, Timing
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
        assertEquals(
            listOf("Off", "Spanish", "Harbour.Mist.2024.WEB-DL", "Get subtitles", "More subtitles…", "Subtitle timing"),
            withFound.map { it.label },
        )
        assertEquals(listOf(false, false, true, false, false, false), withFound.map { it.selected })
        assertEquals("+0.5 s", withFound.last().supporting)
        assertEquals(2, IptvTrackColumns.focusIndex(withFound))

        // Film with found subtitle loaded but Off selected -> Timing is omitted
        val foundInactive =
            IptvTrackColumns.subtitles(
                embedded,
                IptvTrackColumns.ExternalState(supported = true, trackLabel = "Harbour.Mist.2024.WEB-DL", active = false),
            )
        assertEquals(
            listOf("Off", "Spanish", "Harbour.Mist.2024.WEB-DL", "Get subtitles", "More subtitles…"),
            foundInactive.map { it.label },
        )
        assertTrue(foundInactive[0].selected)

        // Film while busy -> Get row shows "Searching for subtitles…" with the same stable key
        val busy =
            IptvTrackColumns.subtitles(
                emptyList(),
                IptvTrackColumns.ExternalState(supported = true, busy = true),
            )
        assertEquals(listOf("Off", "No subtitles in this stream", "Searching for subtitles…", "More subtitles…"), busy.map { it.label })
        assertEquals(IptvTrackColumns.KEY_GET, busy[2].key)
        assertTrue(busy[2].pickable)

        // Film when server is unavailable -> all action rows gone
        val unavailable =
            IptvTrackColumns.subtitles(
                embedded,
                IptvTrackColumns.ExternalState(supported = true, unavailable = true),
            )
        assertEquals(listOf("Off", "Spanish"), unavailable.map { it.label })
        // Focus recovery when preferredKey ("More subtitles…") vanished -> falls back to Off (index 0)
        assertEquals(0, IptvTrackColumns.focusIndex(unavailable, preferredKey = IptvTrackColumns.KEY_MORE))

        // Live / catch-up / recording (supported = false) -> Off + stream's own only
        val notSupported =
            IptvTrackColumns.subtitles(
                embedded,
                IptvTrackColumns.ExternalState(supported = false),
            )
        assertEquals(listOf("Off", "Spanish"), notSupported.map { it.label })

        // Layer back stack closes only the top layer
        assertEquals(IptvSubLayer.MENU, IptvSubLayer.TIMING.back())
        assertEquals(IptvSubLayer.MENU, IptvSubLayer.SEARCH.back())
        assertEquals(IptvSubLayer.NONE, IptvSubLayer.MENU.back())
    }

    // ---------- 6. Get subtitles, single-flight, unavailable classification ----------

    @Test
    fun quickGetAnnouncesSearchingCannotRunTwiceAndActivatesSubtitle() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val getDeferred = CompletableDeferred<IptvSubHttp>()
            var getCalls = 0
            val saved = mutableListOf<String>()
            val notes = mutableListOf<String>()
            var disabledEmbedded = 0

            val transport =
                object : IptvSubTransport {
                    override suspend fun search(path: String) = IptvSubHttp(200, """{"results":[]}""")

                    override suspend fun get(body: String): IptvSubHttp {
                        getCalls++
                        return getDeferred.await()
                    }

                    override suspend fun fetchVtt(path: String) = IptvSubHttp(200, sampleVtt)

                    override suspend fun saveState(body: String) {
                        saved += body
                    }
                }

            val session =
                IptvSubSession(
                    transport = transport,
                    sessionScope = backgroundScope,
                    persistScope = backgroundScope,
                    parseDispatcher = dispatcher,
                    onDisableEmbedded = { disabledEmbedded++ },
                    onNote = { notes += it },
                    initialTarget = film,
                )

            session.quickGet("eng")
            assertTrue(session.state.value.busy)
            assertEquals(listOf("Searching for subtitles…"), notes)

            // Pressing Get subtitles a second time while busy does nothing
            session.quickGet("eng")
            runCurrent()
            assertEquals(1, getCalls)

            getDeferred.complete(
                IptvSubHttp(
                    200,
                    """{"subId":"$subIdA","language":"eng","label":"Harbour.Mist.2024.WEB-DL","url":"v1/iptv/subs/file/$subIdA"}""",
                ),
            )
            advanceUntilIdle()

            assertFalse(session.state.value.busy)
            assertTrue(session.state.value.active)
            assertEquals(subIdA, session.state.value.track?.subId)
            assertEquals(2, session.state.value.track?.index?.size)
            assertEquals(1, disabledEmbedded)
            assertEquals(1, saved.size)
            assertEquals(listOf("Searching for subtitles…", "Subtitles: Harbour.Mist.2024.WEB-DL"), notes)
        }

    @Test
    fun classifies404WithoutCodeAndUnconfiguredAsUnavailableBut404NotFoundStaysAvailable() {
        val missingRoute = IptvSubParse.classifyError(404, "Not Found")
        assertTrue(missingRoute.unavailable)
        assertTrue(missingRoute.message.isNotBlank())

        val unconfigured = IptvSubParse.classifyError(503, """{"error":"Subtitles for IPTV aren't set up yet","code":"unconfigured"}""")
        assertTrue(unconfigured.unavailable)
        assertEquals("Subtitles for IPTV aren't set up yet", unconfigured.message)

        val notFound = IptvSubParse.classifyError(404, """{"error":"No subtitles found for this title","code":"not_found"}""")
        assertFalse(notFound.unavailable)
        assertEquals("No subtitles found for this title", notFound.message)
    }

    // ---------- 7. Save once (1.5 s debounce & flush on leaving) ----------

    @Test
    fun nudgesDebounce1500msAndFlushOnceOnLeaveAndOffWritesExplicitNullSubId() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val saved = mutableListOf<String>()
            val transport =
                object : IptvSubTransport {
                    override suspend fun search(path: String) = IptvSubHttp(200, """{"results":[]}""")

                    override suspend fun get(body: String) =
                        IptvSubHttp(
                            200,
                            """{"subId":"$subIdA","language":"eng","label":"Harbour.Mist","url":"v1/iptv/subs/file/$subIdA"}""",
                        )

                    override suspend fun fetchVtt(path: String) = IptvSubHttp(200, sampleVtt)

                    override suspend fun saveState(body: String) {
                        saved += body
                    }
                }

            val session =
                IptvSubSession(
                    transport = transport,
                    sessionScope = backgroundScope,
                    persistScope = backgroundScope,
                    parseDispatcher = dispatcher,
                    onDisableEmbedded = {},
                    onNote = {},
                    initialTarget = film,
                )

            session.quickGet("eng")
            advanceUntilIdle()
            assertEquals(1, saved.size) // initial pick save
            saved.clear()

            // Rapid nudges within 1.5 s collapse into one save
            session.shiftBy(500L)
            advanceTimeBy(400L)
            session.shiftBy(500L)
            advanceTimeBy(400L)
            session.shiftBy(-200L)
            assertEquals(800L, session.state.value.offsetMs)
            assertTrue("must not save before 1.5 s after last press", saved.isEmpty())

            advanceTimeBy(1_500L)
            runCurrent()
            assertEquals(1, saved.size)
            assertEquals(800, JSONObject(saved[0]).getInt("offsetMs"))
            assertEquals(subIdA, JSONObject(saved[0]).getString("subId"))
            saved.clear()

            // Nudge then leave early -> flushes ONCE immediately; later timer or extra flush sends nothing
            session.resetOffset()
            assertEquals(0L, session.state.value.offsetMs)
            advanceTimeBy(200L)
            assertTrue(saved.isEmpty())
            session.leave()
            session.flushNudge()
            advanceTimeBy(3_000L)
            runCurrent()
            assertEquals(1, saved.size)
            assertEquals(0, JSONObject(saved[0]).getInt("offsetMs"))
            // Leaving also drops cues from RAM
            assertNull(session.state.value.track)
            assertFalse(session.state.value.active)

            // Explicit `"subId": null` when turning subtitles Off (so server clears saved pref)
            val offJson = JSONObject(IptvSubRules.stateBody(IptvSubTarget("p1a2b3c4:m:401"), subId = null, offsetMs = 0L))
            assertTrue("subId key must be present", offJson.has("subId"))
            assertTrue("subId must be JSON null", offJson.isNull("subId"))
            assertEquals(0, offJson.getInt("offsetMs"))
        }

    // ---------- 8. Episode change during a pending answer ----------

    @Test
    fun nextEpisodeDuringPendingAnswerNeverShowsOldEpisodesText() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val pendingGet = CompletableDeferred<IptvSubHttp>()
            val saved = mutableListOf<String>()
            val notes = mutableListOf<String>()

            val transport =
                object : IptvSubTransport {
                    override suspend fun search(path: String) = IptvSubHttp(200, """{"results":[]}""")

                    override suspend fun get(body: String) = pendingGet.await()

                    override suspend fun fetchVtt(path: String) = IptvSubHttp(200, sampleVtt)

                    override suspend fun saveState(body: String) {
                        saved += body
                    }
                }

            val session =
                IptvSubSession(
                    transport = transport,
                    sessionScope = backgroundScope,
                    persistScope = backgroundScope,
                    parseDispatcher = dispatcher,
                    onDisableEmbedded = {},
                    onNote = { notes += it },
                    initialTarget = ep1,
                )

            session.quickGet("eng")
            runCurrent()
            assertTrue(session.state.value.busy)

            // Viewer moves to episode 2 while episode 1's request is still in flight
            session.setTarget(ep2)
            assertFalse(session.state.value.busy)
            assertNull(session.state.value.track)

            // Episode 1's answer finally arrives: must be ignored completely
            pendingGet.complete(
                IptvSubHttp(
                    200,
                    """{"subId":"$subIdA","language":"eng","label":"Lantern.Cove.S01E01","url":"v1/iptv/subs/file/$subIdA"}""",
                ),
            )
            advanceUntilIdle()

            assertNull("episode 2 must not get episode 1's track", session.state.value.track)
            assertFalse(session.state.value.active)
            assertTrue("episode 1 must not save state after switch", saved.isEmpty())
            assertEquals(listOf("Searching for subtitles…"), notes)
        }

    // ---------- 9. Restore from /v1/iptv/play ----------

    @Test
    fun restoresRememberedSubtitleFromPlayAnswerOnceAndSurvivesRemuxReopen() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            var vttFetches = 0
            var disabledEmbedded = 0

            val playJson =
                """{
                    "url": "v1/iptv/s/token",
                    "kind": "vod",
                    "subtitle": {
                        "subId": "$subIdB",
                        "label": "Harbour.Mist.2024.BluRay",
                        "language": "eng",
                        "offsetMs": -1500,
                        "url": "v1/iptv/subs/file/$subIdB"
                    }
                }"""
            val parsed = IptvParse.play(200, playJson) as IptvPlayResult.Ok
            val playSub = parsed.answer.subtitle
            assertNotNull(playSub)
            assertEquals(subIdB, playSub!!.subId)
            assertEquals(-1_500L, playSub.offsetMs)

            // Unsafe URL in subtitle field is rejected
            assertNull(
                IptvSubParse.playSubtitle(
                    JSONObject("""{"subId":"$subIdB","label":"Bad","language":"eng","offsetMs":0,"url":"https://evil.invalid/sub.vtt"}"""),
                ),
            )

            val transport =
                object : IptvSubTransport {
                    override suspend fun search(path: String) = IptvSubHttp(200, """{"results":[]}""")

                    override suspend fun get(body: String) = IptvSubHttp(500, null)

                    override suspend fun fetchVtt(path: String): IptvSubHttp {
                        vttFetches++
                        assertEquals("v1/iptv/subs/file/$subIdB?fmt=vtt", path)
                        return IptvSubHttp(200, sampleVtt)
                    }

                    override suspend fun saveState(body: String) {}
                }

            val session =
                IptvSubSession(
                    transport = transport,
                    sessionScope = backgroundScope,
                    persistScope = backgroundScope,
                    parseDispatcher = dispatcher,
                    onDisableEmbedded = { disabledEmbedded++ },
                    onNote = {},
                    initialTarget = film,
                )

            session.restoreFromPlay(playSub)
            advanceUntilIdle()

            assertTrue(session.state.value.active)
            assertEquals(subIdB, session.state.value.track?.subId)
            assertEquals(-1_500L, session.state.value.offsetMs)
            assertEquals(1, vttFetches)
            assertEquals(1, disabledEmbedded)

            // User adjusts timing to +500 ms, then a remux seek replays /play -> restore must NOT overwrite it
            session.setOffsetMs(500L)
            session.restoreFromPlay(playSub)
            advanceUntilIdle()
            assertEquals(1, vttFetches)
            assertEquals(500L, session.state.value.offsetMs)
        }
}
