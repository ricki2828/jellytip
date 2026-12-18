package com.jellytip.phone;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PictureWatchTest {

    /** Two ticks of moving video, ending on [frames] at [now]. */
    private static PictureWatch moving(int frames, long now) {
        PictureWatch w = new PictureWatch();
        w.frozen(true, frames - 50, now - 1_000);
        w.frozen(true, frames, now);
        return w;
    }

    @Test
    public void framesStopWhilePlayingIsFrozenAfterFiveSeconds() {
        PictureWatch w = moving(100, 1_000);
        assertFalse(w.frozen(true, 100, 5_999));
        assertTrue(w.frozen(true, 100, 6_000));
    }

    @Test
    public void oneFreezeIsReportedOnceUntilThePictureMovesAgain() {
        PictureWatch w = moving(100, 0);
        assertTrue(w.frozen(true, 100, 5_000));
        // The reload is still waiting to run
        assertFalse(w.frozen(true, 100, 10_000));
        assertFalse(w.frozen(true, 100, 60_000));
        w.frozen(true, 150, 61_000);
        assertTrue(w.frozen(true, 150, 66_000));
    }

    @Test
    public void aStillPictureThatNeverMovedIsLeftAlone() {
        PictureWatch w = new PictureWatch();
        for (int i = 0; i < 60; i++) assertFalse(w.frozen(true, 1 + i / 8, i * 1_000L));
    }

    @Test
    public void movingFramesAreNeverFrozen() {
        PictureWatch w = new PictureWatch();
        for (int i = 0; i < 60; i++) assertFalse(w.frozen(true, i * 50, i * 1_000L));
    }

    @Test
    public void pausingOrBufferingRestartsTheWait() {
        PictureWatch w = moving(100, 0);
        assertFalse(w.frozen(false, 100, 60_000));
        assertFalse(w.frozen(true, 100, 61_000));
        assertTrue(w.frozen(true, 100, 65_000));
    }

    @Test
    public void aNewDecoderStartsAgain() {
        PictureWatch w = moving(900, 0);
        assertFalse(w.frozen(true, 1, 1_000));
        assertFalse(w.frozen(true, 1, 30_000));
    }

    @Test
    public void aDecoderStartedOnPurposeThatNeverShowsAFrameIsReportedAgain() {
        PictureWatch w = moving(100, 0);
        assertTrue(w.frozen(true, 100, 5_000));
        w.expectMoving(5_000);
        // the new decoder: counts start again at 0 and stay there
        assertFalse(w.frozen(true, 0, 6_000));
        assertFalse(w.frozen(true, 0, 10_999));
        assertTrue(w.frozen(true, 0, 11_000));
    }

    @Test
    public void withoutTheHintANewDecoderThatShowsNothingIsNotReported() {
        PictureWatch w = moving(100, 0);
        assertTrue(w.frozen(true, 100, 5_000));
        assertFalse(w.frozen(true, 0, 6_000));
        assertFalse(w.frozen(true, 0, 60_000));
    }

    @Test
    public void aReloadThatStaysAtZeroFramesIsReportedAgainAfterTheWindow() {
        PictureWatch w = moving(100, 0);
        assertTrue(w.frozen(true, 100, 5_000));
        w.expectMoving(6_000);
        assertFalse(w.frozen(true, 100, 7_000)); // (same count as before the reload: the window runs from 6 s)
        assertTrue(w.frozen(true, 100, 11_000));
    }

    @Test
    public void resetOnANewChannelDropsTheForcedExpectation() {
        PictureWatch w = moving(100, 0);
        w.expectMoving(1_000);
        w.reset();
        // the next channel shows a still slate: zero movement, never reported
        for (int i = 0; i < 60; i++) assertFalse(w.frozen(true, 1, 2_000L + i * 1_000L));
    }
}
