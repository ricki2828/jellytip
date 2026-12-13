package com.jellytip.phone;

/**
 * Spots a picture that has stopped while the sound goes on. The position follows the audio clock, so only the count of
 * frames actually drawn shows it.
 */
final class PictureWatch {

    static final long FROZEN_MS = 5_000;

    private int rendered = -1;
    private long since;

    /**
     * Call about once a second. [expected]: a picture should be moving right now. True once per [FROZEN_MS] without a
     * new frame.
     */
    boolean frozen(boolean expected, int renderedFrames, long now) {
        if (!expected || renderedFrames != rendered) {
            rendered = renderedFrames;
            since = now;
            return false;
        }
        if (now - since < FROZEN_MS) return false;
        since = now;
        return true;
    }
}
