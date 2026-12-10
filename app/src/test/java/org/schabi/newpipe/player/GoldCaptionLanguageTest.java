package org.schabi.newpipe.player;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GoldCaptionLanguageTest {
    @Test
    public void podcastLabelShownOnSamsungWorksWithoutExtractorMetadata() {
        final String actual = "english (auto-generated) (automatisch erzeugt)";
        assertEquals(actual, GoldCaptionLanguage.findEnglishTrack(List.of(actual), List.of())
                .orElseThrow());
        assertTrue(GoldCaptionLanguage.matches(actual,
                "English\u00a0(auto-generated) (Automatisch erzeugt)"));
    }

    @Test
    public void useActualTrackLabelCaseAndPreferVerifiedEnglish() {
        assertEquals("english (united states)", GoldCaptionLanguage.findEnglishTrack(
                List.of("english (auto-generated)", "english (united states)"),
                List.of("English (United States)")).orElseThrow());
    }

    @Test
    public void usesLanguageTagsAndLocalizedLabels() {
        for (final String name : List.of("en-us", "en", "EN-gb", "Englisch (automatisch erzeugt)")) {
            assertEquals(name, GoldCaptionLanguage.findEnglishTrack(List.of(name), List.of())
                    .orElseThrow());
        }
    }

    @Test
    public void doesNotTranslateForeignOrUndefinedTracks() {
        assertTrue(GoldCaptionLanguage.findEnglishTrack(
                java.util.Arrays.asList("German", "French (English subtitles unavailable)",
                        "enochian", "und", null), List.of("English")).isEmpty());
        assertFalse(GoldCaptionLanguage.matches(null, null));
    }
}
