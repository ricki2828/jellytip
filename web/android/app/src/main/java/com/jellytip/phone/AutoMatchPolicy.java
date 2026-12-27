package com.jellytip.phone;

// Pure-Java rules and state machine for phone auto-match suspend, reopen, watchdog, Back, PiP, and job guards.
// Zero Android imports so JUnit tests every safety invariant directly.
final class AutoMatchPolicy {

    // Server caps auto-match at 60 s; when server release is unknown, never open a stream before 75 s after start.
    static final long UNKNOWN_RELEASE_MIN_MS = 75_000L;
    // Phone's own monotonic clock watchdog (80 s >= 75 s): brings the film back once or closes with Try again.
    static final long WATCHDOG_MS = 80_000L;
    static final String TRY_AGAIN_ERROR = "Couldn't finish matching subtitles. Try again.";
    static final String TIMEOUT_RESUME_NOTE = "Auto-match timed out. Resuming playback.";

    enum Phase {
        IDLE,
        RUNNING,
        CANCELLING
    }

    enum StartDecision {
        IGNORE,
        REJECT_NO_BRIDGE,
        SUSPEND_AND_START
    }

    enum BackDecision {
        PASS_THROUGH,
        SEND_CANCEL,
        CLOSE_PLAYER
    }

    enum CancelDecision {
        IGNORE,
        SEND_CANCEL
    }

    enum WatchdogDecision {
        WAIT,
        REOPEN_ONCE,
        CLOSE_TRY_AGAIN
    }

    enum ServerCommandDecision {
        IGNORE,
        UPDATE_UI,
        REOPEN,
        CLOSE_WITH_ERROR
    }

    private Phase phase = Phase.IDLE;
    private long startedAtMs;
    private boolean serverReleaseKnown;
    private boolean watchdogReopenAttempted;
    private long savedPositionMs;
    private long savedDurationMs;
    private boolean hasSavedPlayback;

    Phase phase() {
        return phase;
    }

    boolean isActive() {
        return phase != Phase.IDLE;
    }

    boolean isCancelling() {
        return phase == Phase.CANCELLING;
    }

    long startedAtMs() {
        return startedAtMs;
    }

    boolean hasSavedPlayback() {
        return hasSavedPlayback;
    }

    long savedPositionMs() {
        return hasSavedPlayback ? savedPositionMs : 0L;
    }

    long savedDurationMs() {
        return hasSavedPlayback ? savedDurationMs : 0L;
    }

    // Decides whether tapping Auto-match may suspend ExoPlayer and start matching.
    // Never suspends if the Capacitor bridge is absent (otherwise nothing could ever send reopen).
    StartDecision begin(
        boolean autoMatchSupported,
        boolean autoMatchUnavailable,
        boolean subActive,
        boolean closing,
        boolean inPip,
        boolean bridgeAvailable,
        long nowMs
    ) {
        if (!autoMatchSupported || autoMatchUnavailable || !subActive || phase != Phase.IDLE || closing || inPip) {
            return StartDecision.IGNORE;
        }
        if (!bridgeAvailable) {
            return StartDecision.REJECT_NO_BRIDGE;
        }
        this.phase = Phase.RUNNING;
        this.startedAtMs = nowMs;
        this.serverReleaseKnown = false;
        this.watchdogReopenAttempted = false;
        return StartDecision.SUSPEND_AND_START;
    }

    // Records the exact position and duration captured right before ExoPlayer was released.
    void recordSavedPlayback(long positionMs, long durationMs) {
        this.savedPositionMs = Math.max(0L, positionMs);
        this.savedDurationMs = Math.max(0L, durationMs);
        this.hasSavedPlayback = true;
    }

    // First Back requests server cancel (never reopens early); second Back always closes the player safely.
    BackDecision onBackPressed() {
        if (phase == Phase.IDLE) {
            return BackDecision.PASS_THROUGH;
        }
        if (phase == Phase.RUNNING) {
            phase = Phase.CANCELLING;
            return BackDecision.SEND_CANCEL;
        }
        return BackDecision.CLOSE_PLAYER;
    }

    CancelDecision onTapCancel() {
        if (phase != Phase.RUNNING) {
            return CancelDecision.IGNORE;
        }
        phase = Phase.CANCELLING;
        return CancelDecision.SEND_CANCEL;
    }

    // True only when server release was explicitly confirmed OR at least 75 s have elapsed since start.
    boolean canOpenStreamNow(long nowMs, boolean serverConfirmedRelease) {
        if (serverConfirmedRelease) {
            return true;
        }
        if (phase == Phase.IDLE) {
            return false;
        }
        return nowMs - startedAtMs >= UNKNOWN_RELEASE_MIN_MS;
    }

    long remainingWatchdogMs(long nowMs) {
        if (phase == Phase.IDLE) {
            return 0L;
        }
        long elapsed = Math.max(0L, nowMs - startedAtMs);
        return Math.max(0L, WATCHDOG_MS - elapsed);
    }

    // Phone's own monotonic clock watchdog (80 s): never opens a stream before 75 s; at 80 s tries once or closes.
    WatchdogDecision checkWatchdog(long nowMs, boolean hasSavedMedia) {
        if (phase == Phase.IDLE) {
            return WatchdogDecision.WAIT;
        }
        long elapsed = nowMs - startedAtMs;
        if (elapsed < WATCHDOG_MS || elapsed < UNKNOWN_RELEASE_MIN_MS) {
            return WatchdogDecision.WAIT;
        }
        if (hasSavedMedia && hasSavedPlayback && !watchdogReopenAttempted) {
            watchdogReopenAttempted = true;
            phase = Phase.IDLE;
            return WatchdogDecision.REOPEN_ONCE;
        }
        // Keep savedPositionMs/savedDurationMs intact so close("error") preserves watching position.
        return WatchdogDecision.CLOSE_TRY_AGAIN;
    }

    // Applies a command/state update from PlayerPlugin.setAutoMatch.
    ServerCommandDecision onServerUpdate(String phaseName, boolean cancelling) {
        if ("reopen".equals(phaseName)) {
            if (phase == Phase.IDLE) {
                return ServerCommandDecision.IGNORE;
            }
            serverReleaseKnown = true;
            phase = Phase.IDLE;
            return ServerCommandDecision.REOPEN;
        }
        if ("close".equals(phaseName)) {
            if (phase == Phase.IDLE) {
                return ServerCommandDecision.IGNORE;
            }
            // Mark server release known, but preserve savedPositionMs/savedDurationMs for close("error").
            serverReleaseKnown = true;
            return ServerCommandDecision.CLOSE_WITH_ERROR;
        }
        if ("idle".equals(phaseName) || phase == Phase.IDLE) {
            return ServerCommandDecision.IGNORE;
        }
        if (cancelling) {
            phase = Phase.CANCELLING;
        }
        return ServerCommandDecision.UPDATE_UI;
    }

    // Called ONLY after reopenAfterAutoMatch has rebuilt ExoPlayer and applied the saved seek position.
    void onReopenCompleted() {
        hasSavedPlayback = false;
        savedPositionMs = 0L;
        savedDurationMs = 0L;
    }

    // Called from PlayerActivity.close(): returns true when server must be told to cancel/abort.
    // Preserves savedPositionMs/savedDurationMs so close() can still return them in the Activity result.
    boolean onClose() {
        boolean shouldAbort = phase != Phase.IDLE && !serverReleaseKnown;
        phase = Phase.IDLE;
        return shouldAbort;
    }

    // ---- Static guards for PlayerActivity and IptvSubController ----

    static boolean shouldAllowPlayerJob(boolean closing, boolean hasPlayer, boolean autoMatchActive) {
        return !closing && hasPlayer && !autoMatchActive;
    }

    static boolean shouldAllowStreamOpen(boolean closing, boolean autoMatchActive) {
        return !closing && !autoMatchActive;
    }

    static boolean shouldEnableAutoPip(boolean playerPlaying, boolean stuckCardShown, boolean closing, boolean autoMatchActive) {
        return playerPlaying && !stuckCardShown && !closing && !autoMatchActive;
    }

    static boolean shouldRestoreControllerOnPipExit(boolean autoMatchActive) {
        return !autoMatchActive;
    }

    static boolean shouldShowAutoMatchOverlay(boolean autoMatchActive, boolean inPip) {
        return autoMatchActive && !inPip;
    }

    static int calmCardWidthPx(int screenWidthPx, int maxCardPx, int horizontalMarginPx) {
        int margin = Math.max(0, horizontalMarginPx);
        int avail = Math.max(0, screenWidthPx - 2 * margin);
        return Math.min(Math.max(0, maxCardPx), avail);
    }
}
