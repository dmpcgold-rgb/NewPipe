package org.schabi.newpipe.player;

/** Work completed since synthesis started, excluding unknown setup/download time. */
public final class GoldDubProgress {
    public static final long UNKNOWN_SECONDS = -1;
    private static final long MIN_SAMPLE_MS = 1500;
    private static final int MIN_SAMPLE_BLOCKS = 3;

    private GoldDubProgress() {
    }

    public static int percent(final int total, final int done) {
        if (total <= 0) {
            return 0;
        }
        // Never show 100 until the Android player has prepared the audio.
        return 1 + (int) (98L * Math.min(total, Math.max(0, done)) / total);
    }

    public static long remainingSeconds(final int total, final int done, final long elapsedMs) {
        if (total <= 0 || done >= total) {
            return UNKNOWN_SECONDS;
        }
        if (done < MIN_SAMPLE_BLOCKS || elapsedMs < MIN_SAMPLE_MS) {
            return UNKNOWN_SECONDS;
        }
        final double estimate = (elapsedMs / 1000.0) * (total - done) / done;
        return Math.max(1, (long) Math.ceil(estimate));
    }
}
