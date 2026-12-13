package org.schabi.newpipe.player.ui;

import android.content.Context;
import android.os.Build;

import org.schabi.newpipe.player.GoldAsrCuePlan;
import org.schabi.newpipe.player.GoldDubPlan;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.FileOutputStream;
import java.util.List;
import java.util.function.BooleanSupplier;

/** One single-thread-confined Whisper session. The model ships inside the Gold build. */
final class GoldOfflineAsr implements AutoCloseable {
    private static final String SPEECH = "gold-asr/ggml-tiny-q5_1.bin";
    private static final String VAD = "gold-asr/ggml-silero-v6.2.0.bin";
    static final long WINDOW_MS = 18_000L;
    static final long CONTEXT_MS = 3_000L;
    private static final long MAX_ASSET_BYTES = 48_000_000L;
    private long handle;

    static boolean available(final Context context) {
        if (!"arm64-v8a".equals(Build.SUPPORTED_ABIS[0])
                && !"x86_64".equals(Build.SUPPORTED_ABIS[0])) {
            return false;
        }
        try (InputStream speech = context.getAssets().open(SPEECH)) {
            return speech.read() != -1;
        } catch (final IOException failure) {
            return false;
        }
    }

    GoldOfflineAsr(final Context context, final File cache, final BooleanSupplier stop)
            throws IOException, InterruptedException {
        System.loadLibrary("goldasr");
        final File model = asset(context, cache, SPEECH, stop);
        final File vad = asset(context, cache, VAD, stop);
        handle = create(model.getAbsolutePath(), vad.getAbsolutePath());
        model.delete();
        vad.delete();
        if (handle == 0) {
            throw new IOException("Unable to initialize the packaged offline speech models");
        }
    }

    private static File asset(final Context context, final File cache, final String name,
                              final BooleanSupplier stop)
            throws IOException, InterruptedException {
        final File target = new File(cache, new File(name).getName());
        try (InputStream stream = context.getAssets().open(name);
             OutputStream out = new FileOutputStream(target)) {
            final byte[] buffer = new byte[65536];
            long bytes = 0;
            int n;
            while ((n = stream.read(buffer)) != -1) {
                if (stop.getAsBoolean()) {
                    throw new InterruptedException();
                }
                bytes += n;
                if (bytes > MAX_ASSET_BYTES) {
                    throw new IOException("Offline speech model exceeds asset size limit");
                }
                out.write(buffer, 0, n);
            }
        }
        return target;
    }

    Batch recognize(final float[] pcm, final String language, final BooleanSupplier stop)
            throws IOException, InterruptedException {
        final String[] result = transcribe(handle, pcm, stop, language);
        if (stop.getAsBoolean()) {
            throw new InterruptedException();
        }
        if (result == null || (result.length != 0 && result.length % 3 != 1)) {
            throw new IOException("Offline speech recognition failed");
        }
        return new Batch(result);
    }

    static final class Batch {
        final String language;
        private final String[] fields;

        Batch(final String[] fields) {
            this.fields = fields;
            language = fields.length == 0 ? "" : fields[0];
        }

        /** Each overlapping recognition window owns only utterances whose center it contains. */
        List<GoldDubPlan.Block> blocks(final long inputStart, final long from, final long until,
                                           final long mediaEnd) {
            return GoldAsrCuePlan.blocks(fields, inputStart, from, until, mediaEnd);
        }
    }

    @Override
    public void close() {
        if (handle != 0) {
            destroy(handle);
            handle = 0;
        }
    }

    private static native long create(String model, String vad);

    private static native String[] transcribe(long handle, float[] mono16khz,
                                               BooleanSupplier stop, String language);

    private static native void destroy(long handle);
}
