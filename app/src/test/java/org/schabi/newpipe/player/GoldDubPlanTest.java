package org.schabi.newpipe.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Arrays;
import java.util.List;

public final class GoldDubPlanTest {
    @Test
    public void rollingCaptionBecomesOnePhraseThenPauses() {
        final GoldCaptionTimeline timeline = new GoldCaptionTimeline(Arrays.asList(
                new GoldCaptionTimeline.Entry(1000, "One clear new line"),
                new GoldCaptionTimeline.Entry(1300, "One clear new line starts here."),
                new GoldCaptionTimeline.Entry(3000, ""),
                new GoldCaptionTimeline.Entry(4400, "Then the next thought."),
                new GoldCaptionTimeline.Entry(6500, "")));
        final List<GoldDubPlan.Block> blocks = timeline.dubBlocks(7000);
        assertEquals(2, blocks.size());
        assertEquals("One clear new line starts here.", blocks.get(0).text);
        assertEquals(1000, blocks.get(0).fromMs);
        assertEquals(3000, blocks.get(0).toMs);
        assertEquals("Then the next thought.", blocks.get(1).text);
        assertEquals(4400, blocks.get(1).fromMs);
    }

    @Test
    public void rejectsUnknownOversizeOrBlankTracks() {
        final GoldCaptionTimeline noCaption = new GoldCaptionTimeline(Arrays.asList(
                new GoldCaptionTimeline.Entry(5000, "")));
        assertTrue(noCaption.dubBlocks(8000).isEmpty());
        final GoldCaptionTimeline some = new GoldCaptionTimeline(Arrays.asList(
                new GoldCaptionTimeline.Entry(100, "Hello."),
                new GoldCaptionTimeline.Entry(2000, "")));
        assertFalse(some.dubBlocks(4000).isEmpty());
        assertTrue(some.dubBlocks(0).isEmpty());
        assertTrue(some.dubBlocks(GoldDubPlan.MAX_DURATION_MS + 1).isEmpty());
    }

    @Test
    public void wavePositionsSpeechLeavesSilenceAndRejectsLargeDrift() throws Exception {
        final File input = File.createTempFile("voice-phrase", ".wav");
        final File output = File.createTempFile("voice-track", ".wav");
        try {
            fixture(input, 1000, 1200);
            try (GoldDubWave wave = new GoldDubWave(output, 6000)) {
                wave.add(input, 1000);
                wave.add(input, 3000);
                assertThrows(IOException.class, () -> wave.add(input, 1000));
            }
            try (RandomAccessFile wav = new RandomAccessFile(output, "r")) {
                assertEquals(44 + 6000 * 48, wav.length());
                assertEquals(0x52494646, wav.readInt());
                sample(wav, 999, 0);
                sample(wav, 1000, 1200);
                sample(wav, 1999, 1200);
                sample(wav, 2000, 0);
                sample(wav, 2999, 0);
                sample(wav, 3000, 1200);
                sample(wav, 4000, 0);
            }
        } finally {
            input.delete();
            output.delete();
        }
    }

    private static void sample(final RandomAccessFile file, final int ms, final int expected)
            throws IOException {
        file.seek(44L + ms * 48L);
        assertEquals(expected, Short.reverseBytes(file.readShort()));
    }

    private static void fixture(final File path, final int durationMs, final int sample)
            throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(path, "rw")) {
            final int size = 32 * durationMs;
            file.writeBytes("RIFF");
            file.writeInt(Integer.reverseBytes(36 + size));
            file.writeBytes("WAVEfmt ");
            file.writeInt(Integer.reverseBytes(16));
            file.writeShort(Short.reverseBytes((short) 1));
            file.writeShort(Short.reverseBytes((short) 1));
            file.writeInt(Integer.reverseBytes(16000));
            file.writeInt(Integer.reverseBytes(32000));
            file.writeShort(Short.reverseBytes((short) 2));
            file.writeShort(Short.reverseBytes((short) 16));
            file.writeBytes("data");
            file.writeInt(Integer.reverseBytes(size));
            for (int i = 0; i < size / 2; i++) {
                file.writeShort(Short.reverseBytes((short) sample));
            }
        }
    }
}
