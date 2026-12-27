package com.jellytip.phone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class IptvSubCuesTest {

    private static IptvSubCues.TimedCue cue(long startMs, long endMs, String text) {
        IptvSubCues.TimedCue c = IptvSubCues.TimedCue.fromRaw(startMs, endMs, text);
        assertNotNull(c);
        return c;
    }

    private static IptvSubCues.Index mustIndex(List<IptvSubCues.TimedCue> cues) {
        IptvSubCues.Index index = IptvSubCues.Index.tryCreate(cues);
        assertNotNull(index);
        return index;
    }

    @Test
    public void cueSelectionAndExactNextChangeAcrossBoundaries() {
        // Deliberately unsorted input to verify sorting
        IptvSubCues.Index index = mustIndex(Arrays.asList(
            cue(20_000L, 24_000L, "Third line"),
            cue(5_000L, 8_000L, "First line"),
            cue(10_000L, 14_000L, "Second line")
        ));

        // Before first cue: nothing active, wakes up exactly at 5_000 ms
        IptvSubCues.Evaluation before = index.evaluate(2_000L, 0L, 0L);
        assertTrue(before.active.isEmpty());
        assertEquals(Long.valueOf(3_000L), before.nextChangeInMs);

        // Exact start is inclusive; wakes up at end (8_000 ms)
        IptvSubCues.Evaluation atStart = index.evaluate(5_000L, 0L, 0L);
        assertEquals(1, atStart.active.size());
        assertEquals("First line", atStart.active.get(0).text);
        assertEquals(Long.valueOf(3_000L), atStart.nextChangeInMs);

        // Exact end is exclusive; wakes up at next cue start (10_000 ms)
        IptvSubCues.Evaluation atEnd = index.evaluate(8_000L, 0L, 0L);
        assertTrue(atEnd.active.isEmpty());
        assertEquals(Long.valueOf(2_000L), atEnd.nextChangeInMs);

        // Past all cues: nothing active, nextChangeInMs is null (no wake-up scheduled)
        IptvSubCues.Evaluation after = index.evaluate(30_000L, 0L, 0L);
        assertTrue(after.active.isEmpty());
        assertNull(after.nextChangeInMs);
    }

    @Test
    public void overlappingCuesPreserveOrderAndWakeAtEarliestBoundary() {
        IptvSubCues.Index index = mustIndex(Arrays.asList(
            cue(1_000L, 10_000L, "Narrator"),
            cue(3_000L, 5_000L, "Speaker A"),
            cue(4_000L, 7_000L, "Speaker B")
        ));

        // At 2_000 ms: Narrator active, next change is Speaker A starting at 3_000 ms
        IptvSubCues.Evaluation e1 = index.evaluate(2_000L, 0L, 0L);
        assertEquals(1, e1.active.size());
        assertEquals("Narrator", e1.active.get(0).text);
        assertEquals(Long.valueOf(1_000L), e1.nextChangeInMs);

        // At 4_200 ms: all three active in start order, earliest boundary is Speaker A ending at 5_000 ms
        IptvSubCues.Evaluation e2 = index.evaluate(4_200L, 0L, 0L);
        assertEquals(3, e2.active.size());
        assertEquals("Narrator", e2.active.get(0).text);
        assertEquals("Speaker A", e2.active.get(1).text);
        assertEquals("Speaker B", e2.active.get(2).text);
        assertEquals(Long.valueOf(800L), e2.nextChangeInMs);

        // At 6_000 ms: Narrator and Speaker B still active, next boundary is Speaker B ending at 7_000 ms
        IptvSubCues.Evaluation e3 = index.evaluate(6_000L, 0L, 0L);
        assertEquals(2, e3.active.size());
        assertEquals("Narrator", e3.active.get(0).text);
        assertEquals("Speaker B", e3.active.get(1).text);
        assertEquals(Long.valueOf(1_000L), e3.nextChangeInMs);
    }

    @Test
    public void shiftAndRepackagedStartOffsetApplyTogether() {
        IptvSubCues.Index index = mustIndex(Collections.singletonList(
            cue(612_000L, 616_000L, "Ten minutes in")
        ));

        // Repackaged stream starts at 10:00 (600_000 ms); player is 13 s into stream -> 613 s in film
        IptvSubCues.Evaluation directRemux = index.evaluate(13_000L, 600_000L, 0L);
        assertEquals(1, directRemux.active.size());
        assertEquals("Ten minutes in", directRemux.active.get(0).text);
        assertEquals(Long.valueOf(3_000L), directRemux.nextChangeInMs);

        // Positive shift (+2.0 s = subtitles later): at 13 s in stream, cueTime is 611 s -> not active yet, wakes in 1 s
        IptvSubCues.Evaluation delayed = index.evaluate(13_000L, 600_000L, 2_000L);
        assertTrue(delayed.active.isEmpty());
        assertEquals(Long.valueOf(1_000L), delayed.nextChangeInMs);

        // At 15 s in stream with +2.0 s shift: cueTime is 613 s -> active
        IptvSubCues.Evaluation delayedActive = index.evaluate(15_000L, 600_000L, 2_000L);
        assertEquals(1, delayedActive.active.size());

        // Negative shift (-2.0 s = subtitles earlier): at 11 s in stream, cueTime is 613 s -> active
        IptvSubCues.Evaluation earlier = index.evaluate(11_000L, 600_000L, -2_000L);
        assertEquals(1, earlier.active.size());

        // Negative player position clamped to 0, positive shift can push cueTime negative before cue 0
        IptvSubCues.Index zeroCue = mustIndex(Collections.singletonList(cue(0L, 3_000L, "Start")));
        IptvSubCues.Evaluation negClock = zeroCue.evaluate(500L, 0L, 2_000L);
        assertTrue(negClock.active.isEmpty());
        assertEquals(Long.valueOf(1_500L), negClock.nextChangeInMs);
    }

    @Test
    public void wakeDelayScalesByPlaybackSpeedAndHonorsMinimumFloor() {
        assertNull(IptvSubCues.wakeDelayMs(null, 1f));
        assertEquals(Long.valueOf(2_000L), IptvSubCues.wakeDelayMs(2_000L, 1f));
        assertEquals(Long.valueOf(1_000L), IptvSubCues.wakeDelayMs(2_000L, 2f));
        assertEquals(Long.valueOf(4_000L), IptvSubCues.wakeDelayMs(2_000L, 0.5f));
        assertEquals(Long.valueOf(IptvSubCues.MIN_SLEEP_MS), IptvSubCues.wakeDelayMs(5L, 1f));
        // Invalid speed falls back to 1.0x
        assertEquals(Long.valueOf(500L), IptvSubCues.wakeDelayMs(500L, 0f));
        assertEquals(Long.valueOf(500L), IptvSubCues.wakeDelayMs(500L, Float.NaN));
    }

    @Test
    public void shiftSteppingClampingAndFormattingMatchServerLimits() {
        assertEquals(500L, IptvSubCues.stepShiftMs(0L, 1));
        assertEquals(-500L, IptvSubCues.stepShiftMs(0L, -1));
        assertEquals(120_000L, IptvSubCues.stepShiftMs(120_000L, 1));
        assertEquals(-120_000L, IptvSubCues.stepShiftMs(-120_000L, -1));
        assertEquals(120_000L, IptvSubCues.clampShiftMs(999_999L));
        assertEquals(-120_000L, IptvSubCues.clampShiftMs(-999_999L));

        assertEquals("0.0 s", IptvSubCues.formatShift(0L));
        assertEquals("+0.5 s", IptvSubCues.formatShift(500L));
        assertEquals("\u22121.5 s", IptvSubCues.formatShift(-1_500L));
    }

    @Test
    public void untrustedSubtitleTextAllowsOnlyPlainTextAndBareItalics() {
        IptvSubCues.ParsedText simple = IptvSubCues.parseText("Hello <i>Harbour</i> world");
        assertEquals("Hello Harbour world", simple.text);
        assertEquals(Collections.singletonList(new IptvSubCues.ItalicSpan(6, 13)), simple.italics);

        // Multi-line italics and trimmed outer whitespace keep span indices aligned
        IptvSubCues.ParsedText multi = IptvSubCues.parseText("  <i>Line one\r\nLine two</i>\nPlain  ");
        assertEquals("Line one\nLine two\nPlain", multi.text);
        assertEquals(Collections.singletonList(new IptvSubCues.ItalicSpan(0, 17)), multi.italics);

        // Unclosed italic extends cleanly to end
        IptvSubCues.ParsedText unclosed = IptvSubCues.parseText("<i>Whisper");
        assertEquals("Whisper", unclosed.text);
        assertEquals(Collections.singletonList(new IptvSubCues.ItalicSpan(0, 7)), unclosed.italics);

        // Attribute-bearing tags and script tags never produce italic spans
        IptvSubCues.ParsedText xss = IptvSubCues.parseText("<script>alert(1)</script> <i onclick=bad>nope</i>");
        assertEquals("<script>alert(1)</script> <i onclick=bad>nope", xss.text);
        assertTrue(xss.italics.isEmpty());

        // Escaped italic tags decode after tag scanning so they render literally without italics
        IptvSubCues.ParsedText escaped = IptvSubCues.parseText("&lt;i&gt;literal&lt;/i&gt; &amp; &#39;ok&#39;");
        assertEquals("<i>literal</i> & 'ok'", escaped.text);
        assertTrue(escaped.italics.isEmpty());

        // Control chars stripped and empty/bad/negative-start cues dropped
        assertNull(IptvSubCues.TimedCue.fromRaw(-1L, 1_000L, "Missing start"));
        assertNull(IptvSubCues.TimedCue.fromRaw(-500L, -100L, "Both negative"));
        assertNull(IptvSubCues.TimedCue.fromRaw(5_000L, 5_000L, "Zero length"));
        assertNull(IptvSubCues.TimedCue.fromRaw(5_000L, 4_000L, "Reversed"));
        assertNull(IptvSubCues.TimedCue.fromRaw(1_000L, 2_000L, "\u0000  \r\n "));

        // Single over-long cue is shortened to MAX_TEXT_CHARS (and hostile raw strings stay bounded)
        StringBuilder huge = new StringBuilder(25_000);
        for (int i = 0; i < 25_000; i++) huge.append('a');
        IptvSubCues.ParsedText shortened = IptvSubCues.parseText(huge.toString());
        assertEquals(IptvSubCues.MAX_TEXT_CHARS, shortened.text.length());

        StringBuilder nuls = new StringBuilder(40_000);
        for (int i = 0; i < 40_000; i++) nuls.append('\u0000');
        nuls.append("after");
        assertEquals("", IptvSubCues.parseText(nuls.toString()).text);
    }

    @Test
    public void indexAcceptsLongThreeHourFilmAndRefusesFilesOverCueOrCharBudget() {
        // Real 3-hour film with 3,000 dialogue lines fits comfortably with every line intact
        StringBuilder line = new StringBuilder(100);
        for (int i = 0; i < 100; i++) line.append('x');
        String hundred = line.toString();
        List<IptvSubCues.TimedCue> film = new ArrayList<>(3_000);
        for (int i = 0; i < 3_000; i++) {
            film.add(cue(i * 3_500L, i * 3_500L + 2_500L, hundred));
        }
        IptvSubCues.Index filmIndex = IptvSubCues.Index.tryCreate(film);
        assertNotNull(filmIndex);
        assertEquals(3_000, filmIndex.size());

        // Whole file over MAX_CUES is refused (never silently cut short)
        List<IptvSubCues.TimedCue> tooMany = new ArrayList<>(IptvSubCues.MAX_CUES + 1);
        for (int i = 0; i < IptvSubCues.MAX_CUES + 1; i++) {
            tooMany.add(cue(i * 100L, i * 100L + 50L, "L" + i));
        }
        assertNull(IptvSubCues.Index.tryCreate(tooMany));

        // Whole file over MAX_TOTAL_TEXT_CHARS is refused (never silently cut short)
        StringBuilder maxCue = new StringBuilder(IptvSubCues.MAX_TEXT_CHARS);
        for (int i = 0; i < IptvSubCues.MAX_TEXT_CHARS; i++) maxCue.append('z');
        String thousand = maxCue.toString();
        int overBudgetCount = (IptvSubCues.MAX_TOTAL_TEXT_CHARS / IptvSubCues.MAX_TEXT_CHARS) + 1;
        List<IptvSubCues.TimedCue> tooLarge = new ArrayList<>(overBudgetCount);
        for (int i = 0; i < overBudgetCount; i++) {
            tooLarge.add(cue(i * 100L, i * 100L + 50L, thousand));
        }
        assertNull(IptvSubCues.Index.tryCreate(tooLarge));
    }
}
