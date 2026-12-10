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

import java.util.Arrays;
import java.util.List;

public class GoldNetworkQualityTest {
    @Test
    public void switchesOnceInEachDirectionAfterInitialConnection() {
        final GoldNetworkQuality quality = new GoldNetworkQuality();
        quality.observe(WIFI);
        assertFalse(quality.hasPending());
        quality.observe(CELLULAR);
        assertTrue(quality.needsApply(CELLULAR));
        quality.observe(CELLULAR);
        assertTrue(quality.needsApply(CELLULAR));
        quality.complete(CELLULAR);
        assertFalse(quality.hasPending());
        quality.observe(WIFI);
        assertTrue(quality.needsApply(WIFI));
        quality.complete(WIFI);
        assertFalse(quality.hasPending());
    }

    @Test
    public void delayedVideoMetadataDoesNotConsumeTheHandoff() {
        final GoldNetworkQuality quality = new GoldNetworkQuality();
        quality.observe(WIFI);
        quality.observe(CELLULAR);
        assertTrue(quality.needsApply(CELLULAR));
        // No complete() until the same video and a matching queue index are available.
        quality.observe(OTHER);
        assertFalse(quality.needsApply(OTHER));
        quality.observe(CELLULAR);
        assertTrue(quality.needsApply(CELLULAR));
        quality.complete(WIFI);
        assertTrue(quality.needsApply(CELLULAR));
        quality.complete(CELLULAR);
        assertFalse(quality.hasPending());
    }

    @Test
    public void newerNetworkWinsBeforeThePlayerIsReady() {
        final GoldNetworkQuality quality = new GoldNetworkQuality();
        quality.observe(WIFI);
        quality.observe(CELLULAR);
        quality.observe(WIFI);
        assertFalse(quality.needsApply(CELLULAR));
        assertTrue(quality.needsApply(WIFI));
        quality.complete(CELLULAR);
        assertTrue(quality.needsApply(WIFI));
        quality.reset();
        quality.observe(CELLULAR);
        assertFalse(quality.hasPending());
        quality.observe(WIFI);
        assertTrue(quality.needsApply(WIFI));
    }

    @Test
    public void transientDisconnectDoesNotCauseReloadOrForgetPreviousTransport() {
        final GoldNetworkQuality quality = new GoldNetworkQuality();
        quality.observe(OTHER);
        quality.observe(WIFI);
        quality.observe(OTHER);
        quality.observe(WIFI);
        assertFalse(quality.hasPending());
        quality.observe(OTHER);
        quality.observe(CELLULAR);
        assertTrue(quality.needsApply(CELLULAR));
    }

    @Test
    public void vpnCanReportOnePhysicalTransportButAmbiguousNetworksAreIgnored() {
        assertEquals(WIFI, GoldNetworkQuality.classify(true, true, true, false));
        assertEquals(CELLULAR, GoldNetworkQuality.classify(true, true, false, true));
        assertEquals(OTHER, GoldNetworkQuality.classify(true, true, true, true));
        assertEquals(OTHER, GoldNetworkQuality.classify(true, true, false, false));
        assertEquals(OTHER, GoldNetworkQuality.classify(true, false, true, false));
        assertEquals(OTHER, GoldNetworkQuality.classify(false, true, false, true));
    }

    @Test
    public void strictMobileCapFallsBackDownAndKeepsLowerManualQuality() {
        final List<String> streams =
                Arrays.asList("1080p", "720p60", "unknown", "360p", "240p", "480p60");
        assertEquals(5, GoldNetworkQuality.cappedIndex(streams, "480p", null));
        assertEquals(3, GoldNetworkQuality.cappedIndex(streams, "480p", "360p"));
        assertEquals(3, GoldNetworkQuality.cappedIndex(streams, "360p", "1080p"));
        assertEquals(-1, GoldNetworkQuality.cappedIndex(streams, "144p", null));
        assertEquals(-1, GoldNetworkQuality.cappedIndex(streams, null, null));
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
