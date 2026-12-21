package com.jellytip.phone;

/**
 * Live-TV stall / zero-rx reconnect policy aligned with palawan's {@code LIVE_ZERO_S = 18s}.
 *
 * <p>Separates an in-flight open/reconnect from a mid-stream rebuffer so normal 6.0 s HLS-to-TS
 * provider chunks plus 2-4 s ffmpeg/lease startup never self-cancel into HTTP 410 stale storms
 * and "Stream stuck" death spirals.
 */
final class LiveStallPolicy {

    /** Non-relayed, catch-up, and kick-off stall threshold (unchanged). */
    static final long STALL_MS = 12_000;

    /** Minimum wait for an in-flight open or reconnect before preempting it with another open. */
    static final long OPEN_RECONNECT_MS = 16_000;

    /** Mid-stream zero-rx threshold on relayed live streams, aligned with palawan LIVE_ZERO_S = 18s. */
    static final long ZERO_RX_MS = 18_000;

    /** Minimum time actually buffering before mid-stream ZERO_RX_MS fires (gives late 6s bursts grace). */
    static final long ZERO_RX_MIN_BUFFERING_MS = 8_000;

    /** Cap on mid-stream relayed rebuffering when bytes are still trickling (below ZERO_RX_MS). */
    static final long RELAYED_TRICKLE_STALL_MS = 16_000;

    private boolean openInFlight;

    void markOpenInFlight() {
        openInFlight = true;
    }

    void markReady() {
        openInFlight = false;
    }

    boolean isOpenInFlight() {
        return openInFlight;
    }

    /**
     * Returns true when {@code stallTick} should issue a same-link reconnect (or show the stuck card if exhausted).
     *
     * @param live       true for live TV
     * @param fromKickOff true for catch-up from kick-off (handled separately by {@code kickOffFailed})
     * @param relayed    true when streaming through palawan {@code /v1/iptv/s/}
     * @param stalledMs  elapsed ms continuously in {@code STATE_BUFFERING}
     * @param quietMs    elapsed ms since {@code rxBytes} last increased
     */
    boolean shouldReconnect(boolean live, boolean fromKickOff, boolean relayed, long stalledMs, long quietMs) {
        if (fromKickOff) return false;
        if (!live || !relayed) return stalledMs >= STALL_MS;
        if (openInFlight) {
            return stalledMs >= OPEN_RECONNECT_MS;
        }
        if (quietMs >= ZERO_RX_MS && stalledMs >= ZERO_RX_MIN_BUFFERING_MS) {
            return true;
        }
        return stalledMs >= RELAYED_TRICKLE_STALL_MS;
    }
}
