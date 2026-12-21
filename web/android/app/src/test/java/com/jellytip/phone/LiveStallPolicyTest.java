package com.jellytip.phone;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LiveStallPolicyTest {

    @Test
    public void thresholdsAreAlignedWithPalawanLiveZeroAndProtectOpenInFlight() {
        assertTrue(LiveStallPolicy.OPEN_RECONNECT_MS >= 15_000);
        assertTrue(LiveStallPolicy.ZERO_RX_MS >= 15_000 && LiveStallPolicy.ZERO_RX_MS <= 18_000);
        assertTrue(LiveStallPolicy.RELAYED_TRICKLE_STALL_MS >= 15_000);
    }

    @Test
    public void openInFlightNeverPreemptsAtSixOrTwelveSecondsEvenWithZeroRx() {
        LiveStallPolicy p = new LiveStallPolicy();
        p.markOpenInFlight();
        assertTrue(p.isOpenInFlight());

        // Regression test for 2026-12-21 06:18Z 410 storm: 6s and 12s opens with 0 rx must NOT self-cancel
        assertFalse(p.shouldReconnect(true, false, true, 6_011, 25_000));
        assertFalse(p.shouldReconnect(true, false, true, 12_000, 30_000));
        assertFalse(p.shouldReconnect(true, false, true, 15_999, 30_000));
        // Only fires at OPEN_RECONNECT_MS (16s)
        assertTrue(p.shouldReconnect(true, false, true, 16_000, 16_000));
    }

    @Test
    public void midStreamNormalSixSecondChunksNeverTriggerReconnect() {
        LiveStallPolicy p = new LiveStallPolicy();
        p.markOpenInFlight();
        p.markReady();
        assertFalse(p.isOpenInFlight());

        // Normal 6s HLS-to-TS chunk gap + 7s rebuffer gather: must NOT reconnect
        assertFalse(p.shouldReconnect(true, false, true, 6_000, 6_000));
        assertFalse(p.shouldReconnect(true, false, true, 7_500, 12_000));
        assertFalse(p.shouldReconnect(true, false, true, 10_000, 14_000));
        // Even if quietMs hit 18s right as buffer emptied, wait ZERO_RX_MIN_BUFFERING_MS (8s) grace
        assertFalse(p.shouldReconnect(true, false, true, 7_999, 18_000));
        // Reconnects once total silence >= 18s AND buffering >= 8s
        assertTrue(p.shouldReconnect(true, false, true, 8_000, 18_000));
    }

    @Test
    public void midStreamSlowTrickleCapsAtRelayedTrickleStallMs() {
        LiveStallPolicy p = new LiveStallPolicy();
        p.markReady();

        // Bytes trickling (quietMs = 1s), still buffering past 12s -> waits until 16s cap
        assertFalse(p.shouldReconnect(true, false, true, 12_000, 1_000));
        assertFalse(p.shouldReconnect(true, false, true, 15_999, 1_000));
        assertTrue(p.shouldReconnect(true, false, true, 16_000, 1_000));
    }

    @Test
    public void directAndKickOffPreserveExistingBehavior() {
        LiveStallPolicy p = new LiveStallPolicy();
        p.markOpenInFlight();

        // From kick-off never goes through stall reconnect (handled by kickOffFailed)
        assertFalse(p.shouldReconnect(true, true, true, 30_000, 30_000));
        // Direct (non-relayed) still uses STALL_MS (12s)
        assertFalse(p.shouldReconnect(true, false, false, 11_999, 11_999));
        assertTrue(p.shouldReconnect(true, false, false, 12_000, 12_000));
    }

    @Test
    public void consecutiveReconnectsResetIntoOpenInFlightAndPrevent410Preemption() {
        LiveStallPolicy p = new LiveStallPolicy();
        RxQuiet q = new RxQuiet();
        p.markReady();

        // 06:18:24 -> 06:18:34: 10s quiet before buffer empties, then 8s buffering -> total 18s quiet
        q.quietMs(100_000, 0);
        assertFalse(p.shouldReconnect(true, false, true, 6_000, q.quietMs(100_000, 16_000)));
        assertTrue(p.shouldReconnect(true, false, true, 8_000, q.quietMs(100_000, 18_000)));

        // Reconnect #1 starts: caller resets RxQuiet and marks openInFlight
        q.reset();
        p.markOpenInFlight();
        // 6s later (ffmpeg/lease handoff still starting): must NOT preempt into HTTP 410 stale
        assertFalse(p.shouldReconnect(true, false, true, 6_011, q.quietMs(100_000, 24_011)));
        // 10s later: still protected
        assertFalse(p.shouldReconnect(true, false, true, 10_000, q.quietMs(100_000, 28_000)));
        // Once STATE_READY arrives, openInFlight clears cleanly
        p.markReady();
        assertFalse(p.isOpenInFlight());
    }
}
