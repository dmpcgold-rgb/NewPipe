package org.schabi.newpipe.player;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class GoldDubProgressTest {
    @Test
    public void endsAtNinetyNineUntilPlayable() {
        assertEquals(0, GoldDubProgress.percent(0, 0));
        assertEquals(1, GoldDubProgress.percent(10, -1));
        assertEquals(50, GoldDubProgress.percent(10, 5));
        assertEquals(99, GoldDubProgress.percent(10, 11));
    }

    @Test
    public void doesNotInventAnEstimateDuringSetupOrAfterSynthesis() {
        assertEquals(-1, GoldDubProgress.remainingSeconds(10, 0, 20_000));
        assertEquals(-1, GoldDubProgress.remainingSeconds(10, 2, 20_000));
        assertEquals(-1, GoldDubProgress.remainingSeconds(10, 4, 200));
        assertEquals(-1, GoldDubProgress.remainingSeconds(10, 10, 20_000));
    }

    @Test
    public void measuresRemainingWorkAndRoundsUp() {
        assertEquals(120, GoldDubProgress.remainingSeconds(20, 10, 120_000));
        assertEquals(27, GoldDubProgress.remainingSeconds(12, 4, 13_400));
        assertTrue(GoldDubProgress.remainingSeconds(8, 7, 1500) > 0);
    }
}
