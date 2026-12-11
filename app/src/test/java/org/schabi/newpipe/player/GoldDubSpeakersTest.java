package org.schabi.newpipe.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public final class GoldDubSpeakersTest {
    @Test
    public void explicitVoiceLabelsPersistAcrossTurnsWithoutGuessing() {
        final String vtt = "WEBVTT\n\n"
                + "00:00:01.000 --> 00:00:02.000\n<v Alex>First line\n\n"
                + "00:00:02.000 --> 00:00:03.000\n<v Ben>Second line\n\n"
                + "00:00:04.000 --> 00:00:06.000\n<v Alex>Return\n\n"
                + "00:00:07.000 --> 00:00:08.000\nJust ordinary words";
        final GoldDubSpeakers names = GoldDubSpeakers.parse(vtt);
        assertEquals("Alex", names.at(1100));
        assertEquals("Ben", names.at(2250));
        assertEquals("", names.at(3250));
        assertEquals("Alex", names.at(4250));
        assertEquals("", names.at(7250));
        assertEquals(0, names.slot(names.at(1100), 2));
        assertEquals(1, names.slot(names.at(2250), 2));
        assertEquals(0, names.slot(names.at(4250), 2));
        final GoldCaptionTimeline timeline = new GoldCaptionTimeline(Arrays.asList(
                new GoldCaptionTimeline.Entry(1000, "One line"),
                new GoldCaptionTimeline.Entry(2000, "Another new line"),
                new GoldCaptionTimeline.Entry(3000, "")), names);
        assertEquals(2, timeline.dubBlocks(6000).size());
        assertEquals("Ben", timeline.dubBlocks(6000).get(1).speaker);
    }

    @Test
    public void sameSpeakerCanRollButDifferentOverlappingVoicesAreNotAssigned() {
        final GoldDubSpeakers names = GoldDubSpeakers.parse("WEBVTT\n\n"
                + "00:00:01.000 --> 00:00:02.000\n<v Alex>A\n\n"
                + "00:00:01.500 --> 00:00:02.500\n<v Alex>A B\n\n"
                + "00:00:03.000 --> 00:00:04.000\n<v Alex>C\n\n"
                + "00:00:03.500 --> 00:00:04.500\n<v Ben>D");
        assertEquals("Alex", names.at(2200));
        assertEquals("", names.at(3550));
    }

    @Test
    public void incompleteGermanCaptionCannotReplaceMoreCompleteOriginal() {
        final GoldCaptionTimeline source = new GoldCaptionTimeline(Arrays.asList(
                new GoldCaptionTimeline.Entry(1000, "First line is present"),
                new GoldCaptionTimeline.Entry(2600, ""),
                new GoldCaptionTimeline.Entry(4100, "Second line is present"),
                new GoldCaptionTimeline.Entry(5700, "")));
        final GoldCaptionTimeline german = new GoldCaptionTimeline(Arrays.asList(
                new GoldCaptionTimeline.Entry(1000, "Erste Zeile"),
                new GoldCaptionTimeline.Entry(2600, "")));
        final GoldCaptionTimeline full = new GoldCaptionTimeline(Arrays.asList(
                new GoldCaptionTimeline.Entry(1000, "Erste Zeile"),
                new GoldCaptionTimeline.Entry(2600, ""),
                new GoldCaptionTimeline.Entry(4100, "Zweite Zeile"),
                new GoldCaptionTimeline.Entry(5700, "")));
        assertFalse(german.covers(source, 6000));
        assertTrue(full.covers(source, 6000));
    }
}
