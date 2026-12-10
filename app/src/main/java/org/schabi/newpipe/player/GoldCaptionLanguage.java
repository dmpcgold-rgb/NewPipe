package org.schabi.newpipe.player;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Captions can reach ExoPlayer with normalized locale tags or localized display labels. */
public final class GoldCaptionLanguage {
    private static final Pattern ENGLISH_LABEL = Pattern.compile(
            "^(?:english|englisch|en|eng)(?:$|[-_][a-z0-9]{2,8}(?:[-_][a-z0-9]{2,8})*$"
                    + "|[ (\\[\\u00b7].*$)");
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Zs}]+");

    private GoldCaptionLanguage() {
    }

    private static String key(final String language) {
        return language == null ? "" : SPACES.matcher(language).replaceAll(" ")
                .strip().toLowerCase(Locale.ROOT);
    }

    public static boolean matches(final String first, final String second) {
        final String normalized = key(first);
        return !normalized.isEmpty() && normalized.equals(key(second));
    }

    public static Optional<String> findEnglishTrack(final List<String> available,
                                                    final List<String> preferredNames) {
        // Preserve the actual ExoPlayer label for selection, not the extractor's raw value.
        for (final String preferred : preferredNames) {
            for (final String track : available) {
                if (matches(track, preferred)) {
                    return Optional.of(track);
                }
            }
        }
        // Some automatic tracks have missing or synthetic BCP-47 metadata. The player label
        // is the fallback, but require an English prefix and do not accept "not English".
        for (final String track : available) {
            if (ENGLISH_LABEL.matcher(key(track)).matches()) {
                return Optional.of(track);
            }
        }
        return Optional.empty();
    }
}
