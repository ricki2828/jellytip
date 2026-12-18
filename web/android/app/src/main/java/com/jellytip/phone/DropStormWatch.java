package com.jellytip.phone;

/**
 * Spots a decoder that is dropping more frames than it shows (a backlog it can only clear by dropping): over a 3 s window at
 * least [DROPPED] dropped and more dropped than rendered. Called about once a second with the decoder's running counts.
 */
final class DropStormWatch {

    static final long WINDOW_MS = 3_000;
    static final int DROPPED = 40; // per 3 s window: 13 fps worth, so a 25 fps channel at 96% drops (72) is caught too

    private long since = -1;
    private int rendered0, dropped0;

    void reset() {
        since = -1;
    }

    /** True at the end of a window that was a storm. A decoder whose counts went down (a new one) starts a new window. */
    boolean storm(boolean expected, int renderedFrames, int droppedFrames, long now) {
        if (!expected || since < 0 || renderedFrames < rendered0 || droppedFrames < dropped0) {
            since = now;
            rendered0 = renderedFrames;
            dropped0 = droppedFrames;
            return false;
        }
        if (now - since < WINDOW_MS) return false;
        int dd = droppedFrames - dropped0;
        int rr = renderedFrames - rendered0;
        since = now;
        rendered0 = renderedFrames;
        dropped0 = droppedFrames;
        return dd >= DROPPED && dd > rr;
    }
}
