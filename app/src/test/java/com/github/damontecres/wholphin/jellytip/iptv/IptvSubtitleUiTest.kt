@file:OptIn(markerClass = [UnstableApi::class])

package com.github.damontecres.wholphin.jellytip.iptv

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepHost
import com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepKeys
import com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer
import com.github.damontecres.wholphin.ui.playback.SubtitleDelay
import com.github.damontecres.wholphin.ui.theme.WholphinTheme
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * UI tests for IPTV subtitle timing range (±120 s vs library ±60 s) and overlay focus restoration after closing
 * Subtitle timing and the Audio | Subtitles menu.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land")
class IptvSubtitleUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val film = IptvTarget("p1a2b3c4:m:401", "Harbour Mist", vodId = "p1a2b3c4:m:401")
    private val subIdA = "a1b2c3d4e5f60718"
    private val minimalVtt = "WEBVTT\n\n00:00:01.000 --> 00:00:03.000\nHello\n"

    private fun testSession(scope: CoroutineScope): IptvSubSession =
        IptvSubSession(
            transport =
                object : IptvSubTransport {
                    override suspend fun search(path: String) = IptvSubHttp(200, """{"results":[]}""")

                    override suspend fun get(body: String) = IptvSubHttp(500, null)

                    override suspend fun fetchVtt(path: String) = IptvSubHttp(200, minimalVtt)

                    override suspend fun saveState(body: String) {}
                },
            sessionScope = scope,
            persistScope = scope,
            parseDispatcher = Dispatchers.Unconfined,
            onDisableEmbedded = {},
            onNote = {},
            initialTarget = film,
        )

    @Test
    fun iptvTimingDialogAllowsPlusMinus120sWithoutSnappingBackTo60s() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = testSession(scope)
        session.restoreFromPlay(IptvPlaySubtitle(subIdA, "Harbour.Mist", "eng", 90_000L, "v1/iptv/subs/file/$subIdA"))
        assertEquals(90_000L, session.state.value.offsetMs)

        try {
            compose.setContent {
                WholphinTheme {
                    val extSnap by session.state.collectAsState()
                    IptvSubtitleDialogs(
                        layer = IptvSubLayer.TIMING,
                        player = null,
                        target = film,
                        extSnap = extSnap,
                        subSession = session,
                        preferredLanguage = { "eng" },
                        returnFocusKey = null,
                        onReturnFocusKey = {},
                        onLayerChange = {},
                        onCloseToPlayer = {},
                    )
                }
            }
            compose.waitForIdle()

            // Pressing Right at +90.0 s must step to +90.1 s (not clamp backward to +60.0 s)
            compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionRight) }
            compose.waitForIdle()
            assertEquals(90_100L, session.state.value.offsetMs)

            // Stepping Up past +120 s clamps at +120.0 s
            repeat(7) {
                compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionUp) }
                compose.waitForIdle()
            }
            assertEquals(120_000L, session.state.value.offsetMs)

            // Stepping Down to -120 s clamps at -120.0 s
            repeat(50) {
                compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
                compose.waitForIdle()
            }
            assertEquals(-120_000L, session.state.value.offsetMs)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun librarySubtitleDelayStaysClampedAtPlusMinus60s() {
        var delay by mutableStateOf(59.seconds)
        compose.setContent {
            WholphinTheme {
                SubtitleDelay(
                    delay = delay,
                    onChangeDelay = { delta: Duration -> delay += delta },
                )
            }
        }
        compose.waitForIdle()

        // Up (+5 s) from +59 s clamps at +60 s; further Right (+0.1 s) does nothing
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionUp) }
        compose.waitForIdle()
        assertEquals(60.seconds, delay)

        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        assertEquals(60.seconds, delay)

        // Down past -60 s clamps at -60 s
        compose.runOnIdle { delay = (-59).seconds }
        compose.waitForIdle()
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()
        assertEquals((-60).seconds, delay)
    }

    @Test
    fun closingTimingThenMenuRestoresVisibleOverlayButtonFocusAndDpadWorksAtOnce() {
        var subLayer by mutableStateOf(IptvSubLayer.NONE)
        val mockPlayer =
            mockk<Player>(relaxed = true) {
                every { currentTracks } returns Tracks.EMPTY
            }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = testSession(scope)
        try {
            compose.setContent {
                WholphinTheme {
                    val playFocus = remember { FocusRequester() }
                    val pageFocus = remember { FocusRequester() }
                    val extSnap by session.state.collectAsState()
                    IptvOverlayFocusEffect(
                        overlay = true,
                        subLayer = subLayer,
                        failed = false,
                        playFocus = playFocus,
                        pageFocus = pageFocus,
                        onOverlayHidden = {},
                    )
                    Box(Modifier.fillMaxSize().focusRequester(pageFocus).focusable()) {
                        IptvSubtitleDialogs(
                            layer = subLayer,
                            player = mockPlayer,
                            target = film,
                            extSnap = extSnap,
                            subSession = session,
                            preferredLanguage = { "eng" },
                            returnFocusKey = null,
                            onReturnFocusKey = {},
                            onLayerChange = { subLayer = it },
                            onCloseToPlayer = {},
                        )
                        if (subLayer != IptvSubLayer.TIMING) {
                            IptvPlayOverlay(
                                title = film.label,
                                shownMs = 10_000L,
                                durationMs = 60_000L,
                                seeking = false,
                                playing = true,
                                nowMs = 1_700_000_000_000L,
                                buttons = true,
                                subtitlesOn = false,
                                tracksEnabled = true,
                                playFocus = playFocus,
                                onPlayPause = {},
                                onTracks = {},
                                onMore = {},
                                onInteraction = {},
                            )
                        }
                    }
                }
            }
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(100)
            compose.waitForIdle()
            compose.onNodeWithText("Pause").assertIsDisplayed()

            // Open MENU -> TIMING (removes IptvPlayOverlay), then Back -> MENU -> NONE
            compose.runOnIdle { subLayer = IptvSubLayer.MENU }
            compose.waitForIdle()
            compose.runOnIdle { subLayer = IptvSubLayer.TIMING }
            compose.waitForIdle()
            compose.runOnIdle { subLayer = IptvSubLayer.MENU }
            compose.waitForIdle()
            compose.runOnIdle { subLayer = IptvSubLayer.NONE }
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(100)
            compose.waitForIdle()

            // Play/Pause button has focus again ("Pause" label shown) and D-pad Right moves immediately
            compose.onNodeWithText("Pause").assertIsDisplayed()
            compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionRight) }
            compose.waitForIdle()
            compose.onNodeWithText("Audio & subtitles").assertIsDisplayed()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun autoMatchFocusesCancelBackOnceCancelsBackTwiceLeavesAndReturnFocusGoesToControls() {
        var snap by mutableStateOf(
            AutoMatchSnapshot(
                phase = AutoMatchPhase.MATCHING,
                jobId = "def5577bf025",
                serverState = AutoMatchServerState.RUNNING,
                progress = 0.45f,
                etaSec = 16,
            ),
        )
        var note by mutableStateOf<String?>(null)
        // Keep overlay = true unchanged across snap.active: true -> false so the test specifically exercises
        // autoMatchActive in IptvOverlayFocusEffect (and fails if autoMatchActive or playFocus.tryRequestFocus() is dropped).
        val overlay = true
        var cancelCount = 0
        var leaveCount = 0
        lateinit var back: OnBackPressedDispatcher

        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            WholphinTheme {
                val playFocus = remember { FocusRequester() }
                val pageFocus = remember { FocusRequester() }
                IptvOverlayFocusEffect(
                    overlay = overlay,
                    subLayer = IptvSubLayer.NONE,
                    failed = false,
                    playFocus = playFocus,
                    pageFocus = pageFocus,
                    onOverlayHidden = {},
                    autoMatchActive = snap.active,
                )
                Box(Modifier.fillMaxSize().focusRequester(pageFocus).focusable()) {
                    if (!snap.active && overlay) {
                        IptvPlayOverlay(
                            title = film.label,
                            shownMs = 60_000L,
                            durationMs = 5_400_000L,
                            seeking = false,
                            playing = true,
                            nowMs = 1_700_000_000_000L,
                            buttons = true,
                            subtitlesOn = true,
                            tracksEnabled = true,
                            playFocus = playFocus,
                            onPlayPause = {},
                            onTracks = {},
                            onMore = {},
                            onInteraction = {},
                        )
                    }
                    IptvAutoMatchOverlay(
                        snap = snap,
                        note = note,
                        onClearNote = { note = null },
                        onCancel = {
                            cancelCount++
                            snap = snap.copy(phase = AutoMatchPhase.CANCELLING)
                        },
                        onLeavePage = { leaveCount++ },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()

        // Cancel button receives initial focus on the calm panel
        compose.onNodeWithText(AUTO_MATCH_PANEL_TITLE).assertIsDisplayed()
        compose.onNodeWithText("About 16 seconds left").assertIsDisplayed()
        compose.onNodeWithTag("iptv-automatch-cancel").assertIsFocused()

        // Back once cancels (does not leave page)
        compose.runOnUiThread { back.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, cancelCount)
        assertEquals(0, leaveCount)
        compose.onNodeWithText("Cancelling…").assertIsDisplayed()
        compose.onNodeWithText("Press Back again to leave").assertIsDisplayed()

        // Back a second time while cancelling leaves the page immediately
        compose.runOnUiThread { back.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, leaveCount)

        // When match finishes and returns to player (overlay unchanged), note shows at top and Play/Pause button is focused
        compose.runOnIdle {
            snap = AutoMatchSnapshot(phase = AutoMatchPhase.IDLE)
            note = "Subtitles moved 1.2 s later"
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()

        compose.onNodeWithText("Subtitles moved 1.2 s later").assertIsDisplayed()
        compose.onNodeWithTag("iptv-play-pause").assertIsFocused()
        compose.onNodeWithText("Pause").assertIsDisplayed()
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        compose.onNodeWithTag("iptv-tracks").assertIsFocused()
        compose.onNodeWithText("Audio & subtitles").assertIsDisplayed()
    }

    @Test
    fun sleepTimerDoesNotEatCancelOkDuringAutoMatchAndShiftsDeadlineOnResume() {
        JellytipSleepTimer.reset()
        JellytipSleepKeys.reset()
        val baseMs = System.currentTimeMillis()
        var clockMs = baseMs
        // Arm a 30-min timer with 30 s remaining (inside the T-60 notice window)
        JellytipSleepTimer.set(JellytipSleepTimer.Choice.Min(30), now = baseMs - 30 * 60_000L + 30_000L)
        val initialDeadline = (JellytipSleepTimer.state.value.mode as JellytipSleepTimer.Mode.Minutes).deadlineMs

        var snap by mutableStateOf(
            AutoMatchSnapshot(
                phase = AutoMatchPhase.MATCHING,
                jobId = "def5577bf025",
                serverState = AutoMatchServerState.RUNNING,
                progress = 0.4f,
                etaSec = 20,
            ),
        )
        var cancelCount = 0
        var sleepStopped = 0

        try {
            compose.setContent {
                WholphinTheme {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .onPreviewKeyEvent { e ->
                                    if (JellytipSleepKeys.consume(e)) return@onPreviewKeyEvent true
                                    false
                                },
                    ) {
                        JellytipSleepHost(
                            onStop = { sleepStopped++ },
                            paused = snap.active,
                            nowMs = { clockMs },
                        )
                        IptvAutoMatchOverlay(
                            snap = snap,
                            note = null,
                            onClearNote = {},
                            onCancel = {
                                cancelCount++
                                snap = snap.copy(phase = AutoMatchPhase.CANCELLING)
                            },
                            onLeavePage = {},
                        )
                    }
                }
            }
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(100)
            compose.waitForIdle()

            // Press OK on the focused Cancel button: sleep timer must NOT swallow OK or extend itself
            compose.onNodeWithTag("iptv-automatch-cancel").assertIsFocused()
            compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionCenter) }
            compose.waitForIdle()
            assertEquals("OK on Cancel must cancel auto-match, not be eaten by sleep timer", 1, cancelCount)
            assertEquals(
                "sleep timer must not have been extended by OK on Cancel",
                initialDeadline,
                (JellytipSleepTimer.state.value.mode as JellytipSleepTimer.Mode.Minutes).deadlineMs,
            )

            // 45 s pass during auto-match (past original 30 s deadline); reopening must shift deadline and show notice, not stop
            clockMs = baseMs + 45_000L
            compose.runOnIdle {
                snap = AutoMatchSnapshot(phase = AutoMatchPhase.IDLE)
            }
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(1_500L)
            compose.waitForIdle()

            assertEquals("reopened film must not be killed immediately by sleep timer", 0, sleepStopped)
            assertEquals(
                initialDeadline + 45_000L,
                (JellytipSleepTimer.state.value.mode as JellytipSleepTimer.Mode.Minutes).deadlineMs,
            )
            compose.onNodeWithText("Stopping in 30 seconds. Press OK to keep watching.").assertIsDisplayed()
        } finally {
            JellytipSleepTimer.reset()
            JellytipSleepKeys.reset()
        }
    }

    @Test
    fun longSubtitleListKeepsFocusedLastRowFullyVisibleAt1080p() {
        val enAudio = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setLanguage("en").setChannelCount(6).build()
        val frAudio = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setLanguage("fr").setChannelCount(2).build()
        val subLangs = listOf("en", "es", "fr", "de", "it", "pt")
        val groups =
            listOf(
                Tracks.Group(TrackGroup("aud-en", enAudio), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true)),
                Tracks.Group(TrackGroup("aud-fr", frAudio), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false)),
            ) +
                subLangs.mapIndexed { idx, lang ->
                    val fmt = Format.Builder().setSampleMimeType(MimeTypes.TEXT_VTT).setLanguage(lang).build()
                    Tracks.Group(TrackGroup("sub-$idx", fmt), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false))
                }
        val tracks = Tracks(groups)
        val mockPlayer =
            mockk<Player>(relaxed = true) {
                every { currentTracks } returns tracks
            }
        val external =
            IptvTrackColumns.ExternalState(
                supported = true,
                trackLabel = "Harbour.Mist.2024.WEB-DL",
                active = true,
                offsetMs = 1_200L,
            )
        val subs = IptvTrackColumns.subtitles(IptvTracks.options(tracks, C.TRACK_TYPE_TEXT), external)

        // Test through IptvTrackMenu (with its real Dialog) so DialogProperties(usePlatformDefaultWidth = false) is exercised
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                IptvTrackMenu(
                    player = mockPlayer,
                    onDismiss = {},
                    external = external,
                    initialSubtitleFocusKey = IptvTrackColumns.KEY_OFF,
                )
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()

        // Walk all the way down to the very last row ("Auto-match timing")
        repeat(subs.size - 1) {
            compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
            compose.waitForIdle()
        }
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        compose.onNodeWithText(AUTO_MATCH_ROW_TITLE).assertIsDisplayed()
        compose.onNodeWithText(AUTO_MATCH_ROW_HINT).assertIsDisplayed()

        val bodyBounds = compose.onNodeWithTag("iptv-track-menu-body").getUnclippedBoundsInRoot()
        val bodyWidth = bodyBounds.right - bodyBounds.left
        val bodyHeight = bodyBounds.bottom - bodyBounds.top
        assertTrue(
            "IptvTrackMenu Dialog must allow full 720 dp width (got $bodyWidth; requires usePlatformDefaultWidth = false)",
            bodyWidth >= 700.dp,
        )
        assertTrue(
            "IptvTrackMenu height ($bodyHeight) must fit 1080p viewport (540 dp)",
            bodyHeight <= 540.dp,
        )

        val focusedBounds = compose.onNode(isFocused()).getUnclippedBoundsInRoot()
        val listBounds = compose.onNodeWithTag("iptv-track-col-Subtitles").getUnclippedBoundsInRoot()
        assertTrue(
            "focused last row top (${focusedBounds.top}) must be within list top (${listBounds.top})",
            focusedBounds.top >= listBounds.top,
        )
        assertTrue(
            "focused last row bottom (${focusedBounds.bottom}) must not be cut off by list bottom (${listBounds.bottom})",
            focusedBounds.bottom <= listBounds.bottom,
        )
    }
}
