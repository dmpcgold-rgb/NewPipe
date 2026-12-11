package org.schabi.newpipe.player;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/** Private, bounded 24 kHz mono PCM timeline for generated narration. */
public final class GoldDubWave implements Closeable {
    private static final int RATE = 24000;
    private static final int HEADER = 44;
    private static final int MAX_CHUNK_BYTES = 2 * 1024 * 1024;
    private final RandomAccessFile output;
    private final long durationMs;
    private long writtenSamples;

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
        try (RandomAccessFile in = new RandomAccessFile(wav, "r")) {
            if (in.readInt() != 0x52494646 || Integer.reverseBytes(in.readInt()) < 36
                    || in.readInt() != 0x57415645) {
                throw new IOException("Voice engine did not produce PCM Wave");
            }
            int rate = 0;
            int channels = 0;
            byte[] data = null;
            while (in.getFilePointer() + 8 <= in.length()) {
                final int id = in.readInt();
                final int size = Integer.reverseBytes(in.readInt());
                final long start = in.getFilePointer();
                if (size < 0 || start + size > in.length()) {
                    throw new IOException("Invalid voice chunk");
                }
                if (id == 0x666d7420 && size >= 16) {
                    final int format = Short.reverseBytes(in.readShort()) & 0xffff;
                    channels = Short.reverseBytes(in.readShort()) & 0xffff;
                    rate = Integer.reverseBytes(in.readInt());
                    in.skipBytes(6);
                    final int bits = Short.reverseBytes(in.readShort()) & 0xffff;
                    if (format != 1 || channels < 1 || channels > 2 || bits != 16
                            || rate < 8000 || rate > 48000) {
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
            if (data == null || rate == 0 || channels == 0 || data.length % (2 * channels) != 0) {
                throw new IOException("Voice file has no usable samples");
            }
            final int frames = data.length / (2 * channels);
            final int count = (int) ((long) frames * RATE / rate);
            final long source = Math.max(0, startMs) * RATE / 1000;
            final long destination = Math.max(source, writtenSamples);
            // Do not play captions over unrelated footage if the locally generated voice
            // cannot keep up. Keep the original in that case, never silently clip speech.
            if (destination - source > RATE * 2
                    || destination + count > durationMs * RATE / 1000) {
                throw new IOException("Voice durations do not fit source timing");
            }
            final byte[] pcm = new byte[count * 2];
            for (int i = 0; i < count; i++) {
                final int frame = (int) ((long) i * rate / RATE);
                final int base = frame * channels * 2;
                int sample = (short) ((data[base] & 0xff) | (data[base + 1] << 8));
                if (channels == 2) {
                    sample = (sample
                            + (short) ((data[base + 2] & 0xff) | (data[base + 3] << 8))) / 2;
                }
                pcm[i * 2] = (byte) sample;
                pcm[i * 2 + 1] = (byte) (sample >> 8);
            }
            output.seek(HEADER + destination * 2);
            output.write(pcm);
            writtenSamples = destination + count;
        }
    }

    @Override
    public void close() throws IOException {
        output.close();
    }
}
