package org.schabi.newpipe.player;

/** Reject asynchronous subtitle results from earlier cues, video items or language choices. */
public final class GoldCaptionSequence {
    private long revision;

    public long advance() {
        return ++revision;
    }

    public boolean isCurrent(final long ticket) {
        return revision == ticket;
    }
}
