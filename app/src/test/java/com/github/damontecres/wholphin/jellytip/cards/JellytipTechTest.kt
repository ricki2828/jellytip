package com.github.damontecres.wholphin.jellytip.cards

import org.junit.Assert.assertEquals
import org.junit.Test

class JellytipTechTest {
    private fun tags(vararg raw: String) = raw.flatMap(JellytipTech::normalize).toSet()

    @Test
    fun tileShowsBestVideoAndAudioOnly() {
        assertEquals(listOf("4K DV", "ATMOS"), JellytipTech.tileBadges(tags("uhd", "dovi", "hdr", "atmos", "lossless", "imax")))
        assertEquals(listOf("4K HDR"), JellytipTech.tileBadges(tags("4k-hdr")))
        assertEquals(listOf("HDR", "DTS:X"), JellytipTech.tileBadges(tags("hdr", "dtsx")))
        assertEquals(emptyList<String>(), JellytipTech.tileBadges(tags("lossless")))
    }

    @Test
    fun contractValues() {
        val all = tags("4K", "DV", "HDR10+", "HDR", "ATMOS", "DTSX", "TRUEHD", "DTSHDMA")
        assertEquals(listOf("4K DV", "ATMOS"), JellytipTech.tileBadges(all))
        assertEquals(listOf("4K HDR10+"), JellytipTech.tileBadges(tags("4K", "HDR10+", "TRUEHD")))
        assertEquals(listOf("HDR"), JellytipTech.tileBadges(tags("HDR", "DTSHDMA")))
        assertEquals(listOf("4K", "Dolby Vision", "HDR10+", "Dolby Atmos"), JellytipTech.fullNames(all))
        assertEquals(listOf("4K", "HDR"), JellytipTech.fullNames(tags("4K", "HDR", "TRUEHD")))
        assertEquals(emptyList<String>(), JellytipTech.fullNames(tags("DTSHDMA")))
    }

    @Test
    fun displayNamesAreAccepted() {
        assertEquals(tags("uhd", "dovi", "atmos"), tags("4K", "Dolby Vision", "Dolby Atmos"))
        assertEquals(emptySet<String>(), tags("stereo", ""))
    }

    @Test
    fun detailsNamePictureFormatsAndAtmosOnly() {
        assertEquals(listOf("4K", "Dolby Vision", "Dolby Atmos"), JellytipTech.fullNames(tags("uhd", "dovi", "hdr", "atmos", "lossless")))
        assertEquals(listOf("HDR"), JellytipTech.fullNames(tags("hdr", "lossless", "dtsx", "truehd", "dtshdma")))
        assertEquals(listOf("HDR10+", "IMAX"), JellytipTech.fullNames(tags("hdr10+", "imax")))
        assertEquals(listOf("4K", "3D", "HDR"), JellytipTech.fullNames(tags("3D", "4K", "HDR")))
        assertEquals("tiles do not say 3D", listOf("4K"), JellytipTech.tileBadges(tags("4K", "3D")))
    }
}
