package org.schabi.newpipe.fragments.detail;

import android.view.View;
import android.widget.FrameLayout;

import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.CollapsingToolbarLayout;

/** Allows the metadata, but never the attached video, to scroll out of the Comments tab. */
final class GoldCommentHeader {
    private GoldCommentHeader() {
    }

    static void configure(final View header, final View player, final View metadata,
                          final boolean pinVideo, final int requestedHeight) {
        final int height = Math.max(0, requestedHeight);
        final var metadataParams = (FrameLayout.LayoutParams) metadata.getLayoutParams();
        if (metadataParams.topMargin != height) {
            metadataParams.topMargin = height;
            metadata.setLayoutParams(metadataParams);
        }
        final int minHeight = pinVideo ? height : 0;
        if (header.getMinimumHeight() != minHeight) {
            header.setMinimumHeight(minHeight);
        }
        final var headerParams = (AppBarLayout.LayoutParams) header.getLayoutParams();
        final int flags = AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL | (pinVideo
                ? AppBarLayout.LayoutParams.SCROLL_FLAG_EXIT_UNTIL_COLLAPSED : 0);
        if (headerParams.getScrollFlags() != flags) {
            headerParams.setScrollFlags(flags);
            header.setLayoutParams(headerParams);
        }
        final var playerParams = (CollapsingToolbarLayout.LayoutParams) player.getLayoutParams();
        final int mode = pinVideo ? CollapsingToolbarLayout.LayoutParams.COLLAPSE_MODE_PIN
                : CollapsingToolbarLayout.LayoutParams.COLLAPSE_MODE_PARALLAX;
        if (playerParams.getCollapseMode() != mode) {
            playerParams.setCollapseMode(mode);
            player.setLayoutParams(playerParams);
        }
    }
}
