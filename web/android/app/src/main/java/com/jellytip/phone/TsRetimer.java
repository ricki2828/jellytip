package com.jellytip.phone;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * Keeps a live MPEG-TS stream's PES timestamps continuous. Some providers restart or jump their clock mid-stream without
 * flagging it; ExoPlayer takes the new times literally (frames shown early, late or dropped). A jump moves the offset so
 * playback carries on from where it was; audio and video share the offset, so they stay in sync. Only PTS and DTS change.
 */
final class TsRetimer {

    interface Source {
        /** Like InputStream.read: -1 at the end. */
        int read(byte[] buffer, int offset, int length) throws IOException;
    }

    private static final int PACKET = 188;
    private static final long WRAP = 1L << 33;
    private static final long BACK = 90_000;
    private static final long AHEAD = 3 * 90_000;
    private static final long STEP = 1_800;

    private final Source source;
    private final byte[] buf = new byte[PACKET * 256];
    private int start;
    private int ready;
    private int end;
    private boolean ended;

    /** Newest first. Older ones serve a track that has not reached the jump yet. */
    private final long[] offsets = new long[3];
    private int offsetCount = 1;
    private final Map<Integer, Long> last = new HashMap<>();
    private long clock = -1;
    int jumps;

    TsRetimer(Source source) {
        this.source = source;
    }

    /** The stream was reopened: drop the buffered bytes, keep the clock so playback carries on from where it was. */
    void reopened() {
        start = ready = end = 0;
        ended = false;
    }

    int read(byte[] out, int offset, int length) throws IOException {
        if (length == 0) return 0;
        while (start == ready) {
            if (ended) {
                if (start == end) return -1;
                ready = end; // a part packet at the very end
                break;
            }
            fill();
        }
        int n = Math.min(length, ready - start);
        System.arraycopy(buf, start, out, offset, n);
        start += n;
        return n;
    }

    private void fill() throws IOException {
        System.arraycopy(buf, start, buf, 0, end - start);
        end -= start;
        start = 0;
        ready = 0;
        int n = source.read(buf, end, buf.length - end);
        if (n < 0) {
            ended = true;
            return;
        }
        end += n;
        // Whole packets are rewritten; anything that is not one passes through byte by byte until the next sync
        while (end - ready >= PACKET) {
            if (buf[ready] == 0x47) {
                packet(ready);
                ready += PACKET;
            } else {
                ready++;
            }
        }
    }

    private void packet(int p) {
        // No PES starts here, or the packet is marked damaged (the player drops it, so its times must not count)
        if ((buf[p + 1] & 0xc0) != 0x40 || (buf[p + 3] & 0x10) == 0) return;
        int pid = ((buf[p + 1] & 0x1f) << 8) | (buf[p + 2] & 0xff);
        int h = p + 4;
        if ((buf[p + 3] & 0x20) != 0) h += 1 + (buf[p + 4] & 0xff);
        int limit = p + PACKET;
        if (h + 14 > limit || buf[h] != 0 || buf[h + 1] != 0 || buf[h + 2] != 1) return;
        int stream = buf[h + 3] & 0xff;
        boolean timed = (stream >= 0xc0 && stream <= 0xef); // audio and video
        if (!timed && stream != 0xbd && stream != 0xfd) return;
        int flags = buf[h + 7] & 0xc0;
        if ((buf[h + 6] & 0xc0) != 0x80 || (flags & 0x80) == 0) return;
        boolean hasDts = flags == 0xc0;
        if (hasDts && h + 19 > limit) return; // never move one of the pair without the other
        long pts = stamp(h + 9);
        long time = hasDts ? stamp(h + 14) : pts;
        long add = timed ? offsetFor(pid, time) : nearest(time);
        if (add == 0) return;
        write(h + 9, (pts + add) % WRAP);
        if (hasDts) write(h + 14, (time + add) % WRAP);
    }

    private long offsetFor(int pid, long time) {
        Long prev = last.get(pid);
        long add = offsets[0];
        if (prev == null) {
            // A track seen for the first time takes the offset the others are on, not whatever a stray stamp left newest
            int best = clock < 0 ? -1 : closest(time, clock);
            if (best >= 0) add = offsets[best];
        } else {
            int best = closest(time, prev);
            // A track that was quiet for a while: its times are far from its own last one but right beside the others
            if (best < 0 && diff(time + offsets[0], prev) > AHEAD) best = closest(time, clock);
            if (best >= 0) {
                add = offsets[best];
            } else {
                add = (prev + STEP - time + WRAP) % WRAP;
                System.arraycopy(offsets, 0, offsets, 1, offsets.length - 1);
                offsets[0] = add;
                offsetCount = Math.min(offsetCount + 1, offsets.length);
                jumps++;
            }
        }
        clock = (time + add) % WRAP;
        last.put(pid, clock);
        return add;
    }

    /** The offset that puts this time nearest the reference, or -1 when none puts it close enough. */
    private int closest(long time, long reference) {
        int best = -1;
        long bestGap = Long.MAX_VALUE;
        for (int i = 0; i < offsetCount; i++) {
            long d = diff(time + offsets[i], reference);
            if (d >= -BACK && d <= AHEAD && Math.abs(d) < bestGap) {
                best = i;
                bestGap = Math.abs(d);
            }
        }
        return best;
    }

    /** For tracks with long silences (private data): whichever offset lands closest to the picture and sound. */
    private long nearest(long time) {
        long best = offsets[0];
        if (clock < 0) return best;
        for (int i = 1; i < offsetCount; i++) {
            if (Math.abs(diff(time + offsets[i], clock)) < Math.abs(diff(time + best, clock))) best = offsets[i];
        }
        return best;
    }

    /** a - b on the 33-bit clock, in [-2^32, 2^32). */
    private static long diff(long a, long b) {
        long d = ((a - b) % WRAP + WRAP) % WRAP;
        return d >= WRAP / 2 ? d - WRAP : d;
    }

    private long stamp(int i) {
        return ((long) (buf[i] & 0x0e) << 29) | ((buf[i + 1] & 0xff) << 22) | ((buf[i + 2] & 0xfe) << 14)
            | ((buf[i + 3] & 0xff) << 7) | ((buf[i + 4] & 0xfe) >> 1);
    }

    private void write(int i, long t) {
        buf[i] = (byte) ((buf[i] & 0xf1) | ((t >> 29) & 0x0e));
        buf[i + 1] = (byte) (t >> 22);
        buf[i + 2] = (byte) (((t >> 14) & 0xfe) | 1);
        buf[i + 3] = (byte) (t >> 7);
        buf[i + 4] = (byte) (((t << 1) & 0xfe) | 1);
    }
}
