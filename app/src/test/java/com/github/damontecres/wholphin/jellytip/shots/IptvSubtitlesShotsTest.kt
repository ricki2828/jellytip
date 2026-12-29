package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import com.github.damontecres.wholphin.jellytip.iptv.AUTO_MATCH_ROW_TITLE
import com.github.damontecres.wholphin.jellytip.iptv.AutoMatchPhase
import com.github.damontecres.wholphin.jellytip.iptv.AutoMatchServerState
import com.github.damontecres.wholphin.jellytip.iptv.AutoMatchSnapshot
import com.github.damontecres.wholphin.jellytip.iptv.IptvAutoMatchPanel
import com.github.damontecres.wholphin.jellytip.iptv.IptvSubRules
import com.github.damontecres.wholphin.jellytip.iptv.IptvSubtitleListBody
import com.github.damontecres.wholphin.jellytip.iptv.IptvTrackColumns
import com.github.damontecres.wholphin.jellytip.iptv.IptvTrackMenuBody
import com.github.damontecres.wholphin.jellytip.iptv.IptvTracks
import com.github.damontecres.wholphin.ui.playback.SubtitleSearchStatus
import com.github.damontecres.wholphin.ui.theme.WholphinTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.jellyfin.sdk.model.api.RemoteSubtitleInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * IPTV external subtitles UI (step 6 of design.md): Audio | Subtitles menu with a found subtitle and Timing,
 * the menu while searching, the "More subtitles…" list, plus D-pad reachability and focus survival on list changes.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class IptvSubtitlesShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private val audioTracks =
        IptvTrackColumns.audio(
            listOf(
                IptvTracks.Option(C.TRACK_TYPE_AUDIO, 0, 0, "English · 5.1", selected = true),
                IptvTracks.Option(C.TRACK_TYPE_AUDIO, 1, 0, "French", selected = false),
            ),
        )

    private val embeddedSubs =
        listOf(
            IptvTracks.Option(C.TRACK_TYPE_TEXT, 2, 0, "Spanish", selected = false),
        )

    private val remoteList =
        listOf(
            RemoteSubtitleInfo(
                id = "r101",
                name = "Harbour.Mist.2024.WEB-DL.1080p",
                providerName = "OpenSubtitles",
                threeLetterIsoLanguageName = "eng",
                forced = false,
                hearingImpaired = false,
                isHashMatch = false,
                communityRating = 9.2f,
                downloadCount = 4_820,
            ),
            RemoteSubtitleInfo(
                id = "r102",
                name = "Harbour.Mist.2024.BluRay.SDH",
                providerName = "OpenSubtitles",
                threeLetterIsoLanguageName = "eng",
                forced = false,
                hearingImpaired = true,
                isHashMatch = false,
                communityRating = 8.5f,
                downloadCount = 1_340,
            ),
            RemoteSubtitleInfo(
                id = "r103",
                name = "Harbour.Mist.2024.Forced",
                providerName = "OpenSubtitles",
                threeLetterIsoLanguageName = "eng",
                forced = true,
                hearingImpaired = false,
                isHashMatch = false,
                communityRating = 7.0f,
                downloadCount = 310,
            ),
        )

    @Composable
    private fun Backdrop(content: @Composable () -> Unit) {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Brush.linearGradient(listOf(Color(0xFF2E3D4B), Color(0xFF14181F), Color(0xFF47322A)))),
        ) {
            content()
        }
    }

    private fun focusedLabel(): String =
        compose
            .onNode(isFocused())
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.Text)
            ?.firstOrNull()
            ?.text
            .orEmpty()

    @Test
    fun menuWithFoundSubtitleAndTiming() {
        val subs =
            IptvTrackColumns.subtitles(
                embeddedSubs,
                IptvTrackColumns.ExternalState(
                    supported = true,
                    trackLabel = IptvSubRules.foundLabel("eng"),
                    trackRelease = "Harbour.Mist.2024.WEB-DL",
                    active = true,
                    offsetMs = 500L,
                ),
            )
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Backdrop {
                    IptvTrackMenuBody(
                        audio = audioTracks,
                        subs = subs,
                        initialSubtitleFocusKey = IptvTrackColumns.KEY_EXTERNAL,
                        onPickAudio = {},
                        onPickSubtitle = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()

        // Walk Down from the found subtitle through Get subtitles -> More subtitles… -> Subtitle timing
        assertEquals("English · Found", focusedLabel())
        val downLabels =
            List(3) {
                compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
                compose.waitForIdle()
                focusedLabel()
            }
        assertEquals(listOf("Get subtitles", "More subtitles…", "Subtitle timing"), downLabels)

        // Capture with Subtitle timing focused and scrolled into view
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/iptv-subs-menu-found-timing.png")

        // Walk back Up through every row to Off
        val upLabels =
            List(5) {
                compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionUp) }
                compose.waitForIdle()
                focusedLabel()
            }
        assertEquals(listOf("More subtitles…", "Get subtitles", "English · Found", "Spanish", "Off"), upLabels)
    }

    @Test
    fun menuWhileSearchingAndFocusSurvivesListChange() {
        var ext by mutableStateOf(IptvTrackColumns.ExternalState(supported = true, busy = true))
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Backdrop {
                    IptvTrackMenuBody(
                        audio = audioTracks,
                        subs = IptvTrackColumns.subtitles(embeddedSubs, ext),
                        initialSubtitleFocusKey = IptvTrackColumns.KEY_GET,
                        onPickAudio = {},
                        onPickSubtitle = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        assertEquals("Searching for subtitles…", focusedLabel())
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/iptv-subs-menu-searching.png")

        // When the server answers unavailable while the menu is open, focus moves cleanly instead of being lost
        compose.runOnIdle { ext = IptvTrackColumns.ExternalState(supported = true, unavailable = true) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        assertTrue("focus must stay on a valid row after action rows vanish", focusedLabel() in setOf("Off", "Spanish"))
    }

    @Test
    fun moreSubtitlesList() {
        compose.setContent {
            WholphinTheme {
                Backdrop {
                    Box(
                        modifier =
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF1A1A1D)),
                    ) {
                        IptvSubtitleListBody(
                            state = SubtitleSearchStatus.Success(remoteList),
                            language = "eng",
                            onSearch = {},
                            onClickDownload = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/iptv-subs-more-list.png")
    }

    @Test
    fun menuWithAutoMatchRowFocused() {
        val subs =
            IptvTrackColumns.subtitles(
                embeddedSubs,
                IptvTrackColumns.ExternalState(
                    supported = true,
                    trackLabel = IptvSubRules.foundLabel("eng"),
                    trackRelease = "Harbour.Mist.2024.WEB-DL",
                    active = true,
                    offsetMs = 500L,
                ),
            )
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Backdrop {
                    IptvTrackMenuBody(
                        audio = audioTracks,
                        subs = subs,
                        initialSubtitleFocusKey = IptvTrackColumns.KEY_EXTERNAL,
                        onPickAudio = {},
                        onPickSubtitle = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()

        // Walk Down to Auto-match timing right under Subtitle timing
        val downLabels =
            List(4) {
                compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
                compose.waitForIdle()
                focusedLabel()
            }
        assertEquals(listOf("Get subtitles", "More subtitles…", "Subtitle timing", AUTO_MATCH_ROW_TITLE), downLabels)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/iptv-subs-menu-automatch-row.png")
    }

    @Test
    fun autoMatchCalmPanel() {
        val snap =
            AutoMatchSnapshot(
                phase = AutoMatchPhase.MATCHING,
                jobId = "def5577bf025",
                serverState = AutoMatchServerState.RUNNING,
                progress = 0.45f,
                etaSec = 16,
            )
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Backdrop {
                    IptvAutoMatchPanel(
                        snap = snap,
                        onCancel = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()

        compose.onNodeWithTag("iptv-automatch-cancel").assertIsFocused()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/iptv-subs-automatch-panel.png")
    }

    @Test
    fun longSubtitleListLastRowFocusedAt1080p() {
        val manyEmbedded =
            listOf(
                IptvTracks.Option(C.TRACK_TYPE_TEXT, 2, 0, "English", selected = false),
                IptvTracks.Option(C.TRACK_TYPE_TEXT, 3, 0, "Spanish", selected = false),
                IptvTracks.Option(C.TRACK_TYPE_TEXT, 4, 0, "French", selected = false),
                IptvTracks.Option(C.TRACK_TYPE_TEXT, 5, 0, "German", selected = false),
                IptvTracks.Option(C.TRACK_TYPE_TEXT, 6, 0, "Italian", selected = false),
                IptvTracks.Option(C.TRACK_TYPE_TEXT, 7, 0, "Portuguese", selected = false),
            )
        val subs =
            IptvTrackColumns.subtitles(
                manyEmbedded,
                IptvTrackColumns.ExternalState(
                    supported = true,
                    trackLabel = IptvSubRules.foundLabel("eng"),
                    trackRelease = "Harbour.Mist.2024.WEB-DL",
                    active = true,
                    offsetMs = 1_200L,
                ),
            )
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Backdrop {
                    IptvTrackMenuBody(
                        audio = audioTracks,
                        subs = subs,
                        initialSubtitleFocusKey = IptvTrackColumns.KEY_OFF,
                        onPickAudio = {},
                        onPickSubtitle = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()

        repeat(subs.size - 1) {
            compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
            compose.waitForIdle()
        }
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        assertEquals(AUTO_MATCH_ROW_TITLE, focusedLabel())
        val focusedBounds = compose.onNode(isFocused()).getUnclippedBoundsInRoot()
        val listBounds = compose.onNodeWithTag("iptv-track-col-Subtitles").getUnclippedBoundsInRoot()
        assertTrue("last row must not be clipped at bottom", focusedBounds.bottom <= listBounds.bottom)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/iptv-subs-menu-long-list.png")
    }
}
