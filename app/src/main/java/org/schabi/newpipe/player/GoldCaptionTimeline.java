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
    private final boolean containsText;
    private final GoldDubSpeakers speakers;

    public GoldCaptionTimeline(final List<Entry> entries) {
        this(entries, GoldDubSpeakers.parse(null));
    }

    public GoldCaptionTimeline(final List<Entry> entries, final GoldDubSpeakers speakers) {
        this.speakers = speakers;
        this.entries = new ArrayList<>(entries);
        this.entries.sort(Comparator.comparingLong(entry -> entry.startMs));
        containsText = entries.stream().anyMatch(entry -> !entry.text.isBlank());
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

    public boolean hasText() {
        return containsText;
    }

    /** Active texts at a playback time, including explicit empty (end-of-cue) events. */
    public List<String> activeAt(final long positionMs) {
        int low = 0;
        int high = entries.size();
        while (low < high) {
            final int mid = (low + high) >>> 1;
            if (entries.get(mid).startMs <= positionMs) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        final List<String> result = new ArrayList<>();
        if (low > 0) {
            final long time = entries.get(low - 1).startMs;
            int first = low - 1;
            while (first > 0 && entries.get(first - 1).startMs == time) {
                first--;
            }
            for (int i = first; i < low; i++) {
                final String text = entries.get(i).text;
                if (!text.isBlank()) {
                    result.add(text);
                }
            }
        }
        return result;
    }

    public List<GoldDubPlan.Block> dubBlocks(final long durationMs) {
        return GoldDubPlan.compile(entries, durationMs, speakers);
    }

    public boolean covers(final GoldCaptionTimeline source, final long durationMs) {
        final List<GoldDubPlan.Block> original = source.dubBlocks(durationMs);
        final List<GoldDubPlan.Block> translated = dubBlocks(durationMs);
        if (original.isEmpty() || translated.isEmpty()) {
            return false;
        }
        int j = 0;
        long sourceMs = 0;
        long coveredMs = 0;
        for (final GoldDubPlan.Block block : original) {
            sourceMs += block.toMs - block.fromMs;
            while (j < translated.size() && translated.get(j).toMs <= block.fromMs) {
                j++;
            }
            long blockCoverage = 0;
            for (int k = j; k < translated.size()
                    && translated.get(k).fromMs < block.toMs; k++) {
                final GoldDubPlan.Block other = translated.get(k);
                if (!block.speaker.isEmpty() && !block.speaker.equals(other.speaker)) {
                    // Keeping identities is more valuable than using a pre-translated track.
                    return false;
                }
                blockCoverage += Math.max(0, Math.min(block.toMs, other.toMs)
                        - Math.max(block.fromMs, other.fromMs));
            }
            if (blockCoverage < block.toMs - block.fromMs - 120) {
                return false;
            }
            coveredMs += blockCoverage;
        }
        return coveredMs * 100 >= sourceMs * 98;
    }

    public static final class Entry {
        final long startMs;
        final String text;

        public Entry(final long startMs, final String text) {
            this.startMs = startMs;
            this.text = text;
        }
    }
}
