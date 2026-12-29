package com.github.damontecres.wholphin.jellytip.iptv

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class StreamMeterTest {
    private val net = StreamMeter.Net("wifi", -61, 433, 5180, 4)

    private fun look(
        s: Int,
        bytes: Long,
        reserveMs: Long = 20_000,
        loading: Boolean = true,
        state: StreamMeter.State = StreamMeter.State.PLAYING,
        dropped: Int = 0,
    ) = StreamMeter.Look(s * 1000L, bytes, reserveMs, loading, state, dropped)

    private fun meter() = StreamMeter("p1:e:5", false, true, "u1", 0L, 1_000L)

    @Test
    fun steady() {
        val m = meter()
        for (s in 1..4) assertFalse(m.look(look(s, 1_000L + s * 1_250_000L), net))
        assertTrue(m.look(look(5, 1_000L + 5 * 1_250_000L), net))
        val x = m.pending().single()
        assertEquals(10_000, x.kbps)
        assertEquals(5.0, x.loadingS, 0.0)
        assertEquals(0.0, x.emptyS, 0.0)
        assertEquals(0.0, x.waitS, 0.0)
        assertEquals(net, x.net)
    }

    /** Freeze: the player asks, nothing comes, the reserve runs out. */
    @Test
    fun starved() {
        val m = meter()
        for (s in 1..5) {
            m.look(look(s, 1_000L, reserveMs = (3 - s).coerceAtLeast(0) * 1000L, state = if (s >= 3) StreamMeter.State.WAITING else StreamMeter.State.PLAYING), net)
        }
        val x = m.pending().single()
        assertEquals(0, x.kbps)
        assertEquals(5.0, x.emptyS, 0.0)
        assertEquals(3.0, x.waitS, 0.0)
        assertEquals(0.0, x.reserveMinS, 0.0)
    }

    /** A full reserve stops asking: no speed, and that is no fault. */
    @Test
    fun fullReserveIsNotEmpty() {
        val m = meter()
        for (s in 1..5) m.look(look(s, 1_000L, reserveMs = 50_000, loading = false), net)
        val x = m.pending().single()
        assertEquals(0.0, x.emptyS, 0.0)
        assertEquals(0.0, x.loadingS, 0.0)
    }

    @Test
    fun droppedFramesAcrossANewDecoder() {
        val m = meter()
        listOf(10, 12, 2, 3, 3).forEachIndexed { i, d -> m.look(look(i + 1, 1L, dropped = d), net) }
        assertEquals(2 + 2 + 1, m.pending().single().dropped) // (the 10 were there before the first look)
    }

    @Test
    fun opensGoToTheirOwnSample() {
        val m = meter()
        m.opened(300)
        m.opened(16_000)
        for (s in 1..10) m.look(look(s, 1L), net)
        val (a, b) = m.pending()
        assertEquals(2, a.opens)
        assertEquals(16_000, a.openMs)
        assertEquals(0, b.opens)
        assertNull(b.openMs)
    }

    /** Not delivered = kept, oldest first, at most ten minutes. */
    @Test
    fun keepsUntilDelivered() {
        val m = meter()
        for (s in 1..(5 * 130)) m.look(look(s, 1L), net)
        assertEquals(StreamMeter.KEEP, m.size)
        val first = m.pending()
        assertEquals(StreamMeter.BATCH, first.size)
        assertEquals(first, m.pending())
        m.delivered(first)
        assertEquals(StreamMeter.KEEP - StreamMeter.BATCH, m.size)
        assertTrue(m.pending().first().atMs > first.last().atMs)
    }

    @Test
    fun bodyHasAgesAndLeavesOutWhatIsUnknown() {
        val m = StreamMeter("p1:7", true, true, "u1", 0L, 0L)
        for (s in 1..5) m.look(look(s, 0L), StreamMeter.Net())
        val o = JSONObject(m.body(m.pending(), 12_000L))
        assertEquals("p1:7", o.getString("id"))
        assertTrue(o.getBoolean("live") && o.getBoolean("direct"))
        val x = o.getJSONArray("samples").getJSONObject(0)
        assertEquals(7.0, x.getDouble("ago"), 0.0)
        assertFalse(x.has("rssi") || x.has("openMs") || x.has("router"))
    }

    /** A new decoder that dropped more than the old one had: all of its frames count. */
    @Test
    fun newDecoderWithAHigherCount() {
        val m = meter()
        listOf(2 to 1, 2 to 1, 5 to 2, 5 to 2, 5 to 2).forEachIndexed { i, (n, dec) -> m.look(look(i + 1, 1L, dropped = n).copy(decoder = dec), net) }
        assertEquals(5, m.pending().single().dropped)
    }

    /** Opened again after 3 s of nothing: those 3 s are kept, not thrown away. */
    @Test
    fun theLastSecondsCount() {
        val m = meter()
        for (s in 1..3) m.look(look(s, 1_000L, reserveMs = 0, state = StreamMeter.State.WAITING), net)
        m.end(net)
        m.end(net)
        val x = m.pending().single()
        assertEquals(3.0, x.secs, 0.0)
        assertEquals(3.0, x.waitS, 0.0)
        assertTrue(m.ended)
    }

    /** An hour on pause makes no samples and does not spoil the next one. */
    @Test
    fun pause() {
        val m = meter()
        for (s in 1..2) m.look(look(s, 1_000L), net)
        for (s in 3..3600) m.skipTo(s * 1000L, 1_000L, net)
        for (s in 3601..3605) m.look(look(s, 1_000L + (s - 3600) * 125_000L), net)
        val (a, b) = m.pending()
        assertEquals(2, m.size)
        assertEquals(2.0, a.secs, 0.0)
        assertEquals(5.0, b.secs, 0.0)
        assertEquals(1_000, b.kbps)
        assertEquals(0.0, b.pauseS, 0.0)
    }

    /** Half a second before a pause belongs to no sample, so nothing of it may turn up in the next one. */
    @Test
    fun aPauseTakesNothingAlong() {
        val m = meter()
        m.opened(9_000)
        m.look(StreamMeter.Look(500, 1_000L, 0, true, StreamMeter.State.WAITING, 0), net)
        m.skipTo(60_000, 1_000L, net)
        for (s in 61..65) m.look(look(s, 1_000L, loading = false), net)
        val x = m.pending().single()
        assertEquals(0.0, x.waitS, 0.0)
        assertEquals(0.0, x.emptyS, 0.0)
        assertEquals(20.0, x.reserveMinS, 0.0)
        assertNull(x.openMs)
    }

    /** The server's test reads this same text (jellytip-api tests/t_tvsamples.py). Change both or neither. */
    @Test
    fun theBodyTheServerReads() {
        val m = StreamMeter("p1:e:5", false, true, "u1", 0L, 0L)
        m.opened(300)
        for (s in 1..5) m.look(look(s, s * 1_000_000L), net)
        val shared = """{"id":"p1:e:5","live":false,"direct":true,"samples":[{"ago":7,"secs":5,"kbps":8000,"reserve":20,"reserveMin":20,"loading":5,"empty":0,"wait":0,"pause":0,"dropped":0,"opens":1,"openMs":300,"net":"wifi","rssi":-61,"link":433,"mhz":5180,"router":4}]}"""
        val sent = JSONObject(m.body(m.pending(), 12_000L))
        val want = JSONObject(shared)
        assertEquals(want.keys().asSequence().toSet(), sent.keys().asSequence().toSet())
        val a = sent.getJSONArray("samples").getJSONObject(0)
        val b = want.getJSONArray("samples").getJSONObject(0)
        assertEquals(b.keys().asSequence().toSet(), a.keys().asSequence().toSet())
        for (k in b.keys()) assertEquals(k, b.get(k).toString().removeSuffix(".0"), a.get(k).toString().removeSuffix(".0"))
    }
}
