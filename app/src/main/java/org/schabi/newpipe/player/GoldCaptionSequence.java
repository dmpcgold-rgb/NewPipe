package org.schabi.newpipe.player;

import java.util.LinkedHashMap;
import java.util.Map;

/** Current cue revision and short-lived rolling display state. */
public final class GoldCaptionSequence {
    private static final long RETIRED_MS = 2_500;
    private static final int MAX_RETIRED = 10;
    private static final int SHORT_LINE = 34;
    private long revision;
    private final Map<String, Long> retired = new LinkedHashMap<>();
    private String activeSource = "";
    private String upper = "";
    private String lower = "";
    private long lastSourceMs = -1;

    public long advance() {
        return ++revision;
    }

    public boolean isCurrent(final long ticket) {
        return revision == ticket;
    }

    /** Ignore a repeated callback or a recently superseded multi-word cue. */
    public boolean acceptSource(final String source, final long timeMs) {
        if (timeMs < lastSourceMs) {
            return false;
        }
        lastSourceMs = timeMs;
        if (source.equals(activeSource)) {
            return false;
        }
        final Long retiredAt = retired.get(source);
        if (retiredAt != null && timeMs - retiredAt <= RETIRED_MS) {
            return false;
        }
        // Do not suppress brief phrases that may genuinely be spoken twice.
        if (activeSource.split(" ").length >= 3) {
            retired.remove(activeSource);
            retired.put(activeSource, timeMs);
            if (retired.size() > MAX_RETIRED) {
                retired.remove(retired.keySet().iterator().next());
            }
        }
        activeSource = source;
        return true;
    }

    /**
     * A still-visible short line may move up once. A cleared line cannot come
     * back as context, and long chunks are never truncated to make room.
     */
    public String roll(final String text) {
        if (text.isEmpty()) {
            clearVisible();
        } else if (text.equals(lower)) {
            // A second source callback or cache completion must not scroll twice.
        } else if (text.indexOf('\n') >= 0 || text.length() > SHORT_LINE) {
            upper = "";
            lower = text;
        } else if (!lower.isEmpty() && text.startsWith(lower + " ")) {
            // Extending the current line does not retire and repeat that line.
            lower = text;
        } else {
            upper = lower.length() <= SHORT_LINE && lower.indexOf('\n') < 0
                    && !lower.startsWith(text + " ") ? lower : "";
            lower = text;
        }
        return upper.isEmpty() ? lower : upper + "\n" + lower;
    }

    public void clearVisible() {
        upper = "";
        lower = "";
    }

    public void resetPlayback() {
        advance();
        retired.clear();
        activeSource = "";
        lastSourceMs = -1;
        clearVisible();
    }
}
