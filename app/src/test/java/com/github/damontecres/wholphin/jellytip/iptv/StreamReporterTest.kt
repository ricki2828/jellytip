package com.github.damontecres.wholphin.jellytip.iptv

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StreamReporterTest {
    private fun meter(
        samples: Int,
        user: String = "u1",
        id: String = "p1:7",
    ) = StreamMeter(id, true, false, user, 0L, 0L).also { m ->
        for (s in 1..samples * 5) m.look(StreamMeter.Look(s * 1000L, 0L, 0L, true, StreamMeter.State.PLAYING, 0), StreamMeter.Net())
    }

    @Test
    fun sendsEverythingInPieces() =
        runTest {
            val sizes = mutableListOf<Int>()
            val r = StreamReporter(this, { "u1" }) { _, b -> 200.also { sizes += b.size } }
            r.add(meter(100))
            r.send()
            advanceUntilIdle()
            assertEquals(listOf(40, 40, 20), sizes)
            assertEquals(0, r.waiting)
        }

    /** The stream ended while a request was on its way: the rest still goes. */
    @Test
    fun aRequestOnItsWayLosesNothing() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val ids = mutableListOf<String>()
            val r =
                StreamReporter(this, { "u1" }) { m, _ ->
                    ids += m.id
                    gate.await()
                    200
                }
            r.add(meter(1, id = "a").also { it.end(StreamMeter.Net()) })
            r.send()
            testScheduler.runCurrent()
            r.add(meter(1, id = "b"))
            r.send()
            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(listOf("a", "b"), ids)
        }

    @Test
    fun notReachedIsKept() =
        runTest {
            for (code in listOf(null, 401, 429, 500)) {
                var calls = 0
                val r = StreamReporter(this, { "u1" }) { _, _ -> code.also { calls++ } }
                r.add(meter(2))
                r.send()
                advanceUntilIdle()
                assertEquals(1, calls)
                assertEquals(2, r.waiting)
                assertFalse(r.off)
            }
        }

    @Test
    fun anotherPersonsSamplesAreNeverSent() =
        runTest {
            var user = "u1"
            val sent = mutableListOf<String>()
            val r = StreamReporter(this, { user }) { m, _ -> 200.also { sent += m.user } }
            r.add(meter(2, "u1"))
            user = "u2"
            r.add(meter(1, "u2"))
            r.send()
            advanceUntilIdle()
            assertEquals(listOf("u2"), sent)
            assertEquals(0, r.waiting)
        }

    @Test
    fun anOlderServerIsLeftAlone() =
        runTest {
            var calls = 0
            val r = StreamReporter(this, { "u1" }) { _, _ -> 404.also { calls++ } }
            r.add(meter(1))
            r.send()
            advanceUntilIdle()
            r.send()
            advanceUntilIdle()
            assertTrue(r.off)
            assertEquals(1, calls)
        }

    /** A fault here may never reach the player. */
    @Test
    fun anExceptionStaysInside() =
        runTest {
            val r = StreamReporter(this, { "u1" }) { _, _ -> throw IllegalStateException("x") }
            r.add(meter(1))
            r.send()
            advanceUntilIdle()
            assertEquals(1, r.waiting)
        }

    @Test
    fun oneRefusedSampleDoesNotBlockTheRest() =
        runTest {
            val r = StreamReporter(this, { "u1" }) { m, _ -> if (m.id == "bad") 400 else 200 }
            r.add(meter(1, id = "bad"))
            r.add(meter(1))
            r.send()
            advanceUntilIdle()
            assertEquals(0, r.waiting)
        }
}
