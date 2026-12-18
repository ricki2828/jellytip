package com.jellytip.phone;

/**
 * Spots a picture that has stopped while the sound goes on. The position follows the audio clock, so only the count of
 * frames actually drawn shows it.
 */
final class PictureWatch {

    static final long FROZEN_MS = 5_000;

    /** Frames between two calls that count as moving video: a radio channel's slate or a still never gets there. */
    private static final int MOVING = 5;

    private int rendered = -1;
    private boolean armed;
    private boolean forced;
    private long since;

    /**
     * Call about once a second. [expected]: a picture should be moving right now. True once, [FROZEN_MS] after moving
     * video stopped; not again until it moves.
     */
    void reset() {
        rendered = -1;
        armed = false;
        forced = false;
    }

    /** A fresh decoder was just started on purpose: it counts as owing moving video even before it has shown any. */
    void expectMoving(long now) {
        forced = true;
        armed = true;
        since = now;
    }

    boolean frozen(boolean expected, int renderedFrames, long now) {
        if (rendered >= 0 && renderedFrames < rendered) armed = forced; // a new decoder
        else if (rendered >= 0 && renderedFrames - rendered >= MOVING) {
            armed = true;
            forced = false;
        }
        if (!expected || renderedFrames != rendered) {
            rendered = renderedFrames;
            since = now;
            return false;
        }
        if (!armed || now - since < FROZEN_MS) return false;
        armed = false;
        return true;
    }
}
