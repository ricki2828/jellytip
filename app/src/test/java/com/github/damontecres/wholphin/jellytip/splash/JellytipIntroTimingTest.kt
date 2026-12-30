package com.github.damontecres.wholphin.jellytip.splash

import com.github.damontecres.wholphin.jellytip.JellytipSession
import com.github.damontecres.wholphin.jellytip.cache.HomeImagePrefetcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class JellytipIntroTimingTest {
    @After
    fun tearDown() {
        JellytipSession.setIntroCovering(false)
    }

    @Test
    fun timeoutFiresOnlyWhenPlaybackNeverAdvanced() {
        assertTrue(
            shouldTimeoutIntroStart(
                firstFrameRendered = false,
                everReady = false,
                currentPositionMs = 0L,
                elapsedMs = 2_600L,
            ),
        )
        assertFalse(
            shouldTimeoutIntroStart(
                firstFrameRendered = false,
                everReady = false,
                currentPositionMs = 0L,
                elapsedMs = 2_500L,
            ),
        )
        // Regression for 30-Dec launch (pos=2656 ms at 2738 ms uptime): never cut an already-playing video
        assertFalse(
            shouldTimeoutIntroStart(
                firstFrameRendered = false,
                everReady = false,
                currentPositionMs = 2_656L,
                elapsedMs = 2_738L,
            ),
        )
        assertFalse(
            shouldTimeoutIntroStart(
                firstFrameRendered = true,
                everReady = false,
                currentPositionMs = 0L,
                elapsedMs = 3_000L,
            ),
        )
        assertFalse(
            shouldTimeoutIntroStart(
                firstFrameRendered = false,
                everReady = true,
                currentPositionMs = 0L,
                elapsedMs = 3_000L,
            ),
        )
    }

    @Test
    fun audioDriftMeasuresSignedOffsetFromCardTarget() {
        assertNull(introAudioDriftMs(firstFrameUptimeMs = 0L, soundStartUptimeMs = 5_300L))
        assertEquals(0L, introAudioDriftMs(firstFrameUptimeMs = 1_000L, soundStartUptimeMs = 6_300L))
        assertEquals(7L, introAudioDriftMs(firstFrameUptimeMs = 1_000L, soundStartUptimeMs = 6_307L))
        assertEquals(-4L, introAudioDriftMs(firstFrameUptimeMs = 1_000L, soundStartUptimeMs = 6_296L))
    }

    @Test
    fun coldStartRowWarmupCapsToFirstVisibleRows() {
        val thirtyRows = (0 until 30).toList()
        assertEquals(listOf(0, 1), HomeImagePrefetcher.coldStartRowOrder(thirtyRows))
        assertEquals(listOf(4), HomeImagePrefetcher.coldStartRowOrder(listOf(4)))
        assertEquals(emptyList<Int>(), HomeImagePrefetcher.coldStartRowOrder(thirtyRows, limit = 0))
    }

    @Test
    fun soundStopInvalidatesGenerationForQueuedStarts() {
        val gen0 = JellytipSound.generation()
        JellytipSound.stop()
        val gen1 = JellytipSound.generation()
        assertTrue(gen1 > gen0)
        assertFalse(JellytipSound.start(null, expectedGeneration = gen0))
    }

    @Test
    fun awaitIntroDoneResumesImmediatelyOnDismissAndBoundsTimeout() =
        runTest {
            JellytipSession.setIntroCovering(false)
            JellytipSession.awaitIntroDone()

            JellytipSession.setIntroCovering(true)
            val waiter = async { JellytipSession.awaitIntroDone(timeoutMs = 5_000L) }
            runCurrent()
            assertFalse(waiter.isCompleted)

            JellytipSession.setIntroCovering(false)
            runCurrent()
            assertTrue(waiter.isCompleted)
            waiter.await()

            // Bounded timeout fallback if overlay were ever orphaned
            JellytipSession.setIntroCovering(true)
            val timedWaiter = async { JellytipSession.awaitIntroDone(timeoutMs = 1_000L) }
            advanceTimeBy(1_001L)
            runCurrent()
            assertTrue(timedWaiter.isCompleted)
            timedWaiter.await()
        }
}
