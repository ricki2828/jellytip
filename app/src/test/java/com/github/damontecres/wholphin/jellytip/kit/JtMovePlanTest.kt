package com.github.damontecres.wholphin.jellytip.kit

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.coroutines.CoroutineContext

/**
 * The plans behind the kit's moves, and the Play moment's promise: the swap happens once and the sheet leaves. Nothing is
 * drawn; Robolectric is here only for the Android classes under Compose state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JtMovePlanTest {
    private val form = JtDipForm(clip = "M0 0", rest = 15.6f, dip = 8.4f, phase = 0f)

    private fun JtDipMove.isAt(
        t: Float,
        y: Float,
        x: Float = 0f,
    ) {
        assertEquals("y at $t", y, y(t), 0.01f)
        assertEquals("x at $t", x, x(t), 0.01f)
    }

    // --- the coat ---

    @Test
    fun focusBringsTheCoatUpToWhereItBelongs() {
        val off = requireNotNull(planSurge(form, on = false, reduced = false))
        off.isAt(0f, 25f)
        off.isAt(0.72f, 15f)
        off.isAt(1f, 15.6f)
        assertEquals(200, off.millis)
        assertFalse("off: in ink", off.dipped)

        val on = requireNotNull(planSurge(form, on = true, reduced = false))
        on.isAt(0f, 13.4f)
        on.isAt(0.72f, 7.8f)
        on.isAt(1f, 8.4f)
        assertTrue("on: in the accent", on.dipped)

        assertNull(planSurge(form, on = true, reduced = true))
    }

    @Test
    fun focusDuringAMoveGoesOnFromWhereTheWaveIs() {
        val up = requireNotNull(planSurge(form, on = false, reduced = false, y = 19f))
        up.isAt(0f, 19f)
        up.isAt(0.72f, 15f)
        // from above its line it comes down, so it passes the line downwards
        val down = requireNotNull(planSurge(form, on = false, reduced = false, y = 9f))
        down.isAt(0.72f, 16.2f)
        down.isAt(1f, 15.6f)
    }

    @Test
    fun aTickGoesUpAndComesBack() {
        val tick = planTick(form, on = false, reduced = false, y = 15.6f)
        tick.isAt(0f, 15.6f)
        tick.isAt(0.5f, 8.4f)
        tick.isAt(1f, 15.6f)
        assertEquals(400, tick.millis)
        assertTrue(tick.dipped)
        planTick(form, on = false, reduced = false, y = 10f).isAt(0f, 10f)

        val reduced = planTick(form, on = false, reduced = true, y = 15.6f)
        assertTrue(reduced.hold)
        assertFalse(reduced.waves)
        assertEquals(200, reduced.millis)
    }

    private fun turnOn(
        how: JtTurnOn,
        reduced: Boolean = false,
        y: Float = 15.6f,
        x: Float = 0f,
        length: Float = 5f,
    ) = requireNotNull(planDip(form, false, on = true, offAtOnce = false, reduced, y, x, how, length))

    @Test
    fun getItIsASlowerDip() {
        val get = turnOn(JtTurnOn.Get)
        assertEquals(340, get.millis)
        get.isAt(0.72f, 7.8f)
        get.isAt(1f, 8.4f)
        assertTrue(turnOn(JtTurnOn.Get, reduced = true).fade)
    }

    @Test
    fun listeningIsOneWholeWave() {
        val listen = turnOn(JtTurnOn.Listen)
        assertEquals(900, listen.millis)
        listen.isAt(0f, 15.6f)
        listen.isAt(0.28f, 8.4f, 1.4f)
        listen.isAt(0.54f, 8.4f, 2.7f)
        listen.isAt(0.8f, 8.4f, 4f)
        listen.isAt(1f, 8.4f, 5f)
        // the small drawing's wave is longer, and it too must go by whole
        turnOn(JtTurnOn.Listen, length = 7.2f).isAt(1f, 8.4f, 7.2f)
        val reduced = turnOn(JtTurnOn.Listen, reduced = true)
        assertTrue(reduced.fade)
        assertEquals(120, reduced.millis)
    }

    @Test
    fun stoppingInTheMiddleOfAWaveFinishesTheWave() {
        val off = requireNotNull(planDip(form, false, on = false, offAtOnce = false, reduced = false, y = 8.4f, x = 3f))
        off.isAt(0f, 8.4f, 3f)
        off.isAt(1f, 15.6f, 5f)
        requireNotNull(planSurge(form, on = true, reduced = false, y = 8.4f, x = 3f)).isAt(1f, 8.4f, 5f)
        planTick(form, on = false, reduced = false, y = 12f, x = 3f).isAt(1f, 15.6f, 5f)
        var last = 0f
        val again = turnOn(JtTurnOn.Listen, x = 4.5f)
        for (i in 0..100) {
            val x = again.x(i / 100f)
            assertTrue("never backwards", x >= last)
            last = x
        }
    }

    @Test
    fun everyMoveOfEveryIconEndsOnItsDrawing() {
        JtDipSpec.Forms.forEach { (name, f) ->
            val length = if (name.endsWith(".sm")) JtMoves.WAVE_LENGTH_SMALL else JtMoves.WAVE_LENGTH
            listOf(true, false).forEach { on ->
                listOf(0f, 2f).forEach { x ->
                    val moves =
                        JtTurnOn.entries.map { planDip(f, false, on, false, false, f.still(!on), x, it, length) } +
                            planDip(f, true, on, false, false, f.still(!on), x, JtTurnOn.Dip, length) +
                            planSurge(f, on, false, if (x == 0f) null else 12f, x, length) +
                            planTick(f, on, false, 12f, x, length)
                    moves.forEach { move ->
                        requireNotNull(move)
                        assertEquals(name, f.still(on), move.y(1f), 0.0001f)
                        assertEquals(name, 0f, move.x(1f) % length, 0.0001f)
                    }
                }
            }
        }
    }

    // --- the badge, the row fill, the spot drawing ---

    @Test
    fun theBadgeGoesDownAndComesBack() {
        listOf(0f to 0f, 0.4f to 6f, 0.8f to -1f, 1f to 0f).forEach { (t, y) -> assertEquals(y, badgeY(0f, t), 0.001f) }
        assertEquals("a second press starts from where it is", 4f, badgeY(4f, 0f), 0.001f)
        assertEquals(6f, badgeY(4f, 0.4f), 0.001f)
    }

    @Test
    fun theFillStartsSmallAndEndsExact() {
        assertEquals(Offset(0.97f, 0.9f), fillScale(0f))
        assertEquals(Offset(1f, 1f), fillScale(1f))
        val sizes = (0..180).map { fillScale(it / 180f) }
        assertEquals(1.01f, sizes.maxOf { it.x }, 0.001f)
        assertEquals(1.03f, sizes.maxOf { it.y }, 0.002f)
        // The prototype's timeline: largest about 30 ms in, not at 108
        assertTrue(sizes.indexOf(sizes.maxBy { it.y }) in 25..40)
    }

    @Test
    fun theSpotFadesInAndTheCoatRunsDownItOnce() {
        val spot = JtMoves.Spots.getValue("spot")
        assertEquals(0f, spotFrame(spot, 0f).alpha, 0.001f)
        assertEquals(0f, spotFrame(spot, 150f).alpha, 0.001f)
        assertEquals(1f, spotFrame(spot, 310f).alpha, 0.001f)
        assertEquals("waits above", 0f, requireNotNull(spotFrame(spot, 280f).y), 0.001f)
        assertEquals(46.02f, requireNotNull(spotFrame(spot, 670f).y), 0.01f)
        assertEquals(43.52f, requireNotNull(spotFrame(spot, 799.9f).y), 0.01f)
        assertNull("then the drawing's own coat", spotFrame(spot, 800f).y)
    }

    // --- the Play moment ---

    private val tv = Size(960f, 540f)
    private val button = Rect(Offset(60f, 400f), Size(24f, 24f))

    @Test
    fun theSheetCoversEverythingAndBothItsRestsAreOutside() {
        listOf(tv, Size(390f, 844f), Size(1920f, 1080f)).forEach { surface ->
            val s = JtPlayShape(surface, button, 96f)
            assertEquals("an eighth of its length", s.half * 2f / 8f, s.rise, 0.001f)
            assertTrue("starts below", s.coatUp(s.below, 0f) >= surface.height)
            // the lowest point of the top edge, and the highest of the bottom one
            val cover = s.coatUp(s.below, 1f)
            assertTrue(cover + 2f * s.rise <= 0.001f)
            assertTrue(cover + s.height - 2f * s.rise >= surface.height - 0.001f)
            assertEquals(cover, s.coatAway(0f), 0.001f)
            assertTrue("gone above", s.coatAway(1f) + s.height <= 0f)
        }
    }

    @Test
    fun theTriangleGrowsFromTheButtonToTheMiddle() {
        val s = JtPlayShape(tv, button, 96f)
        listOf(0f, 130f).forEach {
            assertEquals(button.center, s.markAt(it).centre)
            assertEquals(0.25f, s.markAt(it).scale, 0.001f)
        }
        assertEquals(Offset(480f, 270f), s.markAt(570f).centre)
        assertEquals(1f, s.markAt(570f).scale, 0.001f)
        assertEquals(1.06f, (130..570).maxOf { s.markAt(it.toFloat()).scale }, 0.003f)
    }

    private inner class Stage(
        cut: Boolean = false,
        layer: Boolean = true,
    ) {
        val frames = BroadcastFrameClock()
        var failed: Throwable? = null
        val scope =
            CoroutineScope(Dispatchers.Unconfined + SupervisorJob() + frames + CoroutineExceptionHandler { _, e -> failed = e })
        val moment = JtPlayMoment(scope, cut)
        var swaps = 0
        var now = 0L

        init {
            if (layer) {
                moment.surface = tv
                moment.markSize = 96f
            }
        }

        fun press() = moment.play(button) { swaps++ }

        /** Frames 10 ms apart. */
        fun run(
            ms: Int,
            each: () -> Unit = {},
        ) {
            repeat(ms / 10) {
                frames.sendFrame(now * 1_000_000)
                now += 10
                each()
            }
        }
    }

    @Test
    fun theSwapHappensOnceBehindFullCoverAndTheSheetLeaves() {
        val s = Stage()
        assertTrue(s.press())
        s.run(400) { assertEquals("not before cover", 0, s.swaps) }
        var swappedAt = 0L
        s.run(900) {
            if (s.swaps == 1 && swappedAt == 0L) {
                swappedAt = s.now
                val run = requireNotNull(s.moment.run)
                assertEquals("the sheet covers everything", run.shape.cover, run.coatY, 0.001f)
            }
        }
        assertTrue("at $swappedAt", swappedAt in 520L..550L)
        assertEquals(1, s.swaps)
        assertFalse(s.moment.running)
    }

    @Test
    fun theWholeMomentTakes1090Ms() {
        val s = Stage()
        s.press()
        s.run(1080)
        assertTrue(s.moment.running)
        s.run(60) // each of the three parts starts on a frame of its own
        assertFalse(s.moment.running)
    }

    @Test
    fun cancelledOnTheWayUpItSwapsAtOnce() {
        val s = Stage()
        s.press()
        s.run(200)
        s.moment.cancel()
        assertEquals(1, s.swaps)
        assertFalse(s.moment.running)
        s.run(1500)
        assertEquals(1, s.swaps)
        s.moment.cancel()
        assertEquals(1, s.swaps)
    }

    /** Compose's own dispatcher never resumes a coroutine inside the call that cancels it; the swap must not wait for that. */
    @Test
    fun cancelSwapsBeforeItReturnsWhateverTheDispatcher() {
        val later = ArrayDeque<Runnable>()
        val queue =
            object : CoroutineDispatcher() {
                override fun dispatch(
                    context: CoroutineContext,
                    block: Runnable,
                ) {
                    later.addLast(block)
                }
            }
        val frames = BroadcastFrameClock()
        val moment = JtPlayMoment(CoroutineScope(queue + SupervisorJob() + frames), cut = false)
        moment.surface = tv
        moment.markSize = 96f
        var swaps = 0
        moment.play(button) { swaps++ }
        repeat(20) { i ->
            while (later.isNotEmpty()) later.removeFirst().run()
            frames.sendFrame(i * 10_000_000L)
        }
        moment.cancel()
        assertEquals(1, swaps)
        assertFalse(moment.running)
        while (later.isNotEmpty()) later.removeFirst().run()
        assertEquals(1, swaps)
    }

    @Test
    fun aSurfaceThatChangesSizeOnTheWayUpIsCoveredAtTheSwap() {
        val s = Stage()
        s.press()
        s.run(300)
        val wide = Size(1200f, 600f)
        s.moment.surface = wide
        var seen = false
        s.run(1000) {
            val run = s.moment.run
            if (s.swaps == 1 && !seen && run != null) {
                seen = true
                assertEquals(wide, run.shape.surface)
                assertEquals(JtPlayShape(wide, null, 96f).cover, run.coatY, 0.001f)
                assertEquals(Offset(600f, 300f), run.mark.centre)
            }
        }
        assertTrue(seen)
        assertEquals(1, s.swaps)
        assertFalse(s.moment.running)
    }

    @Test
    fun aStalledFrameClockNeverSwapsHalfWay() {
        val s = Stage()
        s.press()
        s.run(200)
        assertEquals("no frames, no swap", 0, s.swaps)
        s.now += 5000
        s.run(20) {
            val run = requireNotNull(s.moment.run)
            if (s.swaps == 1) assertEquals(run.shape.cover, run.coatY, 0.001f)
        }
        assertEquals(1, s.swaps)
        s.run(1500)
        assertFalse(s.moment.running)
    }

    @Test
    fun cancelledOnTheWayOutItDoesNotSwapAgain() {
        val s = Stage()
        s.press()
        s.run(800)
        assertEquals(1, s.swaps)
        s.moment.cancel()
        assertFalse(s.moment.running)
        s.run(500)
        assertEquals(1, s.swaps)
    }

    @Test
    fun aScreenThatGoesAwayStillGetsItsSwap() {
        val during = Stage()
        during.press()
        during.run(200)
        during.scope.cancel()
        assertEquals(1, during.swaps)
        assertFalse(during.moment.running)

        val before = Stage()
        before.scope.cancel()
        before.press()
        assertEquals(1, before.swaps)
        assertFalse(before.moment.running)
    }

    @Test
    fun aSecondPressOnTheWayUpIsRefusedAndNothingQueues() {
        val s = Stage()
        s.press()
        s.run(200)
        assertFalse(s.press())
        s.run(3000)
        assertEquals(1, s.swaps)
        assertFalse(s.moment.running)
    }

    @Test
    fun aPressWhileTheSheetLeavesTakesOverFromWhereItIs() {
        val s = Stage()
        s.press()
        s.run(850)
        val y = requireNotNull(s.moment.run).coatY
        assertTrue("part way out", y < -100f)
        assertTrue(s.press())
        assertEquals(y, requireNotNull(s.moment.run).coatY, 0.001f)
        assertEquals("the second swap waits for cover again", 1, s.swaps)
        s.run(3000)
        assertEquals(2, s.swaps)
        assertFalse(s.moment.running)
    }

    @Test
    fun plainCutReducedMotionAndNoLayerAllSwapAtOnce() {
        listOf(Stage(cut = true), Stage(layer = false)).forEach { s ->
            assertTrue(s.press())
            assertEquals(1, s.swaps)
            assertFalse(s.moment.running)
        }
    }

    @Test
    fun aSwapThatThrowsStillLetsTheSheetGo() {
        val s = Stage()
        var calls = 0
        s.moment.play(button) {
            calls++
            error("no player")
        }
        s.run(1500)
        assertEquals(1, calls)
        assertEquals("no player", s.failed?.message)
        assertFalse(s.moment.running)
    }

    @Test
    fun theTriangleTurnsCreamOnlyOnceTheSheetIsBehindIt() {
        val s = Stage()
        s.press()
        var turned = false
        s.run(520) {
            val run = requireNotNull(s.moment.run)
            val top = run.mark.centre.y - 48f * run.mark.scale
            if (!run.markInk) {
                turned = true
                assertTrue(run.coatY + 2f * run.shape.rise < top)
            } else {
                assertFalse("never back to ink", turned)
            }
        }
        assertTrue(turned)
    }
}
