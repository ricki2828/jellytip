package com.github.damontecres.wholphin.jellytip.loadfail

import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class JellytipLoadFailTest {
    @Test
    fun onlyA404IsNotFound() {
        assertEquals(JellytipLoadFail.Kind.NotFound, JellytipLoadFail.kindOf(404))
        for (s in listOf(401, 403, 429, 500, 503, null)) {
            assertEquals(JellytipLoadFail.Kind.Retryable, JellytipLoadFail.kindOf(s))
        }
    }

    @Test
    fun statusIsFoundInTheCauseChain() {
        assertEquals(503, JellytipLoadFail.statusOf(RuntimeException("x", InvalidStatusException(503, null))))
        assertNull(JellytipLoadFail.statusOf(IOException("offline")))
        assertNull(JellytipLoadFail.statusOf(null))
    }

    @Test
    fun copyIsPlainAndNeverRawText() {
        val k = JellytipLoadFail.Kind.Retryable
        assertEquals("Couldn't load this title", JellytipLoadFail.heading(k, "this title"))
        assertEquals("Couldn't load this page", JellytipLoadFail.heading(k))
        assertEquals("Not found", JellytipLoadFail.heading(JellytipLoadFail.Kind.NotFound))
        assertEquals("The server is busy.", JellytipLoadFail.message(k, 503))
        assertEquals("The server isn't answering.", JellytipLoadFail.message(k, null))
        assertEquals("Trying again in 5 s...", JellytipLoadFail.retryLine(k, 5))
        assertNull(JellytipLoadFail.retryLine(JellytipLoadFail.Kind.NotFound, 5))
    }

    @Test
    fun retryWaitFollowsTheSharedBackoff() {
        assertEquals(5, JellytipLoadFail.retryInSeconds(0))
        assertEquals(10, JellytipLoadFail.retryInSeconds(1))
        assertEquals(300, JellytipLoadFail.retryInSeconds(30))
    }

    @Test
    fun repeatedFailuresOfOneScreenCountUpAndResetWhenQuiet() {
        var t = 1_000_000L
        val a = JellytipLoadFail.Attempts { t }
        assertEquals(0, a.next("movie"))
        assertEquals(1, a.next("movie"))
        assertEquals(0, a.next("guide"))
        t += JellytipLoadFail.FORGET_MS + 1
        assertEquals(0, a.next("movie"))
        a.reset("movie")
        assertEquals(0, a.next("movie"))
    }

    @Test
    fun onlyOneTryAgainPerGap() {
        var t = 10_000L
        val g = JellytipLoadFail.Gate(1_500L) { t }
        assertEquals(true, g.allow())
        t += 200
        assertEquals(false, g.allow())
        t += 1_400
        assertEquals(true, g.allow())
    }

    @Test
    fun serverWordingOnlyForServerOrNetworkFailures() {
        assertEquals("The server is busy.", JellytipLoadFail.sentence(InvalidStatusException(503, null)))
        assertEquals("The server isn't answering.", JellytipLoadFail.sentence(IOException("offline")))
        assertEquals("The server isn't answering.", JellytipLoadFail.sentence(RuntimeException("x", IOException("t"))))
        assertEquals("Something went wrong.", JellytipLoadFail.sentence(IllegalStateException("bad state")))
        assertEquals("The server isn't answering.", JellytipLoadFail.sentence(null))
    }
}
