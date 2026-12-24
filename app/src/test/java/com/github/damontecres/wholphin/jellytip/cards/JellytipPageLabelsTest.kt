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
        tech: List<String> = emptyList(),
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
        tech = tech,
    )

    private fun lines(vararg c: IptvVodItem) = JellytipPageLabels.copyLines(c.toList())

    @Test
    fun whatStays() {
        val stays =
            mapOf(
                "4k" to "4K", "UHD" to "4K", "2160p" to "4K", "1080P" to "1080p", "fhd" to "1080p", "720p" to "720p", "hd" to "720p", "sd" to "SD",
                "hdr" to "HDR", "HDR10" to "HDR", "HDR10+" to "HDR10+", "DV" to "Dolby Vision", "Dolby Vision" to "Dolby Vision",
                "imax" to "IMAX", "3d" to "3D", "3D" to "3D", "ATMOS" to "Dolby Atmos", "Dolby Atmos" to "Dolby Atmos",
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
        fun sizes(vararg wh: Pair<Int?, Int?>) = wh.map { (w, h) -> JellytipPageLabels.size(w, h) }
        assertEquals(listOf("4K", "1080p", "720p", "SD"), sizes(3840 to 2160, 1920 to 1080, 1280 to 720, 720 to 576))
        // Cropped films by width, 4:3 pictures by height
        assertEquals(listOf("4K", "1080p", "720p"), sizes(3840 to 1600, 1920 to 800, 1280 to 536))
        assertEquals(listOf("4K", "1080p", "720p"), sizes(2880 to 2160, 1440 to 1080, 960 to 720))
        assertEquals(listOf(null, "1080p"), sizes(null to null, null to 1080))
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
    fun everyKeptPictureWordIsShown() {
        assertEquals(listOf("4K  \u00B7  HDR", "4K"), lines(copy("a", listOf("4k", "hdr")), copy("b", listOf("4k"))))
        assertEquals(listOf("4K  \u00B7  Dolby Vision", "4K"), lines(copy("a", listOf("4k"), tech = listOf("DV")), copy("b", listOf("4k"))))
        assertEquals(listOf("4K  \u00B7  Dolby Atmos", "4K"), lines(copy("a", listOf("4k"), tech = listOf("ATMOS")), copy("b", listOf("4k"))))
        assertEquals(listOf("4K  \u00B7  3D", "3D"), lines(copy("a", listOf("3d", "4k")), copy("b", listOf("3d"))))
        assertEquals(listOf("1080p  \u00B7  HDR10+  \u00B7  IMAX"), lines(copy("a", listOf("1080p"), tech = listOf("IMAX", "HDR10+", "HDR"))))
        assertEquals("one size, the best", listOf("4K"), lines(copy("a", listOf("fhd", "4k"))))
    }

    @Test
    fun soundInTechTellsCopiesApart() {
        val plain = copy("b", listOf("4k"))
        assertEquals(listOf("4K  \u00B7  DTS:X", "4K"), lines(copy("a", listOf("4k"), tech = listOf("DTSX")), plain))
        assertEquals(
            listOf("4K  \u00B7  DTS:X", "4K  \u00B7  TrueHD"),
            lines(copy("a", listOf("4k"), tech = listOf("4K", "DTSX")), copy("b", listOf("4k"), tech = listOf("4K", "TRUEHD"))),
        )
        assertEquals("alone, no sound format", listOf("4K"), lines(copy("a", listOf("4k"), tech = listOf("DTSX"))))
        assertEquals(listOf("Dolby Vision  \u00B7  HDR", "Dolby Vision"), lines(copy("a", listOf("hdr"), tech = listOf("DV")), copy("b", emptyList(), tech = listOf("DV"))))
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
