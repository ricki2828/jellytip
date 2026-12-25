package com.github.damontecres.wholphin.jellytip.channels

import com.github.damontecres.wholphin.jellytip.iptv.IptvTarget
import com.github.damontecres.wholphin.jellytip.iptv.NextEpisode
import com.github.damontecres.wholphin.jellytip.iptv.NextEpisodeLoader
import com.github.damontecres.wholphin.ui.nav.Destination
import org.jellyfin.sdk.model.api.BaseItemKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/** An episode ends on My Channels: the one that starts by itself is still the channel's, one the person picks is theirs. */
class ChannelNextTest {
    private val id = UUID.fromString("00000000-0000-0000-0000-0000000000b4")

    private fun up(source: NextEpisode.Source) =
        NextEpisodeLoader.UpNext(NextEpisode.Ep(source, if (source == NextEpisode.Source.IPTV) "p1:e:22" else id.toString(), 2, 2, "Slack Tide", resumeMs = 600_000L), "Tidewater", "p1:s:9", 600_000L)

    @Test
    fun `only what starts by itself stays on the channel`() {
        assertTrue(ChannelNext.stays(true, "auto"))
        listOf("card ok", "overlay", "skip credits", "skip next").forEach { assertFalse(it, ChannelNext.stays(true, it)) }
        assertFalse(ChannelNext.stays(false, "auto"))
    }

    @Test
    fun `an IPTV episode that follows by itself saves nothing and starts at the start`() {
        val t = IptvTarget.of(ChannelNext.iptv(up(NextEpisode.Source.IPTV), 600_000L, unsure = true, channel = true))
        assertTrue(t.onChannel)
        assertEquals(0L, t.resumeMs)
        assertFalse(t.placeUnsure)
        assertEquals("p1:e:22", t.episodeId)
        assertEquals("p1:s:9", t.seriesId)
    }

    @Test
    fun `an IPTV episode the person picks is theirs, at their place`() {
        val t = IptvTarget.of(ChannelNext.iptv(up(NextEpisode.Source.IPTV), 600_000L, unsure = true))
        assertFalse(t.onChannel)
        assertEquals(600_000L, t.resumeMs)
        assertTrue("an unknown place is not saved over", t.placeUnsure)
    }

    @Test
    fun `a library episode after an IPTV one follows the same rule`() {
        val lib = up(NextEpisode.Source.LIBRARY)
        assertEquals(Destination.Playback(id, 0L, channel = true), ChannelNext.library(id, lib, channel = true))
        assertEquals(Destination.Playback(id, 600_000L, placeOf = BaseItemKind.EPISODE), ChannelNext.library(id, lib, channel = false))
    }

    /** Both players must ask the rule: a next episode opened around it would be saved as the person's own. */
    @Test
    fun `both players use the rule`() {
        val dir = listOf("src/main/java", "app/src/main/java").map(::File).first { it.isDirectory }.resolve("com/github/damontecres/wholphin/jellytip/iptv")
        val page = dir.resolve("JellytipIptvPlayPage.kt").readText()
        val lib = dir.resolve("JellytipLibraryNextIptv.kt").readText()
        assertTrue(page.contains("ChannelNext.stays(target.onChannel, how)"))
        assertTrue(page.contains("ChannelNext.iptv(up, ms, unsure, channel)"))
        assertTrue(page.contains("ChannelNext.library(id, up, channel)"))
        assertTrue(lib.contains("ChannelNext.stays(jellytipOnChannel, how)"))
        assertTrue(lib.contains("ChannelNext.iptv(up, ms, unsure, channel)"))
        assertTrue("the countdown says it started by itself", page.contains("playNext(com.github.damontecres.wholphin.jellytip.channels.ChannelNext.BY_ITSELF)"))
        assertTrue(lib.contains("go(com.github.damontecres.wholphin.jellytip.channels.ChannelNext.BY_ITSELF)"))
        listOf(page, lib).forEach { assertFalse(it.contains("episodeId = up.ep.id")) }
    }
}
