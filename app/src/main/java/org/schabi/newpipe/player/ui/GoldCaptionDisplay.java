package org.schabi.newpipe.player.ui;

import android.graphics.Color;
import android.graphics.Typeface;
import android.text.Layout;
import android.util.TypedValue;

import com.google.android.exoplayer2.text.Cue;
import com.google.android.exoplayer2.ui.CaptionStyleCompat;
import com.google.android.exoplayer2.ui.SubtitleView;

/** Readable defaults for Gold's translated text, independent from the source cue layout. */
final class GoldCaptionDisplay {
    private static final CaptionStyleCompat CONTRAST = new CaptionStyleCompat(
            Color.WHITE, Color.TRANSPARENT, 0xEB000000,
            CaptionStyleCompat.EDGE_TYPE_NONE, Color.BLACK,
            Typeface.create("sans-serif-medium", Typeface.NORMAL));

    private GoldCaptionDisplay() {
    }

    static void apply(final SubtitleView view, final float captionScale, final boolean popup) {
        view.setApplyEmbeddedStyles(false);
        view.setStyle(CONTRAST);
        if (popup) {
            view.setFractionalTextSize(0.073f * captionScale);
        } else {
            // The compact portrait player must not scale the font down with video height.
            view.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, 18f * captionScale);
        }
    }

    static Cue translatedCue(final String text) {
        return new Cue.Builder()
                .setText(text)
                .setTextAlignment(Layout.Alignment.ALIGN_CENTER)
                .setPosition(0.5f)
                .setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE)
                .setSize(0.90f)
                .build();
    }
}
