package org.schabi.newpipe.player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Turn rolling timed captions into ordered phrases, without reading the overlap twice. */
public final class GoldDubPlan {
    public static final long MAX_DURATION_MS = 60 * 60 * 1000L;
    private static final long MAX_PAUSE_MS = 700;
    private static final long MAX_PHRASE_MS = 9500;

    private GoldDubPlan() {
    }

    static List<Block> compile(final List<GoldCaptionTimeline.Entry> entries,
                               final long durationMs, final GoldDubSpeakers speakers) {
        final List<Block> output = new ArrayList<>();
        if (durationMs <= 0 || durationMs > MAX_DURATION_MS) {
            return output;
        }
        final StringBuilder phrase = new StringBuilder();
        long from = 0;
        long to = 0;
        String previous = "";
        String speaker = "";
        for (int i = 0; i < entries.size();) {
            final long time = entries.get(i).startMs;
            final StringBuilder visible = new StringBuilder();
            do {
                final String text = entries.get(i).text.trim().replaceAll("\\s+", " ");
                if (!text.isEmpty()) {
                    if (visible.length() > 0) {
                        visible.append(' ');
                    }
                    visible.append(text);
                }
                i++;
            } while (i < entries.size() && entries.get(i).startMs == time);
            if (time < 0 || time >= durationMs) {
                continue;
            }
            final long end = Math.min(durationMs, i < entries.size()
                    ? entries.get(i).startMs : time + 2500);
            final String source = visible.toString();
            if (source.isEmpty()) {
                if (end - time > MAX_PAUSE_MS) {
                    flush(output, phrase, from, to, speaker);
                    previous = "";
                }
                continue;
            }
            final String who = speakers.at(time);
            if (!speaker.equals(who)) {
                flush(output, phrase, from, to, speaker);
                previous = "";
                speaker = who;
            }
            final String fresh = difference(previous, source);
            previous = source;
            if (end <= time) {
                continue;
            }
            if (fresh.isEmpty()) {
                to = end;
                continue;
            }
            if (phrase.length() > 0 && (time - to > MAX_PAUSE_MS
                    || time - from > MAX_PHRASE_MS || phrase.length() + fresh.length() > 260)) {
                flush(output, phrase, from, to, speaker);
            }
            if (phrase.length() == 0) {
                from = time;
            } else {
                phrase.append(' ');
            }
            phrase.append(fresh);
            to = end;
            if (phrase.length() >= 32 && fresh.matches("(?s).*[.!?][\"”’]?$")
                    && end - from > 1000) {
                flush(output, phrase, from, to, speaker);
            }
        }
        flush(output, phrase, from, to, speaker);
        if (output.size() > 3600) {
            throw new IllegalArgumentException("Dub has more than 3600 phrases");
        }
        return output;
    }

    private static void flush(final List<Block> output, final StringBuilder phrase,
                              final long from, final long to, final String speaker) {
        if (phrase.length() > 0 && to > from) {
            output.add(new Block(from, to, phrase.toString(), speaker));
        }
        phrase.setLength(0);
    }

    static String difference(final String previous, final String source) {
        if (source.equals(previous)) {
            return "";
        }
        final String[] before = previous.split(" ");
        final String[] after = source.split(" ");
        for (int n = Math.min(before.length, after.length); n >= 2; n--) {
            int matched = 0;
            while (matched < n && token(before[before.length - n + matched])
                    .equals(token(after[matched]))) {
                matched++;
            }
            if (n == matched) {
                int start = 0;
                for (int j = 0; j < n; j++) {
                    final int space = source.indexOf(' ', start);
                    if (space < 0) {
                        return "";
                    }
                    start = space + 1;
                }
                return source.substring(start);
            }
        }
        return source;
    }

    private static String token(final String value) {
        return value.replaceAll("^[\\p{Punct}]+|[\\p{Punct}]+$", "")
                .toLowerCase(Locale.ROOT);
    }

    public static final class Block {
        public final long fromMs;
        public final long toMs;
        public final String text;
        public final String speaker;

        Block(final long fromMs, final long toMs, final String text, final String speaker) {
            this.fromMs = fromMs;
            this.toMs = toMs;
            this.text = text;
            this.speaker = speaker;
        }
    }
}
