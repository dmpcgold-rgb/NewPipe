package org.schabi.newpipe.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Arrays;

public final class GoldCaptionTimelineTest {
    private final GoldCaptionTimeline timeline = new GoldCaptionTimeline(Arrays.asList(
            new GoldCaptionTimeline.Entry(10_000, "Second phrase"),
            new GoldCaptionTimeline.Entry(2_000, "First phrase"),
            new GoldCaptionTimeline.Entry(41_000, "Far ahead")));

    @Test
    public void selectsByTimeAndSkipsTextsAlreadyPrepared() {
        assertEquals("First phrase", timeline.next(1_000, text -> false));
        assertEquals("Second phrase", timeline.next(1_000, "First phrase"::equals));
    }

    @Test
    public void readsNearNewPositionAfterSeekAndNotBeyondWindow() {
        assertEquals("Far ahead", timeline.next(40_000, text -> false));
        assertNull(timeline.next(21_000, text -> false));
        assertEquals("First phrase", timeline.next(0, text -> false));
    }
}
