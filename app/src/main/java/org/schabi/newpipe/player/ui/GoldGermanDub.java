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
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.Translator;

import org.schabi.newpipe.R;
import org.schabi.newpipe.player.GoldCaptionFlow;
import org.schabi.newpipe.player.GoldCaptionTimeline;
import org.schabi.newpipe.player.GoldDubPlan;
import org.schabi.newpipe.player.GoldDubProgress;
import org.schabi.newpipe.player.GoldDubSegments;
import org.schabi.newpipe.player.GoldDubSpeakers;
import org.schabi.newpipe.player.GoldDubWave;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.function.Consumer;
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
    private final TreeMap<Long, Segment> prepared = new TreeMap<>();
    private boolean audioPrepared;
    @Nullable
    private Segment activeSegment;
    private volatile long requestedPosition;
    private List<Voice> germanVoices = Collections.emptyList();
    @Nullable
    private PopupWindow voicePicker;
    private Map<String, Integer> chosenVoices = Collections.emptyMap();
    private boolean ready;
    private boolean offlineRecognition;
    private final AtomicBoolean asrStopped = new AtomicBoolean();
    private Runnable onFirstReady = () -> { };
    private long lastProgressMs = -1000;
    @Nullable
    private ProgressListener progressListener;
    private boolean seeking;
    private boolean finishingWindow;
    @Nullable
    private Segment finishedTail;
    private long parkedPosition;
    private String visibleGerman = "";
    private Consumer<String> caption = ignored -> { };

    void setCaptionListener(final Consumer<String> listener) {
        caption = listener;
    }

    private void showSpoken(final String text) {
        if (!text.equals(visibleGerman)) {
            visibleGerman = text;
            caption.accept(text);
        }
    }

    boolean ownsCaptions() {
        return !closed && audioPrepared && activeSegment != null;
    }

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
                || this.context.getCacheDir().getUsableSpace() < durationMs * 96 + 16L * 1024 * 1024) {
            throw new IOException("Narration duration or space exceeds local limit");
        }
        directory = File.createTempFile("gold-dub-", ".cache", this.context.getCacheDir());
        if (!directory.delete() || !directory.mkdir()) {
            directory.delete();
            throw new IOException("Cannot create narration cache");
        }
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

    void setOnFirstReady(final Runnable listener) {
        onFirstReady = listener;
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

    boolean isOfflineRecognition() {
        return offlineRecognition;
    }

    private boolean cancelled() {
        return closed || Thread.currentThread().isInterrupted();
    }

    void startOfflineRecognition(final String selectedAudioUrl) {
        offlineRecognition = true;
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
                    requestedPosition = video.getCurrentPosition();
                    worker = new Thread(() -> createRecognizedTrack(selectedAudioUrl, engine),
                            "GoldDubOfflineRecognition");
                    worker.setPriority(Thread.NORM_PRIORITY - 1);
                    worker.start();
                    main.post(tick);
                } catch (final RuntimeException failure) {
                    fail(R.string.gold_asr_failed);
                }
            }));
        } catch (final RuntimeException failure) {
            fail(R.string.gold_dub_voice_missing);
        }
    }

    private void createRecognizedTrack(final String url, final TextToSpeech engine) {
        Translator local = null;
        int phase = R.string.gold_asr_failed;
        int rendered = 0;
        int missing = 0;
        String language = "";
        final long began = SystemClock.elapsedRealtime();
        final int total = (int) ((durationMs + GoldOfflineAsr.WINDOW_MS - 1)
                / GoldOfflineAsr.WINDOW_MS);
        final boolean[] done = new boolean[total];
        try (GoldOfflineAsr model = new GoldOfflineAsr(context, directory, asrStopped);
             GoldSelectedAudio media = new GoldSelectedAudio(
                     new GoldSelectedAudio.Ranges(url, asrStopped), asrStopped)) {
            for (int processed = 0; processed < total && !cancelled(); processed++) {
                int next = (int) Math.min(total - 1, Math.max(0,
                        requestedPosition / GoldOfflineAsr.WINDOW_MS));
                for (int attempt = 0; done[next] && attempt < total; attempt++) {
                    next = (next + 1) % total;
                }
                final long from = next * GoldOfflineAsr.WINDOW_MS;
                final long until = Math.min(durationMs, from + GoldOfflineAsr.WINDOW_MS);
                final long input = Math.max(0, from - GoldOfflineAsr.CONTEXT_MS);
                final long end = Math.min(durationMs, until + GoldOfflineAsr.CONTEXT_MS);
                phase = R.string.gold_asr_failed;
                final GoldOfflineAsr.Batch batch = model.recognize(media.read(input, end),
                        language, asrStopped);
                final List<GoldDubPlan.Block> blocks = batch.blocks(input, from, until, durationMs);
                if (!blocks.isEmpty() && language.isEmpty()) {
                    final String supported = TranslateLanguage.fromLanguageTag(batch.language);
                    if (supported == null) {
                        main.post(() -> fail(R.string.gold_asr_language));
                        return;
                    }
                    language = batch.language;
                    if (!TranslateLanguage.GERMAN.equals(supported)) {
                        phase = R.string.gold_dub_model_failed;
                        local = GoldCaptionTranslator.openTranslator(context, supported);
                        Tasks.await(local.downloadModelIfNeeded(new DownloadConditions.Builder()
                                .requireWifi().build()), 120, TimeUnit.SECONDS);
                    }
                }
                final List<GoldDubSegments.Window> windows = GoldDubSegments.plan(
                        blocks, until, requestedPosition);
                final boolean[] built = new boolean[windows.size()];
                int pick;
                while (!cancelled() && (pick = GoldDubSegments.next(windows, built,
                        requestedPosition)) != -1) {
                    final GoldDubSegments.Window window = windows.get(pick);
                    final File file = new File(directory, "asr-" + next + "-" + pick + ".wav");
                    final List<SpokenLine> lines = new ArrayList<>();
                    final long sourceMs = window.end - window.start;
                    final Segment segment;
                    try (GoldDubWave wave = new GoldDubWave(file, sourceMs + 120_000L)) {
                        for (int i = window.first; i < window.afterLast; i++) {
                            if (cancelled()) {
                                return;
                            }
                            final GoldDubPlan.Block block = blocks.get(i);
                            phase = R.string.gold_dub_model_failed;
                            final String translated = local == null ? block.text
                                    : Tasks.await(local.translate(block.text),
                                            20, TimeUnit.SECONDS);
                            phase = R.string.gold_dub_synthesis_failed;
                            if (translated == null || translated.isBlank()
                                    || translated.length() > TextToSpeech.getMaxSpeechInputLength()
                                    || !synthesize(engine, translated,
                                            "asr-" + next + "-" + i, 1f)) {
                                missing++;
                                continue;
                            }
                            final GoldDubWave.Span phrase = wave.addNatural(phraseFile,
                                    block.fromMs - window.start);
                            lines.add(new SpokenLine(phrase, translated));
                            phraseFile.delete();
                        }
                        final long audioMs = Math.max(sourceMs, wave.endMs());
                        wave.finish(sourceMs);
                        segment = new Segment(window.start, window.end, audioMs, file,
                                wave.getSpans(), lines);
                    }
                    built[pick] = true;
                    if (lines.isEmpty()) {
                        file.delete();
                    } else {
                        rendered++;
                        main.post(() -> {
                            if (!closed) {
                                prepared.put(segment.start, segment);
                            }
                        });
                    }
                }
                done[next] = true;
                if (processed + 1 < total) {
                    reportProgress(total, processed + 1, began);
                }
            }
            if (!cancelled()) {
                final boolean partial = missing > 0;
                final boolean success = rendered > 0;
                main.post(() -> {
                    if (closed) {
                        return;
                    }
                    if (!success) {
                        fail(R.string.gold_asr_no_speech);
                    } else {
                        emitProgress(partial ? 101 : 100, 0);
                        status.accept(partial ? R.string.gold_dub_partial : R.string.gold_dub_ready);
                    }
                });
            }
        } catch (final InterruptedException stop) {
            Thread.currentThread().interrupt();
        } catch (final Exception | LinkageError failure) {
            final int reason = phase;
            final boolean canContinue = rendered > 0;
            main.post(() -> {
                if (!closed && canContinue) {
                    emitProgress(101, 0);
                    status.accept(R.string.gold_dub_partial);
                } else if (!closed) {
                    fail(reason);
                }
            });
        } finally {
            if (local != null) {
                local.close();
            }
            if (closed) {
                deleteTemporaryFiles();
            }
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
        requestedPosition = video.getCurrentPosition();
        worker = new Thread(() -> createTrack(timeline, german, engine), "GoldDub");
        worker.start();
        main.post(tick);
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
                .sorted(Comparator.comparingInt(Voice::getQuality)
                        .thenComparing((Voice v) -> v.equals(preferred))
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
            final List<GoldDubSegments.Window> windows = GoldDubSegments.plan(
                    blocks, durationMs, requestedPosition);
            final boolean[] done = new boolean[windows.size()];
            final int[] voiceSlots = new int[blocks.size()];
            final Map<String, String> recentTranslations = new LinkedHashMap<>();
            final GoldDubSpeakers slots = GoldDubSpeakers.parse(null);
            for (int i = 0; i < blocks.size(); i++) {
                final String speaker = blocks.get(i).speaker;
                voiceSlots[i] = chosenVoices.getOrDefault(speaker,
                        slots.slot(speaker, germanVoices.size()));
            }
            final long started = SystemClock.elapsedRealtime();
            int processed = 0;
            int missing = 0;
            int segments = 0;
            int synthesisErrors = 0;
            boolean unfinished = false;
            int pick;
            while ((pick = GoldDubSegments.next(windows, done, requestedPosition)) != -1) {
                final GoldDubSegments.Window window = windows.get(pick);
                final File file = new File(directory, "segment-" + pick + ".wav");
                final List<GoldDubWave.Span> spoken;
                final List<SpokenLine> germanLines = new ArrayList<>();
                final long sourceMs = window.end - window.start;
                final long audioMs;
                // Bound reserved cache while allowing a long German sentence to finish.
                try (GoldDubWave wave = new GoldDubWave(file, sourceMs + 120_000L)) {
                    for (int i = window.first; i < window.afterLast; i++) {
                        if (closed || Thread.currentThread().isInterrupted()) {
                            return;
                        }
                        reportProgress(blocks.size(), processed++, started);
                        final GoldDubPlan.Block block = blocks.get(i);
                        phase = R.string.gold_dub_model_failed;
                        final String translated;
                        if (local == null) {
                            translated = block.text;
                        } else {
                            final String near = i > 0
                                    && block.speaker.equals(blocks.get(i - 1).speaker)
                                    && block.fromMs - blocks.get(i - 1).toMs < 1800
                                    ? blocks.get(i - 1).text : "";
                            final String text = GoldCaptionFlow.translationInput(block.text, near);
                            final String key = block.speaker + "\n" + text;
                            final String cached = recentTranslations.get(key);
                            if (cached != null) {
                                translated = cached;
                            } else {
                                translated = Tasks.await(local.translate(text),
                                        20, TimeUnit.SECONDS);
                                if (translated != null && !translated.trim().isEmpty()) {
                                    if (recentTranslations.size() >= 192) {
                                        recentTranslations.remove(
                                                recentTranslations.keySet().iterator().next());
                                    }
                                    recentTranslations.put(key, translated);
                                }
                            }
                        }
                        phase = R.string.gold_dub_synthesis_failed;
                        if (translated == null || translated.trim().isEmpty()
                                || translated.length() > TextToSpeech.getMaxSpeechInputLength()) {
                            missing++;
                            continue;
                        }
                        final long from = block.fromMs - window.start;
                        if (engine.setVoice(germanVoices.get(voiceSlots[i]))
                                != TextToSpeech.SUCCESS) {
                            engine.setVoice(germanVoices.get(0));
                        }
                        if (!synthesize(engine, translated, i + "-base", 1f)) {
                            missing++;
                            if (++synthesisErrors >= 3) {
                                unfinished = true;
                                break;
                            }
                            continue;
                        }
                        synthesisErrors = 0;
                        final GoldDubWave.Span phrase = wave.addNatural(phraseFile, from);
                        germanLines.add(new SpokenLine(phrase, translated));
                        phraseFile.delete();
                    }
                    spoken = wave.getSpans();
                    audioMs = Math.max(sourceMs, wave.endMs());
                    wave.finish(sourceMs);
                }
                done[pick] = true;
                if (spoken.isEmpty()) {
                    file.delete();
                } else {
                    final Segment segment = new Segment(window.start, window.end, audioMs, file, spoken, germanLines);
                    segments++;
                    main.post(() -> {
                        if (!closed) {
                            prepared.put(segment.start, segment);
                        }
                    });
                }
                if (unfinished) {
                    break;
                }
            }
            if (segments == 0) {
                main.post(() -> fail(R.string.gold_dub_timing_failed));
                return;
            }
            final boolean partialTrack = missing > 0;
            main.post(() -> {
                if (!closed) {
                    emitProgress(partialTrack ? 101 : 100, 0);
                    status.accept(partialTrack ? R.string.gold_dub_partial : R.string.gold_dub_ready);
                }
            });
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

    private void openTrack(final Segment segment) {
        releaseTrack();
        if (closed || segment == null) {
            return;
        }
        try {
            activeSegment = segment;
            final MediaPlayer audio = new MediaPlayer();
            narration = audio;
            audio.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            audio.setDataSource(segment.file.getAbsolutePath());
            audio.setOnPreparedListener(loaded -> {
                if (!closed && narration == loaded) {
                    audioPrepared = true;
                    final boolean firstReady = !ready;
                    ready = true;
                    seek(video.getCurrentPosition());
                    if (firstReady) {
                        onFirstReady.run();
                    }
                }
            });
            audio.setOnSeekCompleteListener(loaded -> {
                if (narration == loaded) {
                    seeking = false;
                }
            });
            audio.setOnErrorListener((ignored, what, extra) -> {
                if (narration == ignored) {
                    fail(R.string.gold_dub_playback_failed);
                }
                return true;
            });
            audio.setOnCompletionListener(loaded -> {
                if (!closed && narration == loaded && finishingWindow) {
                    finishedTail = activeSegment;
                    releaseTrack();
                }
            });
            audio.prepareAsync();
        } catch (final IOException | RuntimeException failure) {
            fail(R.string.gold_dub_playback_failed);
        }
    }

    private void releaseTrack() {
        final boolean wasFinishing = finishingWindow;
        finishingWindow = false;
        restoreOriginal();
        final MediaPlayer audio = narration;
        narration = null;
        activeSegment = null;
        audioPrepared = false;
        seeking = false;
        activeSpeed = 1;
        showSpoken("");
        if (audio != null) {
            audio.release();
        }
        // Only undo the pause we own, never a seek or a user pause.
        if (wasFinishing && !video.getPlayWhenReady()
                && Math.abs(video.getCurrentPosition() - parkedPosition) < 400) {
            video.play();
        }
    }

    void seek(final long position) {
        requestedPosition = position;
        if (finishedTail != null && position < finishedTail.end - 220) {
            finishedTail = null;
        }
        if (finishingWindow && Math.abs(position - parkedPosition) >= 400) {
            releaseTrack();
        }
        final Segment current = activeSegment;
        final MediaPlayer audio = narration;
        if (current == null || audio == null || !audioPrepared || seeking) {
            return;
        }
        if (position < current.start || position >= current.end) {
            releaseTrack();
            return;
        }
        try {
            seeking = true;
            final long offset = position - current.start;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audio.seekTo(offset, MediaPlayer.SEEK_CLOSEST);
            } else {
                audio.seekTo((int) offset);
            }
        } catch (final RuntimeException failure) {
            fail(R.string.gold_dub_playback_failed);
        }
    }

    private void sync() {
        if (closed) {
            return;
        }
        try {
            final long position = video.getCurrentPosition();
            requestedPosition = position;
            if (finishingWindow && narration != null && activeSegment != null) {
                if (Math.abs(position - parkedPosition) >= 400 || video.getPlayWhenReady()) {
                    finishedTail = activeSegment;
                    releaseTrack();
                } else {
                    showSpoken(activeSegment.lineAt(narration.getCurrentPosition()));
                    main.postDelayed(tick, 60);
                    return;
                }
            }
            if (audioPrepared && narration != null && activeSegment != null && !seeking
                    && activeSegment.audioMs > activeSegment.end - activeSegment.start
                    && video.isPlaying() && position >= activeSegment.end - 220
                    && narration.getCurrentPosition() < activeSegment.audioMs - 20) {
                finishingWindow = true;
                parkedPosition = position;
                video.pause();
                if (!narration.isPlaying()) {
                    narration.start();
                }
                showSpoken(activeSegment.lineAt(narration.getCurrentPosition()));
                main.postDelayed(tick, 60);
                return;
            }
            final Map.Entry<Long, Segment> entry = prepared.floorEntry(position);
            final Segment next = entry != null && position < entry.getValue().end
                    && entry.getValue() != finishedTail ? entry.getValue() : null;
            if (finishedTail != null && position >= finishedTail.end) {
                finishedTail = null;
            }
            if (next != activeSegment) {
                openTrack(next);
            }
            final MediaPlayer audio = narration;
            if (audio != null && audioPrepared && next != null) {
                final long offset = position - next.start;
                if (!video.isPlaying()) {
                    if (audio.isPlaying()) {
                        audio.pause();
                    }
                    restoreOriginal();
                    showSpoken(next.lineAt(audio.getCurrentPosition()));
                } else if (seeking
                        || Math.abs(audio.getCurrentPosition() - offset) > DRIFT_LIMIT_MS) {
                    if (audio.isPlaying()) {
                        audio.pause();
                    }
                    restoreOriginal();
                    seek(position);
                    showSpoken("");
                } else {
                    showSpoken(next.lineAt(audio.getCurrentPosition()));
                    final boolean englishQuiet = GoldDubWave.contains(next.spoken, offset)
                            || GoldDubWave.contains(next.spoken, offset + 120)
                            || GoldDubWave.contains(next.spoken, Math.max(0, offset - 180));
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
            }
            if (!closed) {
                main.postDelayed(tick, 60);
            }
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
        final File[] files = directory.listFiles();
        if (files != null) {
            for (final File file : files) {
                file.delete();
            }
        }
        directory.delete();
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        asrStopped.set(true);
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
        releaseTrack();
        prepared.clear();
        deleteTemporaryFiles();
    }

    private static final class SpokenLine {
        final GoldDubWave.Span phrase;
        final String text;

        SpokenLine(final GoldDubWave.Span phrase, final String text) {
            this.phrase = phrase;
            this.text = text;
        }
    }

    private static final class Segment {
        final long start;
        final long end;
        final long audioMs;
        final File file;
        final List<GoldDubWave.Span> spoken;
        final List<SpokenLine> germanLines;

        Segment(final long start, final long end, final long audioMs, final File file,
                final List<GoldDubWave.Span> spoken, final List<SpokenLine> germanLines) {
            this.start = start;
            this.end = end;
            this.audioMs = audioMs;
            this.file = file;
            this.spoken = spoken;
            this.germanLines = germanLines;
        }

        String lineAt(final long position) {
            for (final SpokenLine line : germanLines) {
                if (position >= line.phrase.fromMs && position < line.phrase.toMs) {
                    return line.text;
                }
            }
            return "";
        }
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
