package com.jellytip.phone;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PictureWatchTest {

    @Test
    public void framesStopWhilePlayingIsFrozenAfterFiveSeconds() {
        PictureWatch w = new PictureWatch();
        assertFalse(w.frozen(true, 100, 1_000));
        assertFalse(w.frozen(true, 100, 5_999));
        assertTrue(w.frozen(true, 100, 6_000));
        // Once, then another full wait
        assertFalse(w.frozen(true, 100, 7_000));
        assertTrue(w.frozen(true, 100, 11_000));
    }

    @Test
    public void movingFramesAreNeverFrozen() {
        PictureWatch w = new PictureWatch();
        for (int i = 0; i < 60; i++) assertFalse(w.frozen(true, i * 50, i * 1_000L));
    }

    @Test
    public void pausingOrBufferingRestartsTheWait() {
        PictureWatch w = new PictureWatch();
        w.frozen(true, 100, 0);
        assertFalse(w.frozen(false, 100, 60_000));
        assertFalse(w.frozen(true, 100, 61_000));
        assertTrue(w.frozen(true, 100, 65_000));
    }

    @Test
    public void aNewDecoderCountingFromZeroIsProgress() {
        PictureWatch w = new PictureWatch();
        w.frozen(true, 900, 0);
        assertFalse(w.frozen(true, 0, 5_000));
    }
}
