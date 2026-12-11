package org.schabi.newpipe.player;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GoldCaptionSequenceTest {
    @Test
    public void repeatedCallbackAndRetiredLineCannotJumpBack() {
        final GoldCaptionSequence sequence = new GoldCaptionSequence();
        assertTrue(sequence.acceptSource("This is the first line", 1000));
        assertFalse(sequence.acceptSource("This is the first line", 1050));
        assertTrue(sequence.acceptSource("Here comes the second line", 1800));
        assertFalse(sequence.acceptSource("This is the first line", 1900));
        assertTrue(sequence.acceptSource("", 2600));
        assertFalse(sequence.acceptSource("This is the first line", 2700));
        assertTrue(sequence.acceptSource("This is the first line", 5000));
    }

    @Test
    public void actualSeekAndBriefRepeatedSpeechAreAllowed() {
        final GoldCaptionSequence sequence = new GoldCaptionSequence();
        assertTrue(sequence.acceptSource("The initial spoken phrase", 1000));
        assertTrue(sequence.acceptSource("Yes.", 2000));
        assertFalse(sequence.acceptSource("The initial spoken phrase", 900));
        final long ticket = sequence.advance();
        sequence.resetPlayback();
        assertFalse(sequence.isCurrent(ticket));
        assertTrue(sequence.acceptSource("The initial spoken phrase", 900));
        assertTrue(sequence.acceptSource("Yes.", 1200));
        assertTrue(sequence.acceptSource("", 1500));
        assertTrue(sequence.acceptSource("Yes.", 1600));
    }

    @Test
    public void rollsInOrderExtendsNewLineAndDoesNotRecycleClearedContext() {
        final GoldCaptionSequence sequence = new GoldCaptionSequence();
        assertEquals("Zuerst kam das.", sequence.roll("Zuerst kam das."));
        assertEquals("Zuerst kam das.\nDanach hier", sequence.roll("Danach hier"));
        assertEquals("Zuerst kam das.\nDanach hier", sequence.roll("Danach hier"));
        assertEquals("Zuerst kam das.\nDanach hier der Rest",
                sequence.roll("Danach hier der Rest"));
        assertEquals("Danach hier der Rest\nZuletzt das.", sequence.roll("Zuletzt das."));
        assertEquals("", sequence.roll(""));
        assertEquals("Jetzt geht es weiter.", sequence.roll("Jetzt geht es weiter."));
    }

    @Test
    public void doesNotThrowAwayWordsToMakeSpaceForOldContext() {
        final GoldCaptionSequence sequence = new GoldCaptionSequence();
        sequence.roll("Voriger Satz.");
        final String longLine = "Eine längere Textpassage darf nicht zur Hälfte verschwinden.";
        assertEquals(longLine, sequence.roll(longLine));
    }

    @Test
    public void outOfOrderTranslationsCannotReplaceCurrentCaption() {
        final GoldCaptionSequence sequence = new GoldCaptionSequence();
        final long older = sequence.advance();
        final long newer = sequence.advance();
        assertTrue(sequence.isCurrent(newer));
        assertFalse(sequence.isCurrent(older));
    }

    @Test
    public void clearingCaptionsInvalidatesPendingTranslation() {
        final GoldCaptionSequence sequence = new GoldCaptionSequence();
        final long pending = sequence.advance();
        sequence.advance();
        assertFalse(sequence.isCurrent(pending));
    }
}
