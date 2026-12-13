package org.schabi.newpipe.player.ui;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaDataSource;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.SystemClock;

import com.google.android.exoplayer2.upstream.DataSpec;

import org.schabi.newpipe.player.datasource.YoutubeHttpDataSource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Decodes only an explicitly selected seekable media stream, never an input device. */
final class GoldSelectedAudio implements AutoCloseable {
    static final int RATE = 16000;
    static final long MAX_INPUT_MS = 30_000;
    private static final long MAX_IDLE_MS = 15_000;
    private final MediaExtractor extractor = new MediaExtractor();
    private final BooleanSupplier stop;
    private final MediaDataSource source;
    private MediaCodec decoder;
    private MediaFormat output;
    private boolean started;

    GoldSelectedAudio(final MediaDataSource source, final BooleanSupplier stop) throws IOException {
        this.stop = stop;
        this.source = source;
        try {
            extractor.setDataSource(source);
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                final MediaFormat candidate = extractor.getTrackFormat(i);
                final String mime = candidate.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    extractor.selectTrack(i);
                    decoder = MediaCodec.createDecoderByType(mime);
                    decoder.configure(candidate, null, null, 0);
                    decoder.start();
                    started = true;
                    output = candidate;
                    break;
                }
            }
            if (!started) {
                throw new IOException("No decodable selected audio track");
            }
        } catch (final IOException | RuntimeException bad) {
            close();
            throw bad;
        }
    }

    /** Local PCM without network transfer after obtaining the video from its original CDN. */
    float[] read(final long fromMs, final long untilMs) throws IOException, InterruptedException {
        if (fromMs < 0 || untilMs <= fromMs || untilMs - fromMs > MAX_INPUT_MS) {
            throw new IllegalArgumentException("Invalid offline ASR window");
        }
        checkCancellation();
        extractor.seekTo(fromMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        decoder.flush();
        final float[] samples = new float[(int) ((untilMs - fromMs) * RATE / 1000)];
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inputEnded = false;
        int filled = 0;
        long last = SystemClock.elapsedRealtime();
        while (filled < samples.length) {
            checkCancellation();
            if (SystemClock.elapsedRealtime() - last > MAX_IDLE_MS) {
                throw new IOException("Selected audio decoder did not advance");
            }
            if (!inputEnded) {
                final int in = decoder.dequeueInputBuffer(4_000);
                if (in >= 0) {
                    final ByteBuffer packet = decoder.getInputBuffer(in);
                    if (packet == null) {
                        throw new IOException("Missing media packet buffer");
                    }
                    packet.clear();
                    final long ts = extractor.getSampleTime();
                    final int size = ts > (untilMs + 500) * 1000 ? -1
                            : extractor.readSampleData(packet, 0);
                    if (size < 0) {
                        decoder.queueInputBuffer(in, 0, 0, 0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inputEnded = true;
                    } else {
                        decoder.queueInputBuffer(in, 0, size, ts, 0);
                        extractor.advance();
                    }
                }
            }
            final int out = decoder.dequeueOutputBuffer(info, 4_000);
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                output = decoder.getOutputFormat();
            } else if (out >= 0) {
                try {
                    if (info.size > 0) {
                        filled = append(decoder.getOutputBuffer(out), info, output,
                                fromMs * 1000, samples, filled);
                        last = SystemClock.elapsedRealtime();
                    }
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            || info.presentationTimeUs >= untilMs * 1000) {
                        break;
                    }
                } finally {
                    decoder.releaseOutputBuffer(out, false);
                }
            }
        }
        if (filled == 0) {
            throw new IOException("No PCM frames in selected audio window");
        }
        return samples;
    }

    private static int append(final ByteBuffer pcm, final MediaCodec.BufferInfo info,
                              final MediaFormat output, final long origin, final float[] samples,
                              final int already) throws IOException {
        if (pcm == null) {
            throw new IOException("Missing decoded PCM buffer");
        }
        final int channels = output.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        final int rate = output.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        final int encoding = output.containsKey(MediaFormat.KEY_PCM_ENCODING)
                ? output.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
        final boolean floating = encoding == AudioFormat.ENCODING_PCM_FLOAT;
        if ((!floating && encoding != AudioFormat.ENCODING_PCM_16BIT)
                || channels < 1 || channels > 8 || rate < 8000 || rate > 192000) {
            throw new IOException("Unsupported decoded audio format");
        }
        final int bytes = floating ? 4 : 2;
        final int frameSize = bytes * channels;
        final int frames = info.size / frameSize;
        if (frames == 0) {
            return already;
        }
        pcm.order(ByteOrder.nativeOrder());
        final double offset = (info.presentationTimeUs - origin) * RATE / 1_000_000.0;
        final int first = Math.max(already, (int) Math.ceil(offset - .05));
        final int end = Math.min(samples.length,
                (int) Math.ceil(offset + (double) frames * RATE / rate - .05));
        for (int i = Math.max(0, first); i < end; i++) {
            // Box low-pass when downsampling. Stereo/multichannel content becomes mono.
            final int f = Math.max(0, Math.min(frames - 1, (int) ((i - offset) * rate / RATE)));
            final int e = Math.min(frames, f + Math.max(1, rate / RATE));
            float sum = 0;
            for (int j = f; j < e; j++) {
                for (int c = 0; c < channels; c++) {
                    final int pos = info.offset + (j * channels + c) * bytes;
                    sum += floating ? pcm.getFloat(pos) : pcm.getShort(pos) / 32768f;
                }
            }
            samples[i] = Math.max(-1f, Math.min(1f, sum / ((e - f) * channels)));
        }
        return Math.max(already, end);
    }

    private void checkCancellation() throws InterruptedException {
        if (stop.getAsBoolean() || Thread.currentThread().isInterrupted()) {
            throw new InterruptedException();
        }
    }

    @Override
    public void close() {
        try {
            if (decoder != null) {
                decoder.release();
            }
        } finally {
            try {
                extractor.release();
            } finally {
                try {
                    source.close();
                } catch (final IOException ignored) {
                    // Nothing was persisted.
                }
            }
        }
    }

    /** Uses NewPipe's existing YouTube transport and keeps at most a rolling block in RAM. */
    static final class Ranges extends MediaDataSource {
        private static final int BLOCK = 512 * 1024;
        private static final Pattern TOTAL = Pattern.compile("bytes [0-9]+-[0-9]+/([0-9]+)");
        private final Uri uri;
        private final BooleanSupplier stop;
        private final YoutubeHttpDataSource data = new YoutubeHttpDataSource.Factory()
                .setRangeParameterEnabled(false).setRnParameterEnabled(true).createDataSource();
        private final byte[] cached = new byte[BLOCK];
        private long length = -1;
        private long beginning = -1;
        private int count;

        Ranges(final String url, final BooleanSupplier stop) {
            this.uri = Uri.parse(url);
            // The input is the extractor's selected audio URL, not a user-provided address.
            final String host = uri.getHost();
            if (!"https".equals(uri.getScheme()) || host == null
                    || !host.endsWith(".googlevideo.com") || uri.getUserInfo() != null) {
                throw new IllegalArgumentException("Not a YouTube media CDN URL");
            }
            this.stop = stop;
            final String n = uri.getQueryParameter("clen");
            if (n != null && n.matches("[0-9]{1,14}")) {
                length = Long.parseLong(n);
            }
        }

        @Override
        public int readAt(final long position, final byte[] buffer, final int offset, final int size)
                throws IOException {
            if (stop.getAsBoolean()) {
                throw new IOException("Selected audio request cancelled");
            }
            if (size == 0) {
                return 0;
            }
            if (position < 0 || (length >= 0 && position >= length)) {
                return -1;
            }
            if (position < beginning || position - beginning >= count) {
                fill(position);
            }
            final long at = position - beginning;
            if (at < 0 || at >= count) {
                return -1;
            }
            final int n = Math.min(size, count - (int) at);
            System.arraycopy(cached, (int) at, buffer, offset, n);
            return n;
        }

        private void fill(final long position) throws IOException {
            final int want = length < 0 ? BLOCK : (int) Math.min(BLOCK, length - position);
            if (want <= 0) {
                return;
            }
            count = 0;
            beginning = position;
            try {
                data.open(new DataSpec.Builder().setUri(uri).setPosition(position)
                        .setLength(want).build());
                for (final Map.Entry<String, List<String>> e
                        : data.getResponseHeaders().entrySet()) {
                    if ("Content-Range".equalsIgnoreCase(e.getKey())
                            && !e.getValue().isEmpty()) {
                        final Matcher match = TOTAL.matcher(e.getValue().get(0));
                        if (match.matches()) {
                            length = Long.parseLong(match.group(1));
                        }
                    }
                }
                while (count < want && !stop.getAsBoolean()) {
                    final int n = data.read(cached, count, want - count);
                    if (n <= 0) {
                        break;
                    }
                    count += n;
                }
            } finally {
                data.close();
            }
        }

        @Override
        public long getSize() throws IOException {
            if (length < 0) {
                fill(0);
            }
            return length;
        }

        @Override
        public void close() throws IOException {
            data.close();
        }
    }
}
