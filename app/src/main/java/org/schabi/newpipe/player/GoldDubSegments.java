package org.schabi.newpipe.player;

import java.util.ArrayList;
import java.util.List;

/** Bounded, disjoint chunks that can play independently of later synthesis. */
public final class GoldDubSegments {
    private static final long MAX_GROUP_SPAN_MS = 25000;
    private static final int GROUP_LIMIT = 4;
    private static final int FIRST_GROUP_LIMIT = 2;

    private GoldDubSegments() {
    }

    public static List<Window> plan(final List<GoldDubPlan.Block> blocks,
                                    final long duration, final long currentPosition) {
        final List<Window> windows = new ArrayList<>();
        int first = 0;
        while (first + 1 < blocks.size()
                && endOf(blocks, first, duration) <= currentPosition) {
            first++;
        }
        for (int i = 0; i < blocks.size();) {
            final int from = i;
            final long start = blocks.get(i).fromMs;
            final int limit = from == first ? FIRST_GROUP_LIMIT : GROUP_LIMIT;
            do {
                i++;
            } while (i < blocks.size() && i != first && i - from < limit
                    && blocks.get(i).fromMs - start < MAX_GROUP_SPAN_MS);
            final long end = endOf(blocks, i - 1, duration);
            if (end > start) {
                windows.add(new Window(from, i, start, end));
            }
        }
        return windows;
    }

    private static long endOf(final List<GoldDubPlan.Block> blocks, final int i,
                              final long duration) {
        final long next = i + 1 < blocks.size() ? blocks.get(i + 1).fromMs : duration;
        return Math.min(next, Math.min(duration, blocks.get(i).toMs + 1400));
    }

    /** Prefer the next playable interval, then fill any skipped earlier intervals. */
    public static int next(final List<Window> windows, final boolean[] done, final long position) {
        int fallback = -1;
        for (int i = 0; i < windows.size(); i++) {
            if (!done[i]) {
                if (windows.get(i).end > position) {
                    return i;
                }
                if (fallback == -1) {
                    fallback = i;
                }
            }
        }
        return fallback;
    }

    public static final class Window {
        public final int first;
        public final int afterLast;
        public final long start;
        public final long end;

        Window(final int first, final int afterLast, final long start, final long end) {
            this.first = first;
            this.afterLast = afterLast;
            this.start = start;
            this.end = end;
        }
    }
}
