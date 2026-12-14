package org.schabi.newpipe.player.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.media.MediaDataSource;
import android.os.Bundle;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import android.content.Context;
import android.content.res.Configuration;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.function.Consumer;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Framework-only runner: no test libraries can shadow dependencies of the release APK. */
public final class GoldCaptionRuntimeTest extends Instrumentation {
    private boolean offlineAsrRequested;
    private boolean pinnedCommentsRequested;

    @Override
    public void onCreate(final Bundle arguments) {
        super.onCreate(arguments);
        offlineAsrRequested = arguments != null
                && "true".equals(arguments.getString("goldOfflineAsr"));
        pinnedCommentsRequested = arguments != null
                && "true".equals(arguments.getString("goldPinnedComments"));
        start();
    }

    @Override
    public void onStart() {
        final Bundle result = new Bundle();
        try {
            missingTranslatorDoesNotCrashAndPreservesEnglish();
            signedAppDownloadsModelAndTranslatesRealCue();
            readableCaptionAtPortraitWidths();
            futureCaptionIsTranslatedBeforeItIsShown();
            providerCaptionsPreserveTimedLinesAndSilence();
            sourceDialogueKeepsVoiceLabelsAndRejectsMissingTranslation();
            rollingCaptionsDoNotRetranslateTheirOverlap();
            retiredLinesDoNotReappearDuringPlayback();
            preparedNarrationIsPlayableAndKeepsItsTime();
            stockGermanAudioTakesPriorityOverLocalNarration();
            germanProgressShowsPercentMinutesAndSeconds();
            firstNarrationWindowPrioritizesPlayback();
            if (offlineAsrRequested) {
                offlineRecognitionUsesMediaAudio();
            }
            if (pinnedCommentsRequested) {
                commentsHeaderKeepsVideoAndScrollsMetadata();
            }
            result.putString("stream", "\nPASS: English fallback preserved.\n"
                    + "PASS: German cue rendered after ML Kit download.\n"
                    + "PASS: German caption contrasts and wraps at 360 and 412 dp.\n"
                    + "PASS: timed subtitle pre-translated without displaying it early.\n"
                    + "PASS: provider captions preserve timed lines and silence.\n"
                    + "PASS: local rolling caption emits only the fresh part.\n"
                    + "PASS: rolling lines advance, clear and cannot replay before a seek.\n"
                    + "PASS: prepared narration is playable and timed in Android.\n"
                    + "PASS: full natural narration extends its window and captions preserve every word.\n"
                    + "PASS: local narration is excluded when YouTube offers German audio.\n"
                    + "PASS: explicit speaker cues preserved and incomplete German source "
                    + "rejected.\n"
                    + "PASS: German progress displays percent and minutes/seconds.\n"
                    + "PASS: first dubbing window is bounded and prioritizes playback.\n"
                    + (offlineAsrRequested
                    ? "PASS: actual AAC media decoded into offline timed speech and silence.\n"
                    : "")
                    + (pinnedCommentsRequested
                    ? "PASS: comments keep the video while the metadata can scroll away.\n"
                            + "PASS: pinned comments keep tabs at the bottom of the viewport.\n"
                    : "")
                    + "OK (" + (12 + (offlineAsrRequested ? 1 : 0)
                    + (pinnedCommentsRequested ? 1 : 0)) + " tests)\n");
            finish(Activity.RESULT_OK, result);
        } catch (final Throwable failure) {
            Log.e("GoldCaptions", "Signed caption instrumentation failed", failure);
            result.putString("stream", "\nCaption instrumentation failed: " + failure + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void commentsHeaderKeepsVideoAndScrollsMetadata() {
        runOnMainSync(() -> {
            try {
                final Context app = getTargetContext();
                final String pkg = app.getPackageName();
                final android.content.res.Resources resources = app.getResources();
                final Context themed = new ContextThemeWrapper(app,
                        resources.getIdentifier("LightTheme", "style", pkg));
                final View root = LayoutInflater.from(themed).inflate(
                        resources.getIdentifier("fragment_video_detail", "layout", pkg), null);
                final View viewport = root.findViewById(
                        resources.getIdentifier("detail_main_content", "id", pkg));
                final View tabs = root.findViewById(
                        resources.getIdentifier("tab_layout", "id", pkg));
                final View pager = root.findViewById(
                        resources.getIdentifier("view_pager", "id", pkg));
                final View appBar = root.findViewById(
                        resources.getIdentifier("app_bar_layout", "id", pkg));
                final View header = root.findViewById(
                        resources.getIdentifier("detail_collapsing_header", "id", pkg));
                final View video = root.findViewById(
                        resources.getIdentifier("detail_thumbnail_root_layout", "id", pkg));
                final View metadata = root.findViewById(
                        resources.getIdentifier("detail_content_root_layout", "id", pkg));
                final ViewGroup holder = root.findViewById(
                        resources.getIdentifier("player_placeholder", "id", pkg));
                final View thumbnail = root.findViewById(
                        resources.getIdentifier("detail_thumbnail_image_view", "id", pkg));
                final View player = new View(themed);
                holder.addView(player, new FrameLayout.LayoutParams(-1, -1));
                final Method configure = targetClass(
                        "org.schabi.newpipe.fragments.detail.GoldCommentHeader")
                        .getDeclaredMethod("configure", View.class, View.class,
                                View.class, boolean.class, int.class);
                configure.setAccessible(true);
                final Method range = appBar.getClass().getMethod("getTotalScrollRange");
                for (final int dpWidth : new int[]{360, 412}) {
                    final float density = resources.getDisplayMetrics().density;
                    final int width = Math.round(dpWidth * density);
                    final int playerHeight = width * 9 / 16;
                    final int height = Math.round(680 * density);
                    // The live pager supplies tab icons; keep their usual height in this fixture.
                    tabs.setMinimumHeight(Math.round(48 * density));
                    thumbnail.setMinimumHeight(playerHeight);
                    thumbnail.getLayoutParams().height = playerHeight;
                    for (final boolean pin : new boolean[]{true, false, true}) {
                        configure.invoke(null, header, video, metadata, pin, playerHeight);
                        root.measure(View.MeasureSpec.makeMeasureSpec(width,
                                View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(
                                height, View.MeasureSpec.EXACTLY));
                        root.layout(0, 0, width, height);
                        final int scroll = ((Integer) range.invoke(appBar));
                        assertTrue("Header has room for title/metadata", metadata.getHeight() > 0);
                        assertTrue("Metadata starts immediately below the video",
                                metadata.getTop() == video.getBottom());
                        assertTrue("Scroll range preserves exactly the video in Comments",
                                scroll == metadata.getHeight() + (pin ? 0 : playerHeight));
                        assertTrue("Toggling comments does not detach the video",
                                player.getParent() == holder);
                        assertTrue("Detail viewport must fill the activity below the player",
                                viewport.getHeight() == height);
                        assertTrue("No device-height gap below the comment navigation",
                                tabs.getBottom() == viewport.getHeight()
                                        && tabs.getHeight() > 0);
                        assertTrue("Comment pager reaches the bottom tabs",
                                pager.getBottom() >= tabs.getTop());
                    }
                }
            } catch (final ReflectiveOperationException failure) {
                throw new IllegalStateException("Pinned comments layout fixture", failure);
            }
        });
    }

    private void offlineRecognitionUsesMediaAudio() throws Exception {
        final Context app = getTargetContext();
        final File directory = new File(app.getCacheDir(), "gold-offline-asr-fixture");
        assertTrue("ASR test cache exists", directory.isDirectory() || directory.mkdirs());
        final File file = new File(directory, "fixture.m4a");
        try (InputStream input = getContext().getAssets().open("asr-fixture.m4a");
             FileOutputStream out = new FileOutputStream(file)) {
            final byte[] buffer = new byte[16384];
            int n;
            while ((n = input.read(buffer)) != -1) out.write(buffer, 0, n);
        }
        final Class<?> audioClass = targetClass("org.schabi.newpipe.player.ui.GoldSelectedAudio");
        final Constructor<?> audioConstructor = audioClass.getDeclaredConstructor(
                MediaDataSource.class, AtomicBoolean.class);
        audioConstructor.setAccessible(true);
        final Class<?> recognizer = targetClass("org.schabi.newpipe.player.ui.GoldOfflineAsr");
        final Constructor<?> modelConstructor = recognizer.getDeclaredConstructor(
                Context.class, File.class, AtomicBoolean.class);
        modelConstructor.setAccessible(true);
        final AtomicBoolean running = new AtomicBoolean();
        final RandomAccessFile raw = new RandomAccessFile(file, "r");
        final MediaDataSource input = new MediaDataSource() {
            @Override
            public int readAt(final long position, final byte[] buffer,
                              final int offset, final int size) throws IOException {
                raw.seek(position);
                return raw.read(buffer, offset, size);
            }

            @Override
            public long getSize() throws IOException {
                return raw.length();
            }

            @Override
            public void close() throws IOException {
                raw.close();
            }
        };
        try (AutoCloseable audio = (AutoCloseable) audioConstructor.newInstance(input, running);
             AutoCloseable model = (AutoCloseable) modelConstructor.newInstance(app, directory,
                     running)) {
            final float[] silence = (float[]) invoke(audio, "read", 0L, 3000L);
            assertTrue("Decoded mono 16 kHz audio shape", silence.length == 48000);
            final Object quiet = invoke(model, "recognize", silence, "", running);
            final List<?> quietCues =
                    (List<?>) invoke(quiet, "blocks", 0L, 0L, 3000L, 16000L);
            assertTrue("Silence produces no hallucinated speech", quietCues.isEmpty());
            final float[] sound = (float[]) invoke(audio, "read", 3000L, 16000L);
            final Object speech = invoke(model, "recognize", sound, "", running);
            final List<?> cues =
                    (List<?>) invoke(speech, "blocks", 3000L, 3000L, 16000L, 16000L);
            final StringBuilder recognized = new StringBuilder();
            for (final Object cue : cues) {
                recognized.append(cue.getClass().getField("text").get(cue)).append(' ');
                assertTrue("Cue time stays in video timeline",
                        cue.getClass().getField("fromMs").getLong(cue) >= 3000);
            }
            assertTrue("Whisper transcribes actual audio into recognizable English: " + recognized,
                    recognized.toString().toLowerCase(Locale.ROOT).contains("country"));
            assertTrue("Complete recognizable final phrase reaches the timed transcript",
                    recognized.toString().toLowerCase(Locale.ROOT).contains("for your country"));
        } finally {
            file.delete();
            directory.delete();
        }
    }

    private void firstNarrationWindowPrioritizesPlayback() throws Exception {
        final Class<?> reader = targetClass("org.schabi.newpipe.player.ui.GoldCaptionLookahead");
        final Method decode = reader.getDeclaredMethod("decode", byte[].class, String.class);
        decode.setAccessible(true);
        final String vtt = "WEBVTT\n\n"
                + "00:00:01.000 --> 00:00:04.000\nEarly English sentence one.\n\n"
                + "00:00:25.000 --> 00:00:28.000\nLater English sentence two.\n\n"
                + "00:00:47.000 --> 00:00:49.000\nDifferent English sentence three.\n";
        final Object timeline = decode.invoke(null, vtt.getBytes(StandardCharsets.UTF_8),
                "text/vtt");
        final List<?> blocks = (List<?>) invoke(timeline, "dubBlocks", 65000L);
        final Class<?> segments = targetClass("org.schabi.newpipe.player.GoldDubSegments");
        final List<?> plan = (List<?>) segments.getMethod("plan", List.class, long.class,
                long.class).invoke(null, blocks, 65000L, 25000L);
        final int first = (int) segments.getMethod("next", List.class, boolean[].class,
                long.class).invoke(null, plan, new boolean[plan.size()], 25000L);
        assertTrue("Should not wait for the beginning or render the whole episode",
                plan.size() >= 2 && first > 0
                && plan.get(first).getClass().getField("start").getLong(plan.get(first)) == 25000L);
        final Class<?> window = plan.get(first).getClass();
        assertTrue("The first playable segment needs only one complete translated sentence",
                window.getField("afterLast").getInt(plan.get(first))
                - window.getField("first").getInt(plan.get(first)) == 1);
    }

    private void germanProgressShowsPercentMinutesAndSeconds() {
        final Context app = getTargetContext();
        final Configuration locale = new Configuration(app.getResources().getConfiguration());
        locale.setLocale(Locale.GERMAN);
        final Context german = app.createConfigurationContext(locale);
        final int text = german.getResources().getIdentifier("gold_dub_progress_eta",
                "string", app.getPackageName());
        final int view = german.getResources().getIdentifier("goldDubProgress",
                "id", app.getPackageName());
        assertTrue("German progress UI resources must be packaged", text != 0 && view != 0);
        final String actual = german.getString(text, 42, 2, 7);
        assertTrue("Expected percent, minutes and zero-padded seconds: " + actual,
                actual.contains("42 %") && actual.contains("2 Min. 07 Sek.")
                        && actual.contains("Ganze Folge"));
        final int firstReady = german.getResources().getIdentifier("gold_dub_current_ready",
                "string", app.getPackageName());
        assertTrue("Playback readiness is a different status than full video progress",
                firstReady != 0 && german.getString(firstReady).contains("Wiedergabe")
                        && !german.getString(firstReady).contains("%"));
    }

    private static void assertTrue(final String message, final boolean value) {
        if (!value) {
            throw new AssertionError(message);
        }
    }

    private Class<?> targetClass(final String name) throws ReflectiveOperationException {
        return Class.forName(name, true, getTargetContext().getClassLoader());
    }

    private static Object invoke(final Object receiver, final String name, final Object... args) {
        try {
            for (final Method method : receiver.getClass().getDeclaredMethods()) {
                if (method.getName().equals(name) && method.getParameterCount() == args.length) {
                    method.setAccessible(true);
                    return method.invoke(receiver, args);
                }
            }
            throw new NoSuchMethodException(name);
        } catch (final ReflectiveOperationException failure) {
            throw new IllegalStateException(name, failure);
        }
    }

    private Object cue() {
        return cue("Good morning.");
    }

    private Object cue(final String text) {
        try {
            return invoke(invoke(targetClass("com.google.android.exoplayer2.text.Cue$Builder")
                    .getDeclaredConstructor().newInstance(), "setText", text), "build");
        } catch (final ReflectiveOperationException failure) {
            throw new IllegalStateException("Release caption cue", failure);
        }
    }

    private static String textOf(final Object cues) {
        final List<?> list = (List<?>) cues;
        if (list.isEmpty()) {
            return "";
        }
        try {
            final Object cue = list.get(0);
            final Object text = cue.getClass().getField("text").get(cue);
            return text == null ? "" : text.toString();
        } catch (final ReflectiveOperationException failure) {
            throw new IllegalStateException("Reading the actual rendered cue", failure);
        }
    }

    private Object controller(final boolean missing, final Consumer<String> show,
                              final Runnable ready, final Runnable error) {
        try {
            final Class<?> implementation = targetClass(
                    "org.schabi.newpipe.player.ui.GoldCaptionTranslator");
            for (final Constructor<?> ctor : implementation.getDeclaredConstructors()) {
                final Class<?>[] params = ctor.getParameterTypes();
                if (params.length != 4 || (params[0] == Context.class) == missing) {
                    continue;
                }
                final Object renderer = Proxy.newProxyInstance(params[1].getClassLoader(),
                        new Class<?>[] {params[1]}, (proxy, method, args) -> {
                            show.accept(textOf(args[0]));
                            return null;
                        });
                final Object provider = missing
                        ? Proxy.newProxyInstance(params[0].getClassLoader(),
                                new Class<?>[] {params[0]}, (proxy, method, args) -> null)
                        : getTargetContext();
                ctor.setAccessible(true);
                return ctor.newInstance(provider, renderer, ready, error);
            }
            throw new NoSuchMethodException("Caption controller constructor");
        } catch (final ReflectiveOperationException failure) {
            throw new IllegalStateException("Calling the release caption controller", failure);
        }
    }

    private void missingTranslatorDoesNotCrashAndPreservesEnglish() {
        final AtomicBoolean failed = new AtomicBoolean();
        final AtomicReference<String> rendered = new AtomicReference<>();
        runOnMainSync(() -> {
            final Object tested = controller(true, rendered::set,
                    () -> { throw new AssertionError("Unexpected success"); },
                    () -> failed.set(true));
            invoke(tested, "render", Collections.singletonList(cue()));
            invoke(tested, "prepare");
            invoke(tested, "close");
        });
        assertTrue("Missing backend did not report failure", failed.get());
        assertTrue("English cue was not preserved", "Good morning.".equals(rendered.get()));
    }

    private void readableCaptionAtPortraitWidths() {
        runOnMainSync(() -> {
            try {
                final Class<?> display = targetClass(
                        "org.schabi.newpipe.player.ui.GoldCaptionDisplay");
                final Class<?> subtitle = targetClass(
                        "com.google.android.exoplayer2.ui.SubtitleView");
                final Method apply = display.getDeclaredMethod(
                        "apply", subtitle, float.class, boolean.class);
                final Method format = display.getDeclaredMethod("translatedCue", String.class);
                apply.setAccessible(true);
                format.setAccessible(true);
                final String text = "Die Beziehung der beiden steht seit der ersten Episode im "
                        + "Mittelpunkt dieser Serie.";
                final Object cue = format.invoke(null, text);
                final List<?> cues = Collections.singletonList(cue);
                assertTrue("Long caption text was changed", text.equals(textOf(cues)));
                final float density = getTargetContext().getResources().getDisplayMetrics().density;
                for (final int dp : new int[] {360, 412}) {
                    final View view = (View) subtitle.getConstructor(Context.class)
                            .newInstance(getTargetContext());
                    apply.invoke(null, view, 1f, false);
                    invoke(view, "setCues", cues);
                    final int width = Math.round(dp * density);
                    final int height = Math.round(200 * density);
                    view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                    view.layout(0, 0, width, height);
                    final Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                    bitmap.eraseColor(Color.MAGENTA);
                    view.draw(new Canvas(bitmap));
                    int lightRows = 0;
                    int darkPixels = 0;
                    boolean onLightRow = false;
                    for (int y = height / 2; y < height; y++) {
                        int white = 0;
                        for (int x = 0; x < width; x++) {
                            final int pixel = bitmap.getPixel(x, y);
                            if (Color.red(pixel) > 225 && Color.green(pixel) > 225
                                    && Color.blue(pixel) > 225) {
                                white++;
                                assertTrue("Caption overflows its side margin",
                                        x > width / 40 && x < width - width / 40);
                            } else if (Color.red(pixel) < 38 && Color.green(pixel) < 38
                                    && Color.blue(pixel) < 38) {
                                darkPixels++;
                            }
                        }
                        if (white > 2 && !onLightRow) {
                            lightRows++;
                        }
                        onLightRow = white > 2;
                    }
                    bitmap.recycle();
                    assertTrue("Expected a visible, wrapped caption at " + dp, lightRows >= 2);
                    assertTrue("Expected a dark background at " + dp, darkPixels > 500);
                }
            } catch (final ReflectiveOperationException failure) {
                throw new IllegalStateException("Testing the real translated subtitle view", failure);
            }
        });
    }

    private void futureCaptionIsTranslatedBeforeItIsShown() throws Exception {
        final String ttml = "<tt xmlns=\"http://www.w3.org/ns/ttml\"><body><div>"
                + "<p begin=\"00:00:05.000\" end=\"00:00:07.000\">Good morning.</p>"
                + "</div></body></tt>";
        final Class<?> reader = targetClass(
                "org.schabi.newpipe.player.ui.GoldCaptionLookahead");
        final Method decode = reader.getDeclaredMethod("decode", byte[].class, String.class);
        decode.setAccessible(true);
        final Object timeline = decode.invoke(null, ttml.getBytes(StandardCharsets.UTF_8),
                "application/ttml+xml");
        final CountDownLatch ready = new CountDownLatch(1);
        final AtomicBoolean failed = new AtomicBoolean();
        final AtomicBoolean prepared = new AtomicBoolean();
        final AtomicReference<String> rendered = new AtomicReference<>("");
        final AtomicReference<Object> holder = new AtomicReference<>();
        runOnMainSync(() -> {
            final Object tested = controller(false, rendered::set, ready::countDown, () -> {
                failed.set(true);
                ready.countDown();
            });
            holder.set(tested);
            invoke(tested, "setLookahead", timeline, 0L);
            invoke(tested, "prepare");
        });
        try {
            assertTrue("Read-ahead translator not ready", ready.await(30, TimeUnit.SECONDS));
            assertTrue("Read-ahead translation failed", !failed.get());
            final long deadline = android.os.SystemClock.elapsedRealtime() + 10_000;
            do {
                runOnMainSync(() -> prepared.set((Boolean) invoke(holder.get(),
                        "hasPreparedText", "Good morning.")));
                if (!prepared.get()) {
                    Thread.sleep(25);
                }
            } while (!prepared.get() && android.os.SystemClock.elapsedRealtime() < deadline);
            assertTrue("Future timed cue was not cached before playback", prepared.get());
            runOnMainSync(() -> {
                assertTrue("Future caption appeared early", rendered.get().isEmpty());
                invoke(holder.get(), "render", Collections.singletonList(cue()));
                assertTrue("German cue did not appear in the same render call",
                        rendered.get().toLowerCase(Locale.ROOT).contains("morgen"));
                invoke(holder.get(), "render", Collections.emptyList());
                assertTrue("Subtitle stayed visible after its cue ended", rendered.get().isEmpty());
            });
        } finally {
            runOnMainSync(() -> invoke(holder.get(), "close"));
        }
    }

    private void providerCaptionsPreserveTimedLinesAndSilence() throws Exception {
        final Class<?> reader = targetClass(
                "org.schabi.newpipe.player.ui.GoldCaptionLookahead");
        final Method url = reader.getDeclaredMethod("youtubeGermanUrl", String.class);
        url.setAccessible(true);
        final String result = (String) url.invoke(null,
                "https://www.youtube.com/api/timedtext?v=test&lang=en&fmt=ttml");
        assertTrue("German provider URL must keep the original caption parameters",
                result != null && result.contains("lang=en&fmt=ttml&tlang=de"));
        assertTrue("Look-alike host must not receive the request", url.invoke(null,
                "https://www.youtube.com.example.org/api/timedtext?v=test&lang=en") == null);
        final Method decode = reader.getDeclaredMethod("decode", byte[].class, String.class);
        decode.setAccessible(true);
        final String sample = "<tt xmlns=\"http://www.w3.org/ns/ttml\"><body><div>"
                + "<p begin=\"00:00:02.000\" end=\"00:00:03.000\">So fing es an.</p>"
                + "<p begin=\"00:00:03.000\" end=\"00:00:04.000\">So fing es an."
                + "<br/>Dann ging es weiter.</p></div></body></tt>";
        final Object timeline = decode.invoke(null, sample.getBytes(StandardCharsets.UTF_8),
                "application/ttml+xml");
        assertTrue("Provider placement before its event", ((List<?>) invoke(timeline,
                "activeAt", 1999L)).isEmpty());
        final List<?> shortLine = (List<?>) invoke(timeline, "activeAt", 2000L);
        assertTrue("First stage shown exactly at its cue", shortLine.size() == 1
                && "So fing es an.".equals(shortLine.get(0)));
        final List<?> twoLines = (List<?>) invoke(timeline, "activeAt", 3000L);
        assertTrue("Provider lines should not be reworded, flattened or displayed in advance",
                twoLines.size() == 1 && "So fing es an.\nDann ging es weiter."
                        .equals(twoLines.get(0)));
        final Class<?> style = targetClass("org.schabi.newpipe.player.ui.GoldCaptionDisplay");
        final Method format = style.getDeclaredMethod("providerCue", String.class);
        format.setAccessible(true);
        assertTrue("Player display must preserve the provider's line break",
                twoLines.get(0).equals(textOf(Collections.singletonList(
                        format.invoke(null, twoLines.get(0))))));
        assertTrue("Provider text must disappear at the end", ((List<?>) invoke(timeline,
                "activeAt", 4000L)).isEmpty());
    }

    private void rollingCaptionsDoNotRetranslateTheirOverlap() throws InterruptedException {
        final CountDownLatch ready = new CountDownLatch(1);
        final CountDownLatch morning = new CountDownLatch(1);
        final AtomicBoolean failed = new AtomicBoolean();
        final AtomicReference<String> rendered = new AtomicReference<>("");
        final AtomicReference<Object> holder = new AtomicReference<>();
        runOnMainSync(() -> {
            final Object tested = controller(false, text -> {
                rendered.set(text);
                if (text.toLowerCase(Locale.ROOT).contains("morgen")) {
                    morning.countDown();
                }
            }, ready::countDown, () -> {
                failed.set(true);
                ready.countDown();
            });
            holder.set(tested);
            invoke(tested, "prepare");
        });
        try {
            assertTrue("Rolling translator not ready", ready.await(30, TimeUnit.SECONDS));
            assertTrue("Rolling translator model failed", !failed.get());
            runOnMainSync(() -> {
                final Object tested = holder.get();
                invoke(tested, "updatePosition", 1000L);
                invoke(tested, "render", Collections.singletonList(cue("Yesterday we went to the library.")));
                invoke(tested, "updatePosition", 2800L);
                invoke(tested, "render", Collections.singletonList(cue("went to the library. Good morning to all.")));
            });
            assertTrue("New line not translated", morning.await(20, TimeUnit.SECONDS));
            assertTrue("Old part appeared again", !rendered.get().toLowerCase(Locale.ROOT)
                    .contains("bibliothek"));
        } finally {
            runOnMainSync(() -> invoke(holder.get(), "close"));
        }
    }

    private void retiredLinesDoNotReappearDuringPlayback() throws Exception {
        final Object controller = targetClass("org.schabi.newpipe.player.GoldCaptionSequence")
                .getDeclaredConstructor().newInstance();
        final String oldCue = "How the story starts";
        final String newCue = "What happens after that";
        assertTrue("First source cue missing",
                Boolean.TRUE.equals(invoke(controller, "acceptSource", oldCue, 1000L)));
        assertTrue("New source cue missing",
                Boolean.TRUE.equals(invoke(controller, "acceptSource", newCue, 1800L)));
        assertTrue("Stale callback must not reappear",
                Boolean.FALSE.equals(invoke(controller, "acceptSource", oldCue, 2000L)));
        invoke(controller, "roll", "Zuerst kam das.");
        assertTrue("Newest line belongs at the bottom",
                "Zuerst kam das.\nDanach hier".equals(invoke(controller, "roll", "Danach hier")));
        assertTrue("Extending the bottom line must not repeat the upper line",
                "Zuerst kam das.\nDanach hier der Rest".equals(
                        invoke(controller, "roll", "Danach hier der Rest")));
        invoke(controller, "acceptSource", "", 2500L);
        assertTrue("Silence clears the displayed lines", "".equals(invoke(controller, "roll", "")));
        assertTrue("Silence must not let a retired callback reappear",
                Boolean.FALSE.equals(invoke(controller, "acceptSource", oldCue, 2600L)));
        assertTrue("A new line must not inherit cleared context",
                "Neu hier.".equals(invoke(controller, "roll", "Neu hier.")));
        invoke(controller, "resetPlayback");
        assertTrue("An explicit seek permits intentional replay",
                Boolean.TRUE.equals(invoke(controller, "acceptSource", oldCue, 950L)));
    }

    private void sourceDialogueKeepsVoiceLabelsAndRejectsMissingTranslation() throws Exception {
        final Class<?> reader = targetClass("org.schabi.newpipe.player.ui.GoldCaptionLookahead");
        final Method decode = reader.getDeclaredMethod("decode", byte[].class, String.class);
        decode.setAccessible(true);
        final String first = "WEBVTT\n\n00:00:01.000 --> 00:00:02.500\n<v Alex>First line\n\n";
        final String second = "00:00:04.000 --> 00:00:05.500\n<v Chris>Second line\n";
        final Object source = decode.invoke(null, (first + second).getBytes(StandardCharsets.UTF_8),
                "text/vtt");
        final Object partial = decode.invoke(null, first.getBytes(StandardCharsets.UTF_8),
                "text/vtt");
        assertTrue("German track with a missing passage must not replace the source",
                Boolean.FALSE.equals(invoke(partial, "covers", source, 6500L)));
        final List<?> blocks = (List<?>) invoke(source, "dubBlocks", 6500L);
        assertTrue("Both speakers must remain distinct",
                blocks.size() == 2 && "Alex".equals(blocks.get(0).getClass().getField("speaker")
                    .get(blocks.get(0))) && "Chris".equals(blocks.get(1).getClass()
                    .getField("speaker").get(blocks.get(1))));
    }

    private void preparedNarrationIsPlayableAndKeepsItsTime() throws Exception {
        final File input = File.createTempFile("gold-test-voice", ".wav",
                getTargetContext().getCacheDir());
        final File output = File.createTempFile("gold-test-dub", ".wav",
                getTargetContext().getCacheDir());
        try {
            try (RandomAccessFile file = new RandomAccessFile(input, "rw")) {
                final int size = 16000;
                file.writeBytes("RIFF");
                file.writeInt(Integer.reverseBytes(36 + size));
                file.writeBytes("WAVEfmt ");
                file.writeInt(Integer.reverseBytes(16));
                file.writeShort(Short.reverseBytes((short) 1));
                file.writeShort(Short.reverseBytes((short) 1));
                file.writeInt(Integer.reverseBytes(16000));
                file.writeInt(Integer.reverseBytes(32000));
                file.writeShort(Short.reverseBytes((short) 2));
                file.writeShort(Short.reverseBytes((short) 16));
                file.writeBytes("data");
                file.writeInt(Integer.reverseBytes(size));
                for (int i = 0; i < size / 2; i++) {
                    file.writeShort(Short.reverseBytes((short) (1200 * (i % 40 < 20 ? 1 : -1))));
                }
            }
            final Object wave = targetClass("org.schabi.newpipe.player.GoldDubWave")
                    .getDeclaredConstructor(File.class, long.class).newInstance(output, 4000L);
            try {
                final float measured = (float) invoke(wave, "addOrRetryRate", input, 1500L, 1900L);
                assertTrue("A 500 ms clip needs a measured retry for a 400 ms slot",
                        measured > 1.23f && measured < 1.31f);
                invoke(wave, "add", input, 1500L);
                assertTrue("Overflow must not abort narration",
                        Boolean.FALSE.equals(invoke(wave, "add", input, 2300L, 2400L)));
                assertTrue("Later phrase remains available",
                        Boolean.TRUE.equals(invoke(wave, "add", input, 3000L, 3600L)));
            } finally {
                invoke(wave, "close");
            }
            try (RandomAccessFile pcm = new RandomAccessFile(output, "r")) {
                pcm.seek(44 + 1499 * 48);
                assertTrue("Unexpected audio before start", pcm.readShort() == 0);
                pcm.seek(44 + 1500 * 48);
                assertTrue("Voice PCM did not start at its time",
                        Short.reverseBytes(pcm.readShort()) == 1200);
                pcm.seek(44 + 2350 * 48);
                assertTrue("Skipped window must remain silent", pcm.readShort() == 0);
                pcm.seek(44 + 3000 * 48);
                assertTrue("Later phrase must remain playable",
                        Short.reverseBytes(pcm.readShort()) == 1200);
            }
            final MediaPlayer decoder = new MediaPlayer();
            try {
                decoder.setDataSource(output.getAbsolutePath());
                decoder.prepare();
                assertTrue("The generated Android track must be 4 seconds",
                        Math.abs(decoder.getDuration() - 4000) <= 50);
                decoder.setVolume(0f, 0f);
                decoder.start();
                Thread.sleep(250);
                assertTrue("Android did not play the prepared file", decoder.isPlaying());
                decoder.pause();
                assertTrue("Narration did not pause independently", !decoder.isPlaying());
            } finally {
                decoder.release();
            }
            // The spoken text and the visible line retain every word even at a hard slot boundary.
            final Object natural = targetClass("org.schabi.newpipe.player.GoldDubWave")
                    .getDeclaredConstructor(File.class, long.class).newInstance(output, 4000L);
            try {
                invoke(natural, "addNatural", input, 1500L);
                invoke(natural, "addNatural", input, 1600L);
                invoke(natural, "finish", 1800L);
            } finally {
                invoke(natural, "close");
            }
            assertTrue("Two full 500 ms lines extend beyond the 1800 ms base window",
                    output.length() == 44 + 2500 * 48);
            final String spoken = "Dieser ganze deutsche Satz bleibt ohne Kürzung erhalten, "
                    + "auch wenn das Original kürzer war.";
            final Class<?> display = targetClass("org.schabi.newpipe.player.ui.GoldCaptionDisplay");
            final Method sentence = display.getDeclaredMethod("spokenSentence", String.class);
            sentence.setAccessible(true);
            final Object rendered = sentence.invoke(null, spoken);
            final String displayed = textOf(Collections.singletonList(rendered));
            assertTrue("Caption text must equal the text sent to speech synthesis",
                    spoken.equals(displayed.replace('\n', ' ')));
            assertTrue("Long speech should wrap without removal", displayed.contains("\n"));
        } finally {
            input.delete();
            output.delete();
        }
    }

    private void stockGermanAudioTakesPriorityOverLocalNarration() throws Exception {
        final Class<?> policy = targetClass("org.schabi.newpipe.player.GoldDubEligibility");
        final Method check = policy.getMethod("isGermanAudio", Locale.class,
                String.class, String.class);
        final Method offer = policy.getMethod("offerFallback", boolean.class,
                boolean.class, boolean.class);
        final boolean nativeGerman = (boolean) check.invoke(null, Locale.GERMANY,
                "de-DE.1", "Deutsch (Original)");
        final boolean dubbedGerman = (boolean) check.invoke(null, null,
                "de.4", "German (auto-dubbed)");
        final boolean english = (boolean) check.invoke(null, Locale.ENGLISH, "en.1", "English");
        assertTrue("Official German tracks must suppress the local option",
                nativeGerman && dubbedGerman
                        && !((boolean) offer.invoke(null, true, true, nativeGerman))
                        && !((boolean) offer.invoke(null, true, true, dubbedGerman)));
        assertTrue("English-only YouTube audio can have a local fallback",
                !english && ((boolean) offer.invoke(null, true, true, english)));
        assertTrue("Unknown inventory or another service may not start narration",
                !((boolean) offer.invoke(null, true, false, false))
                        && !((boolean) offer.invoke(null, false, true, false)));
    }

    private void signedAppDownloadsModelAndTranslatesRealCue() throws InterruptedException {
        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicBoolean failed = new AtomicBoolean();
        final AtomicReference<String> translated = new AtomicReference<>();
        final AtomicReference<Object> holder = new AtomicReference<>();
        runOnMainSync(() -> {
            final Object tested = controller(false, text -> {
                if (text.toLowerCase(Locale.ROOT).contains("morgen")) {
                    translated.set(text);
                    finished.countDown();
                }
            }, () -> invoke(holder.get(), "render", Collections.singletonList(cue())), () -> {
                failed.set(true);
                finished.countDown();
            });
            holder.set(tested);
            invoke(tested, "prepare");
        });
        try {
            assertTrue("ML Kit model download/translation timed out", finished.await(150,
                    TimeUnit.SECONDS));
            assertTrue("ML Kit translator reported a model/startup failure", !failed.get());
            assertTrue("No rendered German cue", translated.get() != null);
        } finally {
            runOnMainSync(() -> invoke(holder.get(), "close"));
        }
    }
}
