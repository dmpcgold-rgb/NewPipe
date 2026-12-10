package org.schabi.newpipe.player;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GoldCaptionSequenceTest {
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
