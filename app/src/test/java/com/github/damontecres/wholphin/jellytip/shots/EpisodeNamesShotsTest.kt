package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.damontecres.wholphin.jellytip.details.IptvPlayTarget
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.iptv.IptvEpisode
import com.github.damontecres.wholphin.jellytip.iptv.IptvEpisodesSection
import com.github.damontecres.wholphin.jellytip.iptv.IptvProgress
import com.github.damontecres.wholphin.jellytip.iptv.IptvSeason
import com.github.damontecres.wholphin.ui.theme.WholphinTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/* The IPTV series page's real episode row, in the TV's own theme, fed with provider style titles (invented). For eyes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class EpisodeNamesShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private fun episode(
        n: Int,
        title: String,
        progress: IptvProgress? = null,
    ) = IptvEpisode("p:e:$n", n, title, 52, "A quiet morning on the quay goes wrong.", null, progress)

    private fun shot(
        name: String,
        episodes: List<IptvEpisode>,
        expected: List<String>,
    ) {
        compose.setContent {
            WholphinTheme {
                Box(Modifier.fillMaxSize().background(JellytipPalette.Night).padding(start = 48.dp, top = 120.dp)) {
                    IptvEpisodesSection(
                        show = "Harbour Watch (2026)",
                        seasons = listOf(IptvSeason(1, episodes), IptvSeason(2, episodes)),
                        resolved = IptvPlayTarget(0, 0, 1, episodes[0], false),
                        season = 0,
                        onSeason = {},
                        focus = FocusRequester(),
                        onPlay = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
        expected.forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        assertEquals("the titles themselves are not changed", "Harbour Watch (2026) - S01E01", episodes[0].title.take(29))
    }

    @Test
    fun codeOnly() =
        shot(
            "epnames-code-only",
            (1..4).map { episode(it, "Harbour Watch (2026) - S01E0$it", if (it == 1) IptvProgress(1200.0, 3120.0, false) else null) },
            listOf("Episode 1", "Episode 2", "Episode 3"),
        )

    @Test
    fun withNames() =
        shot(
            "epnames-with-names",
            listOf(
                episode(1, "Harbour Watch (2026) - S01E01 - The Long Tide"),
                episode(2, "Harbour Watch (2026) - S01E02 - Low Light"),
                episode(3, "The Harbour Watch Murders"),
                episode(4, "Harbour Watch S01E04 Salt and Smoke"),
            ),
            listOf("E1 · The Long Tide", "E2 · Low Light", "E3 · The Harbour Watch Murders"),
        )
}
