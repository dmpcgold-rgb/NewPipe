package org.schabi.newpipe.player.ui;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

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
import org.schabi.newpipe.player.GoldDubSpeakers;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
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

    static String youtubeGermanUrl(final String sourceUrl) {
        final HttpUrl url = HttpUrl.parse(sourceUrl);
        if (url == null || !url.isHttps() || !url.host().equals("www.youtube.com")
                || url.port() != 443 || !url.username().isEmpty() || !url.password().isEmpty()
                || !url.encodedPath().equals("/api/timedtext")
                || url.queryParameter("v") == null || url.queryParameter("lang") == null) {
            return null;
        }
        return url.newBuilder().setQueryParameter("tlang", "de").fragment(null).build().toString();
    }

    static Call load(final String url, final String mime,
                     final Consumer<GoldCaptionTimeline> deliver) {
        return load(url, mime, false, deliver);
    }

    static Call load(final String url, final String mime, final boolean provider,
                     final Consumer<GoldCaptionTimeline> deliver) {
        final Handler main = new Handler(Looper.getMainLooper());
        final okhttp3.OkHttpClient.Builder client = DownloaderImpl.getInstance().getClient()
                .newBuilder().callTimeout(provider ? 5 : 10, TimeUnit.SECONDS);
        if (provider) {
            client.followRedirects(false).followSslRedirects(false);
        }
        final Call call = client.build().newCall(new Request.Builder()
                .url(url).header("User-Agent", DownloaderImpl.USER_AGENT).build());
        call.enqueue(new Callback() {
            @Override
            public void onFailure(final Call failed, final IOException error) {
                dispatch(failed, null);
            }

            private void dispatch(final Call active, final GoldCaptionTimeline timeline) {
                main.post(() -> {
                    if (!active.isCanceled()) {
                        deliver.accept(timeline);
                    }
                });
            }

            @Override
            public void onResponse(final Call active, final Response response) {
                GoldCaptionTimeline timeline = null;
                try (Response ignored = response) {
                    final ResponseBody body = response.body();
                    if (response.isSuccessful() && body != null
                            && body.contentLength() <= MAX_BYTES && !active.isCanceled()) {
                        timeline = decode(readBounded(body.byteStream()), mime);
                    }
                } catch (final IOException | SubtitleDecoderException | RuntimeException ignored) {
                    // Unsupported or unavailable subtitles must never block playback.
                }
                dispatch(active, timeline);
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
            input.subsampleOffsetUs = Format.OFFSET_SAMPLE_RELATIVE;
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
                    entries.add(new GoldCaptionTimeline.Entry(startUs / 1000, ""));
                    for (final Cue cue : output.getCues(startUs)) {
                        if (cue.text != null && cue.text.length() <= 1000) {
                            entries.add(new GoldCaptionTimeline.Entry(startUs / 1000,
                                    cue.text.toString()));
                        }
                    }
                }
                if (count < output.getEventTimeCount()) {
                    entries.add(new GoldCaptionTimeline.Entry(output.getEventTime(count) / 1000,
                            ""));
                }
                return new GoldCaptionTimeline(entries, GoldDubSpeakers.parse(
                        MimeTypes.TEXT_VTT.equals(mime)
                                ? new String(bytes, StandardCharsets.UTF_8) : null));
            } finally {
                output.release();
            }
        } finally {
            decoder.release();
        }
    }
}
