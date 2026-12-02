package com.github.damontecres.wholphin.jellytip.setup

import org.junit.Assert.assertEquals
import org.junit.Test

class JellytipProfileNamesTest {
    @Test
    fun emailBecomesTheCapitalisedLocalPart() {
        assertEquals("Sam", JellytipProfileNames.display("sam@example.com"))
        assertEquals("Sam.lee", JellytipProfileNames.display("sam.lee@example.com"))
    }

    @Test
    fun plainNamesAreKeptAsTyped() {
        assertEquals("Ricki", JellytipProfileNames.display("Ricki"))
        assertEquals("nadine", JellytipProfileNames.display("nadine"))
    }

    @Test
    fun blankOrEmptyLocalPartIsAQuestionMark() {
        assertEquals("?", JellytipProfileNames.display(null))
        assertEquals("?", JellytipProfileNames.display("  "))
        assertEquals("?", JellytipProfileNames.display("@example.com"))
        assertEquals("?", JellytipProfileNames.initial(null))
    }

    @Test
    fun initialComesFromTheDisplayName() {
        assertEquals("S", JellytipProfileNames.initial("sam@example.com"))
        assertEquals("N", JellytipProfileNames.initial("nadine"))
    }

    @Test
    fun focusStartsOnTheCurrentUser() {
        assertEquals(2, JellytipProfileNames.initialIndex(listOf("a", "b", "c"), "c"))
        assertEquals(0, JellytipProfileNames.initialIndex(listOf("a", "b"), "zzz"))
        assertEquals(0, JellytipProfileNames.initialIndex(listOf("a", "b"), null))
        assertEquals(0, JellytipProfileNames.initialIndex(emptyList(), "a"))
    }
}
