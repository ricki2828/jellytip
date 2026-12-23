package com.github.damontecres.wholphin.jellytip.discover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The server's refusals (companion request.py), as a person reads them. */
class RequestWordsTest {
    @Test
    fun plainWords() {
        fun w(
            reason: String,
            code: Int = 200,
        ) = RequestWords.refusal(code, reason)
        assertEquals("You've added 5 titles today, which is the most for one person. Try again tomorrow.", w("you have used your 5 requests for today"))
        assertEquals(
            "15 titles have been added today, which is the most for everyone together. Try again tomorrow.",
            w("daily request limit reached (15 a day across everyone), try tomorrow"),
        )
        assertEquals(
            "There isn't enough space for this. It needs about 12 GB, and 30 GB must stay free.",
            w("\u224812 GB would leave 25 GB free after downloads in progress (minimum 30 GB)"),
        )
        assertEquals("The server can't check how much space is left. Try again later.", w("could not read free space"))
        assertEquals("Already in the library or on its way.", w("already requested or in the library"))
        assertEquals("This profile can't add titles.", w("not available on this profile", 403))
        assertEquals("You're signed out. Sign in again to add titles.", w("HTTP 401", 401))
        assertEquals("Can't reach the server. Check your connection and try again.", w("Could not reach the server", 0))
        assertEquals("The server couldn't add it. Try again later.", w("HTTP 502", 502))
        assertEquals("Something new.", w("something new"))
        assertTrue(w("").isNotEmpty())
    }
}
