package com.jellytip.phone;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class TsRetimerTest {

    private static final int VIDEO = 256;
    private static final int AUDIO = 257;
    private static final long SEC = 90_000;

    private static byte[] pes(int pid, int stream, long time) {
        byte[] p = new byte[188];
        p[0] = 0x47;
        p[1] = (byte) (0x40 | (pid >> 8));
        p[2] = (byte) pid;
        p[3] = 0x10;
        p[6] = 1;
        p[7] = (byte) stream;
        p[10] = (byte) 0x80;
        p[11] = (byte) 0x80;
        p[12] = 5;
        p[13] = (byte) (0x21 | ((time >> 29) & 0x0e));
        p[14] = (byte) (time >> 22);
        p[15] = (byte) ((time >> 14) | 1);
        p[16] = (byte) (time >> 7);
        p[17] = (byte) ((time << 1) | 1);
        return p;
    }

    private static long time(byte[] d, int at) {
        int i = at + 13;
        return ((long) (d[i] & 0x0e) << 29) | ((d[i + 1] & 0xff) << 22) | ((d[i + 2] & 0xfe) << 14) | ((d[i + 3] & 0xff) << 7) | ((d[i + 4] & 0xfe) >> 1);
    }

    /** Video and audio every 40 ms from each start in turn; audio sits 100 ms behind the picture. */
    private static byte[] stream(long... starts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (long from : starts) {
            for (int i = 0; i < 50; i++) {
                long v = from + SEC + i * 3600;
                out.write(pes(VIDEO, 0xe0, v), 0, 188);
                out.write(pes(AUDIO, 0xc0, v - 9000), 0, 188);
            }
        }
        return out.toByteArray();
    }

    /** Fed in awkward chunk sizes, as a socket would. */
    private static byte[] retime(byte[] in, TsRetimer[] keep) throws IOException {
        ByteArrayInputStream s = new ByteArrayInputStream(in);
        TsRetimer r = new TsRetimer((b, o, l) -> s.read(b, o, Math.min(l, 301)));
        keep[0] = r;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[97];
        for (int n; (n = r.read(b, 0, b.length)) >= 0; ) out.write(b, 0, n);
        return out.toByteArray();
    }

    private static List<Long> times(byte[] d, int first) {
        List<Long> t = new ArrayList<>();
        for (int at = first; at + 188 <= d.length; at += 376) t.add(time(d, at));
        return t;
    }

    @Test
    public void steadyStreamIsUntouched() throws IOException {
        byte[] in = stream(0, 2 * SEC);
        assertArrayEquals(in, retime(in, new TsRetimer[1]));
    }

    @Test
    public void clockRestartsAreSmoothedAndSoundStaysInStep() throws IOException {
        TsRetimer[] r = new TsRetimer[1];
        byte[] out = retime(stream(3000 * SEC, 0, 0), r);
        List<Long> v = times(out, 0);
        List<Long> a = times(out, 188);
        for (int i = 1; i < v.size(); i++) {
            long step = v.get(i) - v.get(i - 1);
            assertEquals("video step " + i, true, step > 0 && step <= 3600);
        }
        for (int i = 0; i < v.size(); i++) assertEquals("sync " + i, 9000, v.get(i) - a.get(i));
        assertEquals(2, r[0].jumps);
    }

    @Test
    public void wrapOfTheClockIsNotAJump() throws IOException {
        TsRetimer[] r = new TsRetimer[1];
        long nearEnd = (1L << 33) - 2 * SEC;
        byte[] in = stream(nearEnd);
        assertArrayEquals(in, retime(in, r));
        assertEquals(0, r[0].jumps);
    }

    /** Picture every 40 ms; its sound arrives half a second after it, as in a real multiplex. */
    private static byte[] lagging(long... video) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < video.length; i++) {
            out.write(pes(VIDEO, 0xe0, video[i]), 0, 188);
            out.write(pes(AUDIO, 0xc0, video[Math.max(0, i - 12)]), 0, 188);
        }
        return out.toByteArray();
    }

    private static long[] ramp(long... starts) {
        long[] t = new long[starts.length * 100];
        for (int i = 0; i < t.length; i++) t[i] = starts[i / 100] + (i % 100) * 3600L;
        return t;
    }

    @Test
    public void aShortStepBackDoesNotPullTheSoundOutOfStep() throws IOException {
        long[] raw = ramp(100 * SEC, 102 * SEC); // the second run starts 2 s before the first ended
        byte[] in = lagging(raw);
        byte[] out = retime(in, new TsRetimer[1]);
        List<Long> v = times(out, 0), a = times(out, 188);
        for (int i = 12; i < v.size(); i++) assertEquals("sync " + i, v.get(i - 12).longValue(), a.get(i).longValue());
    }

    @Test
    public void oneStrayStampIsAbsorbed() throws IOException {
        long[] raw = ramp(100 * SEC);
        raw[50] -= 2 * SEC;
        List<Long> v = times(retime(lagging(raw), new TsRetimer[1]), 0);
        assertEquals("after the stray", raw[51], v.get(51).longValue());
    }

    @Test
    public void aTrackThatWasQuietIsNotMoved() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < 300; i++) {
            long t = 100 * SEC + i * 3600L;
            out.write(pes(VIDEO, 0xe0, t), 0, 188);
            if (i < 50 || i >= 200) out.write(pes(AUDIO, 0xc0, t), 0, 188);
        }
        TsRetimer[] r = new TsRetimer[1];
        assertArrayEquals(out.toByteArray(), retime(out.toByteArray(), r));
        assertEquals(0, r[0].jumps);
    }

    @Test
    public void aReopenedStreamKeepsTheCorrection() throws IOException {
        ByteArrayInputStream[] s = {new ByteArrayInputStream(stream(3000 * SEC, 0))};
        TsRetimer r = new TsRetimer((b, o, l) -> s[0].read(b, o, l));
        byte[] b = new byte[65536];
        while (r.read(b, 0, b.length) >= 0) {}
        s[0] = new ByteArrayInputStream(stream(2 * SEC));
        r.reopened();
        assertEquals(188, r.read(b, 0, 188));
        assertEquals("carries on", true, time(b, 0) > 3000 * SEC);
    }

    @Test
    public void aTrackThatAppearsAfterAStrayStampStaysInStep() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < 100; i++) {
            long t = 100 * SEC + i * 3600L;
            out.write(pes(VIDEO, 0xe0, i == 50 ? t - 10 * SEC : t), 0, 188);
            if (i == 50) out.write(pes(AUDIO, 0xc0, t), 0, 188);
        }
        byte[] d = retime(out.toByteArray(), new TsRetimer[1]);
        assertEquals("new track", time(out.toByteArray(), 51 * 188), time(d, 51 * 188));
    }

    @Test
    public void junkAndAPartPacketPassThrough() throws IOException {
        byte[] in = new byte[1000];
        for (int i = 0; i < in.length; i++) in[i] = (byte) (i % 31);
        assertArrayEquals(in, retime(in, new TsRetimer[1]));
    }
}
