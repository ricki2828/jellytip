package com.jellytip.phone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PlayLogTest {

    private final Object decoder = new Object();

    private static long[] counters(long rendered, long queued, long dropped) {
        return new long[] { rendered, queued, dropped, 0, 0, 0, 0 };
    }

    @Test
    public void windowReportsChangesSinceTheLastOne() {
        PlayLog log = new PlayLog(0);
        log.window(10_000, 0, decoder, counters(400, 500, 90), 3, 1_250_000, 10_000);
        assertTrue(log.drain().contains("i win=10000 newDecoder rendered=400 queued=500 dropped=90"));
        log.window(20_000, 0, decoder, counters(900, 1_000, 95), 3, 2_500_000, 20_000);
        String s = log.drain();
        assertTrue(s, s.contains("rendered=500 queued=500 dropped=5"));
        assertTrue(s, s.contains("qRatio=1.00"));
        assertTrue(s, s.contains("rxKbps=1000"));
    }

    @Test
    public void aNewDecoderCountsFromNothingEvenWhenItsCountsAreHigher() {
        PlayLog log = new PlayLog(0);
        log.window(10_000, 0, decoder, counters(40, 50, 40), 0, 0, 0);
        log.drain();
        log.window(20_000, 0, new Object(), counters(400, 500, 1), 0, 0, 0);
        String s = log.drain();
        assertTrue(s, s.contains("newDecoder rendered=400 queued=500 dropped=1"));
    }

    @Test
    public void aDecoderGoingAwayReportsItsTail() {
        PlayLog log = new PlayLog(0);
        log.window(10_000, 0, decoder, counters(400, 500, 90), 0, 0, 0);
        log.drain();
        log.retired(12_000, 0, decoder, counters(450, 570, 110));
        assertTrue(log.drain().contains("decoderEnd rendered=50 queued=70 dropped=20"));
    }

    @Test
    public void aReloadWhileWaitingKeepsTimingTheReopen() {
        PlayLog log = new PlayLog(0);
        log.ready(0, 0);
        log.buffering(1_000);
        log.newLink(13_000, 0);
        log.ready(15_000, 0);
        String s = log.drain();
        assertTrue(s, s.contains("rebuffer ms=12000") && s.contains("cutByReload"));
        assertTrue(s, s.contains("open ms=2000"));
    }

    @Test
    public void sourceRateSurvivesDroppedFramesAndGapsAreCounted() {
        PlayLog log = new PlayLog(0);
        long pts = 0;
        for (int i = 0; i < 100; i++) {
            pts += i % 3 == 0 ? 40_000 : 20_000; // some frames dropped out of 50 a second
            log.frame(pts, pts * 1_000 + (i >= 50 ? 300_000_000L : 0));
        }
        log.window(10_000, 0, decoder, counters(100, 133, 33), 1, 0, 0);
        String s = log.drain();
        assertTrue(s, s.contains("srcFps=50.0"));
        assertTrue(s, s.contains("gapMaxMs=3") && s.contains(" gaps=1 "));
    }

    @Test
    public void openingAndRebuffersAreToldApart() {
        PlayLog log = new PlayLog(0);
        log.buffering(0);
        log.ready(1_500, 0);
        log.beat(1_600, 400);
        log.buffering(2_000);
        log.ready(6_400, 0);
        log.newLink(7_000, 0);
        log.buffering(7_000);
        log.end(8_000, 0);
        String s = log.drain();
        assertTrue(s, s.contains("open ms=1500"));
        assertTrue(s, s.contains("rebuffer ms=4400 bufferedBefore=400"));
        assertTrue(s, s.contains("open ms=1000 bufferedBefore=400 unfinished"));
        assertNull(log.drain());
    }

    @Test
    public void lateBeatsAreTheUiThreadBeingHeldUp() {
        PlayLog log = new PlayLog(0);
        log.beat(100, 0);
        log.beat(200, 0);
        log.beat(800, 0);
        log.window(10_000, 0, decoder, counters(0, 0, 0), 0, 0, 0);
        assertEquals(true, log.drain().contains("uiLate=1/500"));
    }
}
