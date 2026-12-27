package com.jellytip.phone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AutoMatchPolicyTest {

    @Test
    public void suspendRejectsMissingBridgePipAndUnavailableWithoutSuspending() {
        AutoMatchPolicy p = new AutoMatchPolicy();

        // Missing Capacitor bridge must reject BEFORE suspending ExoPlayer so viewer cannot be trapped.
        assertEquals(
            AutoMatchPolicy.StartDecision.REJECT_NO_BRIDGE,
            p.begin(true, false, true, false, false, false, 1_000L)
        );
        assertFalse(p.isActive());

        // PiP, unavailable, inactive sub, unsupported, or closing are ignored.
        assertEquals(AutoMatchPolicy.StartDecision.IGNORE, p.begin(true, false, true, false, true, true, 1_000L));
        assertEquals(AutoMatchPolicy.StartDecision.IGNORE, p.begin(true, true, true, false, false, true, 1_000L));
        assertEquals(AutoMatchPolicy.StartDecision.IGNORE, p.begin(true, false, false, false, false, true, 1_000L));
        assertEquals(AutoMatchPolicy.StartDecision.IGNORE, p.begin(false, false, true, false, false, true, 1_000L));
        assertEquals(AutoMatchPolicy.StartDecision.IGNORE, p.begin(true, false, true, true, false, true, 1_000L));

        // Eligible start suspends and saves playback position/duration.
        assertEquals(
            AutoMatchPolicy.StartDecision.SUSPEND_AND_START,
            p.begin(true, false, true, false, false, true, 10_000L)
        );
        p.recordSavedPlayback(95_000L, 5_400_000L);
        assertTrue(p.isActive());
        assertEquals(95_000L, p.savedPositionMs());
        assertEquals(5_400_000L, p.savedDurationMs());

        // Double tap while running is ignored.
        assertEquals(AutoMatchPolicy.StartDecision.IGNORE, p.begin(true, false, true, false, false, true, 10_500L));
    }

    @Test
    public void backFirstCancelsAndSecondAlwaysClosesPreservingSavedPosition() {
        AutoMatchPolicy p = new AutoMatchPolicy();
        // Idle: Back passes through to normal player back.
        assertEquals(AutoMatchPolicy.BackDecision.PASS_THROUGH, p.onBackPressed());

        assertEquals(AutoMatchPolicy.StartDecision.SUSPEND_AND_START, p.begin(true, false, true, false, false, true, 5_000L));
        p.recordSavedPlayback(180_000L, 3_600_000L);

        // First Back enters cancelling and asks server to cancel (never opens stream early).
        assertEquals(AutoMatchPolicy.BackDecision.SEND_CANCEL, p.onBackPressed());
        assertTrue(p.isActive());
        assertTrue(p.isCancelling());

        // Second Back while cancelling ALWAYS closes the player without opening any stream.
        assertEquals(AutoMatchPolicy.BackDecision.CLOSE_PLAYER, p.onBackPressed());

        // Closing reads saved position BEFORE/AFTER onClose() and aborts on server because release was unknown.
        assertEquals(180_000L, p.savedPositionMs());
        assertEquals(3_600_000L, p.savedDurationMs());
        assertTrue(p.onClose());
        assertFalse(p.isActive());
        assertEquals(180_000L, p.savedPositionMs());
        assertEquals(3_600_000L, p.savedDurationMs());
    }

    @Test
    public void watchdogWaitsFull80sThenReopensOnceOrClosesWithTryAgainKeepingPosition() {
        // Case 1: With saved media, waits past 75 s until 80 s, then tries reopening ONCE.
        AutoMatchPolicy p = new AutoMatchPolicy();
        assertEquals(AutoMatchPolicy.StartDecision.SUSPEND_AND_START, p.begin(true, false, true, false, false, true, 1_000L));
        p.recordSavedPlayback(240_000L, 7_200_000L);

        assertFalse(p.canOpenStreamNow(1_000L + 74_999L, false));
        assertTrue(p.canOpenStreamNow(1_000L + 75_000L, false));
        assertTrue(p.canOpenStreamNow(1_000L + 2_000L, true));

        // Even while cancelling, watchdog never opens before 80 s.
        assertEquals(AutoMatchPolicy.CancelDecision.SEND_CANCEL, p.onTapCancel());
        assertEquals(AutoMatchPolicy.WatchdogDecision.WAIT, p.checkWatchdog(1_000L + 74_999L, true));
        assertEquals(AutoMatchPolicy.WatchdogDecision.WAIT, p.checkWatchdog(1_000L + 79_999L, true));

        // At 80 s (>= 75 s), brings film back once.
        assertEquals(AutoMatchPolicy.WatchdogDecision.REOPEN_ONCE, p.checkWatchdog(1_000L + 80_000L, true));
        assertFalse(p.isActive());
        assertEquals(240_000L, p.savedPositionMs());
        p.onReopenCompleted();
        assertEquals(0L, p.savedPositionMs());

        // Case 2: Without saved media, watchdog at 80 s closes with Try again and keeps saved position.
        AutoMatchPolicy p2 = new AutoMatchPolicy();
        assertEquals(AutoMatchPolicy.StartDecision.SUSPEND_AND_START, p2.begin(true, false, true, false, false, true, 2_000L));
        p2.recordSavedPlayback(310_000L, 6_000_000L);
        assertEquals(AutoMatchPolicy.WatchdogDecision.WAIT, p2.checkWatchdog(2_000L + 79_999L, false));
        assertEquals(AutoMatchPolicy.WatchdogDecision.CLOSE_TRY_AGAIN, p2.checkWatchdog(2_000L + 80_000L, false));
        assertEquals(310_000L, p2.savedPositionMs());
        assertEquals(6_000_000L, p2.savedDurationMs());
        assertTrue(p2.onClose());
        assertEquals(310_000L, p2.savedPositionMs());
    }

    @Test
    public void serverReopenAndCloseErrorPreservePositionAndIgnoreStrayIdle() {
        // Reopen path: ignores stray "idle", updates UI on "matching", reopens on "reopen".
        AutoMatchPolicy p = new AutoMatchPolicy();
        assertEquals(AutoMatchPolicy.StartDecision.SUSPEND_AND_START, p.begin(true, false, true, false, false, true, 10_000L));
        p.recordSavedPlayback(42_000L, 2_700_000L);
        assertEquals(AutoMatchPolicy.ServerCommandDecision.IGNORE, p.onServerUpdate("idle", false));
        assertTrue(p.isActive());
        assertEquals(AutoMatchPolicy.ServerCommandDecision.UPDATE_UI, p.onServerUpdate("matching", false));
        assertEquals(AutoMatchPolicy.ServerCommandDecision.REOPEN, p.onServerUpdate("reopen", false));
        assertFalse(p.isActive());
        // Position stays readable until reopen finishes.
        assertEquals(42_000L, p.savedPositionMs());
        p.onReopenCompleted();
        assertEquals(0L, p.savedPositionMs());

        // Close-on-reopen-link-error path: preserves saved position and does not re-abort released server job.
        AutoMatchPolicy pErr = new AutoMatchPolicy();
        assertEquals(AutoMatchPolicy.StartDecision.SUSPEND_AND_START, pErr.begin(true, false, true, false, false, true, 20_000L));
        pErr.recordSavedPlayback(125_000L, 5_000_000L);
        assertEquals(AutoMatchPolicy.ServerCommandDecision.CLOSE_WITH_ERROR, pErr.onServerUpdate("close", false));
        assertEquals(125_000L, pErr.savedPositionMs());
        assertEquals(5_000_000L, pErr.savedDurationMs());
        // Server already released before reopen link fetch failed, so onClose() need not emit autoMatchAbort.
        assertFalse(pErr.onClose());
        assertEquals(125_000L, pErr.savedPositionMs());
        assertEquals(5_000_000L, pErr.savedDurationMs());
    }

    @Test
    public void pipGuardsJobGuardsAndCalmCardWidthClampWorkCorrectly() {
        // Auto-PiP disabled during auto-match even if player flag were stale.
        assertTrue(AutoMatchPolicy.shouldEnableAutoPip(true, false, false, false));
        assertFalse(AutoMatchPolicy.shouldEnableAutoPip(true, false, false, true));
        assertFalse(AutoMatchPolicy.shouldEnableAutoPip(false, false, false, false));
        assertFalse(AutoMatchPolicy.shouldEnableAutoPip(true, true, false, false));
        assertFalse(AutoMatchPolicy.shouldEnableAutoPip(true, false, true, false));

        // PiP exit must NOT restore controls while auto-match is active; overlay hides in PiP.
        assertTrue(AutoMatchPolicy.shouldRestoreControllerOnPipExit(false));
        assertFalse(AutoMatchPolicy.shouldRestoreControllerOnPipExit(true));
        assertTrue(AutoMatchPolicy.shouldShowAutoMatchOverlay(true, false));
        assertFalse(AutoMatchPolicy.shouldShowAutoMatchOverlay(true, true));
        assertFalse(AutoMatchPolicy.shouldShowAutoMatchOverlay(false, false));

        // Background player jobs and stream opens blocked during auto-match or null player.
        assertTrue(AutoMatchPolicy.shouldAllowPlayerJob(false, true, false));
        assertFalse(AutoMatchPolicy.shouldAllowPlayerJob(false, true, true));
        assertFalse(AutoMatchPolicy.shouldAllowPlayerJob(false, false, false));
        assertFalse(AutoMatchPolicy.shouldAllowPlayerJob(true, true, false));
        assertTrue(AutoMatchPolicy.shouldAllowStreamOpen(false, false));
        assertFalse(AutoMatchPolicy.shouldAllowStreamOpen(false, true));
        assertFalse(AutoMatchPolicy.shouldAllowStreamOpen(true, false));

        // Calm card clamps on 360 dp phone (1080 px @ 3x: max 1020, margin 60 -> 960 px = 320 dp) and caps at 340 dp on wider screens.
        assertEquals(960, AutoMatchPolicy.calmCardWidthPx(1080, 1020, 60));
        assertEquals(1020, AutoMatchPolicy.calmCardWidthPx(1440, 1020, 60));
    }
}
