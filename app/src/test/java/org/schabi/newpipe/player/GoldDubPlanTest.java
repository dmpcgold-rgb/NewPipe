package org.schabi.newpipe.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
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

    @Test
    public void buildsMoreThan900PhrasesForALongPodcast() {
        final List<GoldCaptionTimeline.Entry> lines = new ArrayList<>();
        for (int i = 0; i < 1050; i++) {
            lines.add(new GoldCaptionTimeline.Entry(i * 2500L,
                    "This is the separate and numbered sentence " + i + "."));
        }
        assertEquals(1050, new GoldCaptionTimeline(lines).dubBlocks(46 * 60 * 1000L).size());
    }

    @Test
    public void fullNaturalPhrasesQueueWithoutOverlapAndRetainTheTail() throws Exception {
        final File input = File.createTempFile("voice-natural", ".wav");
        final File output = File.createTempFile("voice-track", ".wav");
        try {
            fixture(input, 1000, 1200);
            try (GoldDubWave wave = new GoldDubWave(output, 10000)) {
                final GoldDubWave.Span first = wave.addNatural(input, 200);
                assertEquals(200, first.fromMs);
                assertEquals(1200, first.toMs);
                fixture(input, 1100, 1500);
                final GoldDubWave.Span second = wave.addNatural(input, 400);
                assertEquals(1200, second.fromMs);
                assertEquals(2300, second.toMs);
                wave.finish(1000);
            }
            try (RandomAccessFile wav = new RandomAccessFile(output, "r")) {
                assertEquals(44 + 2300 * 48, wav.length());
                sample(wav, 199, 0);
                sample(wav, 200, 1200);
                sample(wav, 1199, 1200);
                sample(wav, 1200, 1500);
                sample(wav, 2299, 1500);
            }
        } finally {
            input.delete();
            output.delete();
        }
    }

    @Test
    public void shortOverrunFitsButOversizedLineKeepsOriginalAndLaterLinePlays() throws Exception {
        final File input = File.createTempFile("voice-overrun", ".wav");
        final File output = File.createTempFile("voice-track", ".wav");
        try {
            fixture(input, 1000, 1200);
            try (GoldDubWave wave = new GoldDubWave(output, 6000)) {
                assertTrue(wave.add(input, 1000, 1850));
                assertFalse(wave.add(input, 2000, 2300));
                assertTrue(wave.add(input, 4000, 5000));
                final List<GoldDubWave.Span> speech = wave.getSpans();
                assertTrue(GoldDubWave.contains(speech, 1849));
                assertFalse(GoldDubWave.contains(speech, 1850));
                assertFalse(GoldDubWave.contains(speech, 2250));
                assertTrue(GoldDubWave.contains(speech, 4000));
                assertFalse(GoldDubWave.contains(speech, 5000));
            }
            try (RandomAccessFile wav = new RandomAccessFile(output, "r")) {
                sample(wav, 2250, 0);
                sample(wav, 4010, 1200);
            }
        } finally {
            input.delete();
            output.delete();
        }
    }

    @Test
    public void supportsAndroidUnsigned8BitAndFloatSpeech() throws Exception {
        final File input = File.createTempFile("voice-format", ".wav");
        final File output = File.createTempFile("voice-track", ".wav");
        try {
            try (GoldDubWave wave = new GoldDubWave(output, 3000)) {
                scalarFixture(input, 1, 8);
                assertTrue(wave.add(input, 500, 1400));
                scalarFixture(input, 3, 32);
                assertTrue(wave.add(input, 1500, 2400));
            }
            try (RandomAccessFile wav = new RandomAccessFile(output, "r")) {
                sample(wav, 500, 8192);
                sample(wav, 1500, 16384);
            }
        } finally {
            input.delete();
            output.delete();
        }
    }

    @Test
    public void measuredSpeechRatesUseOnlySpaceBeforeNextPhrase() throws Exception {
        final File input = File.createTempFile("voice-fit", ".wav");
        final File output = File.createTempFile("voice-track", ".wav");
        try (GoldDubWave wave = new GoldDubWave(output, 3000)) {
            fixture(input, 1100, 1000);
            assertEquals(1.122f, wave.addOrRetryRate(input, 500, 1500), 0.001f);
            assertTrue(wave.getSpans().isEmpty());

            fixture(input, 980, 1000);
            assertEquals(0f, wave.addOrRetryRate(input, 500, 1500), 0f);
            assertFalse(GoldDubWave.contains(wave.getSpans(), 1480));

            fixture(input, 900, 2000);
            assertEquals(1.43f, wave.addOrRetryRate(input, 1200, 2000), 0f);
            assertEquals(-1f, wave.addOrRetryRate(input, 1200, 1480), 0f);

            fixture(input, 520, 2000);
            assertTrue(wave.add(input, 1200, 2000, 1.10));
            assertTrue(GoldDubWave.contains(wave.getSpans(), 1999));
            assertFalse(GoldDubWave.contains(wave.getSpans(), 2000));
        } finally {
            input.delete();
            output.delete();
        }
    }

    private static void scalarFixture(final File path, final int format, final int bits)
            throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(path, "rw")) {
            file.setLength(0);
            final int bytes = bits / 8;
            final int count = 8000;
            final int size = bytes * count;
            file.writeBytes("RIFF");
            file.writeInt(Integer.reverseBytes(36 + size));
            file.writeBytes("WAVEfmt ");
            file.writeInt(Integer.reverseBytes(16));
            file.writeShort(Short.reverseBytes((short) format));
            file.writeShort(Short.reverseBytes((short) 1));
            file.writeInt(Integer.reverseBytes(16000));
            file.writeInt(Integer.reverseBytes(16000 * bytes));
            file.writeShort(Short.reverseBytes((short) bytes));
            file.writeShort(Short.reverseBytes((short) bits));
            file.writeBytes("data");
            file.writeInt(Integer.reverseBytes(size));
            for (int i = 0; i < count; i++) {
                if (format == 3) {
                    file.writeInt(Integer.reverseBytes(Float.floatToIntBits(0.5f)));
                } else {
                    file.writeByte(160);
                }
            }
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
