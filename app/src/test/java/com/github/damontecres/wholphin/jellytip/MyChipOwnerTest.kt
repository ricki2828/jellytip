package com.github.damontecres.wholphin.jellytip

import org.junit.Assert.assertTrue
import org.junit.Test

class MyChipOwnerTest {
    private val lb = JellytipLetterboxd(myRating = 4.5, liked = false, watchedDates = emptyList(), rewatch = false, url = null)

    @Test
    fun otherProfileSeesRicki() {
        val t = myChip(lb, withDate = false, owner = false)!!.text
        assertTrue(t, t.contains("Ricki") && !t.contains("You"))
    }

    @Test
    fun ownerSeesYou() {
        val t = myChip(lb, withDate = false, owner = true)!!.text
        assertTrue(t, t.contains("You") && !t.contains("Ricki"))
    }
}
