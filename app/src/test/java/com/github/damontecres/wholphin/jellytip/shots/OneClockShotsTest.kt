package com.github.damontecres.wholphin.jellytip.shots

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.jellytip.channels.ChanItem
import com.github.damontecres.wholphin.jellytip.channels.ChanType
import com.github.damontecres.wholphin.jellytip.channels.ChannelDef
import com.github.damontecres.wholphin.jellytip.channels.ChannelRow
import com.github.damontecres.wholphin.jellytip.channels.MyChannelCard
import com.github.damontecres.wholphin.jellytip.channels.Sched
import com.github.damontecres.wholphin.jellytip.channels.Slot
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.iptv.FocusInfo
import com.github.damontecres.wholphin.jellytip.iptv.GameRow
import com.github.damontecres.wholphin.jellytip.iptv.GolfRow
import com.github.damontecres.wholphin.jellytip.iptv.Head
import com.github.damontecres.wholphin.jellytip.iptv.IptvChannel
import com.github.damontecres.wholphin.jellytip.iptv.IptvPlayOverlay
import com.github.damontecres.wholphin.jellytip.iptv.IptvProg
import com.github.damontecres.wholphin.jellytip.iptv.IptvQuality
import com.github.damontecres.wholphin.jellytip.iptv.IptvUpcoming
import com.github.damontecres.wholphin.jellytip.iptv.Leaderboard
import com.github.damontecres.wholphin.jellytip.iptv.LiveSituation
import com.github.damontecres.wholphin.jellytip.iptv.MatchTeam
import com.github.damontecres.wholphin.jellytip.iptv.MultiGame
import com.github.damontecres.wholphin.jellytip.iptv.RemindersPageLogic
import com.github.damontecres.wholphin.jellytip.iptv.Row2
import com.github.damontecres.wholphin.jellytip.iptv.TimeRuler
import com.github.damontecres.wholphin.jellytip.iptv.UpcomingTile
import com.github.damontecres.wholphin.ui.formatTime
import com.github.damontecres.wholphin.ui.theme.WholphinTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/* One clock style on the TV ("7:40 pm"): each surface that said "19:40", in the TV's own theme. Invented names. For eyes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class OneClockShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private val zone = ZoneId.systemDefault()

    /** 26 December 2026 at [hm], in the machine's own zone (the page code reads that zone too). */
    private fun at(hm: String): Long = LocalDate.of(2026, 12, 26).atTime(LocalTime.parse(hm)).atZone(zone).toEpochSecond()

    private fun shot(
        name: String,
        expected: List<String>,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            WholphinTheme { Box(Modifier.fillMaxSize().background(JellytipPalette.Night)) { content() } }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
        expected.forEach { compose.onAllNodesWithText(it, substring = true).onFirst().assertIsDisplayed() }
    }

    private val channel = IptvChannel("p:1", "p", 12, "Channel Twelve", null, "g", null, 0, false)

    @Test
    fun playerEnds() =
        shot("oneclock-player-ends", listOf("Ends 7:40 pm")) {
            Box(Modifier.fillMaxSize()) {
                IptvPlayOverlay(
                    title = "Night Harbour",
                    subtitle = "1981",
                    marks = emptyList(),
                    shownMs = 20 * 60_000L,
                    durationMs = 60 * 60_000L,
                    seeking = false,
                    playing = true,
                    nowMs = at("19:00") * 1000,
                    buttons = true,
                    subtitlesOn = true,
                    tracksEnabled = true,
                    playFocus = FocusRequester(),
                    onPlayPause = {},
                    onTracks = {},
                    onMore = {},
                    onInteraction = {},
                    modifier = Modifier.align(Alignment.BottomStart),
                    scrubbable = true,
                )
            }
        }

    /** The guide's info block and time ruler at the page's own scale (3 hours across the space right of the channel names). */
    @Test
    fun guide() =
        shot("oneclock-guide", listOf("9:30 pm–10:45 pm", "9:30 pm", "12:00 am")) {
            Column(Modifier.padding(start = 48.dp, top = 48.dp, end = 48.dp)) {
                FocusInfo(channel, IptvProg(at("21:30"), at("22:45"), "The Long Tide", "A quiet morning on the quay goes wrong.", false), at("22:00"), null, Modifier.fillMaxWidth())
                TimeRuler(at("21:30"), (688f / (3 * 60 * 60)).dp, Modifier.padding(start = 176.dp, top = 24.dp).height(20.dp).fillMaxWidth())
            }
        }

    private fun channelRow(
        n: Int,
        name: String,
        on: String,
        next: String,
        nextAt: String,
    ): ChannelRow {
        val start = at(nextAt) * 1000
        return ChannelRow(
            ChannelDef("c$n", name, "", ChanType.MOVIE),
            100 + n,
            Sched(listOf(Slot(ChanItem(id = "a$n", name = on), start - 90 * 60_000L, start), Slot(ChanItem(id = "b$n", name = next), start, start + 90 * 60_000L)), 2400, 0.6),
        )
    }

    @Test
    fun myChannels() =
        shot("oneclock-my-channels", listOf("Next 7:40 pm · Low Light", "Next 10:05 pm")) {
            Row(Modifier.padding(48.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MyChannelCard(channelRow(1, "Late Films", "Night Harbour", "Low Light", "19:40"), at("19:00") * 1000, null, {}, {})
                MyChannelCard(channelRow(2, "Long Names", "The Crossing", "The Remarkable Second Voyage of the Harbour Watch", "22:05"), at("21:40") * 1000, null, {}, {})
            }
        }

    private fun game(
        key: String,
        title: String,
        start: Long,
        phase: String? = null,
        startsAt: Long? = null,
    ) = IptvUpcoming(key, title, "Harbour League", false, start, start + 7200, null, channel, emptyList(), true, null, reminderId = "r$key", phase = phase, startsAt = startsAt)

    @Test
    fun reminders() =
        shot("oneclock-reminders", listOf("Sat 26 Dec 7:40 pm", "Sun 27 Dec 12:05 am")) {
            Column(Modifier.padding(48.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Head("Game reminders")
                listOf(game("1", "Harbour v Quayside", at("19:40")), game("2", "Northside v Southside", at("23:05") + 3600)).forEach {
                    Row2(it.title, RemindersPageLogic.subtitle(it, at("12:00"), zone)) {}
                }
            }
        }

    /** The narrowest pills: day and time beside the league, and the "Starts" line under a title. */
    @Test
    fun upcomingTiles() {
        // The tile says "Tomorrow" from the real date
        val tomorrow = LocalDate.now(zone).plusDays(1).atTime(LocalTime.of(22, 40)).atZone(zone).toEpochSecond()
        shot("oneclock-upcoming", listOf("Tomorrow 10:40 pm", "Starts 10:40 pm · in 35 min")) {
            Column(Modifier.padding(48.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    UpcomingTile(game("1", "Harbour v Quayside", tomorrow), tomorrow - 20 * 3600, {})
                    UpcomingTile(game("2", "Northside v Southside", tomorrow, phase = "pre", startsAt = tomorrow), tomorrow - 35 * 60, {})
                }
                // The tightest row: the picture and sound chips after the league
                UpcomingTile(game("3", "Harbour v Quayside", tomorrow).copy(channel = channel.copy(quality = IptvQuality("fhd50", 1080, 50.0, "atmos"))), tomorrow - 20 * 3600, {})
            }
        }
    }

    /** "Tomorrow" beside the wide chip has no room for the league: its star moves to the title. "Today" keeps league and star. */
    @Test
    fun upcomingTilesKeepTheStar() {
        val today = LocalDate.now(zone).atTime(LocalTime.of(19, 40)).atZone(zone).toEpochSecond()
        val tomorrow = LocalDate.now(zone).plusDays(1).atTime(LocalTime.of(22, 40)).atZone(zone).toEpochSecond()
        val wide = channel.copy(quality = IptvQuality("fhd50", 1080, 50.0, "atmos"))
        shot("oneclock-upcoming-star", listOf("Today 7:40 pm", "★ NRL", "Tomorrow 10:40 pm", "★ Northside v Southside")) {
            Column(Modifier.padding(48.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                UpcomingTile(game("1", "Harbour v Quayside", today).copy(league = "NRL", favourite = true, channel = wide), today - 3600, {})
                UpcomingTile(game("2", "Northside v Southside", tomorrow).copy(league = "NRL", favourite = true, channel = wide), tomorrow - 20 * 3600, {})
            }
        }
        // Displayed is not enough: the tile merges its texts, so a league squeezed to no width still counts. Read the text itself
        val league = compose.onNodeWithText("★ NRL", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("league and star are ${league.right - league.left} wide", league.right - league.left >= 28.dp)
    }

    private fun side(
        name: String,
        short: String,
        color: String,
    ) = MatchTeam(name, short, null, null, color)

    /** The two fixed-width clocks of the live panel, which are set in capitals: a tee time and a game not started. */
    @Test
    fun livePanel() {
        // Tee times come in UTC ("22:40Z") and are shown in the machine's zone
        val utc = Instant.ofEpochSecond(at("22:40")).atZone(ZoneId.of("UTC")).toLocalTime()
        shot("oneclock-live-panel", listOf("10:40 pm")) {
            Column(Modifier.padding(48.dp).width(300.dp).background(Color(0xFF14171F)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Leaderboard(
                    LiveSituation(
                        leaderboard =
                            listOf(
                                GolfRow("1", "A. Quayside", null, "-6", "F", null),
                                GolfRow("T2", "B. Longname-Harbourside", null, "E", "${utc}Z", null),
                            ),
                    ),
                )
                GameRow(MultiGame("m1", side("Harbour", "HAR", "#0B2265"), side("Quayside", "QUA", "#7A1F1F"), null, null, null, null, null, null, false, "pre", at("22:40")))
                GameRow(MultiGame("m2", side("Northside", "NOR", "#14532D"), side("Southside", "SOU", "#4A2C6F"), "14", "10", "12:40", "Q2", null, null, false, "in"))
            }
        }
    }

    /** The corner clock and the library's "Ends at": the same text whether the TV is set to 12 or 24 hours. */
    @Test
    fun formatTimeIgnoresTheTvsSetting() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        listOf("12", "24").forEach {
            Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, it)
            assertEquals("7:40 pm", formatTime(context, LocalTime.of(19, 40)))
        }
    }
}
