/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.download;

import static org.junit.Assert.assertEquals;

import java.io.IOException;

import org.junit.Test;
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException;
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException;
import org.schabi.newpipe.extractor.exceptions.SoundCloudGoPlusContentException;

public class SoundCloudDownloadIssueTest {
    @Test
    public void unwrapsProtectedAndRegionLimitedTracks() {
        assertEquals(SoundCloudDownloadIssue.Reason.GO_PLUS,
                SoundCloudDownloadIssue.classify(new RuntimeException(
                        new SoundCloudGoPlusContentException())));
        assertEquals(SoundCloudDownloadIssue.Reason.REGION,
                SoundCloudDownloadIssue.classify(new RuntimeException(
                        new GeographicRestrictionException("not available"))));
    }

    @Test
    public void separatesUnavailableTracksAndNetworkErrors() {
        assertEquals(SoundCloudDownloadIssue.Reason.NO_STREAM,
                SoundCloudDownloadIssue.classify(new RuntimeException(
                        new ContentNotAvailableException("not available"))));
        assertEquals(SoundCloudDownloadIssue.Reason.NETWORK,
                SoundCloudDownloadIssue.classify(new RuntimeException(new IOException())));
        assertEquals(SoundCloudDownloadIssue.Reason.OTHER,
                SoundCloudDownloadIssue.classify(new RuntimeException()));
    }
}
