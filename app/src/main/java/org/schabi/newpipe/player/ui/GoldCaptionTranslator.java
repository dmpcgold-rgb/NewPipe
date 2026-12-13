package org.schabi.newpipe.player.ui;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.exoplayer2.text.Cue;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.MlKit;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;

import org.schabi.newpipe.player.GoldCaptionFlow;
import org.schabi.newpipe.player.GoldCaptionSequence;
import org.schabi.newpipe.player.GoldCaptionTimeline;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import okhttp3.Call;

/** Translates player cues on device. No caption text is sent to a translation endpoint. */
final class GoldCaptionTranslator implements AutoCloseable {
    private static final String TAG = "GoldCaptions";
    private static boolean mlKitInitialized;
    private static final int MAX_TEXT_LENGTH = 1000;
    private static final int CACHE_SIZE = 96;
    private static final long MAX_TRANSITION_MS = 350;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final GoldCaptionSequence sequence = new GoldCaptionSequence();
    private final GoldCaptionFlow localFlow = new GoldCaptionFlow();
    private final Consumer<List<Cue>> show;
    private final Runnable readyCallback;
    private final Runnable errorCallback;
    private final Supplier<Translator> translatorFactory;
    @Nullable
    private Translator translator;
    private final Map<String, String> cache = new LinkedHashMap<>();
    @Nullable
    private Call providerCall;
    @Nullable
    private GoldCaptionTimeline providerCaptions;
    private List<String> shownProviderText;
    private boolean ready;
    private boolean closed;
    private boolean working;
    private long positionMs;
    private long lastProviderPosition = -1;
    private LongSupplier playbackClock = () -> positionMs;
    private final Runnable providerTick = new Runnable() {
        @Override
        public void run() {
            if (!closed && providerCaptions != null) {
                publishProvider(playbackClock.getAsLong());
                main.postDelayed(this, 60);
            }
        }
    };
    @Nullable
    private GoldCaptionTimeline lookahead;
    @Nullable
    private Call lookaheadCall;
    private List<Cue> latest = Collections.emptyList();
    private List<Cue> latestOriginal = Collections.emptyList();

    static synchronized Translator openTranslator(@NonNull final Context context) {
        return openTranslator(context, TranslateLanguage.ENGLISH);
    }

    static synchronized Translator openTranslator(@NonNull final Context context,
                                                  final String sourceLanguage) {
        if (!mlKitInitialized) {
            MlKit.initialize(context.getApplicationContext());
            mlKitInitialized = true;
        }
        return Translation.getClient(new TranslatorOptions.Builder()
                .setSourceLanguage(sourceLanguage)
                .setTargetLanguage(TranslateLanguage.GERMAN)
                .build());
    }

    GoldCaptionTranslator(@NonNull final Context context,
                          @NonNull final Consumer<List<Cue>> show,
                          @NonNull final Runnable readyCallback,
                          @NonNull final Runnable errorCallback) {
        this(() -> openTranslator(context), show, readyCallback, errorCallback);
    }

    GoldCaptionTranslator(@NonNull final Supplier<Translator> translatorFactory,
                          @NonNull final Consumer<List<Cue>> show,
                          @NonNull final Runnable readyCallback,
                          @NonNull final Runnable errorCallback) {
        this.translatorFactory = translatorFactory;
        this.show = show;
        this.readyCallback = readyCallback;
        this.errorCallback = errorCallback;
    }

    void prepare() {
        if (closed || translator != null || providerCall != null || providerCaptions != null) {
            return;
        }
        try {
            translator = Objects.requireNonNull(translatorFactory.get(), "No ML Kit translator");
            final Task<Void> download = Objects.requireNonNull(translator.downloadModelIfNeeded(
                    new DownloadConditions.Builder().requireWifi().build()), "No model task");
            download.addOnSuccessListener(ignored -> {
                if (!closed) {
                    ready = true;
                    readyCallback.run();
                    translateLatest();
                    warmNext();
                }
            }).addOnFailureListener(this::fail);
        } catch (final RuntimeException | LinkageError failure) {
            fail(failure);
        }
    }

    private void fail(@NonNull final Throwable failure) {
        if (!closed) {
            Log.w(TAG, "Offline caption translator unavailable", failure);
            final List<Cue> fallback = latestOriginal;
            close();
            show.accept(fallback);
            errorCallback.run();
        }
    }

    boolean isReady() {
        return ready && !closed;
    }

    void render(@NonNull final List<Cue> cues) {
        if (closed) {
            return;
        }
        if (providerCaptions != null) {
            publishProvider(playbackClock.getAsLong());
            return;
        }
        final boolean singleText = cues.size() == 1 && cues.get(0).text != null;
        final String currentSource = singleText
                ? GoldCaptionDisplay.normalizeText(cues.get(0).text.toString()) : "";
        if ((singleText || cues.isEmpty()) && !sequence.acceptSource(currentSource, positionMs)
                && (singleText || latestOriginal.isEmpty())) {
            return;
        }
        latestOriginal = new ArrayList<>(cues);
        latest = latestOriginal;
        if (isReady() && singleText) {
            final String sourceText = cues.get(0).text.toString();
            final String cleanText = localFlow.accept(sourceText, positionMs);
            if (!cleanText.equals(GoldCaptionDisplay.normalizeText(sourceText))) {
                latest = Collections.singletonList(GoldCaptionDisplay.translatedCue(cleanText));
            }
        } else {
            // An empty event, a bitmap, or simultaneous speakers separate rolling windows.
            localFlow.reset();
        }
        sequence.advance();

        final List<Cue> cached = cachedCues();
        if (cached != null) {
            showLocal(cached);
        } else {
            // Keep the previous German cue briefly, never flash English between translations.
            final List<Cue> pending = latest;
            translateLatest();
            main.postDelayed(() -> {
                if (!closed && latest == pending && cachedCues() == null) {
                    showLocal(Collections.emptyList());
                }
            }, MAX_TRANSITION_MS);
        }
        warmNext();
    }

    private void showLocal(final List<Cue> cues) {
        if (cues.isEmpty() || !isReady() || cues.size() != 1
                || latestOriginal.size() != 1 || cues.get(0) == latestOriginal.get(0)
                || cues.get(0).text == null) {
            sequence.clearVisible();
            show.accept(cues);
            return;
        }
        final String rendered = sequence.roll(cues.get(0).text.toString());
        show.accept(Collections.singletonList(GoldCaptionDisplay.providerCue(rendered)));
    }

    void resetAfterSeek(final long timeMs) {
        positionMs = timeMs;
        lastProviderPosition = -1;
        shownProviderText = null;
        sequence.resetPlayback();
        localFlow.reset();
        latest = Collections.emptyList();
        latestOriginal = Collections.emptyList();
        show.accept(Collections.emptyList());
    }

    void setPlaybackClock(final LongSupplier clock) {
        playbackClock = clock;
    }

    private void publishProvider(final long timeMs) {
        final GoldCaptionTimeline provider = providerCaptions;
        if (provider == null || closed || timeMs < lastProviderPosition) {
            return;
        }
        lastProviderPosition = timeMs;
        final List<String> text = provider.activeAt(timeMs);
        if (!text.equals(shownProviderText)) {
            shownProviderText = text;
            show.accept(text.isEmpty() ? Collections.emptyList() : Collections.singletonList(
                    GoldCaptionDisplay.providerCue(String.join("\n", text))));
        }
    }

    void preload(final String url, final String mime, final long currentPositionMs) {
        positionMs = currentPositionMs;
        if (!closed && lookaheadCall == null && GoldCaptionLookahead.supports(mime)) {
            final String germanUrl = GoldCaptionLookahead.youtubeGermanUrl(url);
            if (germanUrl != null) {
                try {
                    providerCall = GoldCaptionLookahead.load(germanUrl, mime, true, timed -> {
                        if (closed) {
                            return;
                        }
                        providerCall = null;
                        if (timed != null && timed.hasText()) {
                            providerCaptions = timed;
                            ready = true;
                            readyCallback.run();
                            providerTick.run();
                        } else {
                            prepare();
                        }
                    });
                } catch (final RuntimeException failure) {
                    Log.d(TAG, "Provider captions unavailable");
                }
            }
            try {
                lookaheadCall = GoldCaptionLookahead.load(url, mime, timeline -> {
                    if (!closed && timeline != null) {
                        setLookahead(timeline, positionMs);
                    }
                });
            } catch (final RuntimeException failure) {
                // The selected original track still works without read-ahead.
                Log.d(TAG, "Caption read-ahead unavailable");
            }
        }
    }

    void updatePosition(final long currentPositionMs) {
        positionMs = currentPositionMs;
        if (providerCaptions == null) {
            warmNext();
        }
    }

    boolean hasPreparedText(final String text) {
        return cache.get(GoldCaptionDisplay.normalizeText(text)) != null;
    }

    void setLookahead(final GoldCaptionTimeline timeline, final long currentPositionMs) {
        lookahead = timeline;
        updatePosition(currentPositionMs);
    }

    @Nullable
    private List<Cue> cachedCues() {
        if (!isReady() || latest.isEmpty()) {
            return latest;
        }
        final List<Cue> output = new ArrayList<>();
        for (int i = 0; i < latest.size(); i++) {
            final Cue cue = latest.get(i);
            final String source = cue.text == null ? ""
                    : GoldCaptionDisplay.normalizeText(cue.text.toString());
            if (source.isBlank() || source.length() > MAX_TEXT_LENGTH) {
                output.add(cue);
            } else if (cache.containsKey(source)) {
                final String text = cache.get(source);
                output.add(text == null ? latestOriginal.get(i)
                        : GoldCaptionDisplay.translatedCue(text));
            } else {
                return null;
            }
        }
        return output;
    }

    private void remember(final String source, @Nullable final String translated) {
        if (source.isBlank() || source.length() > MAX_TEXT_LENGTH) {
            return;
        }
        if (!cache.containsKey(source) && cache.size() >= CACHE_SIZE) {
            cache.remove(cache.keySet().iterator().next());
        }
        cache.put(source, translated == null || translated.isBlank() ? null : translated);
    }

    private void warmNext() {
        if (!isReady() || working || translator == null || lookahead == null) {
            return;
        }
        if (cachedCues() == null) {
            translateLatest();
            return;
        }
        final String candidate = lookahead.next(positionMs,
                source -> cache.containsKey(GoldCaptionDisplay.normalizeText(source)));
        if (candidate == null) {
            return;
        }
        final String text = GoldCaptionDisplay.normalizeText(candidate);
        try {
            working = true;
            translator.translate(GoldCaptionFlow.translationInput(text)).addOnCompleteListener(result -> {
                working = false;
                if (!closed) {
                    remember(text, result.isSuccessful() ? result.getResult() : null);
                    final List<Cue> cached = cachedCues();
                    if (cached != null) {
                        if (latest.stream().anyMatch(cue -> cue.text != null
                                && text.equals(GoldCaptionDisplay.normalizeText(cue.text.toString())))) {
                            showLocal(cached);
                        }
                    } else {
                        translateLatest();
                    }
                    warmNext();
                }
            });
        } catch (final RuntimeException | LinkageError failure) {
            working = false;
            lookahead = null;
            Log.d(TAG, "Pre-translation unavailable");
        }
    }

    private void translateLatest() {
        if (!isReady() || working || latest.isEmpty() || translator == null) {
            return;
        }
        final long ticket = sequence.advance();
        final List<Cue> cues = latest;
        final List<Cue> originals = latestOriginal;
        final List<Task<String>> translations = new ArrayList<>();
        final List<String> sourceTexts = new ArrayList<>();
        for (final Cue cue : cues) {
            final String text = cue.text == null ? ""
                    : GoldCaptionDisplay.normalizeText(cue.text.toString());
            sourceTexts.add(text);
            if (text.isBlank() || text.length() > MAX_TEXT_LENGTH) {
                translations.add(Tasks.forResult(null));
            } else if (cache.containsKey(text)) {
                translations.add(Tasks.forResult(cache.get(text)));
            } else {
                try {
                    translations.add(Objects.requireNonNull(
                            translator.translate(GoldCaptionFlow.translationInput(text)),
                            "No subtitle task"));
                } catch (final RuntimeException | LinkageError failure) {
                    fail(failure);
                    return;
                }
            }
        }
        working = true;
        Tasks.whenAllComplete(translations).addOnCompleteListener(ignored -> {
            working = false;
            if (closed) {
                return;
            }
            final List<Cue> output = new ArrayList<>();
            for (int i = 0; i < cues.size(); i++) {
                final Task<String> translation = translations.get(i);
                final String text = translation.isSuccessful() ? translation.getResult() : null;
                final Cue cue = originals.get(i);
                if (text != null && !text.isBlank()) {
                    remember(sourceTexts.get(i), text);
                    output.add(GoldCaptionDisplay.translatedCue(text));
                } else {
                    remember(sourceTexts.get(i), null);
                    output.add(cue);
                }
            }
            if (sequence.isCurrent(ticket)) {
                showLocal(output);
            } else {
                final List<Cue> cached = cachedCues();
                if (cached == null) {
                    translateLatest();
                } else {
                    showLocal(cached);
                }
            }
            warmNext();
        });
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            sequence.advance();
            main.removeCallbacksAndMessages(null);
            cache.clear();
            lookahead = null;
            providerCaptions = null;
            shownProviderText = null;
            if (providerCall != null) {
                providerCall.cancel();
                providerCall = null;
            }
            if (lookaheadCall != null) {
                lookaheadCall.cancel();
                lookaheadCall = null;
            }
            final Translator active = translator;
            translator = null;
            if (active != null) {
                try {
                    active.close();
                } catch (final RuntimeException | LinkageError failure) {
                    Log.w(TAG, "Unable to close the caption translator", failure);
                }
            }
        }
    }
}
