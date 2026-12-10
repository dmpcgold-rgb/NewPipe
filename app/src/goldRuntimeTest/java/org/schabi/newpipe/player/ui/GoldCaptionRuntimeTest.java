package org.schabi.newpipe.player.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import android.util.Log;

import com.google.android.exoplayer2.text.Cue;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Framework-only runner: no test libraries can shadow dependencies of the release APK. */
public final class GoldCaptionRuntimeTest extends Instrumentation {
    @Override
    public void onCreate(final Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override
    public void onStart() {
        final Bundle result = new Bundle();
        try {
            missingTranslatorDoesNotCrashAndPreservesEnglish();
            signedAppDownloadsModelAndTranslatesRealCue();
            result.putString("stream", "\nPASS: English fallback preserved.\n"
                    + "PASS: German cue rendered after ML Kit download.\nOK (2 tests)\n");
            finish(Activity.RESULT_OK, result);
        } catch (final Throwable failure) {
            Log.e("GoldCaptions", "Signed caption instrumentation failed", failure);
            result.putString("stream", "\nCaption instrumentation failed: " + failure + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static void assertTrue(final String message, final boolean value) {
        if (!value) {
            throw new AssertionError(message);
        }
    }

    private void missingTranslatorDoesNotCrashAndPreservesEnglish() {
        final AtomicBoolean failed = new AtomicBoolean();
        final AtomicReference<String> rendered = new AtomicReference<>();
        runOnMainSync(() -> {
            final GoldCaptionTranslator controller = new GoldCaptionTranslator(
                    () -> null, cues -> {
                        if (!cues.isEmpty()) {
                            rendered.set(cues.get(0).text.toString());
                        }
                    }, () -> { throw new AssertionError("Unexpected success"); },
                    () -> failed.set(true));
            controller.render(List.of(new Cue.Builder().setText("Good morning.").build()));
            controller.prepare();
            controller.close();
        });
        assertTrue("Missing backend did not report failure", failed.get());
        assertTrue("English cue was not preserved", "Good morning.".equals(rendered.get()));
    }

    private void signedAppDownloadsModelAndTranslatesRealCue() throws InterruptedException {
        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicBoolean failed = new AtomicBoolean();
        final AtomicReference<String> translated = new AtomicReference<>();
        final AtomicReference<GoldCaptionTranslator> holder = new AtomicReference<>();
        runOnMainSync(() -> {
            final GoldCaptionTranslator controller = new GoldCaptionTranslator(
                    getTargetContext(), cues -> {
                        if (!cues.isEmpty() && cues.get(0).text != null) {
                            final String text = cues.get(0).text.toString();
                            if (text.toLowerCase(Locale.ROOT).contains("morgen")) {
                                translated.set(text);
                                finished.countDown();
                            }
                        }
                    }, () -> holder.get().render(
                            List.of(new Cue.Builder().setText("Good morning.").build())),
                    () -> {
                        failed.set(true);
                        finished.countDown();
                    });
            holder.set(controller);
            controller.prepare();
        });
        try {
            assertTrue("ML Kit model download/translation timed out", finished.await(150,
                    TimeUnit.SECONDS));
            assertTrue("ML Kit translator reported a model/startup failure", !failed.get());
            assertTrue("No rendered German cue", translated.get() != null);
        } finally {
            runOnMainSync(() -> holder.get().close());
        }
    }
}
