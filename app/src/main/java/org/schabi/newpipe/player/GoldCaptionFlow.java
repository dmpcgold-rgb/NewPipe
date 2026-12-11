package org.schabi.newpipe.player;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Removes substantial overlap from consecutive rolling captions before local translation. */
public final class GoldCaptionFlow {
    private static final long MAX_GAP_MS = 5_000;
    private static final int MAX_TEXT = 1_000;
    private static final int MIN_OVERLAP_WORDS = 4;
    private static final int MIN_NEW_WORDS = 4;
    private static final Pattern SPACE = Pattern.compile("\\s+");
    private static final Pattern ACTOR_CASTING = Pattern.compile(
            "(?i)\\b(?:the )?casting process\\b");
    private static final Pattern FILM_CONTEXT = Pattern.compile(
            "(?i)\\b(?:episode|audition|actor|actors|screenplay|television|tv series)\\b");
    private static final Pattern FILM_SHOOT = Pattern.compile(
            "(?i)\\b(shoot|shoots|shooting|shot)( (?:an?|the|this|that|each) "
                    + "(?:pilot episode|episode|scene)\\b)");
    private static final Pattern STORY_CONTEXT = Pattern.compile(
            "(?i)\\b(?:tv|television|tv series|show|sitcom|episode|audition|actor|actors|screenplay|"
                    + "casting|cast|role|producer|director|studio|pilot episode)\\b");
    private static final Pattern BOOKED_ROLE = Pattern.compile("(?i)\\bgot the gig\\b");
    private static final Pattern STATION_PRESIDENT = Pattern.compile(
            "(?i)\\b(?:network president|president of the network)\\b");
    private String previous = "";
    private String previousOutput = "";
    private long previousMs;

    public String accept(final String text, final long timeMs) {
        final String normalized = SPACE.matcher(text.trim()).replaceAll(" ");
        if (normalized.isEmpty() || normalized.length() > MAX_TEXT) {
            reset();
            return normalized;
        }
        final boolean continuous = timeMs >= previousMs && timeMs - previousMs <= MAX_GAP_MS;
        if (continuous && normalized.equals(previous)) {
            return previousOutput;
        }
        final String output = continuous ? trimOverlap(previous, normalized) : normalized;
        previous = normalized;
        previousOutput = output;
        previousMs = timeMs;
        return output;
    }

    private static String trimOverlap(final String before, final String next) {
        final String[] oldWords = before.split(" ");
        final String[] newWords = next.split(" ");
        for (int count = Math.min(oldWords.length - 1, newWords.length - MIN_NEW_WORDS);
             count >= MIN_OVERLAP_WORDS; count--) {
            int matched = 0;
            while (matched < count && oldWords[oldWords.length - count + matched]
                    .equals(newWords[matched])) {
                matched++;
            }
            if (matched == count) {
                int start = 0;
                for (int word = 0; word < count; word++) {
                    start = next.indexOf(' ', start) + 1;
                }
                return next.substring(start);
            }
        }
        return next;
    }

    /** Gives the local model unambiguous English for common film-production terms. */
    public static String translationInput(final String source) {
        return translationInput(source, "");
    }

    /** Nearby text only disambiguates terms; it is never appended to the spoken sentence. */
    public static String translationInput(final String source, final String nearby) {
        String input = source;
        if (STORY_CONTEXT.matcher(source).find() || STORY_CONTEXT.matcher(nearby).find()) {
            input = BOOKED_ROLE.matcher(input).replaceAll("was hired for the job");
            input = STATION_PRESIDENT.matcher(input)
                    .replaceAll("president of the television broadcaster");
        }
        if (!FILM_CONTEXT.matcher(source).find() && !FILM_CONTEXT.matcher(nearby).find()) {
            return input;
        }
        final String casting = ACTOR_CASTING.matcher(input)
                .replaceAll("the process of selecting actors");
        final Matcher match = FILM_SHOOT.matcher(casting);
        final StringBuffer result = new StringBuffer();
        while (match.find()) {
            final String verb;
            switch (match.group(1).toLowerCase(Locale.ROOT)) {
                case "shooting":
                    verb = "filming";
                    break;
                case "shot":
                    verb = "filmed";
                    break;
                case "shoots":
                    verb = "films";
                    break;
                default:
                    verb = "film";
            }
            match.appendReplacement(result, Matcher.quoteReplacement(verb + match.group(2)));
        }
        return match.appendTail(result).toString();
    }

    public void reset() {
        previous = "";
        previousOutput = "";
        previousMs = 0;
    }
}
