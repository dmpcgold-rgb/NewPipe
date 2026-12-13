package org.schabi.newpipe.player;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class GoldAsrCuePlanTest {
    @Test
    public void silenceAndSoundLabelsNeverBecomeDialogue() {
        assertTrue(GoldAsrCuePlan.blocks(new String[0], 0, 0, 9000, 9000).isEmpty());
        final String[] sounds = {"en", "500", "1000", "[Music]", "1550", "1800", "(sigh)"};
        assertTrue(GoldAsrCuePlan.blocks(sounds, 0, 0, 9000, 9000).isEmpty());
    }

    @Test
    public void overlapHasOneOwnerAndRepeatedSpeechIsPreserved() {
        final String[] utterances = {"en", "500", "1200", "Keep these words.",
                "1200", "1550", "Keep these words.",
                "1600", "2500", "Keep the complete final line, please."};
        final List<GoldDubPlan.Block> first =
                GoldAsrCuePlan.blocks(utterances, 1000, 1000, 2800, 3300);
        final List<GoldDubPlan.Block> second =
                GoldAsrCuePlan.blocks(utterances, 1000, 2800, 3300, 3300);
        assertEquals(2, first.size());
        assertEquals("Keep these words.", first.get(1).text);
        assertEquals(1, second.size());
        assertEquals("Keep the complete final line, please.", second.get(0).text);
        assertEquals(3300L, second.get(0).toMs);
    }
}
