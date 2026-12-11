package org.schabi.newpipe.player;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class GoldCaptionFlowTest {
    @Test
    public void disambiguatesFilmWordsButLeavesNonFilmUsesAlone() {
        assertEquals("We filmed the pilot episode after the process of selecting actors.",
                GoldCaptionFlow.translationInput("We shot the pilot episode after the casting process."));
        assertEquals("They are filming an episode next Tuesday.",
                GoldCaptionFlow.translationInput("They are shooting an episode next Tuesday."));
        assertEquals("She shot a photo of a casting foundry.",
                GoldCaptionFlow.translationInput("She shot a photo of a casting foundry."));
    }

    @Test
    public void trimsOnlySubstantialRollingOverlapAndDoesNotRetrimRepeatedCallback() {
        final GoldCaptionFlow flow = new GoldCaptionFlow();
        flow.accept("I think we know how they made this", 1000);
        final String rolling = "how they made this during the first episode.";
        assertEquals("during the first episode.", flow.accept(rolling, 2600));
        assertEquals("during the first episode.", flow.accept(rolling, 2600));
    }

    @Test
    public void keepsShortContinuationAndLegitimateRepeatedStarts() {
        final GoldCaptionFlow flow = new GoldCaptionFlow();
        flow.accept("We spent several days rehearsing that scene", 1000);
        assertEquals("several days rehearsing that scene in Vancouver",
                flow.accept("several days rehearsing that scene in Vancouver", 2500));
        final String next = "several days rehearsing that scene felt like a lifetime";
        assertEquals(next, flow.accept(next, 4000));
    }

    @Test
    public void silenceAndBackwardSeekResetRollingOverlap() {
        final GoldCaptionFlow flow = new GoldCaptionFlow();
        final String first = "I think we know how they made this";
        final String rolling = "how they made this during the first episode.";
        flow.accept(first, 4000);
        assertEquals(rolling, flow.accept(rolling, 1000));
        flow.accept(first, 2000);
        flow.reset();
        assertEquals(rolling, flow.accept(rolling, 3500));
        flow.accept(first, 4000);
        assertEquals(rolling, flow.accept(rolling, 9500));
    }
    @Test
    public void nearbyTvContextDisambiguatesWithoutAddingWordsFromNeighbour() {
        assertEquals("He was hired for the job.", GoldCaptionFlow.translationInput(
                "He got the gig.", "They auditioned for the show."));
        assertEquals("I met the president of the television broadcaster.",
                GoldCaptionFlow.translationInput("I met the network president.",
                        "We recorded a television episode."));
        assertEquals("He got the gig.", GoldCaptionFlow.translationInput(
                "He got the gig.", "He plays music at weddings."));
    }
}
