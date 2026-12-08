/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.download;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LinkQueueLinksTest {

    @Test
    public void extractsDistinctHttpsLinksFromSharedText() {
        final List<String> result = LinkQueueLinks.extractLinks(
                "Folge: https://serienstream.to/serie/flashforward/staffel-1/episode-2. "
                + "Video https://example.org/video.mp4?token=abc\n"
                + "https://example.org/video.mp4?token=abc");
        assertEquals(2, result.size());
        assertEquals("https://serienstream.to/serie/flashforward/staffel-1/episode-2",
                result.get(0));
        assertEquals("https://example.org/video.mp4?token=abc", result.get(1));
    }

    @Test
    public void recognisesEpisodeUrlAsPageNotAsMedia() {
        final String episode =
                "https://serienstream.to/serie/flashforward/staffel-1/episode-2";
        assertFalse(LinkQueueLinks.isDirectMedia(episode));
        assertEquals("flashforward • Staffel 1 • Folge 2 (Webseite)",
                LinkQueueLinks.describe(episode));
    }

    @Test
    public void acceptsDirectFileWithSignedQuery() {
        assertTrue(LinkQueueLinks.isDirectMedia(
                "https://cdn.example.org/asset/video.MP4?signature=abc"));
        assertTrue(LinkQueueLinks.isDirectMedia("https://example.org/audio.m4a"));
        assertFalse(LinkQueueLinks.isDirectMedia("https://example.org/master.m3u8"));
        assertFalse(LinkQueueLinks.isDirectMedia("https://example.org/watch?id=123"));
    }

    @Test
    public void recognisesEpisodePageWithUppercaseEpisodeSegment() {
        assertTrue(LinkQueueLinks.isEpisodePage(
                "https://serienstream.to/serie/flashforward/staffel-1/Episode-2"));
        assertTrue(LinkQueueLinks.isEpisodePage(
                "https://s.to/serie/flashforward/staffel-1/episode-2"));
        assertFalse(LinkQueueLinks.isEpisodePage(
                "https://serienstream.to/serie/flashforward"));
        assertFalse(LinkQueueLinks.isEpisodePage(
                "https://other.example/serie/flashforward/staffel-1/episode-2"));
    }

    @Test
    public void refusesHostLookalikesForEpisodeChooser() {
        assertFalse(LinkQueueLinks.isEpisodeSiteUrl("https://serienstream.to.evil.test/"));
        assertFalse(LinkQueueLinks.isEpisodeSiteUrl("http://serienstream.to/"));
        assertFalse(LinkQueueLinks.isEpisodeSiteUrl("https://192.168.1.1/"));
        assertTrue(LinkQueueLinks.isEpisodeSiteUrl("https://www.serienstream.to/serie/"));
    }

    @Test
    public void allowsOnlyOfficialVoeHosts() {
        assertTrue(LinkQueueLinks.isVoeUrl("https://voe.sx/e/123456789abc"));
        assertTrue(LinkQueueLinks.isVoeUrl("https://www.voe.sx/123456789abc"));
        assertFalse(LinkQueueLinks.isVoeUrl("http://voe.sx/123456789abc"));
        assertFalse(LinkQueueLinks.isVoeUrl("https://voe.sx.attacker.com/movie"));
        assertFalse(LinkQueueLinks.isVoeUrl("https://fakevoe.sx/episode"));
    }

    @Test
    public void soundCloudMobileTrackWithAlbumContextUsesCanonicalTrack() {
        final String mobile = "https://m.soundcloud.com/demo-artist/test-track"
                + "?in=demo-artist%2Fsets%2Ftest-album";
        assertEquals(LinkQueueLinks.SoundCloudLinkType.TRACK,
                LinkQueueLinks.soundCloudLinkType(mobile));
        assertEquals("https://soundcloud.com/demo-artist/test-track",
                LinkQueueLinks.soundCloudPermalink(mobile));
        assertFalse(LinkQueueLinks.isDirectMedia(mobile));
    }

    @Test
    public void soundCloudAlbumIsNotSentToTheTrackDownloader() {
        final String album = "https://m.soundcloud.com/demo-artist/sets/"
                + "test-album/?utm_source=clipboard#anchor";
        assertEquals(LinkQueueLinks.SoundCloudLinkType.PLAYLIST,
                LinkQueueLinks.soundCloudLinkType(album));
        assertEquals("https://soundcloud.com/demo-artist/sets/test-album",
                LinkQueueLinks.soundCloudPermalink(album));
        assertEquals(LinkQueueLinks.SoundCloudLinkType.TRACK,
                LinkQueueLinks.soundCloudLinkType("https://soundcloud.com/sets/track"));
    }

    @Test
    public void soundCloudRejectsNonPermalinksAndLookalikes() {
        for (final String url : List.of(
                "https://soundcloud.com.attacker.test/artist/tune",
                "https://soundcloud.com@attacker.test/artist/tune",
                "https://soundcloud.com:444/artist/tune",
                "https://soundcloud.com/artist/likes",
                "https://soundcloud.com/artist",
                "https://soundcloud.com/artist/track%2fother",
                "https://soundcloud.com/artist/track/private-token")) {
            assertEquals(url, LinkQueueLinks.SoundCloudLinkType.NONE,
                    LinkQueueLinks.soundCloudLinkType(url));
        }
    }

    @Test
    public void rejectsInsecureAndLocalAddresses() {
        assertFalse(LinkQueueLinks.isSafeHttps("http://example.org/video.mp4"));
        assertFalse(LinkQueueLinks.isSafeHttps("https://localhost/video.mp4"));
        assertFalse(LinkQueueLinks.isSafeHttps("https://192.168.1.2/video.mp4"));
        assertFalse(LinkQueueLinks.isSafeHttps("file:///storage/movie.mp4"));
    }
}
