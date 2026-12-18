package com.jellytip.phone;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DropStormWatchTest {

    @Test
    public void tonightsWindowIsAStorm() {
        // 10 s window from the 18-Dec report: 412 rendered, 890 dropped; per 3 s about 123 shown, 267 dropped
        DropStormWatch w = new DropStormWatch();
        assertFalse(w.storm(true, 311, 0, 0));
        assertFalse(w.storm(true, 400, 100, 2_000));
        assertTrue(w.storm(true, 434, 267, 3_000));
    }

    @Test
    public void aFewDropsAreNotAStorm() {
        DropStormWatch w = new DropStormWatch();
        w.storm(true, 0, 0, 0);
        assertFalse(w.storm(true, 150, 5, 3_000));
    }

    @Test
    public void manyDropsButMoreShownIsNotAStorm() {
        DropStormWatch w = new DropStormWatch();
        w.storm(true, 0, 0, 0);
        assertFalse(w.storm(true, 400, 100, 3_000));
    }

    @Test
    public void aNewDecoderStartsAgain() {
        DropStormWatch w = new DropStormWatch();
        w.storm(true, 5_000, 900, 0);
        assertFalse(w.storm(true, 10, 0, 3_000));
        assertFalse(w.storm(true, 50, 0, 6_000));
    }

    @Test
    public void notExpectedNeverFires() {
        DropStormWatch w = new DropStormWatch();
        w.storm(false, 0, 0, 0);
        assertFalse(w.storm(false, 0, 500, 3_000));
    }

    @Test
    public void resetStartsANewWindow() {
        DropStormWatch w = new DropStormWatch();
        w.storm(true, 0, 0, 0);
        w.reset();
        assertFalse(w.storm(true, 10, 500, 3_000)); // (first call after a reset only takes the baseline)
    }

    @Test
    public void aTwentyFiveFpsChannelAtNinetySixPercentDropsIsAStorm() {
        DropStormWatch w = new DropStormWatch();
        w.storm(true, 0, 0, 0);
        assertTrue(w.storm(true, 3, 72, 3_000));
    }

    @Test
    public void aBriefBurstOfDropsWithPlentyShownIsNot() {
        DropStormWatch w = new DropStormWatch();
        w.storm(true, 0, 0, 0);
        assertFalse(w.storm(true, 120, 45, 3_000));
    }
}
