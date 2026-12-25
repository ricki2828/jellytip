package com.github.damontecres.wholphin.jellytip.cards

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.channels.ChanItem
import com.github.damontecres.wholphin.jellytip.channels.Channels
import com.github.damontecres.wholphin.jellytip.details.JellytipEpisodeTile
import com.github.damontecres.wholphin.jellytip.details.heroOf
import com.github.damontecres.wholphin.jellytip.iptv.IptvEpisode
import com.github.damontecres.wholphin.jellytip.iptv.IptvProgress
import com.github.damontecres.wholphin.jellytip.search.SearchEpisode
import com.github.damontecres.wholphin.jellytip.search.SearchWords
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/** Every episode says how long it is, in one set of words; an unknown length says nothing, never "0 min". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JellytipEpisodeLengthTest {
    @get:Rule
    val compose = createComposeRule()

    private fun lib(
        type: BaseItemKind,
        minutes: Double?,
    ) = BaseItem(BaseItemDto(id = UUID.randomUUID(), type = type, name = "Slack Tide", runTimeTicks = minutes?.let { (it * 600_000_000L).toLong() }))

    private fun iptv(
        minutes: Int?,
        progress: IptvProgress? = null,
    ) = IptvEpisode(id = "p:e:1", episode = 1, title = "Slack Tide", runtimeMin = minutes, overview = null, still = null, progress = progress)

    @Test
    fun words() {
        assertEquals("42 min", JellytipEpisodeLength.text(42 * 60.0))
        assertEquals("42 min", JellytipEpisodeLength.text(41 * 60 + 50.0))
        assertEquals("1h", JellytipEpisodeLength.text(59 * 60 + 40.0))
        assertEquals("1h 5m", JellytipEpisodeLength.text(65 * 60.0))
    }

    @Test
    fun unknownIsNothing() {
        listOf(null, 0.0, -5.0, 20.0, Double.NaN).forEach { assertNull("$it", JellytipEpisodeLength.text(it)) }
        assertNull(JellytipEpisodeLength.of(lib(BaseItemKind.EPISODE, null)))
        assertNull(JellytipEpisodeLength.of(lib(BaseItemKind.EPISODE, 0.0)))
        assertNull(JellytipEpisodeLength.of(iptv(null)))
        assertEquals("S1:E2 - Pilot", JellytipEpisodeLength.join("S1:E2 - Pilot", null))
        assertNull(JellytipEpisodeLength.join(null, null))
    }

    @Test
    fun libraryEpisodesOnly() {
        assertEquals("42 min", JellytipEpisodeLength.of(lib(BaseItemKind.EPISODE, 42.0)))
        assertNull(JellytipEpisodeLength.of(lib(BaseItemKind.MOVIE, 42.0)))
    }

    @Test
    fun iptvLengthElseTheMeasuredOne() {
        val at = IptvProgress(900.0, 2530.0, false)
        assertEquals("44 min", JellytipEpisodeLength.of(iptv(44, at)))
        assertEquals("42 min", JellytipEpisodeLength.of(iptv(null, at)))
    }

    @Test
    fun episodePageSaysTheSameAsItsTile() {
        val h = heroOf(lib(BaseItemKind.EPISODE, 41.9), null, emptyList(), { it }, null)
        assertEquals("42 min", h.infoText)
        assertEquals("41m", heroOf(lib(BaseItemKind.MOVIE, 41.9), null, emptyList(), { it }, null).infoText)
    }

    @Test
    fun searchedEpisode() {
        val e = SearchEpisode("p:s:9", "Slack Tide", "Tidewrack", 1, 1, null, "42 min")
        assertEquals("S1 E1 · 42 min · Tidewrack", SearchWords.episodeLine(e))
        assertEquals("S1 E1 · Tidewrack", SearchWords.episodeLine(e.copy(length = null)))
    }

    @Test
    fun underATileTheLengthComesFirst() {
        assertEquals("42 min · A long description", JellytipEpisodeLength.under(lib(BaseItemKind.EPISODE, 42.0), "A long description"))
        assertEquals("42 min", JellytipEpisodeLength.under(lib(BaseItemKind.EPISODE, 42.0), " "))
        assertEquals("1994", JellytipEpisodeLength.under(lib(BaseItemKind.MOVIE, 90.0), "1994"))
        assertEquals("", JellytipEpisodeLength.under(null, null))
    }

    @Test
    fun myChannels() {
        val e = ChanItem(id = "e", name = "Pilot", type = "Episode", seriesName = "Tidewrack", season = 1, episode = 2, runTimeTicks = 42 * 600_000_000L)
        assertEquals("S1E2 · 42 min · Pilot", Channels.itemSub(e))
        assertEquals("S1E2 · Pilot", Channels.itemSub(e.copy(runTimeTicks = null)))
        assertEquals("1994", Channels.itemSub(ChanItem(id = "m", name = "Heat Haze", type = "Movie", year = 1994, runTimeTicks = 90 * 600_000_000L)))
    }

    @Test
    fun theTileDrawsItAlsoWhenPartWatchedOrWatchedAndNothingWhenUnknown() {
        compose.setContent {
            Column {
                JellytipEpisodeTile(null, 1, "A", null, played = false, progress = 0.4f, isNext = true, onClick = {}, onLongClick = {}, length = "42 min")
                JellytipEpisodeTile(null, 2, "B", null, played = true, progress = 0f, isNext = false, onClick = {}, onLongClick = {}, length = "1h 5m")
                JellytipEpisodeTile(null, 3, "C", null, played = false, progress = 0f, isNext = false, onClick = {}, onLongClick = {}, length = null)
            }
        }
        compose.onAllNodesWithText("42 min", useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodesWithText("1h 5m", useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodesWithTag("jellytip-episode-length", useUnmergedTree = true).assertCountEquals(2)
    }
}
