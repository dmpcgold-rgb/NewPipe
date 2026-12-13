package org.schabi.newpipe.player;

import java.util.ArrayList;
import java.util.List;

/** Timed ASR lines are complete utterances, not rolling captions to be deduplicated. */
public final class GoldAsrCuePlan {
    private GoldAsrCuePlan() {
    }

    public static List<GoldDubPlan.Block> blocks(final String[] fields, final long inputStart,
                                                  final long from, final long until,
                                                  final long mediaEnd) {
        final List<GoldDubPlan.Block> blocks = new ArrayList<>();
        long previousEnd = from;
        for (int i = 1; i + 2 < fields.length; i += 3) {
            final long start = inputStart + Long.parseLong(fields[i]);
            final long end = Math.min(mediaEnd, inputStart + Long.parseLong(fields[i + 1]));
            final long middle = start + (end - start) / 2;
            final long visibleStart = Math.max(start, previousEnd);
            final long visibleEnd = Math.min(end, until);
            final String text = fields[i + 2].trim();
            // The neighboring recognition window gets the utterance on the other side.
            final boolean nonSpeech = (text.startsWith("[") && text.endsWith("]"))
                    || (text.startsWith("(") && text.endsWith(")"))
                    || text.equals("♪") || text.equals("♫");
            if (end > start && middle >= from && middle < until && visibleEnd > visibleStart
                    && !text.isBlank() && !nonSpeech) {
                blocks.add(new GoldDubPlan.Block(visibleStart, visibleEnd, text, ""));
                previousEnd = visibleEnd;
            }
        }
        return blocks;
    }
}
