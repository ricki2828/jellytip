package com.github.damontecres.wholphin.jellytip.cards

import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which labels a film page shows: picture size, HDR kinds, IMAX, Atmos and language notes; never codecs or other sound. */
class JellytipPageLabelsTest {
    private fun copy(
        id: String,
        quality: List<String> = listOf("1080p"),
        audio: String? = null,
        provider: String? = "Provider One",
        langUnknown: Boolean = false,
    ) = IptvVodItem(
        id = id,
        kind = "movie",
        tmdbId = 1,
        title = "Night Harbour",
        year = 1981,
        quality = quality,
        poster = null,
        backdrop = null,
        overview = "",
        rating = null,
        providerName = provider,
        progress = null,
        audio = audio,
        langUnknown = langUnknown,
    )

    private fun lines(vararg c: IptvVodItem) = JellytipPageLabels.copyLines(c.toList())

    @Test
    fun whatStays() {
        val stays =
            mapOf(
                "4k" to "4K", "UHD" to "4K", "2160p" to "4K", "1080P" to "1080p", "fhd" to "1080p", "720p" to "720p", "hd" to "720p", "sd" to "SD",
                "hdr" to "HDR", "HDR10" to "HDR", "HDR10+" to "HDR10+", "DV" to "Dolby Vision", "Dolby Vision" to "Dolby Vision",
                "imax" to "IMAX", "ATMOS" to "Dolby Atmos", "Dolby Atmos" to "Dolby Atmos",
            )
        stays.forEach { (raw, word) -> assertEquals(raw, word, JellytipPageLabels.word(raw)) }
    }

    @Test
    fun whatGoes() {
        listOf("HEVC", "h265", "x265", "H.264", "avc", "AV1", "VC1", "mpeg2video", "EAC3 5.1", "5.1", "7.1", "AAC", "TrueHD", "DTS", "DTS:X", "DTS-HD MA", "FLAC", "Library", "IPTV", "")
            .forEach { assertNull(it, JellytipPageLabels.word(it)) }
    }

    @Test
    fun pictureSizes() {
        assertEquals(listOf("4K", "1080p", "720p", "SD"), listOf(2160, 1080, 720, 576).map(JellytipPageLabels::size))
    }

    @Test
    fun copyLinesWithoutTechnicalWords() {
        assertEquals(
            listOf("4K  \u00B7  Dolby Atmos", "1080p", "1080p  \u00B7  Language unknown", ""),
            lines(
                copy("a", listOf("4k"), audio = "atmos"),
                copy("b", audio = "5.1"),
                copy("c", audio = "5.1", provider = "Provider Two", langUnknown = true),
                copy("d", listOf("hevc"), provider = "Provider Three"),
            ),
        )
    }

    @Test
    fun copiesThatWouldLookAlikeKeepWhatTellsThemApart() {
        assertEquals(listOf("1080p  \u00B7  5.1", "1080p"), lines(copy("a", audio = "5.1"), copy("b")))
        assertEquals(listOf("1080p  \u00B7  HEVC", "1080p"), lines(copy("a", listOf("1080p", "hevc")), copy("b")))
        // The provider already tells these apart
        assertEquals(listOf("1080p", "1080p"), lines(copy("a", audio = "5.1"), copy("b", provider = "Provider Two")))
        // Nothing technical differs: nothing to add
        assertEquals(listOf("1080p", "1080p"), lines(copy("a", audio = "5.1"), copy("b", audio = "5.1")))
    }
}
