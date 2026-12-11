package org.schabi.newpipe.player.ui;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.Format;
import com.google.android.exoplayer2.text.Cue;
import com.google.android.exoplayer2.text.SubtitleDecoder;
import com.google.android.exoplayer2.text.SubtitleDecoderException;
import com.google.android.exoplayer2.text.SubtitleDecoderFactory;
import com.google.android.exoplayer2.text.SubtitleInputBuffer;
import com.google.android.exoplayer2.text.SubtitleOutputBuffer;
import com.google.android.exoplayer2.util.MimeTypes;

import org.schabi.newpipe.DownloaderImpl;
import org.schabi.newpipe.player.GoldCaptionTimeline;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Optional read-ahead of the same text track the player already plays, never of its audio. */
final class GoldCaptionLookahead {
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_EVENTS = 30_000;

    private GoldCaptionLookahead() {
    }

    static boolean supports(final String mime) {
        return MimeTypes.APPLICATION_TTML.equals(mime) || MimeTypes.TEXT_VTT.equals(mime);
    }

    static Call load(final String url, final String mime,
                     final Consumer<GoldCaptionTimeline> deliver) {
        final Handler main = new Handler(Looper.getMainLooper());
        final Call call = DownloaderImpl.getInstance().getClient().newBuilder()
                .callTimeout(10, TimeUnit.SECONDS).build().newCall(new Request.Builder()
                        .url(url).header("User-Agent", DownloaderImpl.USER_AGENT).build());
        call.enqueue(new Callback() {
            @Override
            public void onFailure(final Call failed, final IOException error) {
                // Optional optimization. The player's original cue path remains active.
            }

            @Override
            public void onResponse(final Call active, final Response response) {
                try (Response ignored = response) {
                    final ResponseBody body = response.body();
                    if (response.isSuccessful() && body != null
                            && body.contentLength() <= MAX_BYTES && !active.isCanceled()) {
                        final GoldCaptionTimeline timeline = decode(readBounded(body.byteStream()),
                                mime);
                        main.post(() -> {
                            if (!active.isCanceled()) {
                                deliver.accept(timeline);
                            }
                        });
                    }
                } catch (final IOException | SubtitleDecoderException | RuntimeException ignored) {
                    // Unsupported or unavailable subtitles must never block playback.
                }
            }
        });
        return call;
    }

    private static byte[] readBounded(final InputStream input) throws IOException {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final byte[] chunk = new byte[8192];
        int count;
        while ((count = input.read(chunk)) != -1) {
            if (count > MAX_BYTES - bytes.size()) {
                throw new IOException("Subtitle track exceeds read-ahead limit");
            }
            bytes.write(chunk, 0, count);
        }
        return bytes.toByteArray();
    }

    static GoldCaptionTimeline decode(final byte[] bytes, final String mime)
            throws SubtitleDecoderException, IOException {
        final SubtitleDecoder decoder = SubtitleDecoderFactory.DEFAULT.createDecoder(
                new Format.Builder().setSampleMimeType(mime).build());
        try {
            final long deadline = SystemClock.elapsedRealtime() + 1500;
            SubtitleInputBuffer input = decoder.dequeueInputBuffer();
            if (input == null) {
                throw new IOException("Subtitle decoder has no input buffer");
            }
            input.timeUs = 0;
            input.subsampleOffsetUs = C.OFFSET_SAMPLE_RELATIVE;
            input.ensureSpaceForWrite(bytes.length);
            if (input.data == null) {
                throw new IOException("Subtitle decoder did not allocate its input buffer");
            }
            input.data.put(bytes);
            input.flip();
            decoder.queueInputBuffer(input);
            SubtitleOutputBuffer output;
            while ((output = decoder.dequeueOutputBuffer()) == null) {
                if (SystemClock.elapsedRealtime() >= deadline) {
                    throw new IOException("Subtitle decoder timeout");
                }
                SystemClock.sleep(4);
            }
            try {
                final List<GoldCaptionTimeline.Entry> entries = new ArrayList<>();
                final int count = Math.min(output.getEventTimeCount(), MAX_EVENTS);
                for (int i = 0; i < count; i++) {
                    final long startUs = output.getEventTime(i);
                    for (final Cue cue : output.getCues(startUs)) {
                        if (cue.text != null && cue.text.length() <= 1000) {
                            entries.add(new GoldCaptionTimeline.Entry(startUs / 1000,
                                    cue.text.toString()));
                        }
                    }
                }
                return new GoldCaptionTimeline(entries);
            } finally {
                output.release();
            }
        } finally {
            decoder.release();
        }
    }
}
