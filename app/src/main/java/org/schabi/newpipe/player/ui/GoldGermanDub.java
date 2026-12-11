package org.schabi.newpipe.player.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.nl.translate.Translator;

import org.schabi.newpipe.R;
import org.schabi.newpipe.player.GoldCaptionFlow;
import org.schabi.newpipe.player.GoldCaptionTimeline;
import org.schabi.newpipe.player.GoldDubPlan;
import org.schabi.newpipe.player.GoldDubProgress;
import org.schabi.newpipe.player.GoldDubSpeakers;
import org.schabi.newpipe.player.GoldDubWave;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.function.IntConsumer;

import okhttp3.Call;

/** Prepares a separate on-device German narration; never uploads the video's audio. */
final class GoldGermanDub implements AutoCloseable {
    private static final float ORIGINAL_MIX = 0.02f;
    private static final long DRIFT_LIMIT_MS = 420;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final ExoPlayer video;
    private final long durationMs;
    private final IntConsumer status;
    private final Runnable onStopped;
    private final File directory;
    private final File trackFile;
    private final File phraseFile;
    private final Runnable tick = this::sync;
    private final Runnable initTimeout = () -> fail(R.string.gold_dub_voice_missing);
    private volatile boolean closed;
    @Nullable
    private volatile Pending pending;
    @Nullable
    private Call request;
    @Nullable
    private TextToSpeech voice;
    @Nullable
    private Thread worker;
    @Nullable
    private MediaPlayer narration;
    private List<GoldDubWave.Span> speech = Collections.emptyList();
    private boolean partial;
    private List<Voice> germanVoices = Collections.emptyList();
    @Nullable
    private PopupWindow voicePicker;
    private Map<String, Integer> chosenVoices = Collections.emptyMap();
    private boolean ready;
    private long lastProgressMs = -1000;
    @Nullable
    private ProgressListener progressListener;
    private boolean seeking;
    private boolean mixed;
    private float originalVolume;
    private float activeVolume;
    private float activeSpeed = 1;

    GoldGermanDub(final Context context, final ExoPlayer video, final long durationMs,
                  final IntConsumer status, final Runnable onStopped) throws IOException {
        this.context = context.getApplicationContext();
        this.video = video;
        this.durationMs = durationMs;
        this.status = status;
        this.onStopped = onStopped;
        if (durationMs <= 0 || durationMs > GoldDubPlan.MAX_DURATION_MS
                || this.context.getCacheDir().getUsableSpace() < durationMs * 48 + 16L * 1024 * 1024) {
            throw new IOException("Narration duration or space exceeds local limit");
        }
        directory = File.createTempFile("gold-dub-", ".cache", this.context.getCacheDir());
        if (!directory.delete() || !directory.mkdir()) {
            directory.delete();
            throw new IOException("Cannot create narration cache");
        }
        trackFile = new File(directory, "narration.wav");
        phraseFile = new File(directory, "phrase.wav");
    }

    interface ProgressListener {
        void onProgress(int percent, long remainingSeconds);
    }

    void setProgressListener(final ProgressListener listener) {
        progressListener = listener;
        listener.onProgress(0, GoldDubProgress.UNKNOWN_SECONDS);
    }

    private void emitProgress(final int percent, final long seconds) {
        if (!closed && progressListener != null) {
            progressListener.onProgress(percent, seconds);
        }
    }

    private void reportProgress(final int total, final int done, final long started) {
        final long now = SystemClock.elapsedRealtime();
        if (done > 0 && done < total && now - lastProgressMs < 350) {
            return;
        }
        lastProgressMs = now;
        final int percent = GoldDubProgress.percent(total, done);
        final long seconds = GoldDubProgress.remainingSeconds(total, done, now - started);
        main.post(() -> emitProgress(percent, seconds));
    }

    boolean isReady() {
        return ready && !closed;
    }

    void start(final String url, final String mime, final boolean alreadyGerman) {
        start(url, mime, alreadyGerman, null);
    }

    void start(final String url, final String mime, final boolean alreadyGerman,
               @Nullable final View anchor) {
        try {
            request = GoldCaptionLookahead.load(url, mime, original -> {
                if (closed) {
                    return;
                }
                if (original == null || !original.hasText()) {
                    fail(R.string.gold_dub_track_missing);
                    return;
                }
                final String germanUrl = !alreadyGerman
                        ? GoldCaptionLookahead.youtubeGermanUrl(url) : null;
                if (germanUrl == null) {
                    initializeVoice(original, alreadyGerman, anchor);
                    return;
                }
                try {
                    request = GoldCaptionLookahead.load(germanUrl, mime, true, translated -> {
                        if (!closed) {
                            final boolean german;
                            try {
                                german = translated != null && translated.hasText()
                                        && translated.covers(original, durationMs);
                            } catch (final RuntimeException unsupported) {
                                initializeVoice(original, false, anchor);
                                return;
                            }
                            initializeVoice(german ? translated : original, german, anchor);
                        }
                    });
                } catch (final RuntimeException unsupported) {
                    initializeVoice(original, false, anchor);
                }
            });
        } catch (final RuntimeException failure) {
            fail(R.string.gold_dub_track_missing);
        }
    }

    private void initializeVoice(final GoldCaptionTimeline timeline, final boolean german,
                                 @Nullable final View anchor) {
        try {
            main.postDelayed(initTimeout, 10000);
            voice = new TextToSpeech(context, code -> main.post(() -> {
                if (closed) {
                    return;
                }
                main.removeCallbacks(initTimeout);
                try {
                    final TextToSpeech engine = voice;
                    if (code != TextToSpeech.SUCCESS || engine == null || !configureVoice(engine)) {
                        fail(R.string.gold_dub_voice_missing);
                        return;
                    }
                    if (anchor != null && anchor.isAttachedToWindow()) {
                        showVoicePicker(anchor, timeline, german, engine);
                    } else {
                        launchTrack(timeline, german, engine);
                    }
                } catch (final RuntimeException failure) {
                    fail(R.string.gold_dub_voice_missing);
                }
            }));
        } catch (final RuntimeException failure) {
            fail(R.string.gold_dub_voice_missing);
        }
    }

    private void launchTrack(final GoldCaptionTimeline timeline, final boolean german,
                             final TextToSpeech engine) {
        if (closed) {
            return;
        }
        worker = new Thread(() -> createTrack(timeline, german, engine), "GoldDub");
        worker.start();
    }

    private void showVoicePicker(final View anchor, final GoldCaptionTimeline timeline,
                                 final boolean german, final TextToSpeech engine) {
        final Context ui = anchor.getContext();
        final Map<String, String> samples = new LinkedHashMap<>();
        for (final GoldDubPlan.Block block : timeline.dubBlocks(durationMs)) {
            if (samples.size() < 12 && !block.speaker.isEmpty()) {
                samples.putIfAbsent(block.speaker, block.text);
            }
        }
        if (samples.isEmpty()) {
            samples.put("", "");
        }
        final ScrollView scroll = new ScrollView(ui);
        final LinearLayout rows = new LinearLayout(ui);
        rows.setOrientation(LinearLayout.VERTICAL);
        final int padding = Math.round(16 * ui.getResources().getDisplayMetrics().density);
        rows.setPadding(padding, padding, padding, padding);
        scroll.addView(rows);
        final TextView title = new TextView(ui);
        title.setText(R.string.gold_dub_voices);
        title.setTextColor(Color.WHITE);
        title.setTextSize(20);
        rows.addView(title);
        final TextView help = new TextView(ui);
        help.setText(samples.containsKey("") ? R.string.gold_dub_voice_unmarked
                : R.string.gold_dub_voice_explainer);
        help.setTextColor(Color.WHITE);
        rows.addView(help);
        final List<String> options = new ArrayList<>();
        for (int i = 0; i < germanVoices.size(); i++) {
            options.add(ui.getString(R.string.gold_dub_voice_option, i + 1));
        }
        final Map<String, Spinner> controls = new LinkedHashMap<>();
        int previous = 0;
        for (final String speaker : samples.keySet()) {
            final TextView label = new TextView(ui);
            label.setText(speaker.isEmpty() ? ui.getString(R.string.gold_dub_voice_all) : speaker);
            label.setTextColor(Color.WHITE);
            rows.addView(label);
            final LinearLayout row = new LinearLayout(ui);
            final Spinner spinner = new Spinner(ui);
            spinner.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
            final ArrayAdapter<String> adapter = new ArrayAdapter<String>(ui,
                    android.R.layout.simple_spinner_item, options) {
                @NonNull
                @Override
                public View getView(final int position, @Nullable final View recycled,
                                    @NonNull final ViewGroup parent) {
                    final View view = super.getView(position, recycled, parent);
                    ((TextView) view).setTextColor(Color.WHITE);
                    return view;
                }
            };
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spinner.setAdapter(adapter);
            spinner.setSelection(previous++ % options.size());
            row.addView(spinner, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            final Button preview = new Button(ui);
            preview.setText(R.string.gold_dub_voice_preview);
            preview.setOnClickListener(v -> {
                engine.stop();
                engine.setPitch(1f);
                engine.setSpeechRate(1f);
                if (engine.setVoice(germanVoices.get(spinner.getSelectedItemPosition()))
                        == TextToSpeech.SUCCESS) {
                    engine.speak(ui.getString(R.string.gold_dub_voice_sample),
                            TextToSpeech.QUEUE_FLUSH, new Bundle(), "voice-preview");
                }
            });
            row.addView(preview);
            rows.addView(row);
            controls.put(speaker, spinner);
        }
        final Button apply = new Button(ui);
        apply.setText(R.string.gold_dub_voice_apply);
        rows.addView(apply);
        final int screenWidth = anchor.getRootView().getWidth();
        final int screenHeight = anchor.getRootView().getHeight();
        final PopupWindow window = new PopupWindow(scroll, Math.max(padding * 12,
                Math.min(padding * 26, screenWidth - 2 * padding)),
                Math.min(screenHeight * 4 / 5, padding * 36), true);
        window.setBackgroundDrawable(new ColorDrawable(0xff171717));
        window.setElevation(padding);
        window.setOutsideTouchable(true);
        voicePicker = window;
        window.setOnDismissListener(() -> {
            voicePicker = null;
            if (!closed && worker == null) {
                onStopped.run();
            }
        });
        apply.setOnClickListener(v -> {
            final Map<String, Integer> selection = new LinkedHashMap<>();
            controls.forEach((name, spinner) -> selection.put(name,
                    spinner.getSelectedItemPosition()));
            chosenVoices = selection;
            engine.stop();
            launchTrack(timeline, german, engine);
            window.dismiss();
        });
        window.showAtLocation(anchor, Gravity.CENTER, 0, 0);
    }

    private boolean configureVoice(final TextToSpeech engine) {
        final Set<Voice> voices = engine.getVoices();
        if (voices == null) {
            return false;
        }
        final Voice preferred = engine.getDefaultVoice();
        germanVoices = voices.stream()
                .filter(v -> "de".equals(v.getLocale().getLanguage()))
                .filter(v -> !v.isNetworkConnectionRequired())
                .filter(v -> v.getFeatures() == null || !v.getFeatures().contains(
                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))
                .sorted(Comparator.comparing((Voice v) -> v.equals(preferred))
                        .thenComparingInt(Voice::getQuality)
                        .thenComparing(v -> Locale.GERMANY.equals(v.getLocale()))
                        .thenComparing(Voice::getName).reversed())
                .limit(12)
                .collect(Collectors.toList());
        return !germanVoices.isEmpty()
                && engine.setVoice(germanVoices.get(0)) == TextToSpeech.SUCCESS
                && engine.setSpeechRate(1.04f) == TextToSpeech.SUCCESS
                && engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override
                    public void onStart(final String id) {
                    }

                    @Override
                    public void onDone(final String id) {
                        completed(id, true);
                    }

                    @Override
                    public void onError(final String id) {
                        completed(id, false);
                    }
                }) == TextToSpeech.SUCCESS;
    }

    private void completed(final String id, final boolean ok) {
        final Pending requestState = pending;
        if (requestState != null && requestState.id.equals(id)) {
            requestState.success = ok;
            requestState.done.countDown();
        }
    }

    private void createTrack(final GoldCaptionTimeline timeline, final boolean german,
                             final TextToSpeech engine) {
        Translator local = null;
        int phase = R.string.gold_dub_timing_failed;
        try {
            final List<GoldDubPlan.Block> blocks = timeline.dubBlocks(durationMs);
            if (blocks.isEmpty()) {
                main.post(() -> fail(R.string.gold_dub_track_missing));
                return;
            }
            if (!german) {
                phase = R.string.gold_dub_model_failed;
                local = GoldCaptionTranslator.openTranslator(context);
                Tasks.await(local.downloadModelIfNeeded(new DownloadConditions.Builder()
                        .requireWifi().build()), 120, TimeUnit.SECONDS);
            }
            phase = R.string.gold_dub_storage_failed;
            try (GoldDubWave wave = new GoldDubWave(trackFile, durationMs)) {
                int skipped = 0;
                int errors = 0;
                final GoldDubSpeakers slots = GoldDubSpeakers.parse(null);
                final long started = SystemClock.elapsedRealtime();
                for (int i = 0; i < blocks.size(); i++) {
                    if (closed || Thread.currentThread().isInterrupted()) {
                        return;
                    }
                    reportProgress(blocks.size(), i, started);
                    final GoldDubPlan.Block block = blocks.get(i);
                    phase = R.string.gold_dub_model_failed;
                    final String t = local == null ? block.text
                            : Tasks.await(local.translate(GoldCaptionFlow.translationInput(
                                    block.text)), 20, TimeUnit.SECONDS);
                    phase = R.string.gold_dub_synthesis_failed;
                    if (t == null || t.trim().isEmpty()
                            || t.length() > TextToSpeech.getMaxSpeechInputLength()) {
                        skipped++;
                        continue;
                    }
                    final long next = i + 1 < blocks.size() ? blocks.get(i + 1).fromMs
                            : durationMs;
                    final long limit = Math.min(next, Math.min(durationMs, block.toMs + 1400));
                    final int automatic = slots.slot(block.speaker, germanVoices.size());
                    final int index = chosenVoices.getOrDefault(block.speaker, automatic);
                    final Voice voiceForSpeaker = germanVoices.get(index);
                    if (engine.setVoice(voiceForSpeaker) != TextToSpeech.SUCCESS) {
                        engine.setVoice(germanVoices.get(0));
                    }
                    if (!synthesize(engine, t, i + "-base", 1f)) {
                        if (++errors >= 3) {
                            throw new IOException("Repeated synthesis errors");
                        }
                        skipped++;
                        continue;
                    }
                    errors = 0;
                    boolean included = wave.add(phraseFile, block.fromMs, limit, 1.02);
                    if (!included && synthesize(engine, t, i + "-moderate", 1.13f)) {
                        included = wave.add(phraseFile, block.fromMs, limit, 1.03);
                    }
                    if (!included && synthesize(engine, t, i + "-fast", 1.27f)) {
                        included = wave.add(phraseFile, block.fromMs, limit, 1.07);
                    }
                    if (!included && synthesize(engine, t, i + "-rescue", 1.43f)) {
                        included = wave.add(phraseFile, block.fromMs, limit);
                    }
                    if (!included) {
                        skipped++;
                    }
                    phraseFile.delete();
                }
                reportProgress(blocks.size(), blocks.size(), started);
                final List<GoldDubWave.Span> generated = wave.getSpans();
                if (generated.isEmpty()) {
                    main.post(() -> fail(R.string.gold_dub_timing_failed));
                    return;
                }
                final boolean keepOriginalParts = skipped > 0;
                main.post(() -> {
                    speech = generated;
                    partial = keepOriginalParts;
                    openTrack();
                });
            }
        } catch (final InterruptedException stop) {
            Thread.currentThread().interrupt();
        } catch (final Exception | LinkageError failure) {
            final int message = phase;
            main.post(() -> fail(message));
        } finally {
            if (local != null) {
                local.close();
            }
            if (closed) {
                deleteTemporaryFiles();
            }
        }
    }

    private boolean synthesize(final TextToSpeech engine, final String text,
                               final String id, final float rate) throws InterruptedException {
        phraseFile.delete();
        final Pending utterance = new Pending(id);
        pending = utterance;
        try {
            if (engine.setSpeechRate(rate) != TextToSpeech.SUCCESS
                    || engine.synthesizeToFile(text, new Bundle(), phraseFile, id)
                    != TextToSpeech.SUCCESS) {
                return false;
            }
            if (!utterance.done.await(20, TimeUnit.SECONDS)) {
                engine.stop();
                return false;
            }
            return utterance.success;
        } finally {
            pending = null;
        }
    }

    private void openTrack() {
        if (closed) {
            return;
        }
        try {
            final MediaPlayer audio = new MediaPlayer();
            narration = audio;
            audio.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            audio.setDataSource(trackFile.getAbsolutePath());
            audio.setOnPreparedListener(loaded -> {
                if (!closed && narration == loaded) {
                    ready = true;
                    emitProgress(100, 0);
                    status.accept(partial ? R.string.gold_dub_partial : R.string.gold_dub_ready);
                    seek(video.getCurrentPosition());
                    sync();
                }
            });
            audio.setOnSeekCompleteListener(ignored -> seeking = false);
            audio.setOnErrorListener((ignored, what, extra) -> {
                fail(R.string.gold_dub_playback_failed);
                return true;
            });
            audio.prepareAsync();
        } catch (final IOException | RuntimeException failure) {
            fail(R.string.gold_dub_playback_failed);
        }
    }

    void seek(final long position) {
        final MediaPlayer audio = narration;
        if (!isReady() || audio == null || seeking) {
            return;
        }
        try {
            seeking = true;
            final long bounded = Math.min(durationMs - 1, Math.max(0, position));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audio.seekTo(bounded, MediaPlayer.SEEK_CLOSEST);
            } else {
                audio.seekTo((int) bounded);
            }
        } catch (final RuntimeException failure) {
            fail(R.string.gold_dub_playback_failed);
        }
    }

    private void sync() {
        final MediaPlayer audio = narration;
        if (!isReady() || audio == null) {
            return;
        }
        try {
            final long position = video.getCurrentPosition();
            if (!video.isPlaying() || position >= durationMs - 100) {
                if (audio.isPlaying()) {
                    audio.pause();
                }
                restoreOriginal();
            } else if (seeking || Math.abs(audio.getCurrentPosition() - position) > DRIFT_LIMIT_MS) {
                if (audio.isPlaying()) {
                    audio.pause();
                }
                restoreOriginal();
                seek(position);
            } else {
                final boolean englishQuiet = GoldDubWave.contains(speech, position)
                        || GoldDubWave.contains(speech, position + 120)
                        || GoldDubWave.contains(speech, Math.max(0, position - 180));
                if (!englishQuiet) {
                    restoreOriginal();
                } else if (!mixed || Math.abs(video.getVolume() - activeVolume) > 0.001f) {
                    originalVolume = video.getVolume();
                    activeVolume = originalVolume * ORIGINAL_MIX;
                    video.setVolume(activeVolume);
                    mixed = true;
                    audio.setVolume(originalVolume, originalVolume);
                }
                final float speed = video.getPlaybackParameters().speed;
                if (Math.abs(speed - activeSpeed) > 0.001f) {
                    audio.setPlaybackParams(new PlaybackParams().allowDefaults().setSpeed(speed));
                    activeSpeed = speed;
                }
                if (!audio.isPlaying()) {
                    audio.start();
                }
            }
            main.postDelayed(tick, 160);
        } catch (final RuntimeException failure) {
            fail(R.string.gold_dub_playback_failed);
        }
    }

    private void restoreOriginal() {
        if (mixed && Math.abs(video.getVolume() - activeVolume) < 0.001f) {
            video.setVolume(originalVolume);
        }
        mixed = false;
    }

    private void fail(final int message) {
        if (!closed) {
            close();
            status.accept(message);
            onStopped.run();
        }
    }

    private void deleteTemporaryFiles() {
        phraseFile.delete();
        trackFile.delete();
        directory.delete();
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        progressListener = null;
        ready = false;
        main.removeCallbacksAndMessages(null);
        if (voicePicker != null) {
            voicePicker.dismiss();
        }
        if (request != null) {
            request.cancel();
        }
        if (worker != null) {
            worker.interrupt();
        }
        if (voice != null) {
            voice.stop();
            voice.shutdown();
        }
        if (narration != null) {
            narration.release();
            narration = null;
        }
        restoreOriginal();
        deleteTemporaryFiles();
    }

    private static final class Pending {
        final String id;
        final CountDownLatch done = new CountDownLatch(1);
        volatile boolean success;

        Pending(@NonNull final String id) {
            this.id = id;
        }
    }
}
