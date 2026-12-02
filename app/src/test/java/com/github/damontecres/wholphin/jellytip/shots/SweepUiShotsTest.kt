package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.iptv.IptvSpace
import com.github.damontecres.wholphin.jellytip.iptv.JellytipRecordPausedBanner
import com.github.damontecres.wholphin.jellytip.loadfail.JellytipLoadFailed
import com.github.takahirom.roborazzi.captureRoboImage
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/*
 * Shots for the 2-Dec UI batch (Roborazzi inside the CI Robolectric step): the shared failed-load screen (retryable with the
 * auto-retry line, and a 404) and the recording-paused banner. Same harness as AskChatShotsTest: w960dp-h540dp-land-xhdpi.
 * No focus is requested here: the screens under test only move focus from their own effect (the shots show the resting look).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class SweepUiShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private fun out(name: String) = "build/outputs/roborazzi/$name.png"

    @Composable
    private fun Tv(content: @Composable () -> Unit) {
        MaterialTheme(colorScheme = com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors.darkScheme) {
            Surface(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(JellytipPalette.Night)) { content() } }
        }
    }

    @Test
    fun loadFailedRetryable() {
        compose.setContent { Tv { JellytipLoadFailed("this title", InvalidStatusException(503, null), "shot-a", onRetry = {}) } }
        compose.mainClock.advanceTimeBy(400)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(out("sweepui-load-failed"))
    }

    @Test
    fun loadFailedNotFound() {
        compose.setContent { Tv { JellytipLoadFailed("this title", InvalidStatusException(404, null), "shot-b", onRetry = {}) } }
        compose.mainClock.advanceTimeBy(400)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(out("sweepui-load-failed-404"))
    }

    @Test
    fun recordingPausedBanner() {
        val space = IptvSpace(5.0, 50.0, 32.0, false, "internal", 40.0, 9, "1 Nov")
        compose.setContent { Tv { Box(Modifier.padding(start = 96.dp, top = 40.dp, end = 48.dp)) { JellytipRecordPausedBanner(space) } } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(out("sweepui-record-paused"))
    }
}
