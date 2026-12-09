/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.schabi.newpipe.player.GoldNetworkQuality.Transport.CELLULAR;
import static org.schabi.newpipe.player.GoldNetworkQuality.Transport.OTHER;
import static org.schabi.newpipe.player.GoldNetworkQuality.Transport.WIFI;

import org.junit.Test;

public class GoldNetworkQualityTest {
    @Test
    public void switchesOnceInEachDirectionAfterInitialConnection() {
        final GoldNetworkQuality quality = new GoldNetworkQuality();
        assertFalse(quality.changedTo(WIFI));
        assertFalse(quality.changedTo(WIFI));
        assertTrue(quality.changedTo(CELLULAR));
        assertFalse(quality.changedTo(CELLULAR));
        assertTrue(quality.changedTo(WIFI));
    }

    @Test
    public void transientDisconnectDoesNotCauseReloadOrForgetPreviousTransport() {
        final GoldNetworkQuality quality = new GoldNetworkQuality();
        assertFalse(quality.changedTo(OTHER));
        assertFalse(quality.changedTo(WIFI));
        assertFalse(quality.changedTo(OTHER));
        assertFalse(quality.changedTo(WIFI));
        assertFalse(quality.changedTo(OTHER));
        assertTrue(quality.changedTo(CELLULAR));
        quality.reset();
        assertFalse(quality.changedTo(WIFI));
    }

    @Test
    public void stricterMobileSettingWins() {
        assertEquals("480p", GoldNetworkQuality.mobileLimit("480p", false));
        assertEquals("360p", GoldNetworkQuality.mobileLimit("480p", true));
        assertEquals("240p", GoldNetworkQuality.mobileLimit("240p", true));
        assertEquals("360p", GoldNetworkQuality.mobileLimit(null, true));
        assertNull(GoldNetworkQuality.mobileLimit("limit_data_usage_none", false));
    }

    @Test
    public void mobileSwitchNeverRaisesResolutionOrExceedsLimit() {
        assertTrue(GoldNetworkQuality.shouldSwitch(CELLULAR, "1080p60", "480p", "480p"));
        assertTrue(GoldNetworkQuality.shouldSwitch(CELLULAR, "1080p", "360p", "480p"));
        assertFalse(GoldNetworkQuality.shouldSwitch(CELLULAR, "1080p", "720p", "480p"));
        assertFalse(GoldNetworkQuality.shouldSwitch(CELLULAR, "360p", "480p", "480p"));
        assertFalse(GoldNetworkQuality.shouldSwitch(CELLULAR, "1080p", "480p", null));
    }

    @Test
    public void wifiRestoresRequestedQualityWithoutReloadingIdenticalOrUnknownStreams() {
        assertTrue(GoldNetworkQuality.shouldSwitch(WIFI, "480p", "1080p", "480p"));
        assertFalse(GoldNetworkQuality.shouldSwitch(WIFI, "1080p", "1080p", "480p"));
        assertFalse(GoldNetworkQuality.shouldSwitch(WIFI, "360p", "unknown", "480p"));
        assertFalse(GoldNetworkQuality.shouldSwitch(OTHER, "480p", "1080p", "480p"));
    }
}
