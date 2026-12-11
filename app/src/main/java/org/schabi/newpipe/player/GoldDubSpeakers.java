package org.schabi.newpipe.player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only trust explicit WebVTT voice cues; never guess a person's identity or gender. */
public final class GoldDubSpeakers {
    private static final Pattern TIME = Pattern.compile(
            "(?m)^\\h*((?:\\d{2,3}:)?\\d{2}:\\d{2}\\.\\d{3})\\h+-->\\h+"
                    + "((?:\\d{2,3}:)?\\d{2}:\\d{2}\\.\\d{3})[^\\r\\n]*\\R");
    private static final Pattern VOICE = Pattern.compile(
            "<v\\h+([\\p{L}\\p{M}0-9 ._'’\\-]{1,48})>", Pattern.CASE_INSENSITIVE);
    private final List<Span> spans;
    private final Map<String, Integer> assigned = new LinkedHashMap<>();

    private GoldDubSpeakers(final List<Span> spans) {
        this.spans = spans;
    }

    public static GoldDubSpeakers parse(final String vtt) {
        final List<Span> spans = new ArrayList<>();
        if (vtt != null && vtt.length() <= 4 * 1024 * 1024) {
            final String[] cues = vtt.replace("\r\n", "\n").split("\n\\h*\n", -1);
            for (final String cue : cues) {
                if (cue.length() > 2000) {
                    continue;
                }
                final Matcher timing = TIME.matcher(cue);
                if (!timing.find()) {
                    continue;
                }
                final Matcher voice = VOICE.matcher(cue.substring(timing.end()));
                if (!voice.find()) {
                    continue;
                }
                final String who = voice.group(1).trim().replaceAll("\\s+", " ");
                final long from = millis(timing.group(1));
                final long to = millis(timing.group(2));
                if (!who.isEmpty() && !voice.find() && to > from) {
                    spans.add(new Span(from, to, who));
                }
                if (spans.size() >= 30_000) {
                    break;
                }
            }
        }
        spans.sort((a, b) -> Long.compare(a.from, b.from));
        final List<Span> single = new ArrayList<>();
        long coveredUntil = -1;
        for (final Span span : spans) {
            // Ambiguous overlap is never a confirmed speaker.
            if (span.from < coveredUntil) {
                final int last = single.size() - 1;
                if (last >= 0 && single.get(last).to > span.from) {
                    final Span previous = single.remove(last);
                    if (previous.who.equals(span.who)) {
                        single.add(new Span(previous.from, Math.max(previous.to, span.to),
                                previous.who));
                    }
                }
                coveredUntil = Math.max(coveredUntil, span.to);
            } else {
                single.add(span);
                coveredUntil = span.to;
            }
        }
        return new GoldDubSpeakers(single);
    }

    private static long millis(final String value) {
        final String[] parts = value.split("[:.]");
        long seconds = 0;
        for (int i = 0; i < parts.length - 1; i++) {
            seconds = seconds * 60 + Long.parseLong(parts[i]);
        }
        return seconds * 1000 + Long.parseLong(parts[parts.length - 1]);
    }

    public String at(final long millis) {
        int low = 0;
        int high = spans.size() - 1;
        while (low <= high) {
            final int mid = (low + high) >>> 1;
            final Span span = spans.get(mid);
            if (millis < span.from) {
                high = mid - 1;
            } else if (millis >= span.to) {
                low = mid + 1;
            } else {
                return span.who;
            }
        }
        return "";
    }

    public int slot(final String speaker, final int available) {
        if (speaker == null || speaker.isEmpty() || available < 2) {
            return 0;
        }
        final Integer index = assigned.get(speaker);
        if (index != null) {
            return index % available;
        }
        final int proposed = Math.min(assigned.size(), 63);
        if (assigned.size() < 64) {
            assigned.put(speaker, proposed);
        }
        return proposed % available;
    }

    private static final class Span {
        final long from;
        final long to;
        final String who;

        Span(final long from, final long to, final String who) {
            this.from = from;
            this.to = to;
            this.who = who;
        }
    }
}
