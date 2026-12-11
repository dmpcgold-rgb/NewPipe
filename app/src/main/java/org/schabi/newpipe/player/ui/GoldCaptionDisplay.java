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
            Color.WHITE, 0xDE000000, Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_NONE, Color.BLACK,
            Typeface.create("sans-serif-light", Typeface.NORMAL));

    private GoldCaptionDisplay() {
    }

    static void apply(final SubtitleView view, final float captionScale, final boolean popup) {
        view.setApplyEmbeddedStyles(false);
        view.setStyle(CONTRAST);
        view.setBottomPaddingFraction(0.045f);
        if (popup) {
            view.setFractionalTextSize(0.048f * captionScale);
        } else {
            // The compact portrait player must not scale the font down with video height.
            view.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, 11f * captionScale);
        }
    }

    static String normalizeText(final String text) {
        return text.replaceAll("\\s+", " ").trim();
    }

    static Cue translatedCue(final String text) {
        return providerCue(normalizeText(text));
    }

    static Cue spokenSentence(final String text) {
        return providerCue(wrapSentence(normalizeText(text)));
    }

    // Keep every word. Wrap on word boundaries rather than splitting a German compound.
    private static String wrapSentence(final String input) {
        final StringBuilder output = new StringBuilder(input.length() + 8);
        int width = 0;
        for (final String word : input.split(" ")) {
            if (width > 0) {
                if (width + 1 + word.length() > 40) {
                    output.append('\n');
                    width = 0;
                } else {
                    output.append(' ');
                    width++;
                }
            }
            output.append(word);
            width += word.length();
        }
        return output.toString();
    }

    static Cue providerCue(final String text) {
        // Keep the source's line breaks: auto-captions advance the bottom line as people speak.
        return new Cue.Builder()
                .setText(text)
                .setTextAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setPosition(0.19f)
                .setPositionAnchor(Cue.ANCHOR_TYPE_START)
                .setSize(0.75f)
                .build();
    }
}
