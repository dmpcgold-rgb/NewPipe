package org.schabi.newpipe.player;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Private, bounded 24 kHz mono PCM timeline for generated narration. */
public final class GoldDubWave implements Closeable {
    private static final int RATE = 24000;
    private static final int HEADER = 44;
    private static final int MAX_CHUNK_BYTES = 2 * 1024 * 1024;
    private final RandomAccessFile output;
    private final long durationMs;
    private long writtenSamples;
    private final List<Span> spans = new ArrayList<>();

    public GoldDubWave(final File path, final long durationMs) throws IOException {
        if (durationMs <= 0 || durationMs > GoldDubPlan.MAX_DURATION_MS) {
            throw new IOException("Narration duration outside supported limit");
        }
        this.durationMs = durationMs;
        output = new RandomAccessFile(path, "rw");
        try {
            final int bytes = (int) (durationMs * RATE / 1000 * 2);
            output.setLength(HEADER + bytes);
            output.writeBytes("RIFF");
            u32(36 + bytes);
            output.writeBytes("WAVEfmt ");
            u32(16);
            u16(1);
            u16(1);
            u32(RATE);
            u32(RATE * 2);
            u16(2);
            u16(16);
            output.writeBytes("data");
            u32(bytes);
        } catch (final IOException failure) {
            output.close();
            throw failure;
        }
    }

    private void u16(final int value) throws IOException {
        output.writeShort(Short.reverseBytes((short) value));
    }

    private void u32(final int value) throws IOException {
        output.writeInt(Integer.reverseBytes(value));
    }

    /**
     * Append a single utterance without dropping words or overlapping the previous one.
     * Low-cost rate conversion normalizes phone-specific PCM formats.
     */
    public void add(final File wav, final long startMs) throws IOException {
        if (!add(wav, startMs, durationMs)) {
            throw new IOException("Voice durations do not fit source timing");
        }
    }

    /**
     * Fit a small overrun in the available window instead of shifting the next sentence.
     * Return false for a phrase that would need excessive compression.
     */
    public boolean add(final File wav, final long startMs, final long limitMs) throws IOException {
        return add(wav, startMs, limitMs, 1.24);
    }

    public boolean add(final File wav, final long startMs, final long limitMs,
                       final double maxCompression) throws IOException {
        return fit(wav, startMs, limitMs, maxCompression, false) == 0;
    }

    /**
     * Keep natural speech when it fits. Otherwise request at most one faster synthesis,
     * based on the measured PCM length in the actual unoccupied window. Zero means written;
     * a negative result means there is no usable window.
     */
    public float addOrRetryRate(final File wav, final long startMs, final long limitMs)
            throws IOException {
        return fit(wav, startMs, limitMs, 1.02, false);
    }

    /** Append the full utterance at native tempo, after any previous utterance. */
    public Span addNatural(final File wav, final long startMs) throws IOException {
        final long start = Math.max(startMs * RATE / 1000, writtenSamples);
        if (fit(wav, startMs, durationMs, 1, true) != 0) {
            throw new IOException("Narration exceeds the local storage bound");
        }
        return new Span(start * 1000 / RATE, endMs());
    }

    public long endMs() {
        return (writtenSamples * 1000 + RATE - 1) / RATE;
    }

    /** Trim unused reserved space without losing a tail that outlasts the video. */
    public void finish(final long minimumMs) throws IOException {
        final long samples = Math.max(writtenSamples, minimumMs * RATE / 1000);
        output.setLength(HEADER + samples * 2);
        output.seek(4);
        u32((int) (36 + samples * 2));
        output.seek(40);
        u32((int) (samples * 2));
    }

    private float fit(final File wav, final long startMs, final long limitMs,
                      final double maxCompression, final boolean natural) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(wav, "r")) {
            if (in.readInt() != 0x52494646 || Integer.reverseBytes(in.readInt()) < 36
                    || in.readInt() != 0x57415645) {
                throw new IOException("Voice engine did not produce PCM Wave");
            }
            int rate = 0;
            int channels = 0;
            int format = 0;
            int bits = 0;
            byte[] data = null;
            while (in.getFilePointer() + 8 <= in.length()) {
                final int id = in.readInt();
                final int size = Integer.reverseBytes(in.readInt());
                final long start = in.getFilePointer();
                if (size < 0 || start + size > in.length()) {
                    throw new IOException("Invalid voice chunk");
                }
                if (id == 0x666d7420 && size >= 16) {
                    format = Short.reverseBytes(in.readShort()) & 0xffff;
                    channels = Short.reverseBytes(in.readShort()) & 0xffff;
                    rate = Integer.reverseBytes(in.readInt());
                    in.skipBytes(6);
                    bits = Short.reverseBytes(in.readShort()) & 0xffff;
                    if (!((format == 1 && (bits == 8 || bits == 16)) || (format == 3 && bits == 32))
                            || channels < 1 || channels > 2 || rate < 8000 || rate > 48000) {
                        throw new IOException("Unsupported offline voice PCM format");
                    }
                } else if (id == 0x64617461) {
                    if (size <= 0 || size > MAX_CHUNK_BYTES) {
                        throw new IOException("Voice phrase outside supported size");
                    }
                    data = new byte[size];
                    in.readFully(data);
                    break;
                }
                in.seek(start + size + (size & 1));
            }
            final int bytes = bits / 8;
            if (data == null || rate == 0 || channels == 0 || bytes == 0
                    || data.length % (bytes * channels) != 0) {
                throw new IOException("Voice file has no usable samples");
            }
            final int frames = data.length / (bytes * channels);
            final int normalCount = (int) ((long) frames * RATE / rate);
            final long source = Math.max(0, startMs) * RATE / 1000;
            final long destination = Math.max(source, writtenSamples);
            final long limit = Math.min(durationMs, limitMs) * RATE / 1000;
            final int count = (int) Math.min(normalCount, limit - destination);
            if (count <= 0 || (!natural && destination - source > RATE * 2)) {
                return -1;
            }
            if (normalCount > count * maxCompression) {
                // Engines differ slightly in their rate response. Aim a little inside the
                // deadline; never ask an engine to speak faster than the previous upper bound.
                return (float) Math.min(1.43, 1.02 * normalCount / count);
            }
            final byte[] pcm = new byte[count * 2];
            for (int i = 0; i < count; i++) {
                final int frame = (int) ((long) i * frames / count);
                final int base = frame * channels * bytes;
                int sample = sample(data, base, bytes);
                if (channels == 2) {
                    sample = (sample + sample(data, base + bytes, bytes)) / 2;
                }
                pcm[i * 2] = (byte) sample;
                pcm[i * 2 + 1] = (byte) (sample >> 8);
            }
            output.seek(HEADER + destination * 2);
            output.write(pcm);
            writtenSamples = destination + count;
            final Span next = new Span(destination * 1000 / RATE,
                    (writtenSamples * 1000 + RATE - 1) / RATE);
            final int last = spans.size() - 1;
            if (last >= 0 && spans.get(last).toMs >= next.fromMs) {
                spans.set(last, new Span(spans.get(last).fromMs, next.toMs));
            } else {
                spans.add(next);
            }
            return 0;
        }
    }

    private static int sample(final byte[] pcm, final int at, final int bytes) {
        if (bytes == 1) {
            return ((pcm[at] & 0xff) - 128) << 8;
        }
        if (bytes == 2) {
            return (short) ((pcm[at] & 0xff) | (pcm[at + 1] << 8));
        }
        final float sample = Float.intBitsToFloat((pcm[at] & 0xff)
                | ((pcm[at + 1] & 0xff) << 8) | ((pcm[at + 2] & 0xff) << 16)
                | (pcm[at + 3] << 24));
        return Float.isNaN(sample) ? 0
                : Math.max(-32768, Math.min(32767, Math.round(sample * 32768)));
    }

    public List<Span> getSpans() {
        return Collections.unmodifiableList(new ArrayList<>(spans));
    }

    public static boolean contains(final List<Span> timeline, final long positionMs) {
        int low = 0;
        int high = timeline.size() - 1;
        while (low <= high) {
            final int mid = (low + high) >>> 1;
            final Span span = timeline.get(mid);
            if (positionMs >= span.toMs) {
                low = mid + 1;
            } else if (positionMs < span.fromMs) {
                high = mid - 1;
            } else {
                return true;
            }
        }
        return false;
    }

    public static final class Span {
        public final long fromMs;
        public final long toMs;

        Span(final long fromMs, final long toMs) {
            this.fromMs = fromMs;
            this.toMs = toMs;
        }
    }

    @Override
    public void close() throws IOException {
        output.close();
    }
}
