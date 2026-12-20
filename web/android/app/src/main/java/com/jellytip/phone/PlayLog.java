package com.jellytip.phone;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Live playback measurements for the debug report: what was decoded, drawn and dropped every {@link #WINDOW_MS}, every
 * wait for data, and how late the UI thread ran. Measures only. Lines carry their own time: the report gets them late.
 */
final class PlayLog {

    static final long WINDOW_MS = 10_000;
    static final long BEAT_MS = 100;
    static final int PER_EVENT = 6;

    /** Order of the decoder counters passed to {@link #window}. */
    static final String[] COUNTERS = { "rendered", "queued", "dropped", "droppedIn", "toKey", "skippedOut", "skippedIn" };

    private final long startMs;
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss.SSS'Z'", Locale.ROOT);
    private final List<String> lines = new ArrayList<>();

    /** What each decoder had counted when last looked at, by its counters object: a reload makes a new one. */
    private final Map<Object, long[]> seen = new IdentityHashMap<>();
    private long lastRx;
    private long windowStart;
    private long lastBeat;
    private int lateBeats;
    private long lateMax;
    private long bufferedMs;

    private boolean played;
    private long bufferingSince = -1;
    private long bufferBefore;

    // Written from the playback thread
    private final List<Long> ptsSteps = new ArrayList<>();
    private long lastPtsUs = Long.MIN_VALUE;
    private long lastReleaseNs = Long.MIN_VALUE;
    private long gapMaxMs;
    private int gaps;
    private int ptsBack;

    PlayLog(long nowMs) {
        startMs = nowMs;
        windowStart = nowMs;
        lastBeat = nowMs;
        clock.setTimeZone(TimeZone.getTimeZone("UTC"));
    }

    /** A frame about to be drawn: its own timestamp, and when it goes on the screen. */
    synchronized void frame(long ptsUs, long releaseNs) {
        if (lastPtsUs != Long.MIN_VALUE) {
            if (ptsUs <= lastPtsUs) ptsBack++;
            else if (ptsSteps.size() < 2_000) ptsSteps.add(ptsUs - lastPtsUs);
        }
        if (lastReleaseNs != Long.MIN_VALUE) {
            long gap = (releaseNs - lastReleaseNs) / 1_000_000;
            if (gap > gapMaxMs) gapMaxMs = gap;
            if (gap > 100) gaps++;
        }
        lastPtsUs = ptsUs;
        lastReleaseNs = releaseNs;
    }

    /** Call on the UI thread every {@link #BEAT_MS}. True when a window is due. */
    boolean beat(long now, long buffered) {
        long late = now - lastBeat - BEAT_MS;
        if (late >= BEAT_MS) {
            lateBeats++;
            if (late > lateMax) lateMax = late;
        }
        lastBeat = now;
        bufferedMs = buffered;
        return now - windowStart >= WINDOW_MS;
    }

    /**
     * Closes the window. [decoder] is the current counters object (null: none) and [counters] what it holds, in
     * {@link #COUNTERS} order. maxDropRunEver is the decoder's longest run of drops since it started, not this window's.
     */
    void window(long now, long wallMs, Object decoder, long[] counters, int maxDropRunEver, long rxBytes, long positionMs) {
        long ms = Math.max(1, now - windowStart);
        StringBuilder s = new StringBuilder("i win=").append(ms);
        if (decoder == null) s.append(" noDecoder");
        else {
            if (!seen.containsKey(decoder)) s.append(" newDecoder");
            long[] prev = seen.put(decoder, counters.clone());
            changes(s, prev, counters);
            long dRendered = counters[0] - (prev == null ? 0 : prev[0]);
            long dQueued = counters[1] - (prev == null ? 0 : prev[1]);
            s.append(" qRatio=").append(LiveAvcPolicy.formatQueueRatio(dRendered, dQueued));
            s.append(" maxDropRunEver=").append(maxDropRunEver);
        }
        synchronized (this) {
            long step = 0;
            if (!ptsSteps.isEmpty()) {
                Collections.sort(ptsSteps);
                step = ptsSteps.get(ptsSteps.size() / 10); // near the smallest step: drops only make steps longer
            }
            s.append(" srcFps=").append(step > 0 ? String.format(Locale.ROOT, "%.1f", 1_000_000.0 / step) : "?")
                .append(" gapMaxMs=").append(gapMaxMs).append(" gaps=").append(gaps).append(" ptsBack=").append(ptsBack);
            ptsSteps.clear();
            gapMaxMs = 0;
            gaps = 0;
            ptsBack = 0;
        }
        s.append(" uiLate=").append(lateBeats).append('/').append(lateMax)
            .append(" buffered=").append(bufferedMs).append(" pos=").append(positionMs)
            .append(" rxKbps=").append((rxBytes - lastRx) * 8 / ms);
        add(now, wallMs, s.toString());
        lastRx = rxBytes;
        windowStart = now;
        lateBeats = 0;
        lateMax = 0;
    }

    /** A decoder going away: what it counted since it was last looked at, which no window will see. */
    void retired(long now, long wallMs, Object decoder, long[] counters) {
        StringBuilder s = new StringBuilder("decoderEnd");
        changes(s, seen.remove(decoder), counters);
        add(now, wallMs, s.toString());
    }

    private static void changes(StringBuilder s, long[] from, long[] to) {
        for (int i = 0; i < COUNTERS.length; i++) s.append(' ').append(COUNTERS[i]).append('=').append(to[i] - (from == null ? 0 : from[i]));
    }

    void buffering(long now) {
        if (bufferingSince >= 0) return;
        bufferingSince = now;
        bufferBefore = bufferedMs;
    }

    void ready(long now, long wallMs) {
        endWait(now, wallMs, "");
        played = true;
    }

    /** A link (re)opened: the next wait is its opening, not a rebuffer. A wait already running carries on as that. */
    void newLink(long now, long wallMs) {
        boolean waiting = bufferingSince >= 0;
        endWait(now, wallMs, " cutByReload");
        played = false;
        // The player stays buffering through a reload, so no new state change will start this one
        if (waiting) bufferingSince = now;
    }

    void end(long now, long wallMs) {
        endWait(now, wallMs, " unfinished");
    }

    private void endWait(long now, long wallMs, String note) {
        if (bufferingSince < 0) return;
        add(now, wallMs, (played ? "rebuffer" : "open") + " ms=" + (now - bufferingSince) + " bufferedBefore=" + bufferBefore + note);
        bufferingSince = -1;
    }

    void add(long now, long wallMs, String text) {
        lines.add("t=+" + (now - startMs) + " at=" + clock.format(new Date(wallMs)) + " " + text);
    }

    boolean full() {
        return lines.size() >= PER_EVENT;
    }

    /** The waiting lines as one report entry, or null. */
    String drain() {
        if (lines.isEmpty()) return null;
        String out = "perf " + String.join(" | ", lines);
        lines.clear();
        return out;
    }
}
