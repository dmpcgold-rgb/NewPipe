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
            Color.WHITE, 0xEB000000, Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_NONE, Color.BLACK,
            Typeface.create("sans-serif", Typeface.NORMAL));

    private GoldCaptionDisplay() {
    }

    static void apply(final SubtitleView view, final float captionScale, final boolean popup) {
        view.setApplyEmbeddedStyles(false);
        view.setStyle(CONTRAST);
        view.setBottomPaddingFraction(0.06f);
        if (popup) {
            view.setFractionalTextSize(0.060f * captionScale);
        } else {
            // The compact portrait player must not scale the font down with video height.
            view.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, 15f * captionScale);
        }
    }

    static String normalizeText(final String text) {
        return text.replaceAll("\\s+", " ").trim();
    }

    static Cue translatedCue(final String text) {
        return new Cue.Builder()
                .setText(normalizeText(text))
                .setTextAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setPosition(0.5f)
                .setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE)
                .setSize(0.80f)
                .build();
    }
}
