package org.schabi.newpipe.player;

import java.util.Locale;
import java.util.regex.Pattern;

/** Language check for available audio tracks, not subtitle languages or the selected track. */
public final class GoldDubEligibility {
    private static final Pattern GERMAN_ID =
            Pattern.compile("(?i)^(de|deu|ger)(?:[-_][a-z0-9]{2,8})*(?:\\.\\d+)?$");
    private static final Pattern GERMAN_NAME =
            Pattern.compile("(?iu)^(Deutsch|German)(?:$|\\s*[-–·(\\[]|\\s+(?:original|audio|auto))");

    private GoldDubEligibility() {
    }

    public static boolean isGermanAudio(final Locale locale, final String trackId,
                                        final String trackName) {
        if (locale != null && GERMAN_ID.matcher(locale.getLanguage()).matches()) {
            return true;
        }
        if (trackId != null && GERMAN_ID.matcher(trackId.trim()).matches()) {
            return true;
        }
        return trackName != null && GERMAN_NAME.matcher(trackName.trim()).find();
    }

    public static boolean offerFallback(final boolean youtube, final boolean hasTrackInventory,
                                        final boolean hasGermanAudio) {
        return youtube && hasTrackInventory && !hasGermanAudio;
    }
}
