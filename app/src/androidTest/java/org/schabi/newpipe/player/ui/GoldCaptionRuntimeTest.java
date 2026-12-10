package org.schabi.newpipe.player.ui;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.exoplayer2.text.Cue;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public final class GoldCaptionRuntimeTest {
    @Test
    public void missingTranslatorDoesNotCrashAndPreservesEnglish() {
        final var instrumentation = InstrumentationRegistry.getInstrumentation();
        final AtomicBoolean failed = new AtomicBoolean();
        final AtomicReference<String> rendered = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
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
        assertTrue(failed.get());
        assertTrue("Good morning.".equals(rendered.get()));
    }

    @Test
    public void signedAppDownloadsModelAndTranslatesRealCue() throws InterruptedException {
        final var instrumentation = InstrumentationRegistry.getInstrumentation();
        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicBoolean failed = new AtomicBoolean();
        final AtomicReference<String> translated = new AtomicReference<>();
        final AtomicReference<GoldCaptionTranslator> holder = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            final GoldCaptionTranslator controller = new GoldCaptionTranslator(
                    instrumentation.getTargetContext(), cues -> {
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
            assertFalse("ML Kit translator reported a model/startup failure", failed.get());
            assertTrue("No rendered German cue", translated.get() != null);
        } finally {
            instrumentation.runOnMainSync(() -> holder.get().close());
        }
    }
}
