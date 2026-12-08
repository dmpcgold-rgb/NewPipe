/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.download;

import java.io.IOException;

import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException;
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException;
import org.schabi.newpipe.extractor.exceptions.SoundCloudGoPlusContentException;
import org.schabi.newpipe.extractor.stream.StreamInfo;

/** Classifies the extractor error without exposing signed URLs or other raw error details. */
final class SoundCloudDownloadIssue {
    enum Reason {
        GO_PLUS, REGION, NO_STREAM, NETWORK, OTHER
    }

    private SoundCloudDownloadIssue() {
    }

    static Reason classify(final Throwable failure) {
        Throwable cause = failure;
        Reason fallback = Reason.OTHER;
        for (int depth = 0; cause != null && depth < 8; depth++, cause = cause.getCause()) {
            if (cause instanceof SoundCloudGoPlusContentException) {
                return Reason.GO_PLUS;
            }
            if (cause instanceof GeographicRestrictionException) {
                return Reason.REGION;
            }
            if (cause instanceof IOException) {
                fallback = Reason.NETWORK;
            } else if (fallback == Reason.OTHER
                    && (cause instanceof StreamInfo.StreamExtractException
                    || cause instanceof ContentNotAvailableException)) {
                fallback = Reason.NO_STREAM;
            }
        }
        return fallback;
    }
}
