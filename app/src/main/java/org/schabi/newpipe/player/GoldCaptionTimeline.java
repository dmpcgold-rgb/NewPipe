package org.schabi.newpipe.player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/** Looks ahead without changing when an actual playback cue is shown. */
public final class GoldCaptionTimeline {
    private static final long LOOKAHEAD_MS = 9_000;
    private static final long RECENT_MS = 1_000;
    private static final int MAX_CANDIDATES = 32;
    private final List<Entry> entries;

    public GoldCaptionTimeline(final List<Entry> entries) {
        this.entries = new ArrayList<>(entries);
        this.entries.sort(Comparator.comparingLong(entry -> entry.startMs));
    }

    public String next(final long positionMs, final Predicate<String> alreadyHandled) {
        final long earliest = Math.max(0, positionMs - RECENT_MS);
        int low = 0;
        int high = entries.size();
        while (low < high) {
            final int mid = low + (high - low) / 2;
            if (entries.get(mid).startMs < earliest) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        for (int i = low; i < entries.size() && i - low < MAX_CANDIDATES; i++) {
            final Entry entry = entries.get(i);
            if (entry.startMs > positionMs + LOOKAHEAD_MS) {
                break;
            }
            if (!entry.text.isBlank() && !alreadyHandled.test(entry.text)) {
                return entry.text;
            }
        }
        return null;
    }

    public static final class Entry {
        private final long startMs;
        private final String text;

        public Entry(final long startMs, final String text) {
            this.startMs = startMs;
            this.text = text;
        }
    }
}
