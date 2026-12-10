package org.schabi.newpipe.player.ui;

import androidx.annotation.NonNull;

import com.google.android.exoplayer2.text.Cue;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;

import org.schabi.newpipe.player.GoldCaptionSequence;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Translates player cues on device. No caption text is sent to a translation endpoint. */
final class GoldCaptionTranslator implements AutoCloseable {
    private static final int MAX_TEXT_LENGTH = 1000;
    private static final int CACHE_SIZE = 96;
    private final GoldCaptionSequence sequence = new GoldCaptionSequence();
    private final Consumer<List<Cue>> show;
    private final Runnable readyCallback;
    private final Runnable errorCallback;
    private final Translator translator = Translation.getClient(new TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.GERMAN)
            .build());
    private final Map<String, String> cache = new LinkedHashMap<>();
    private boolean ready;
    private boolean closed;
    private boolean working;
    private List<Cue> latest = Collections.emptyList();

    GoldCaptionTranslator(@NonNull final Consumer<List<Cue>> show,
                          @NonNull final Runnable readyCallback,
                          @NonNull final Runnable errorCallback) {
        this.show = show;
        this.readyCallback = readyCallback;
        this.errorCallback = errorCallback;
    }

    void prepare() {
        translator.downloadModelIfNeeded(new DownloadConditions.Builder().requireWifi().build())
                .addOnSuccessListener(ignored -> {
                    if (!closed) {
                        ready = true;
                        readyCallback.run();
                        translateLatest();
                    }
                })
                .addOnFailureListener(ignored -> {
                    if (!closed) {
                        errorCallback.run();
                    }
                });
    }

    boolean isReady() {
        return ready && !closed;
    }

    void render(@NonNull final List<Cue> cues) {
        if (closed) {
            return;
        }
        latest = new ArrayList<>(cues);
        sequence.advance();

        // Preserve the original content when model download is pending, and avoid displaying
        // earlier German text under a new cue during a slow translation.
        show.accept(isReady() ? Collections.emptyList() : latest);
        translateLatest();
    }

    private void translateLatest() {
        if (!isReady() || working || latest.isEmpty()) {
            return;
        }
        final long ticket = sequence.advance();
        final List<Cue> cues = latest;
        final List<Task<String>> translations = new ArrayList<>();
        final List<String> sourceTexts = new ArrayList<>();
        for (final Cue cue : cues) {
            final String text = cue.text == null ? "" : cue.text.toString();
            sourceTexts.add(text);
            if (text.isBlank() || text.length() > MAX_TEXT_LENGTH) {
                translations.add(Tasks.forResult(null));
            } else if (cache.containsKey(text)) {
                translations.add(Tasks.forResult(cache.get(text)));
            } else {
                translations.add(translator.translate(text));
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
                final Cue cue = cues.get(i);
                if (text != null && !text.isBlank()) {
                    if (cache.size() >= CACHE_SIZE) {
                        cache.remove(cache.keySet().iterator().next());
                    }
                    cache.put(sourceTexts.get(i), text);
                    output.add(cue.buildUpon().setText(text).build());
                } else {
                    output.add(cue);
                }
            }
            if (sequence.isCurrent(ticket)) {
                show.accept(output);
            } else {
                translateLatest();
            }
        });
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            sequence.advance();
            cache.clear();
            translator.close();
        }
    }
}
