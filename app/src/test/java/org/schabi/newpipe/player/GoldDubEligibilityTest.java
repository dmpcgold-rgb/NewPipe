package org.schabi.newpipe.player;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Locale;

public final class GoldDubEligibilityTest {
    @Test
    public void detectsGermanTrackFromLocaleIdAndNamedAutoDub() {
        assertTrue(GoldDubEligibility.isGermanAudio(Locale.GERMAN, "en.1", "Other"));
        assertTrue(GoldDubEligibility.isGermanAudio(null, "de-AT.4", null));
        assertTrue(GoldDubEligibility.isGermanAudio(null, "de.1", null));
        assertTrue(GoldDubEligibility.isGermanAudio(null, null, "German (auto-dubbed)"));
        assertTrue(GoldDubEligibility.isGermanAudio(null, null, "Deutsch – automatisch"));
        assertFalse(GoldDubEligibility.isGermanAudio(Locale.ENGLISH, "en.4", "English (original)"));
        assertFalse(GoldDubEligibility.isGermanAudio(null, "den.4", "Danish"));
    }

    @Test
    public void offersOnlyOnYoutubeWithAvailableInventoryAndWithoutGermanAudio() {
        assertTrue(GoldDubEligibility.offerFallback(true, true, false));
        assertFalse(GoldDubEligibility.offerFallback(false, true, false));
        assertFalse(GoldDubEligibility.offerFallback(true, false, false));
        assertFalse(GoldDubEligibility.offerFallback(true, true, true));
    }
}
