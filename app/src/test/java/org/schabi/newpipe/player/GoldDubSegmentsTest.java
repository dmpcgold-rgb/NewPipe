package org.schabi.newpipe.player;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class GoldDubSegmentsTest {
    private List<GoldDubPlan.Block> dialogue() {
        final List<GoldDubPlan.Block> blocks = new ArrayList<>();
        for (int i = 0; i < 80; i++) {
            blocks.add(new GoldDubPlan.Block(i * 5000L, i * 5000L + 3500, "Satz", ""));
        }
        return blocks;
    }

    @Test
    public void firstAudioNeedsTwoPhrasesNotTheWholeEpisode() {
        final List<GoldDubSegments.Window> windows = GoldDubSegments.plan(dialogue(), 400000, 0);
        final boolean[] done = new boolean[windows.size()];
        final GoldDubSegments.Window first = windows.get(GoldDubSegments.next(windows, done, 0));
        assertEquals(0, first.first);
        assertEquals(2, first.afterLast);
        assertTrue(first.end <= 10000);
        assertTrue(windows.size() > 2);
    }

    @Test
    public void startsCloseToCurrentPlaybackAndReprioritizesWhenSeeking() {
        final List<GoldDubSegments.Window> windows = GoldDubSegments.plan(
                dialogue(), 400000, 100000);
        final boolean[] done = new boolean[windows.size()];
        final int first = GoldDubSegments.next(windows, done, 100000);
        assertEquals(100000, windows.get(first).start);
        assertEquals(2, windows.get(first).afterLast - windows.get(first).first);
        done[first] = true;
        final int jump = GoldDubSegments.next(windows, done, 300000);
        assertTrue(windows.get(jump).start >= 280000);
        assertTrue(windows.get(jump).end > 300000);
        assertEquals(0, GoldDubSegments.next(windows, done, 500000));
    }

    @Test
    public void windowsNeverOverlapOrBridgeLongSilence() {
        final List<GoldDubPlan.Block> blocks = List.of(
                new GoldDubPlan.Block(100, 2000, "Anfang", ""),
                new GoldDubPlan.Block(40000, 43000, "Später", ""));
        final List<GoldDubSegments.Window> windows = GoldDubSegments.plan(blocks, 44000, 0);
        assertEquals(2, windows.size());
        assertTrue(windows.get(0).end < windows.get(1).start);
        assertEquals(44000, windows.get(1).end);
    }
}
