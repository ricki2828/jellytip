package com.jellytip.phone;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class RxQuietTest {

    @Test
    public void growthResetsTheClock() {
        RxQuiet q = new RxQuiet();
        assertEquals(0, q.quietMs(100, 1_000));
        assertEquals(0, q.quietMs(200, 2_000));
        assertEquals(3_000, q.quietMs(200, 5_000));
        assertEquals(0, q.quietMs(300, 6_000));
    }

    @Test
    public void resetStartsAgain() {
        RxQuiet q = new RxQuiet();
        q.quietMs(100, 0);
        assertEquals(7_000, q.quietMs(100, 7_000));
        q.reset();
        assertEquals(0, q.quietMs(100, 8_000));
    }
}
