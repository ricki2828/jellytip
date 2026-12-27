package com.jellytip.phone;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java subtitle cue parsing, lookup, and next-change scheduling for the native phone IPTV player.
 * Untrusted subtitle text is reduced to plain text plus bare italic spans ({@code <i>...</i>}) with no HTML engine.
 */
final class IptvSubCues {

    static final int MAX_CUES = 10_000;
    static final int MAX_TEXT_CHARS = 1_000;
    static final int MAX_RAW_CHARS = MAX_TEXT_CHARS * 8;
    static final int MAX_RAW_SCAN = MAX_TEXT_CHARS * 16;
    static final int MAX_TOTAL_TEXT_CHARS = 1_000_000;
    static final String TOO_LARGE_MESSAGE = "That subtitle file is too large for this player.";
    static final long OFFSET_MIN_MS = -120_000L;
    static final long OFFSET_MAX_MS = 120_000L;
    static final long STEP_MS = 500L;
    static final long MIN_SLEEP_MS = 16L;

    private IptvSubCues() {}

    /** Italic range inside {@link TimedCue#text} (start inclusive, end exclusive). */
    static final class ItalicSpan {
        final int start;
        final int end;

        ItalicSpan(int start, int end) {
            this.start = start;
            this.end = end;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ItalicSpan)) return false;
            ItalicSpan other = (ItalicSpan) o;
            return start == other.start && end == other.end;
        }

        @Override
        public int hashCode() {
            return 31 * start + end;
        }

        @Override
        public String toString() {
            return "ItalicSpan[" + start + "," + end + ")";
        }
    }

    /** Sanitized cue text and its italic ranges. */
    static final class ParsedText {
        final String text;
        final List<ItalicSpan> italics;

        ParsedText(String text, List<ItalicSpan> italics) {
            this.text = text;
            this.italics = italics;
        }
    }

    /** One sanitized subtitle cue in media milliseconds. */
    static final class TimedCue {
        final long startMs;
        final long endMs;
        final String text;
        final List<ItalicSpan> italics;

        TimedCue(long startMs, long endMs, String text, List<ItalicSpan> italics) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.text = text;
            this.italics = italics == null ? Collections.<ItalicSpan>emptyList() : italics;
        }

        static TimedCue fromRaw(long startMs, long endMs, String rawText) {
            if (startMs < 0L || endMs <= startMs || rawText == null) return null;
            ParsedText parsed = parseText(rawText);
            if (parsed.text.isEmpty()) return null;
            return new TimedCue(startMs, endMs, parsed.text, parsed.italics);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof TimedCue)) return false;
            TimedCue other = (TimedCue) o;
            return startMs == other.startMs
                && endMs == other.endMs
                && text.equals(other.text)
                && italics.equals(other.italics);
        }

        @Override
        public int hashCode() {
            int h = (int) (startMs ^ (startMs >>> 32));
            h = 31 * h + (int) (endMs ^ (endMs >>> 32));
            h = 31 * h + text.hashCode();
            h = 31 * h + italics.hashCode();
            return h;
        }
    }

    /** Evaluation result at one playback instant: active cues and media ms until the active set next changes. */
    static final class Evaluation {
        final List<TimedCue> active;
        /** Media ms until the next cue starts or an active cue ends; null when past all cues. */
        final Long nextChangeInMs;

        Evaluation(List<TimedCue> active, Long nextChangeInMs) {
            this.active = active;
            this.nextChangeInMs = nextChangeInMs;
        }
    }

    /**
     * Parses untrusted cue text into plain text plus bare italic spans.
     * Only exact {@code <i>} and {@code </i>} (no attributes) toggle italics. Entities are decoded outside tags so
     * {@code &lt;i&gt;} stays literal {@code <i>}. Control characters other than newline are dropped.
     */
    static ParsedText parseText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return new ParsedText("", Collections.<ItalicSpan>emptyList());
        }
        int rawLimit = Math.min(raw.length(), MAX_RAW_SCAN);
        StringBuilder clean = new StringBuilder(Math.min(rawLimit, MAX_TEXT_CHARS));
        for (int i = 0; i < rawLimit && clean.length() < MAX_RAW_CHARS; i++) {
            char c = raw.charAt(i);
            if (c == '\r') {
                if (i + 1 < rawLimit && raw.charAt(i + 1) == '\n') i++;
                clean.append('\n');
            } else if (c == '\n') {
                clean.append('\n');
            } else if (c == '\t') {
                clean.append(' ');
            } else if (c >= 0x20 && c != 0x7F) {
                clean.append(c);
            }
        }
        String src = clean.toString();
        StringBuilder out = new StringBuilder(Math.min(src.length(), MAX_TEXT_CHARS));
        List<ItalicSpan> spans = new ArrayList<>();
        int italicDepth = 0;
        int italicStart = -1;
        int pos = 0;
        int len = src.length();

        while (pos < len && out.length() < MAX_TEXT_CHARS) {
            int lt = src.indexOf('<', pos);
            if (lt < 0) {
                appendDecoded(src, pos, len, out);
                break;
            }
            if (lt > pos) {
                appendDecoded(src, pos, lt, out);
            }
            if (out.length() >= MAX_TEXT_CHARS) break;
            if (lt + 3 <= len && src.regionMatches(true, lt, "<i>", 0, 3)) {
                if (italicDepth == 0) italicStart = out.length();
                italicDepth++;
                pos = lt + 3;
            } else if (lt + 4 <= len && src.regionMatches(true, lt, "</i>", 0, 4)) {
                if (italicDepth > 0) {
                    italicDepth--;
                    if (italicDepth == 0 && italicStart >= 0 && out.length() > italicStart) {
                        spans.add(new ItalicSpan(italicStart, out.length()));
                        italicStart = -1;
                    }
                }
                pos = lt + 4;
            } else {
                out.append('<');
                pos = lt + 1;
            }
        }
        if (italicDepth > 0 && italicStart >= 0 && out.length() > italicStart) {
            spans.add(new ItalicSpan(italicStart, out.length()));
        }

        String untrimmed = out.toString();
        int lead = 0;
        while (lead < untrimmed.length() && Character.isWhitespace(untrimmed.charAt(lead))) lead++;
        int trail = untrimmed.length();
        while (trail > lead && Character.isWhitespace(untrimmed.charAt(trail - 1))) trail--;
        String trimmed = untrimmed.substring(lead, trail);
        int trimmedLen = trimmed.length();
        if (trimmedLen == 0 || spans.isEmpty()) {
            return new ParsedText(trimmed, Collections.<ItalicSpan>emptyList());
        }
        List<ItalicSpan> adjusted = new ArrayList<>(spans.size());
        for (int i = 0; i < spans.size(); i++) {
            ItalicSpan sp = spans.get(i);
            int s = Math.max(0, Math.min(trimmedLen, sp.start - lead));
            int e = Math.max(s, Math.min(trimmedLen, sp.end - lead));
            if (e > s) adjusted.add(new ItalicSpan(s, e));
        }
        return new ParsedText(trimmed, Collections.unmodifiableList(adjusted));
    }

    private static void appendDecoded(String s, int from, int to, StringBuilder out) {
        int p = from;
        while (p < to && out.length() < MAX_TEXT_CHARS) {
            int amp = s.indexOf('&', p);
            if (amp < 0 || amp >= to) {
                appendCapped(s, p, to, out);
                break;
            }
            if (amp > p) appendCapped(s, p, amp, out);
            if (out.length() >= MAX_TEXT_CHARS) break;
            int semi = s.indexOf(';', amp + 1);
            if (semi >= amp + 2 && semi < to && semi - amp <= 10) {
                String decoded = decodeEntity(s.substring(amp + 1, semi));
                if (decoded != null) {
                    appendCapped(decoded, 0, decoded.length(), out);
                    p = semi + 1;
                    continue;
                }
            }
            out.append('&');
            p = amp + 1;
        }
    }

    private static void appendCapped(String s, int from, int to, StringBuilder out) {
        int room = MAX_TEXT_CHARS - out.length();
        if (room <= 0) return;
        int end = Math.min(to, from + room);
        out.append(s, from, end);
    }

    private static String decodeEntity(String name) {
        if ("lt".equals(name)) return "<";
        if ("gt".equals(name)) return ">";
        if ("amp".equals(name)) return "&";
        if ("nbsp".equals(name)) return " ";
        if ("quot".equals(name)) return "\"";
        if ("apos".equals(name)) return "'";
        if (name.length() >= 2 && name.charAt(0) == '#') {
            try {
                int code;
                if (name.length() >= 3 && (name.charAt(1) == 'x' || name.charAt(1) == 'X')) {
                    code = Integer.parseInt(name.substring(2), 16);
                } else {
                    code = Integer.parseInt(name.substring(1), 10);
                }
                if (code >= 0x20 && code <= 0x10FFFF && code != 0x7F) {
                    return new String(Character.toChars(code));
                }
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        return null;
    }

    static long clampShiftMs(long ms) {
        return Math.max(OFFSET_MIN_MS, Math.min(OFFSET_MAX_MS, ms));
    }

    static long stepShiftMs(long currentMs, int dir) {
        if (dir == 0) return clampShiftMs(currentMs);
        long step = dir > 0 ? STEP_MS : -STEP_MS;
        return clampShiftMs(currentMs + step);
    }

    /** Formats a shift in ms like web/TV: "0.0 s", "+0.5 s", "\u22121.5 s". */
    static String formatShift(long shiftMs) {
        long clamped = clampShiftMs(shiftMs);
        double sec = clamped / 1000.0;
        String sign = clamped > 0 ? "+" : clamped < 0 ? "\u2212" : "";
        return String.format(Locale.ROOT, "%s%.1f s", sign, Math.abs(sec));
    }

    /**
     * Converts a media-time delta until the next cue boundary into a Handler delay in ms.
     * Returns null when there are no more cue changes ahead (0 wake-ups until a seek or shift change).
     */
    static Long wakeDelayMs(Long nextChangeInMs, float playbackSpeed) {
        if (nextChangeInMs == null) return null;
        float speed = (!Float.isNaN(playbackSpeed) && !Float.isInfinite(playbackSpeed) && playbackSpeed > 0f)
            ? playbackSpeed
            : 1f;
        long scaled = (long) Math.ceil(nextChangeInMs.longValue() / (double) speed);
        return Long.valueOf(Math.max(MIN_SLEEP_MS, scaled));
    }

    /**
     * Sorted cue index with prefix-max end times for O(log N) lookup (overlapping cues included) and exact
     * next-change timestamps.
     */
    static final class Index {
        static final Index EMPTY = new Index(Collections.<TimedCue>emptyList(), true);

        private final List<TimedCue> cues;
        private final long[] prefixMaxEnd;

        /**
         * Builds a cue index, or returns null when the file exceeds MAX_CUES or MAX_TOTAL_TEXT_CHARS
         * so an oversized subtitle is refused rather than silently cut short.
         */
        static Index tryCreate(List<TimedCue> input) {
            if (input == null || input.isEmpty()) return EMPTY;
            List<TimedCue> copy = new ArrayList<>(Math.min(input.size(), MAX_CUES));
            int totalChars = 0;
            for (int i = 0; i < input.size(); i++) {
                TimedCue c = input.get(i);
                if (c == null || c.startMs < 0L || c.endMs <= c.startMs || c.text == null || c.text.isEmpty()) {
                    continue;
                }
                if (copy.size() >= MAX_CUES) return null;
                totalChars += c.text.length();
                if (totalChars > MAX_TOTAL_TEXT_CHARS) return null;
                copy.add(c);
            }
            return new Index(copy, true);
        }

        private Index(List<TimedCue> validated, boolean unused) {
            List<TimedCue> copy = new ArrayList<>(validated);
            Collections.sort(copy, new Comparator<TimedCue>() {
                @Override
                public int compare(TimedCue a, TimedCue b) {
                    return Long.compare(a.startMs, b.startMs);
                }
            });
            this.cues = Collections.unmodifiableList(copy);
            this.prefixMaxEnd = new long[copy.size()];
            long maxEnd = Long.MIN_VALUE;
            for (int i = 0; i < copy.size(); i++) {
                long e = copy.get(i).endMs;
                if (e > maxEnd) maxEnd = e;
                this.prefixMaxEnd[i] = maxEnd;
            }
        }

        boolean isEmpty() {
            return cues.isEmpty();
        }

        int size() {
            return cues.size();
        }

        /**
         * Cue clock inside the subtitle file:
         * player position + repackaged stream start offset - timing shift.
         * Positive shift means subtitles appear later.
         */
        static long cueTimeMs(long playerPositionMs, long startOffsetMs, long shiftMs) {
            return Math.max(0L, playerPositionMs) + Math.max(0L, startOffsetMs) - shiftMs;
        }

        Evaluation evaluate(long playerPositionMs, long startOffsetMs, long shiftMs) {
            if (cues.isEmpty()) {
                return new Evaluation(Collections.<TimedCue>emptyList(), null);
            }
            long t = cueTimeMs(playerPositionMs, startOffsetMs, shiftMs);

            // Binary search for the first cue with startMs > t
            int lo = 0;
            int hi = cues.size();
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (cues.get(mid).startMs <= t) lo = mid + 1;
                else hi = mid;
            }
            int upper = lo;

            List<TimedCue> activeRev = new ArrayList<>(2);
            int i = upper - 1;
            while (i >= 0 && prefixMaxEnd[i] > t) {
                TimedCue c = cues.get(i);
                if (c.endMs > t) activeRev.add(c);
                i--;
            }
            List<TimedCue> active;
            if (activeRev.isEmpty()) {
                active = Collections.emptyList();
            } else if (activeRev.size() == 1) {
                active = Collections.singletonList(activeRev.get(0));
            } else {
                Collections.reverse(activeRev);
                active = Collections.unmodifiableList(activeRev);
            }

            Long nextBoundary = upper < cues.size() ? Long.valueOf(cues.get(upper).startMs) : null;
            for (int k = 0; k < active.size(); k++) {
                long end = active.get(k).endMs;
                if (nextBoundary == null || end < nextBoundary.longValue()) {
                    nextBoundary = Long.valueOf(end);
                }
            }
            Long nextInMs = nextBoundary == null ? null : Long.valueOf(Math.max(1L, nextBoundary.longValue() - t));
            return new Evaluation(active, nextInMs);
        }
    }
}
