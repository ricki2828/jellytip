package com.github.damontecres.wholphin.jellytip.details

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JellytipDetailsRestoreTest {
    @Test
    fun firstOpenHasNothingToRestore() {
        assertNull(JellytipDetailsRestore.target(null, listOf("people", "similar")))
    }

    @Test
    fun backReturnsToTheSectionLeft() {
        assertEquals("similar", JellytipDetailsRestore.target("similar", listOf("people", "similar")))
    }

    @Test
    fun aSectionThatIsGoneMeansPlay() {
        assertNull(JellytipDetailsRestore.target("extras", listOf("people", "similar")))
    }
}
