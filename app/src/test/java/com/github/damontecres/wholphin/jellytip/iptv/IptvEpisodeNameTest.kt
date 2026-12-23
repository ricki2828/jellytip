package com.github.damontecres.wholphin.jellytip.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Invented titles only (public repo). */
class IptvEpisodeNameTest {
    private val show = "Harbour Watch"

    private fun name(
        title: String?,
        number: Int? = 3,
        vararg shows: String? = arrayOf(show),
    ) = IptvEpisodeName.name(title, number, *shows)

    @Test
    fun onlyTheShowAndTheCodeIsNoName() {
        listOf(
            "Harbour Watch (2026) - S01E03",
            "Harbour Watch - S01E03",
            "Harbour Watch S01E03",
            "Harbour Watch (2026) S01 E03",
            "HARBOUR WATCH [2026] – s1e3",
            "Harbour.Watch.S01E03",
            "Harbour Watch - 1x03",
            "Harbour Watch - Episode 3",
            "Harbour Watch Episode 3",
            "Harbour Watch (2026) - S01E03 - Episode 3",
            "Harbour Watch (2026)",
            "Harbour Watch",
            "S01E03",
            "Episode 3",
            "Ep. 3",
            "  ",
        ).forEach { assertNull(it, name(it)) }
        assertNull(name(null))
    }

    @Test
    fun theRealTitleIsKept() {
        listOf(
            "Harbour Watch - S01E03 - The Long Tide",
            "Harbour Watch (2026) - S01E03 - The Long Tide",
            "Harbour Watch S01E03 The Long Tide",
            "Harbour Watch (2026) The Long Tide",
            "Harbour Watch - The Long Tide",
            "harbour watch | S01E03 | The Long Tide",
            "S01E03 - The Long Tide",
            "S01E03 - Harbour Watch - The Long Tide",
            "S01E03E04 The Long Tide",
            "Episode 3 - The Long Tide",
            "Episode 3: The Long Tide",
            "The Long Tide",
            " The Long Tide ",
        ).forEach { assertEquals(it, "The Long Tide", name(it)) }
    }

    /** A title that contains, or begins with, the show's name is a real title. */
    @Test
    fun realTitlesAreNotTouched() {
        listOf(
            "The Harbour Watch Murders",
            "Harbour Watch Murders",
            "Harbour Watchers",
            "Harbour Watch: Origins",
            "Last of the Harbour Watch",
            "4x4 Adventures",
            "2026",
            "Episode 12",
            "The Crossing - Episode 3",
            "24 Hours",
            "...And Goodnight",
        ).forEach { assertEquals(it, it, name(it)) }
        assertEquals("...And Goodnight", name("Harbour Watch - S01E03 - ...And Goodnight"))
        assertEquals("Harbour Watch Murders", name("Harbour Watch - S01E03 - Harbour Watch Murders"))
    }

    @Test
    fun caseAccentsPunctuationAndYearDoNotMatter() {
        assertNull(name("Salt and Smoke - S01E03", 3, "Salt & Smoke"))
        assertNull(name("Cafe Noir's End (2026) - S01E03", 3, "Café Noir’s End"))
        assertNull(name("Who Was There? - S01E03", 3, "Who Was There?"))
        assertNull(name("Night-Shift - S01E03", 3, "Nightshift"))
        assertEquals("The show itself carries the year", "Low Light", name("Harbour Watch - S01E03 - Low Light", 3, "Harbour Watch (2026)"))
        assertEquals("a number as the show's name", "Low Light", name("88 - S01E03 - Low Light", 3, "88"))
        assertEquals("88 Days", name("88 Days", 3, "88"))
    }

    @Test
    fun eitherOfTheShowsNamesWillDo() {
        assertEquals("Low Light", name("Harbour Watch UK - S01E03 - Low Light", 3, "Harbour Watch", "Harbour Watch UK"))
        assertEquals("no show name known: the code still goes", "Low Light", name("S01E03 - Low Light", 3, null, ""))
        assertNull("another name for the show before a bare code", name("Hafenwache - S01E03"))
    }

    @Test
    fun theTileSaysTheNumberOnce() {
        assertEquals("Episode 3", IptvEpisodeName.line("Harbour Watch (2026) - S01E03", 3, show))
        assertEquals("Episode 3", IptvEpisodeName.line("Episode 3", 3, show))
        assertEquals("E3 · The Long Tide", IptvEpisodeName.line("Harbour Watch (2026) - S01E03 - The Long Tide", 3, show))
        assertEquals("E3 · The Long Tide", IptvEpisodeName.line("The Long Tide", 3, show))
    }

    /** The player's own line keeps its rule: this change is for the tiles only. */
    @Test
    fun thePlayersLineIsUnchanged() {
        assertEquals("S1 E3", IptvTitleBlock.episodeLine(1, 3, "Harbour Watch (2026) - S01E03", show))
        assertEquals("S1 E3 · Harbour Watch - S01E03 - The Long Tide", IptvTitleBlock.episodeLine(1, 3, "Harbour Watch - S01E03 - The Long Tide", show))
        assertEquals("S1 E3", IptvTitleBlock.episodeLine(1, 3, "The Crossing - Episode 3", show))
        assertEquals("S1 E3", IptvTitleBlock.episodeLine(1, 3, "Episode 12", show))
        assertEquals("S1 E3", IptvTitleBlock.episodeLine(1, 3, "Ride - 4x4", show))
    }
}
