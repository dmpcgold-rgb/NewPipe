/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Transition and quality rules for the ongoing video, independent of Android callbacks. */
public final class GoldNetworkQuality {
    private static final Pattern RESOLUTION = Pattern.compile("^([0-9]{2,5})p[0-9]*$");
    private Transport previous = Transport.OTHER;

    public enum Transport {
        OTHER, WIFI, CELLULAR
    }

    boolean changedTo(final Transport transport) {
        if (transport == Transport.OTHER || transport == previous) {
            return false;
        }
        final boolean changed = previous != Transport.OTHER;
        previous = transport;
        return changed;
    }

    void reset() {
        previous = Transport.OTHER;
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
