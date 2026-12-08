/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.download;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses pasted or shared links without contacting a web server or inspecting protected streams.
 */
public final class LinkQueueLinks {
    private static final Pattern WEB_URL =
            Pattern.compile("https?://[^\\s<>\\\"']+", Pattern.CASE_INSENSITIVE);
    private static final Pattern EPISODE = Pattern.compile(
            "/serie/([^/]+)/staffel-(\\d+)/episode-(\\d+)(?:/|$)",
            Pattern.CASE_INSENSITIVE);
    private static final String[] EXTENSIONS =
            {".mp4", ".m4v", ".webm", ".mov", ".mp3", ".m4a", ".ogg", ".oga"};

    private static final Pattern SOUNDCLOUD_TRACK =
            Pattern.compile("/[a-zA-Z0-9_-]+/[a-zA-Z0-9_-]+");
    private static final Pattern SOUNDCLOUD_PLAYLIST =
            Pattern.compile("/[a-zA-Z0-9_-]+/sets/[a-zA-Z0-9_-]+");
    private static final List<String> SOUNDCLOUD_PROFILE_TABS = List.of(
            "tracks", "albums", "sets", "popular-tracks", "reposts",
            "likes", "followers", "following");

    public enum SoundCloudLinkType {
        NONE, TRACK, PLAYLIST
    }

    /**
     * Accept public track and album permalinks on the desktop and mobile hosts.
     * Sharing context (such as ?in=...) must not make the same track a different download.
     *
     * @param value link to normalize
     * @return canonical permalink, or the empty string for unsupported links
     */
    public static String soundCloudPermalink(final String value) {
        if (value == null || !isSafeHttps(value)) {
            return "";
        }
        try {
            final URI uri = new URI(value);
            final String host = uri.getHost().toLowerCase(Locale.ROOT);
            if ((!host.equals("soundcloud.com") && !host.equals("m.soundcloud.com")
                    && !host.equals("www.soundcloud.com"))
                    || (uri.getPort() != -1 && uri.getPort() != 443)) {
                return "";
            }
            final String path = uri.getRawPath().replaceFirst("/$", "");
            if (SOUNDCLOUD_PLAYLIST.matcher(path).matches()) {
                return "https://soundcloud.com" + path;
            }
            if (SOUNDCLOUD_TRACK.matcher(path).matches()) {
                final String[] segments = path.substring(1).split("/");
                if (!SOUNDCLOUD_PROFILE_TABS.contains(segments[1].toLowerCase(Locale.ROOT))) {
                    return "https://soundcloud.com" + path;
                }
            }
        } catch (final URISyntaxException ignored) {
            // The input is not a supported permalink.
        }
        return "";
    }

    public static SoundCloudLinkType soundCloudLinkType(final String value) {
        return soundCloudTypeOfPermalink(soundCloudPermalink(value));
    }

    static SoundCloudLinkType soundCloudTypeOfPermalink(final String link) {
        if (link.isEmpty()) {
            return SoundCloudLinkType.NONE;
        }
        final String path = link.substring("https://soundcloud.com".length());
        return SOUNDCLOUD_PLAYLIST.matcher(path).matches()
                ? SoundCloudLinkType.PLAYLIST : SoundCloudLinkType.TRACK;
    }

    private LinkQueueLinks() {
    }

    public static List<String> extractLinks(final String input) {
        final LinkedHashSet<String> links = new LinkedHashSet<>();
        if (input == null || input.isEmpty()) {
            return new ArrayList<>();
        }
        final Matcher matcher = WEB_URL.matcher(input);
        while (matcher.find()) {
            String candidate = matcher.group();
            while (candidate.endsWith(".") || candidate.endsWith(",")
                    || candidate.endsWith(")") || candidate.endsWith("]")) {
                candidate = candidate.substring(0, candidate.length() - 1);
            }
            if (isSafeHttps(candidate)) {
                links.add(candidate);
            }
        }
        return new ArrayList<>(links);
    }

    public static boolean isSafeHttps(final String value) {
        try {
            final URI uri = new URI(value);
            final String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || host == null || uri.getUserInfo() != null
                    || host.equalsIgnoreCase("localhost") || host.endsWith(".local")
                    || host.endsWith(".localhost")) {
                return false;
            }
            // The importer is only for web URLs, not internal addresses or local network files.
            if (host.matches("(?:\\d{1,3}\\.){3}\\d{1,3}")
                    || host.contains(":")) {
                return false;
            }
            return true;
        } catch (final URISyntaxException | IllegalArgumentException ex) {
            return false;
        }
    }

    // Direct files can use Android DownloadManager; HTML pages and HLS playlists cannot.
    public static boolean isDirectMedia(final String value) {
        if (!isSafeHttps(value)) {
            return false;
        }
        try {
            final String path = new URI(value).getPath().toLowerCase(Locale.ROOT);
            for (final String extension : EXTENSIONS) {
                if (path.endsWith(extension)) {
                    return true;
                }
            }
            return false;
        } catch (final URISyntaxException ex) {
            return false;
        }
    }

    /**
     * Matches only the official VOE hostname and its subdomains.
     *
     * @param value candidate web address
     * @return whether this is a VOE HTTPS address
     */
    public static boolean isVoeUrl(final String value) {
        if (value == null || !isSafeHttps(value)) {
            return false;
        }
        try {
            final String host = new URI(value).getHost();
            return host != null && ("voe.sx".equalsIgnoreCase(host)
                    || host.toLowerCase(Locale.ROOT).endsWith(".voe.sx"));
        } catch (final URISyntaxException ex) {
            return false;
        }
    }

    /**
     * Checks whether the URL points to a supported episode listing domain.
     *
     * @param value candidate URL
     * @return whether the host belongs to the episode site
     */
    public static boolean isEpisodeSiteUrl(final String value) {
        if (value == null || !isSafeHttps(value)) {
            return false;
        }
        try {
            final String host = new URI(value).getHost().toLowerCase(Locale.ROOT);
            return host.equals("serienstream.to")
                    || host.equals("www.serienstream.to")
                    || host.equals("s.to") || host.equals("www.s.to");
        } catch (final URISyntaxException ex) {
            return false;
        }
    }

    /**
     * Accepts a real episode page instead of mistaking other sites for episodes.
     *
     * @param value candidate episode URL
     * @return whether the URL represents an episode
     */
    public static boolean isEpisodePage(final String value) {
        if (!isEpisodeSiteUrl(value)) {
            return false;
        }
        try {
            return EPISODE.matcher(new URI(value).getPath()).matches();
        } catch (final URISyntaxException ex) {
            return false;
        }
    }

    public static String describe(final String value) {
        if (!isSafeHttps(value)) {
            return "Ungültiger Link";
        }
        try {
            final URI uri = new URI(value);
            final Matcher episode = EPISODE.matcher(uri.getPath());
            if (episode.find()) {
                final String show = episode.group(1).replace('-', ' ');
                return show + " • Staffel " + episode.group(2) + " • Folge "
                        + episode.group(3) + " (Webseite)";
            }
            if (isDirectMedia(value)) {
                return "Direkte Mediendatei";
            }
            return uri.getHost() + " (Webseite)";
        } catch (final URISyntaxException ex) {
            return "Ungültiger Link";
        }
    }
}
