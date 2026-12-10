/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Transition and quality rules for the ongoing video, independent of Android callbacks. */
public final class GoldNetworkQuality {
    private static final Pattern RESOLUTION = Pattern.compile("^([0-9]{2,5})p[0-9]*$");
    private Transport observed = Transport.OTHER;
    private Transport pending = Transport.OTHER;

    public enum Transport {
        OTHER, WIFI, CELLULAR
    }

    void observe(final Transport transport) {
        if (transport == Transport.OTHER || transport == observed) {
            return;
        }
        // Starting playback is not a transition. A real network change remains
        // pending until the current video and queue item can actually use it.
        if (observed != Transport.OTHER) {
            pending = transport;
        }
        observed = transport;
    }

    boolean needsApply(final Transport transport) {
        return transport != Transport.OTHER && transport == pending;
    }

    boolean hasPending() {
        return pending != Transport.OTHER;
    }

    void complete(final Transport transport) {
        if (needsApply(transport)) {
            pending = Transport.OTHER;
        }
    }

    void reset() {
        observed = Transport.OTHER;
        pending = Transport.OTHER;
    }

    /** A VPN can report its physical transport as well. Ambiguity is not cellular. */
    public static Transport classify(final boolean internet, final boolean validated,
                                     final boolean wifi, final boolean cellular) {
        if (!internet || !validated || wifi == cellular) {
            return Transport.OTHER;
        }
        return wifi ? Transport.WIFI : Transport.CELLULAR;
    }

    /** Pick the highest known resolution at or below both requested caps. */
    public static int cappedIndex(final List<String> resolutions, final String maximum,
                                  final String requested) {
        final int max = height(maximum);
        if (max < 0) {
            return -1;
        }
        final int manual = height(requested);
        final int cap = manual < 0 ? max : Math.min(max, manual);
        int selected = -1;
        int selectedHeight = -1;
        for (int i = 0; i < resolutions.size(); i++) {
            final int h = height(resolutions.get(i));
            if (h <= cap && h > selectedHeight) {
                selected = i;
                selectedHeight = h;
            }
        }
        return selected;
    }

    static String mobileLimit(final String configured, final boolean saveMobileData) {
        final int configuredHeight = height(configured);
        if (saveMobileData && (configuredHeight < 0 || configuredHeight > 360)) {
            return "360p";
        }
        return configuredHeight < 0 ? null : configured;
    }

    static boolean shouldSwitch(final Transport transport,
                                final String current,
                                final String target,
                                final String mobileLimit) {
        final int from = height(current);
        final int to = height(target);
        if (from < 0 || to < 0 || current.equals(target)) {
            return false;
        }
        if (transport == Transport.WIFI) {
            return true;
        }
        return transport == Transport.CELLULAR && to < from && to <= height(mobileLimit);
    }

    private static int height(final String resolution) {
        if (resolution == null) {
            return -1;
        }
        final Matcher matcher = RESOLUTION.matcher(resolution);
        return matcher.matches() ? Integer.parseInt(matcher.group(1)) : -1;
    }
}
