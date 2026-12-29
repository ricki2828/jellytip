@file:OptIn(markerClass = [UnstableApi::class])

package com.github.damontecres.wholphin.jellytip.iptv

import android.os.Looper
import androidx.datastore.core.DataStore
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer
import com.github.damontecres.wholphin.preferences.AppPreferences
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.model.api.RemoteSubtitleInfo
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * IPTV external subtitles (step 6 of design.md): WebVTT cue parsing, cue lookup with timing shift and remux start
 * offset, exact next-change scheduling, single-subtitle exclusivity, menu rows, debounced save once, serialized
 * saves, profile switch ownership, exiting-page player/toast guard, status-0 neutral error, session actions
 * (pickOff/pickEmbedded/pickExternal/search/pickRemote), episode change during pending answers, and /play restore.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IptvExternalSubtitlesTest {
    @Before
    fun resetAvailability() {
        IptvSubAvailability.reset()
    }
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

    /** The menu says what a found track is; the release name is the quiet line under it. */
    @Test
    fun aFoundTrackIsNamedByItsLanguage() {
        assertEquals("English · Found", IptvSubRules.foundLabel("eng"))
        assertEquals("Found subtitles", IptvSubRules.foundLabel(" "))
        val row =
            IptvTrackColumns
                .subtitles(
                    emptyList(),
                    IptvTrackColumns.ExternalState(supported = true, trackLabel = IptvSubRules.foundLabel("eng"), trackRelease = "Harbour.Mist.2024.WEB-DL", active = true),
                ).first { it.key == IptvTrackColumns.KEY_EXTERNAL }
        assertEquals("English · Found", row.label)
        assertEquals("Harbour.Mist.2024.WEB-DL", row.supporting)
    }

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

        // 2. Found subtitle already on, no embedded -> render external, no redundant disable call
        val extAlone = IptvSubExclusivity.resolve(externalActive = true, externalRestoring = false, embeddedSelected = false)
        assertEquals(IptvSubExclusivity.ActiveSource.EXTERNAL, extAlone.render)
        assertFalse(extAlone.disableEmbedded)

        // 3. Found subtitle restoring from /play when a late embedded track appears -> hold embedded off, render nothing yet
        val lateDuringRestore = IptvSubExclusivity.resolve(externalActive = false, externalRestoring = true, embeddedSelected = true)
        assertEquals(IptvSubExclusivity.ActiveSource.NONE, lateDuringRestore.render)
        assertTrue(lateDuringRestore.disableEmbedded)

        // 4. Embedded alone (no found sub) -> render embedded
        val embAlone = IptvSubExclusivity.resolve(externalActive = false, externalRestoring = false, embeddedSelected = true)
        assertEquals(IptvSubExclusivity.ActiveSource.EMBEDDED, embAlone.render)
        assertFalse(embAlone.disableEmbedded)

        // 5. Neither on -> render nothing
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

        // Film with found subtitle active + +0.5 s offset -> Off, stream's own, found one (✓), Get, More…, Timing, Auto-match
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
            listOf("Off", "Spanish", "Harbour.Mist.2024.WEB-DL", "Get subtitles", "More subtitles…", "Subtitle timing", AUTO_MATCH_ROW_TITLE),
            withFound.map { it.label },
        )
        assertEquals(listOf(false, false, true, false, false, false, false), withFound.map { it.selected })
        assertEquals("+0.5 s", withFound.first { it.key == IptvTrackColumns.KEY_TIMING }.supporting)
        assertEquals(AUTO_MATCH_ROW_HINT, withFound.last().supporting)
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
            // Not backgroundScope: advanceUntilIdle() does not wait for work started there
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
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
                    sessionScope = workScope,
                    persistScope = workScope,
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
            // Not backgroundScope: advanceUntilIdle() does not wait for work started there
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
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
                    sessionScope = workScope,
                    persistScope = workScope,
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
            session.shiftBy(-800L)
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
        }

    // ---------- 8. Episode change during a pending answer ----------

    @Test
    fun nextEpisodeDuringPendingAnswerNeverShowsOldEpisodesText() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            // Not backgroundScope: advanceUntilIdle() does not wait for work started there
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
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
                    sessionScope = workScope,
                    persistScope = workScope,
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
            // Not backgroundScope: advanceUntilIdle() does not wait for work started there
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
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
                    sessionScope = workScope,
                    persistScope = workScope,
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
            session.shiftBy(2_000L)
            session.restoreFromPlay(playSub)
            advanceUntilIdle()
            assertEquals(1, vttFetches)
            assertEquals(500L, session.state.value.offsetMs)
        }

    // ---------- 10. Real session actions: pickOff, pickEmbedded, pickExternal, search, pickRemote ----------

    @Test
    fun pickOffPickEmbeddedAndPickExternalDriveRealSessionStateAndSaves() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            // Not backgroundScope: advanceUntilIdle() does not wait for work started there
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val saved = mutableListOf<String>()
            var disabledEmbedded = 0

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
                    sessionScope = workScope,
                    persistScope = workScope,
                    parseDispatcher = dispatcher,
                    onDisableEmbedded = { disabledEmbedded++ },
                    onNote = {},
                    initialTarget = film,
                )

            // Picking an embedded track when no external sub was loaded/active/restoring sends no save
            session.pickEmbedded()
            advanceUntilIdle()
            assertTrue("pickEmbedded with no external sub must not save", saved.isEmpty())

            // Activate external subtitle, nudge to +600 ms
            session.quickGet("eng")
            advanceUntilIdle()
            assertEquals(1, disabledEmbedded)
            session.shiftBy(600L)
            saved.clear()

            // pickOff() cancels pending nudge, turns external off, and persists explicit null subId
            session.pickOff()
            advanceTimeBy(3_000L)
            advanceUntilIdle()
            assertFalse(session.state.value.active)
            assertNotNull("track remains available in menu to re-pick", session.state.value.track)
            assertEquals(1, saved.size)
            val offObj = JSONObject(saved[0])
            assertTrue(offObj.has("subId"))
            assertTrue(offObj.isNull("subId"))
            assertEquals(0, offObj.getInt("offsetMs"))
            saved.clear()

            // pickExternal() re-activates loaded track, disables embedded, and saves preserved offsetMs
            session.pickExternal()
            advanceUntilIdle()
            assertTrue(session.state.value.active)
            assertEquals(2, disabledEmbedded)
            assertEquals(1, saved.size)
            val extObj = JSONObject(saved[0])
            assertEquals(subIdA, extObj.getString("subId"))
            assertEquals(600, extObj.getInt("offsetMs"))
            saved.clear()

            // pickEmbedded() while external is active turns external off and clears saved external sub on server
            session.pickEmbedded()
            advanceUntilIdle()
            assertFalse(session.state.value.active)
            assertEquals(1, saved.size)
            assertTrue(JSONObject(saved[0]).isNull("subId"))
        }

    @Test
    fun searchAndPickRemoteUseRealSessionHandleErrorsAndDropStaleReplies() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            // Not backgroundScope: advanceUntilIdle() does not wait for work started there
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val searchPaths = mutableListOf<String>()
            val getBodies = mutableListOf<String>()
            val saved = mutableListOf<String>()
            val notes = mutableListOf<String>()
            var disabledEmbedded = 0
            var searchReply =
                IptvSubHttp(
                    200,
                    """{"language":"eng","results":[
                        {"id":"rem-1","name":"Harbour.Mist.WEB-DL","provider":"OpenSubtitles","downloads":4200,"rating":9.1,"forced":false,"hearingImpaired":false},
                        {"id":"rem-2","name":"Harbour.Mist.SDH","provider":"OpenSubtitles","downloads":900,"forced":false,"hearingImpaired":true}
                    ]}""",
                )
            val pendingPickGet = CompletableDeferred<IptvSubHttp>()
            var deferPickGet = false

            val transport =
                object : IptvSubTransport {
                    override suspend fun search(path: String): IptvSubHttp {
                        searchPaths += path
                        return searchReply
                    }

                    override suspend fun get(body: String): IptvSubHttp {
                        getBodies += body
                        if (deferPickGet) return pendingPickGet.await()
                        return IptvSubHttp(
                            200,
                            """{"subId":"$subIdB","language":"eng","label":"Harbour.Mist.SDH","url":"v1/iptv/subs/file/$subIdB"}""",
                        )
                    }

                    override suspend fun fetchVtt(path: String) = IptvSubHttp(200, sampleVtt)

                    override suspend fun saveState(body: String) {
                        saved += body
                    }
                }

            val session =
                IptvSubSession(
                    transport = transport,
                    sessionScope = workScope,
                    persistScope = workScope,
                    parseDispatcher = dispatcher,
                    onDisableEmbedded = { disabledEmbedded++ },
                    onNote = { notes += it },
                    initialTarget = ep1,
                )

            // search() normalizes language, sends item+series, and parses results in server order
            val (results, err) = session.search("en-GB")
            assertNull(err)
            assertNotNull(results)
            assertEquals(2, results!!.size)
            assertEquals(listOf("rem-1", "rem-2"), results.map { it.id })
            assertEquals(true, results[1].hearingImpaired)
            assertTrue(searchPaths.single().contains("lang=eng"))
            assertTrue(searchPaths.single().contains("series="))

            // pickRemote() sends remoteId, activates subtitle, disables embedded, saves state, shows toast
            val pickErr = session.pickRemote(results[1], "en-GB")
            advanceUntilIdle()
            assertNull(pickErr)
            assertEquals("rem-2", JSONObject(getBodies.single()).getString("remoteId"))
            assertTrue(session.state.value.active)
            assertEquals(subIdB, session.state.value.track?.subId)
            assertEquals(1, disabledEmbedded)
            assertEquals(1, saved.size)
            assertEquals(subIdB, JSONObject(saved.single()).getString("subId"))
            assertEquals(listOf("Subtitles: Harbour.Mist.SDH"), notes)

            // Stale pickRemote() across episode change is dropped cleanly
            saved.clear()
            notes.clear()
            deferPickGet = true
            var staleResult: IptvSubErrorInfo? = IptvSubErrorInfo(false, "sentinel")
            val job = workScope.launch { staleResult = session.pickRemote(results[0], "eng") }
            runCurrent()
            session.setTarget(ep2)
            pendingPickGet.complete(
                IptvSubHttp(200, """{"subId":"$subIdA","language":"eng","label":"Old.Ep","url":"v1/iptv/subs/file/$subIdA"}"""),
            )
            job.join()
            advanceUntilIdle()
            assertNull("stale pickRemote must return null", staleResult)
            assertNull("ep2 must not receive ep1 subtitle", session.state.value.track)
            assertTrue(saved.isEmpty())
            assertTrue(notes.isEmpty())

            // search() returning 404 without code="not_found" marks session unavailable
            searchReply = IptvSubHttp(404, "Not Found")
            val (missingResults, missingErr) = session.search("eng")
            assertNull(missingResults)
            assertNotNull(missingErr)
            assertTrue(missingErr!!.unavailable)
            assertTrue(session.state.value.unavailable)
        }

    // ---------- 11. P3 status-0 neutral retry sentence across search / get / fetchVtt ----------

    @Test
    fun statusZeroUsesSameNeutralSentenceAcrossSearchGetAndFetchVtt() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            // Not backgroundScope: advanceUntilIdle() does not wait for work started there
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            var getStatus = 0
            var vttStatus = 0
            val notes = mutableListOf<String>()

            val transport =
                object : IptvSubTransport {
                    override suspend fun search(path: String) = IptvSubHttp(0, null)

                    override suspend fun get(body: String) =
                        if (getStatus == 200) {
                            IptvSubHttp(200, """{"subId":"$subIdA","language":"eng","label":"Harbour.Mist","url":"v1/iptv/subs/file/$subIdA"}""")
                        } else {
                            IptvSubHttp(getStatus, null)
                        }

                    override suspend fun fetchVtt(path: String) = IptvSubHttp(vttStatus, null)

                    override suspend fun saveState(body: String) {}
                }

            val session =
                IptvSubSession(
                    transport = transport,
                    sessionScope = workScope,
                    persistScope = workScope,
                    parseDispatcher = dispatcher,
                    onDisableEmbedded = {},
                    onNote = { notes += it },
                    initialTarget = film,
                )

            val (_, searchErr) = session.search("eng")
            assertEquals(IPTV_SUB_NO_REPLY_MESSAGE, searchErr?.message)

            // quickGet failing at get (status 0)
            session.quickGet("eng")
            advanceUntilIdle()
            assertEquals(IPTV_SUB_NO_REPLY_MESSAGE, notes.last())

            // quickGet failing at fetchVtt (status 0)
            getStatus = 200
            vttStatus = 0
            notes.clear()
            session.quickGet("eng")
            advanceUntilIdle()
            assertEquals(IPTV_SUB_NO_REPLY_MESSAGE, notes.last())

            // pickRemote failing at fetchVtt (status 0)
            val pickErr = session.pickRemote(RemoteSubtitleInfo(id = "r1"), "eng")
            assertEquals(IPTV_SUB_NO_REPLY_MESSAGE, pickErr?.message)

            // Neutral message does not falsely claim only timeout or only local connection
            assertFalse(IPTV_SUB_NO_REPLY_MESSAGE.contains("took too long", ignoreCase = true))
            assertFalse(IPTV_SUB_NO_REPLY_MESSAGE.contains("connection", ignoreCase = true))

            // Explicit server timeout still surfaces timeout message
            val timeoutErr = IptvSubParse.classifyError(504, """{"code":"timeout"}""")
            assertEquals(IPTV_SUB_TIMEOUT_MESSAGE, timeoutErr.message)
        }

    // ---------- 12. P2 saves serialized one after another, newest last ----------

    @Test
    fun subtitleStateSavesRunOneAfterAnotherWithNewestLast() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            // Not backgroundScope: advanceUntilIdle() does not wait for work started there
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val firstStarted = CompletableDeferred<Unit>()
            val releaseFirst = CompletableDeferred<Unit>()
            val releaseSecond = CompletableDeferred<Unit>()
            val inFlight = AtomicInteger(0)
            val maxInFlight = AtomicInteger(0)
            val completed = mutableListOf<String>()
            var callCount = 0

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
                        val n = ++callCount
                        val cur = inFlight.incrementAndGet()
                        maxInFlight.updateAndGet { prev -> maxOf(prev, cur) }
                        try {
                            if (n == 1) {
                                firstStarted.complete(Unit)
                                releaseFirst.await()
                            } else {
                                releaseSecond.await()
                            }
                            completed += body
                        } finally {
                            inFlight.decrementAndGet()
                        }
                    }
                }

            val session =
                IptvSubSession(
                    transport = transport,
                    sessionScope = workScope,
                    persistScope = workScope,
                    parseDispatcher = dispatcher,
                    onDisableEmbedded = {},
                    onNote = {},
                    initialTarget = film,
                )

            // Pick sub A (starts Save 1, which suspends in flight), then immediately pick Off (Save 2)
            session.quickGet("eng")
            runCurrent()
            firstStarted.await()
            session.pickOff()
            runCurrent()

            // Save 2 must wait for Save 1 to finish before even entering transport.saveState
            assertEquals(1, callCount)
            assertEquals(1, maxInFlight.get())

            releaseSecond.complete(Unit) // Even if Save 2 would finish fast, it cannot overtake Save 1
            runCurrent()
            assertEquals(1, callCount)

            releaseFirst.complete(Unit)
            advanceUntilIdle()

            assertEquals(2, callCount)
            assertEquals(1, maxInFlight.get())
            assertEquals(2, completed.size)
            assertEquals(subIdA, JSONObject(completed[0]).getString("subId"))
            assertTrue("newest state (Off) must land last", JSONObject(completed[1]).isNull("subId"))
        }

    @Test
    fun serviceSubtitleTransportSerializesConcurrentSavesAcrossSessions() =
        runBlocking {
            val firstStarted = CompletableDeferred<Unit>()
            val secondEntering = CompletableDeferred<Unit>()
            val releaseFirst = CompletableDeferred<Unit>()
            val inFlight = AtomicInteger(0)
            val maxInFlight = AtomicInteger(0)
            val completed = Collections.synchronizedList(mutableListOf<String>())

            val api =
                mockk<JellytipApi>(relaxed = true) {
                    every { currentUserKey() } returns "token-A"
                    coEvery { userCallForUser(any(), any(), any(), any(), any(), any()) } coAnswers {
                        val body = thirdArg<String?>().orEmpty()
                        val cur = inFlight.incrementAndGet()
                        maxInFlight.updateAndGet { prev -> maxOf(prev, cur) }
                        try {
                            if (body.contains("first")) {
                                firstStarted.complete(Unit)
                                releaseFirst.await()
                            }
                            completed += body
                            200 to "{}"
                        } finally {
                            inFlight.decrementAndGet()
                        }
                    }
                }

            val service = JellytipIptvService(api, ApplicationProvider.getApplicationContext())
            val t1 = service.subtitleTransport()
            val t2 = service.subtitleTransport()

            val j1 = service.subPersistScope.launch { t1.saveState("""{"item":"f","subId":"$subIdA","label":"first","offsetMs":100}""") }
            withTimeout(5_000L) { firstStarted.await() }
            val j2 =
                service.subPersistScope.launch {
                    secondEntering.complete(Unit)
                    t2.saveState("""{"item":"f","subId":null,"label":"second","offsetMs":0}""")
                }
            // Confirm j2 has actually entered saveState and is contending on subSaveMutex while j1 is still suspended
            withTimeout(5_000L) { secondEntering.await() }
            delay(80L)
            assertEquals("second save must stay blocked behind subSaveMutex while first is in flight", 1, inFlight.get())
            assertEquals(1, maxInFlight.get())
            assertTrue("second save must not complete before first", completed.isEmpty())

            releaseFirst.complete(Unit)
            withTimeout(5_000L) {
                j1.join()
                j2.join()
            }

            assertEquals(1, maxInFlight.get())
            assertEquals(2, completed.size)
            assertTrue(completed[0].contains("first"))
            assertTrue(completed[1].contains("second"))
        }

    // ---------- 13. P1 profile switch drops saves and cancels in-flight work ----------

    @Test
    fun profileSwitchDropsSavesForPreviousPersonCancelsInFlightAndDropsStaleReplies() =
        runBlocking {
            var token = "token-A"
            val startedFirst = CompletableDeferred<Unit>()
            val holdFirst = CompletableDeferred<Unit>()
            val cancelledFirst = CompletableDeferred<Boolean>()
            val getStarted = CompletableDeferred<Unit>()
            val holdGet = CompletableDeferred<Unit>()
            val sent = Collections.synchronizedList(mutableListOf<Pair<String, String>>())

            val api =
                mockk<JellytipApi>(relaxed = true) {
                    every { currentUserKey() } answers { token }
                    coEvery { userCall(any(), any(), any(), any(), any()) } coAnswers {
                        val path = firstArg<String>()
                        val body = secondArg<String?>().orEmpty()
                        when (path) {
                            "v1/iptv/subs/get" -> {
                                getStarted.complete(Unit)
                                holdGet.await()
                                200 to """{"subId":"$subIdA","language":"eng","label":"Harbour.Mist","url":"v1/iptv/subs/file/$subIdA"}"""
                            }

                            else -> {
                                sent += token to body
                                200 to "{}"
                            }
                        }
                    }
                    coEvery { userCallForUser(any(), any(), any(), any(), any(), any()) } coAnswers {
                        val path = secondArg<String>()
                        val body = thirdArg<String?>().orEmpty()
                        when {
                            path == "v1/iptv/subs/state" && body.contains("100") -> {
                                startedFirst.complete(Unit)
                                try {
                                    holdFirst.await()
                                } catch (e: CancellationException) {
                                    cancelledFirst.complete(true)
                                    throw e
                                }
                                sent += token to body
                                200 to "{}"
                            }

                            else -> {
                                sent += token to body
                                200 to "{}"
                            }
                        }
                    }
                }

            val service = JellytipIptvService(api, ApplicationProvider.getApplicationContext())
            service.switchUser("user-A")
            val transportA = service.subtitleTransport()

            // 1. Token moves to B before switchUser runs (changeUser gap): A's save is dropped, never sent under B
            val gapScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val gapSession =
                IptvSubSession(
                    transport = transportA,
                    sessionScope = gapScope,
                    persistScope = gapScope,
                    parseDispatcher = Dispatchers.Unconfined,
                    onDisableEmbedded = {},
                    onNote = {},
                    initialTarget = film,
                )
            token = "token-B"
            gapSession.pickOff()
            assertTrue("A's save must be dropped once token moved to B", sent.isEmpty())

            // 2. A's in-flight get completes after token moved to B: result is dropped (no track, no toast, no save)
            token = "token-A"
            val notesA = mutableListOf<String>()
            var disabledA = 0
            val transportA2 = service.subtitleTransport()
            val getScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val getSession =
                IptvSubSession(
                    transport = transportA2,
                    sessionScope = getScope,
                    persistScope = getScope,
                    parseDispatcher = Dispatchers.Unconfined,
                    onDisableEmbedded = { disabledA++ },
                    onNote = { notesA += it },
                    initialTarget = film,
                )
            getSession.quickGet("eng")
            withTimeout(5_000L) { getStarted.await() }
            token = "token-B"
            holdGet.complete(Unit)
            // Wait briefly for the unconfined continuation (already ran synchronously on complete)
            assertNull("switched-away user must not activate track", getSession.state.value.track)
            assertEquals(0, disabledA)
            assertEquals(listOf("Searching for subtitles…"), notesA)
            assertTrue(sent.isEmpty())

            // 3. A's save is already in flight on subPersistScope with another queued; switchUser cancels both
            token = "token-A"
            val transportA3 = service.subtitleTransport()
            IptvSubAvailability.markUnavailable()
            val job1 = service.subPersistScope.launch { transportA3.saveState("""{"item":"f","subId":"$subIdA","offsetMs":100}""") }
            val job2 = service.subPersistScope.launch { transportA3.saveState("""{"item":"f","subId":null,"offsetMs":0}""") }
            withTimeout(5_000L) { startedFirst.await() }

            token = "token-B"
            service.switchUser("user-B")
            assertTrue("in-flight save must be cancelled on switchUser", withTimeout(5_000L) { cancelledFirst.await() })
            withTimeout(5_000L) {
                job1.join()
                job2.join()
            }
            assertFalse("switchUser must reset subtitle availability", IptvSubAvailability.unavailable)
            assertTrue("neither A's in-flight nor queued save may land under B", sent.isEmpty())

            // 4. B's own saves still work on subPersistScope after A's children were cancelled
            val transportB = service.subtitleTransport()
            val jobB = service.subPersistScope.launch { transportB.saveState("""{"item":"f","subId":"$subIdB","offsetMs":200}""") }
            withTimeout(5_000L) { jobB.join() }
            assertEquals(1, sent.size)
            assertEquals("token-B", sent[0].first)
            assertTrue(sent[0].second.contains(subIdB))
        }

    // ---------- 14. P2 exiting page never touches shared player or shows toast ----------

    private fun Any.getField(name: String): Any? = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)

    private fun Any.setField(
        name: String,
        value: Any?,
    ) = javaClass.getDeclaredField(name).apply { isAccessible = true }.set(this, value)

    @Test
    fun exitingPageNeverDisablesEmbeddedSubtitlesOrShowsToastOnIncomingEpisode() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            // Not backgroundScope: advanceUntilIdle() does not wait for work started there
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            val exo =
                mockk<ExoPlayer>(relaxed = true) {
                    every { trackSelectionParameters } returns TrackSelectionParameters.Builder().build()
                }
            val api = mockk<JellytipApi>(relaxed = true)
            val playback =
                JellytipIptvPlayback(
                    JellytipIptvService(api, ApplicationProvider.getApplicationContext()),
                    ApplicationProvider.getApplicationContext(),
                    mockk(relaxed = true),
                )
            @Suppress("UNCHECKED_CAST")
            val stateFlow = playback.getField("_state") as MutableStateFlow<IptvPlayState>
            @Suppress("UNCHECKED_CAST")
            val playerState = playback.getField("player\$delegate") as androidx.compose.runtime.MutableState<ExoPlayer?>
            playerState.value = exo
            playback.setField("loadedTarget", ep1)
            stateFlow.value = IptvPlayState.Playing(ep1)

            val pendingVtt = CompletableDeferred<IptvSubHttp>()
            val notes = mutableListOf<String>()
            val transport =
                object : IptvSubTransport {
                    override suspend fun search(path: String) = IptvSubHttp(200, """{"results":[]}""")

                    override suspend fun get(body: String) =
                        IptvSubHttp(200, """{"subId":"$subIdA","language":"eng","label":"Lantern.S01E01","url":"v1/iptv/subs/file/$subIdA"}""")

                    override suspend fun fetchVtt(path: String) = pendingVtt.await()

                    override suspend fun saveState(body: String) {}
                }

            val session =
                createIptvSubSession(
                    target = { ep1 },
                    playback = playback,
                    transport = transport,
                    sessionScope = workScope,
                    persistScope = workScope,
                    showNote = { notes += it },
                    parseDispatcher = dispatcher,
                )

            // Episode 1 starts quickGet while it is still the shown title -> "Searching..." shows
            session.quickGet("eng")
            runCurrent()
            assertEquals(listOf("Searching for subtitles…"), notes)

            // Episode 2 starts opening (even before loadedTarget flips) and then takes over the shared player
            stateFlow.value = IptvPlayState.Opening(ep2)
            pendingVtt.complete(IptvSubHttp(200, sampleVtt))
            advanceUntilIdle()

            // Episode 1's late reply must NOT touch the shared player or show Episode 1's toast
            verify(exactly = 0) { exo.trackSelectionParameters = any() }
            assertEquals(listOf("Searching for subtitles…"), notes)

            // Also verify when Episode 2 is fully Playing on the shared player
            val pendingRestore = CompletableDeferred<IptvSubHttp>()
            val restoreTransport =
                object : IptvSubTransport {
                    override suspend fun search(path: String) = IptvSubHttp(200, """{"results":[]}""")

                    override suspend fun get(body: String) = IptvSubHttp(500, null)

                    override suspend fun fetchVtt(path: String) = pendingRestore.await()

                    override suspend fun saveState(body: String) {}
                }
            val sessionRestore =
                createIptvSubSession(
                    target = { ep1 },
                    playback = playback,
                    transport = restoreTransport,
                    sessionScope = workScope,
                    persistScope = workScope,
                    showNote = { notes += it },
                    parseDispatcher = dispatcher,
                )
            playback.setField("loadedTarget", ep2)
            stateFlow.value = IptvPlayState.Playing(ep2)
            sessionRestore.restoreFromPlay(IptvPlaySubtitle(subIdA, "Lantern.S01E01", "eng", 0L, "v1/iptv/subs/file/$subIdA"))
            pendingRestore.complete(IptvSubHttp(200, sampleVtt))
            advanceUntilIdle()
            verify(exactly = 0) { exo.trackSelectionParameters = any() }

            // Contrast: when ep2's own page is the shown title, it DOES disable embedded subtitles and show its toast
            val ep2Notes = mutableListOf<String>()
            val ep2Session =
                createIptvSubSession(
                    target = { ep2 },
                    playback = playback,
                    transport =
                        object : IptvSubTransport {
                            override suspend fun search(path: String) = IptvSubHttp(200, """{"results":[]}""")

                            override suspend fun get(body: String) =
                                IptvSubHttp(200, """{"subId":"$subIdB","language":"eng","label":"Lantern.S01E02","url":"v1/iptv/subs/file/$subIdB"}""")

                            override suspend fun fetchVtt(path: String) = IptvSubHttp(200, sampleVtt)

                            override suspend fun saveState(body: String) {}
                        },
                    sessionScope = workScope,
                    persistScope = workScope,
                    showNote = { ep2Notes += it },
                    parseDispatcher = dispatcher,
                )
            ep2Session.quickGet("eng")
            advanceUntilIdle()
            verify(exactly = 1) { exo.trackSelectionParameters = any() }
            assertEquals(listOf("Searching for subtitles…", "Subtitles: Lantern.S01E02"), ep2Notes)
        }

    // ---------- 15. tv-review2.md P3 fixes & auto-match service/playback wiring ----------

    @Test
    fun jellytipApiUserCallForUserAbortsWhenTokenChangesDuringDataStoreRead() =
        runBlocking {
            var liveToken = "token-user-A"
            val httpCalls = AtomicInteger(0)
            val seenAuth = Collections.synchronizedList(mutableListOf<String>())
            val client =
                OkHttpClient
                    .Builder()
                    .addInterceptor { chain ->
                        httpCalls.incrementAndGet()
                        chain.request().header("Authorization")?.let { seenAuth += it }
                        Response
                            .Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("{}".toResponseBody("application/json".toMediaType()))
                            .build()
                    }.build()
            val apiClient =
                mockk<ApiClient>(relaxed = true) {
                    every { accessToken } answers { liveToken }
                }
            var flipDuringRead = true
            val prefsStore =
                mockk<DataStore<AppPreferences>> {
                    every { data } answers {
                        flow {
                            if (flipDuringRead) liveToken = "token-user-B"
                            emit(AppPreferences.getDefaultInstance())
                        }
                    }
                }
            val jellytipApi = JellytipApi(client, prefsStore, apiClient, mockk<ServerRepository>(relaxed = true))
            val keyA = jellytipApi.currentUserKey()

            // Token flips while preferences.data.first() runs -> request MUST abort before Authorization/HTTP
            val dropped = jellytipApi.userCallForUser(keyA, "v1/iptv/subs/state", """{"item":"f"}""")
            assertNull("save must abort when token changed during DataStore read", dropped)
            assertEquals(0, httpCalls.get())

            // When token matches expectedUserKey, request goes through with that exact token
            flipDuringRead = false
            liveToken = "token-user-A"
            val ok = jellytipApi.userCallForUser(keyA, "v1/iptv/subs/state", """{"item":"f"}""")
            assertEquals(200, ok?.first)
            assertEquals(1, httpCalls.get())
            assertEquals(listOf("MediaBrowser Token=\"token-user-A\""), seenAuth)
        }

    @Test
    fun preferredIptvSubtitleLanguageRethrowsCancellationException() =
        runTest {
            val gate = CompletableDeferred<AppPreferences>()
            val prefsStore =
                mockk<DataStore<AppPreferences>> {
                    every { data } returns flow { emit(gate.await()) }
                }
            val serverRepo = mockk<ServerRepository>(relaxed = true)
            var caughtCancellation = false
            val job =
                launch {
                    try {
                        preferredIptvSubtitleLanguage(prefsStore, serverRepo)
                    } catch (e: CancellationException) {
                        caughtCancellation = true
                        throw e
                    }
                }
            runCurrent()
            job.cancel()
            job.join()
            assertTrue("CancellationException must propagate, not fall back to default", caughtCancellation)
        }

    @Test
    fun serviceSubSyncTransportUsesExactDirectStopIdAndCancelsWithCapturedTokenOnProfileSwitch() =
        runBlocking {
            var liveToken = "token-A"
            val ownerCalls = Collections.synchronizedList(mutableListOf<Triple<String, String, String?>>())
            val capturedCalls = Collections.synchronizedList(mutableListOf<Triple<String, String, String?>>())
            val api =
                mockk<JellytipApi>(relaxed = true) {
                    every { currentUserKey() } answers { liveToken.hashCode().toString() }
                    every { currentAccessToken() } answers { liveToken }
                    coEvery { userCallForUser(any(), any(), any(), any(), any(), any()) } coAnswers {
                        ownerCalls += Triple(firstArg(), secondArg(), thirdArg())
                        200 to """{"ok":true}"""
                    }
                    coEvery { userCallWithToken(any(), any(), any(), any(), any(), any()) } coAnswers {
                        capturedCalls += Triple(firstArg(), secondArg(), thirdArg())
                        200 to """{"jobId":"def5577bf025","state":"cancelled","ok":false,"canReopen":true,"reopenAfterMs":0}"""
                    }
                }
            val service = JellytipIptvService(api, ApplicationProvider.getApplicationContext())
            service.switchUser("user-A")
            IptvSubSyncAvailability.markUnavailable()
            var switchedNotified = 0
            service.onUserSwitched = { switchedNotified++ }
            val transport = service.subSyncTransport()

            // Direct stop carries exact {"id": "<item>"}
            transport.directStop("p1a2b3c4:m:401")
            assertEquals("v1/iptv/direct/stop", ownerCalls.last().second)
            assertEquals("""{"id":"p1a2b3c4:m:401"}""", ownerCalls.last().third)

            // Start posts to v1/iptv/subs/sync
            transport.start("""{"item":"p1a2b3c4:m:401","subId":"$subIdA","positionMs":90000}""")
            assertEquals("v1/iptv/subs/sync", ownerCalls.last().second)

            // Profile switch resets availability, notifies hook, returns status 0 without calling server (never throws CancellationException),
            // and cancels job with token-A
            val ownerCallsBeforeSwitch = ownerCalls.size
            liveToken = "token-B"
            service.switchUser("user-B")
            assertFalse("switchUser must reset auto-match availability", IptvSubSyncAvailability.unavailable)
            assertEquals(1, switchedNotified)

            val skippedStart = transport.start("""{"item":"p1a2b3c4:m:401","subId":"$subIdA","positionMs":90000}""")
            assertEquals("start after profile switch must return status 0 instead of throwing CancellationException", 0, skippedStart.status)
            assertNull(skippedStart.body)
            assertEquals("no network call may be sent for wrong user", ownerCallsBeforeSwitch, ownerCalls.size)

            val cancelRes = transport.cancel("def5577bf025")
            assertEquals(200, cancelRes.status)
            assertEquals("token-A", capturedCalls.last().first)
            assertEquals("v1/iptv/subs/sync/def5577bf025/cancel", capturedCalls.last().second)
            assertEquals("{}", capturedCalls.last().third)
        }

    @Test
    fun profileSwitchDuringStartingCancelsServerJobWithCapturedTokenAndUnblocksGate() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val workScope = CoroutineScope(SupervisorJob() + dispatcher)
            var liveToken = "token-A"
            val inFlightStart = CompletableDeferred<Pair<Int, String>>()
            val capturedCancelCalls = Collections.synchronizedList(mutableListOf<Triple<String, String, String?>>())
            val api =
                mockk<JellytipApi>(relaxed = true) {
                    every { currentUserKey() } answers { liveToken.hashCode().toString() }
                    every { currentAccessToken() } answers { liveToken }
                    coEvery { userCallForUser(any(), eq("v1/iptv/subs/sync"), any(), any(), any(), any()) } coAnswers {
                        inFlightStart.await()
                    }
                    coEvery { userCallWithToken(any(), any(), any(), any(), any(), any()) } coAnswers {
                        capturedCancelCalls += Triple(firstArg(), secondArg(), thirdArg())
                        200 to """{"jobId":"def5577bf025","state":"cancelled","ok":false,"canReopen":true,"reopenAfterMs":200}"""
                    }
                }
            val service = JellytipIptvService(api, ApplicationProvider.getApplicationContext())
            service.switchUser("user-A")
            val gate = SubSyncReleaseGate()
            var reopenCalls = 0
            val ctrl =
                IptvSubSyncController(
                    transport = service.subSyncTransport(),
                    adapter =
                        object : IptvSubSyncAdapter {
                            override suspend fun closeStream() {}

                            override suspend fun reopenStream(outcome: AutoMatchOutcome) {
                                reopenCalls++
                            }

                            override fun applyOffset(offsetMs: Long) {}

                            override fun onNote(message: String) {}
                        },
                    scope = workScope,
                    gate = gate,
                    nowMs = { testScheduler.currentTime },
                )
            service.onUserSwitched = { ctrl.abandon() }

            ctrl.start(AutoMatchRequest(IptvSubTarget(item = "p1a2b3c4:m:401"), subIdA, positionMs = 90_000L))
            runCurrent()
            assertEquals(AutoMatchPhase.STARTING, ctrl.state.value.phase)
            assertTrue(gate.isHeld)

            // Exact ServerRepository.changeUser -> service.switchUser order: token flips FIRST, then abandon() runs
            liveToken = "token-B"
            service.switchUser("user-B")
            assertEquals(AutoMatchPhase.CANCELLING, ctrl.state.value.phase)

            var userBOpened = false
            val userBJob =
                workScope.launch {
                    gate.await()
                    userBOpened = true
                }
            runCurrent()
            assertFalse("User B must wait while User A's job is still running", userBOpened)

            // In-flight POST /subs/sync completes with User A's jobId -> must NOT throw CancellationException;
            // controller must cancel jobId with User A's captured token and unblock User B once settled (not 75 s later)
            inFlightStart.complete(
                200 to """{"ok":true,"jobId":"def5577bf025","state":"queued","canReopen":false,"reopenAfterMs":null}""",
            )
            runCurrent()
            assertEquals(1, capturedCancelCalls.size)
            assertEquals("token-A", capturedCancelCalls.first().first)
            assertEquals("v1/iptv/subs/sync/def5577bf025/cancel", capturedCancelCalls.first().second)
            assertFalse("must still wait reopenAfterMs=200", userBOpened)

            advanceTimeBy(200L)
            runCurrent()
            assertTrue("User B must unblock once cancelled job settles (well before 75 s)", userBOpened)
            assertFalse(gate.isHeld)
            assertEquals(AutoMatchPhase.IDLE, ctrl.state.value.phase)
            assertEquals("User A's player must never reopen after profile switch", 0, reopenCalls)
            userBJob.join()
        }

    @Test
    fun playbackSuspendForAutoMatchReleasesExoPlayerSavesPositionAndBlocksProgressToZero() =
        runBlocking {
            val savedBodies = Collections.synchronizedList(mutableListOf<String>())
            val api =
                mockk<JellytipApi>(relaxed = true) {
                    coEvery { userCall(any(), any(), any(), any(), any()) } coAnswers {
                        val path = firstArg<String>()
                        val body = secondArg<String?>().orEmpty()
                        if (path == "v1/iptv/progress") savedBodies += body
                        200 to "{}"
                    }
                }
            val service = JellytipIptvService(api, ApplicationProvider.getApplicationContext())
            val playback = JellytipIptvPlayback(service, ApplicationProvider.getApplicationContext(), mockk(relaxed = true))
            val exo =
                mockk<ExoPlayer>(relaxed = true) {
                    every { currentPosition } returns 125_000L
                    every { duration } returns 5_400_000L
                    every { playWhenReady } returns false
                    every { playbackParameters } returns PlaybackParameters(1.25f, 1f)
                    every { currentTracks } returns Tracks.EMPTY
                }
            @Suppress("UNCHECKED_CAST")
            val stateFlow = playback.getField("_state") as MutableStateFlow<IptvPlayState>
            @Suppress("UNCHECKED_CAST")
            val playerState = playback.getField("player\$delegate") as androidx.compose.runtime.MutableState<ExoPlayer?>
            playerState.value = exo
            playback.setField("loadedTarget", film)
            playback.setField("isDirect", true)
            stateFlow.value = IptvPlayState.Playing(film)

            val saved = playback.suspendForAutoMatch(film, fallbackPositionMs = 0L, onAbandon = {})

            assertEquals(125_000L, saved.positionMs)
            assertFalse("paused state must be captured", saved.playWhenReady)
            assertEquals(1.25f, saved.playbackSpeed, 0.001f)
            assertTrue("direct flag must be captured", saved.direct)
            assertTrue(playback.isAutoMatchActive)
            assertNull("player must be released and cleared before sync", playback.player)
            verify(exactly = 1) { exo.stop() }
            verify(exactly = 1) { exo.clearMediaItems() }
            verify(exactly = 1) { exo.release() }

            // Waiting briefly for scope.launch saveProgress on Main/IO
            delay(50L)
            assertEquals(1, savedBodies.size)
            val savedJson = JSONObject(savedBodies.first())
            assertEquals(125.0, savedJson.getDouble("position"), 0.5)
            assertEquals(5400.0, savedJson.getDouble("duration"), 0.5)

            // Calling saveProgress during auto-match must never overwrite with 0
            playback.saveProgress(film)
            delay(50L)
            assertEquals(1, savedBodies.size)
        }

    @Test
    fun iptvTracksCapturesAndRestoresNonDefaultAudioTrack() {
        val enFormat = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setLanguage("en").setChannelCount(6).build()
        val frFormat = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setLanguage("fr").setChannelCount(2).build()
        val enGroup =
            Tracks.Group(
                TrackGroup("aud-en", enFormat),
                false,
                intArrayOf(C.FORMAT_HANDLED),
                booleanArrayOf(false),
            )
        val frGroup =
            Tracks.Group(
                TrackGroup("aud-fr", frFormat),
                false,
                intArrayOf(C.FORMAT_HANDLED),
                booleanArrayOf(true),
            )
        val tracks = Tracks(listOf(enGroup, frGroup))

        val captured = IptvTracks.captureSelectedAudio(tracks)
        assertNotNull(captured)
        assertEquals("French", captured!!.label)
        assertEquals("fr", captured.language)
        assertEquals(1, captured.index)

        // Fresh Tracks after reopen (different TrackGroup ids, French unselected by default) -> matches French
        val reopenedTracks =
            Tracks(
                listOf(
                    Tracks.Group(TrackGroup("new-en", enFormat), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true)),
                    Tracks.Group(TrackGroup("new-fr", frFormat), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false)),
                ),
            )
        val matched = IptvTracks.matchSavedAudio(reopenedTracks, captured)
        assertNotNull(matched)
        assertEquals("French", matched!!.label)
        assertEquals(1, matched.groupIndex)
    }

    @Test
    fun suspendForAutoMatchClearsAutoMatchStateIfPlayerReleaseThrows() {
        val api = mockk<JellytipApi>(relaxed = true)
        val service = JellytipIptvService(api, ApplicationProvider.getApplicationContext())
        val playback = JellytipIptvPlayback(service, ApplicationProvider.getApplicationContext(), mockk(relaxed = true))
        val exo =
            mockk<ExoPlayer>(relaxed = true) {
                every { currentPosition } returns 60_000L
                every { duration } returns 5_400_000L
                every { currentTracks } returns Tracks.EMPTY
                every { release() } throws IllegalStateException("release failed")
            }
        @Suppress("UNCHECKED_CAST")
        val stateFlow = playback.getField("_state") as MutableStateFlow<IptvPlayState>
        @Suppress("UNCHECKED_CAST")
        val playerState = playback.getField("player\$delegate") as androidx.compose.runtime.MutableState<ExoPlayer?>
        playerState.value = exo
        playback.setField("loadedTarget", film)
        stateFlow.value = IptvPlayState.Playing(film)

        var threw = false
        try {
            playback.suspendForAutoMatch(film, fallbackPositionMs = 0L, onAbandon = {})
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
        assertFalse("autoMatchActive must not remain stuck true after suspendForAutoMatch throws", playback.isAutoMatchActive)
    }

    @Test
    fun subSyncGateBlocksPlayAndStopRecordingAndPlayUntilReleased() =
        runBlocking {
            val playPaths = Collections.synchronizedList(mutableListOf<String>())
            val cancelRecPaths = Collections.synchronizedList(mutableListOf<String>())
            val api =
                mockk<JellytipApi>(relaxed = true) {
                    coEvery { companionBase() } returns "http://companion.local"
                    coEvery { userCall(any(), any(), any(), any(), any()) } coAnswers {
                        val path = firstArg<String>()
                        when {
                            path.startsWith("v1/iptv/play?") -> {
                                playPaths += path
                                200 to """{"url":"v1/iptv/s/film.mkv","kind":"vod","remux":false,"direct":false}"""
                            }

                            path.startsWith("v1/iptv/recordings/") && path.endsWith("/cancel") -> {
                                cancelRecPaths += path
                                200 to """{"ok":true}"""
                            }

                            else -> 200 to "{}"
                        }
                    }
                }
            val service = JellytipIptvService(api, ApplicationProvider.getApplicationContext())
            val playback = JellytipIptvPlayback(service, ApplicationProvider.getApplicationContext(), mockk(relaxed = true))
            val exo = mockk<ExoPlayer>(relaxed = true)
            @Suppress("UNCHECKED_CAST")
            val playerState = playback.getField("player\$delegate") as androidx.compose.runtime.MutableState<ExoPlayer?>
            playerState.value = exo
            playback.setField("builtProfile", LiveBuffer.Profile.FILM)
            playback.attach("page-1")

            try {
                // 1. launchOpen (via play) must wait on subSyncGate before calling v1/iptv/play
                val token1 = playback.subSyncGate.acquire()
                playback.play(film, "gate test")
                shadowOf(Looper.getMainLooper()).idle()
                assertTrue("play must not open stream while subSyncGate is held", playPaths.isEmpty())

                token1.complete(Unit)
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals("play must proceed once subSyncGate releases", 1, playPaths.size)

                // 2. stopRecordingAndPlay must wait on subSyncGate before cancelling the recording
                val token2 = playback.subSyncGate.acquire()
                playback.stopRecordingAndPlay(film, "rec-99")
                shadowOf(Looper.getMainLooper()).idle()
                assertTrue("stopRecordingAndPlay must wait on subSyncGate", cancelRecPaths.isEmpty())

                token2.complete(Unit)
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(listOf("v1/iptv/recordings/rec-99/cancel"), cancelRecPaths)
            } finally {
                playback.stop("test cleanup")
            }
        }

    @Test
    fun reopenAfterAutoMatchRestoresPlaybackStateAndSkipsWhenUnownedOrSleepHeld() =
        runBlocking {
            val playPaths = Collections.synchronizedList(mutableListOf<String>())
            val api =
                mockk<JellytipApi>(relaxed = true) {
                    coEvery { companionBase() } returns "http://companion.local"
                    coEvery { userCall(any(), any(), any(), any(), any()) } coAnswers {
                        val path = firstArg<String>()
                        if (path.startsWith("v1/iptv/play?")) playPaths += path
                        200 to """{"url":"v1/iptv/s/film.mkv","kind":"vod","remux":false,"direct":false}"""
                    }
                }
            val service = JellytipIptvService(api, ApplicationProvider.getApplicationContext())
            val playback = JellytipIptvPlayback(service, ApplicationProvider.getApplicationContext(), mockk(relaxed = true))
            val exo = mockk<ExoPlayer>(relaxed = true)
            @Suppress("UNCHECKED_CAST")
            val playerState = playback.getField("player\$delegate") as androidx.compose.runtime.MutableState<ExoPlayer?>
            playerState.value = exo
            playback.setField("builtProfile", LiveBuffer.Profile.FILM)

            val saved =
                IptvSavedPlayback(
                    positionMs = 125_000L,
                    playWhenReady = false,
                    playbackSpeed = 1.25f,
                    playbackPitch = 1.0f,
                    remux = false,
                    direct = false,
                    audioTrack = IptvTracks.SavedAudio(label = "French", language = "fr", channels = 2, index = 1),
                )

            try {
                // No owners attached -> must not open
                playback.reopenAfterAutoMatch(film, saved)
                shadowOf(Looper.getMainLooper()).idle()
                assertTrue("reopenAfterAutoMatch must skip when no screen owns playback", playPaths.isEmpty())

                // Sleep hold active -> must not open
                playback.attach("page-1")
                JellytipSleepTimer.stoppedBySleep()
                playback.reopenAfterAutoMatch(film, saved)
                shadowOf(Looper.getMainLooper()).idle()
                assertTrue("reopenAfterAutoMatch must skip while sleep timer holds streams", playPaths.isEmpty())
                JellytipSleepTimer.reset()

                // Normal reopen -> restores seekMs, playWhenReady, playbackParameters, and calls prepare()
                playback.reopenAfterAutoMatch(film, saved)
                shadowOf(Looper.getMainLooper()).idle()
                assertFalse(playback.isAutoMatchActive)
                assertEquals(1, playPaths.size)
                verify(exactly = 1) { exo.setMediaItem(any(), 125_000L) }
                verify(exactly = 1) { exo.playWhenReady = false }
                verify(exactly = 1) { exo.playbackParameters = PlaybackParameters(1.25f, 1.0f) }
                verify(exactly = 1) { exo.prepare() }
            } finally {
                JellytipSleepTimer.reset()
                playback.stop("test cleanup")
            }
        }

    @Test
    fun reopenAfterAutoMatchPreservesPauseAndSpeedAcrossResumeViaRemuxAndReappliesAudioAfterApplyPrefs() =
        runBlocking {
            val playPaths = Collections.synchronizedList(mutableListOf<String>())
            var callCount = 0
            val api =
                mockk<JellytipApi>(relaxed = true) {
                    coEvery { companionBase() } returns "http://companion.local"
                    coEvery { userCall(any(), any(), any(), any(), any()) } coAnswers {
                        val path = firstArg<String>()
                        if (path.startsWith("v1/iptv/play?")) {
                            callCount++
                            playPaths += path
                            if (callCount == 1) {
                                200 to """{"url":"v1/iptv/s/film.mkv","kind":"vod","remux":false,"direct":false}"""
                            } else {
                                200 to """{"url":"v1/iptv/s/film.mp4","kind":"vod","remux":true,"startAt":125,"direct":false}"""
                            }
                        } else {
                            200 to "{}"
                        }
                    }
                }
            val service = JellytipIptvService(api, ApplicationProvider.getApplicationContext())
            val playback = JellytipIptvPlayback(service, ApplicationProvider.getApplicationContext(), mockk(relaxed = true))
            val enFormat = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setLanguage("en").setChannelCount(6).build()
            val frFormat = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setLanguage("fr").setChannelCount(2).build()
            val frGroup = TrackGroup("reopen-fr", frFormat)
            val reopenedTracks =
                Tracks(
                    listOf(
                        Tracks.Group(TrackGroup("reopen-en", enFormat), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true)),
                        Tracks.Group(frGroup, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false)),
                    ),
                )
            var currentParams = TrackSelectionParameters.Builder().build()
            var seekable = false
            val exo =
                mockk<ExoPlayer>(relaxed = true) {
                    every { isCurrentMediaItemSeekable } answers { seekable }
                    every { currentTracks } returns reopenedTracks
                    every { trackSelectionParameters } answers { currentParams }
                    every { trackSelectionParameters = any() } answers { currentParams = firstArg() }
                }
            @Suppress("UNCHECKED_CAST")
            val playerState = playback.getField("player\$delegate") as androidx.compose.runtime.MutableState<ExoPlayer?>
            playerState.value = exo
            playback.setField("builtProfile", LiveBuffer.Profile.FILM)
            playback.attach("page-1")

            val saved =
                IptvSavedPlayback(
                    positionMs = 125_000L,
                    playWhenReady = false,
                    playbackSpeed = 1.25f,
                    playbackPitch = 1.0f,
                    remux = false,
                    direct = false,
                    audioTrack = IptvTracks.SavedAudio(label = "French", language = "fr", channels = 2, index = 1),
                )

            try {
                playback.reopenAfterAutoMatch(film, saved)
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(1, playPaths.size)

                // (a) Direct MKV is unseekable -> STATE_READY triggers skipViaRemux("resume via remux"),
                // which MUST preserve playWhenReady = false and playbackParameters = 1.25x
                val listener = playback.getField("listener") as Player.Listener
                listener.onPlaybackStateChanged(Player.STATE_READY)
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(2, playPaths.size)
                assertTrue("second open must request remux at 125 s", playPaths[1].contains("remux=1") && playPaths[1].contains("start=125"))
                verify(exactly = 2) { exo.playWhenReady = false }
                verify(exactly = 2) { exo.playbackParameters = PlaybackParameters(1.25f, 1.0f) }
                verify(exactly = 0) { exo.playWhenReady = true }

                // (b) Remux reaches STATE_READY before DisposableEffect(target, player0) runs IptvTracks.applyPrefs:
                // applyPendingAudio restores French and clears pendingAudioRestore; late applyPrefs clears audio overrides,
                // and reapplyRestoredAudio MUST put French right back.
                seekable = true
                listener.onPlaybackStateChanged(Player.STATE_READY)
                assertTrue("French override applied on STATE_READY", frGroup in currentParams.overrides)

                IptvTracks.applyPrefs(exo, listOf("en"), owner = "test-owner")
                assertFalse("applyPrefs clears audio overrides", frGroup in currentParams.overrides)

                playback.reapplyRestoredAudio(film, exo)
                assertTrue("reapplyRestoredAudio must restore French after late applyPrefs", frGroup in currentParams.overrides)

                // (c) The film is back: the viewer presses Play and skips. The old pause must not come back.
                playback.seekTo(300_000L)
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(3, playPaths.size)
                verify(exactly = 2) { exo.playWhenReady = false }
                verify(exactly = 1) { exo.playWhenReady = true }
            } finally {
                IptvTracks.appliedBy = null
                IptvStreamFail.forgetLocal(film.channelId)
                playback.stop("test cleanup")
            }
        }
}
