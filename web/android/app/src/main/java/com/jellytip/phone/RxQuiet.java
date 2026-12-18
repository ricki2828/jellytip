package com.jellytip.phone;

/** How long the stream's byte count has stood still (the provider or our relay sending nothing). */
final class RxQuiet {

    private long bytes = -1;
    private long since;

    /** Call about once a second with the running byte count; returns ms since it last grew (0 right after growth). */
    long quietMs(long totalBytes, long now) {
        if (bytes < 0 || totalBytes != bytes) {
            bytes = totalBytes;
            since = now;
        }
        return now - since;
    }

    void reset() {
        bytes = -1;
    }
}
