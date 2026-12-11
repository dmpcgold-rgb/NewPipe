package org.schabi.newpipe.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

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
    @Test
    public void preservesAdvanceAndClearEventsOnSeek() {
        final GoldCaptionTimeline provider = new GoldCaptionTimeline(Arrays.asList(
                new GoldCaptionTimeline.Entry(2_000, "Eins"),
                new GoldCaptionTimeline.Entry(3_000, "Eins\nZwei"),
                new GoldCaptionTimeline.Entry(4_000, "")));
        assertTrue(provider.hasText());
        assertTrue(provider.activeAt(1_999).isEmpty());
        assertEquals(List.of("Eins"), provider.activeAt(2_000));
        assertEquals(List.of("Eins\nZwei"), provider.activeAt(3_000));
        assertTrue(provider.activeAt(4_000).isEmpty());
        assertEquals(List.of("Eins"), provider.activeAt(2_500));
    }
}
