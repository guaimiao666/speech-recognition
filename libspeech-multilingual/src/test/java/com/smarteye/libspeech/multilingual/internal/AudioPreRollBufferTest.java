package com.smarteye.libspeech.multilingual.internal;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class AudioPreRollBufferTest {

    @Test
    public void appendAndSnapshot_wrapsInChronologicalOrder() {
        AudioPreRollBuffer buf = new AudioPreRollBuffer(100, 40); // 4 samples
        assertEquals(4, buf.capacity());

        buf.append(new float[]{1f, 2f, 3f});
        assertArrayEquals(new float[]{1f, 2f, 3f}, buf.snapshot(), 1e-6f);

        buf.append(new float[]{4f, 5f});
        assertArrayEquals(new float[]{2f, 3f, 4f, 5f}, buf.snapshot(), 1e-6f);

        buf.append(new float[]{10f, 11f, 12f, 13f, 14f, 15f});
        assertArrayEquals(new float[]{12f, 13f, 14f, 15f}, buf.snapshot(), 1e-6f);

        buf.reset();
        assertEquals(0, buf.snapshot().length);
    }

    @Test
    public void prepend_concatenatesPrefixAndSegment() {
        float[] merged = AudioPreRollBuffer.prepend(new float[]{1f, 2f}, new float[]{3f, 4f, 5f});
        assertArrayEquals(new float[]{1f, 2f, 3f, 4f, 5f}, merged, 1e-6f);

        float[] same = AudioPreRollBuffer.prepend(new float[0], new float[]{7f, 8f});
        assertArrayEquals(new float[]{7f, 8f}, same, 1e-6f);
    }

    @Test
    public void sliceBefore_extractsExactPreRollWithoutOverlapOrTail() {
        // preRoll=4 samples, historyMargin=6 samples => total buffer capacity=10 samples
        AudioPreRollBuffer buf = new AudioPreRollBuffer(400, 600, 10);
        assertEquals(10, buf.capacity());

        // Write 8 samples (indices 0..7)
        buf.append(new float[]{0f, 1f, 2f, 3f, 4f, 5f, 6f, 7f});
        // Segment starts at sample 5 => exact pre-roll is [1, 2, 3, 4] (NO overlap with 5..7)
        assertArrayEquals(new float[]{1f, 2f, 3f, 4f}, buf.sliceBefore(5L), 1e-6f);
        // Segment starts at sample 2 => only [0, 1] available before start
        assertArrayEquals(new float[]{0f, 1f}, buf.sliceBefore(2L), 1e-6f);
        // Segment starts at sample 0 => empty
        assertEquals(0, buf.sliceBefore(0L).length);
        // Short utterance completed before stop: start=6 => [2, 3, 4, 5], NOT tail [4, 5, 6, 7]
        assertArrayEquals(new float[]{2f, 3f, 4f, 5f}, buf.sliceBefore(6L), 1e-6f);

        // Append 5 more samples (indices 8..12) => buffer wraps, available [3..12]
        buf.append(new float[]{8f, 9f, 10f, 11f, 12f});
        // Segment starts at sample 9 => pre-roll [5, 6, 7, 8]
        assertArrayEquals(new float[]{5f, 6f, 7f, 8f}, buf.sliceBefore(9L), 1e-6f);
        // Out of range (stale <= availableStart=3, or future > totalWritten=13) => empty
        assertEquals(0, buf.sliceBefore(3L).length);
        assertEquals(0, buf.sliceBefore(14L).length);

        buf.reset();
        assertEquals(0, buf.sliceBefore(1L).length);
    }

    @Test
    public void sliceBefore_preservesPreRollAcrossLatencyMargin() {
        // 300ms pre-roll + 1000ms margin @ 100Hz => 30 + 100 = 130 samples
        AudioPreRollBuffer buf = new AudioPreRollBuffer(300, 1000, 100);
        float[] stream = new float[100];
        for (int i = 0; i < stream.length; i++) {
            stream[i] = i;
        }
        buf.append(stream);
        // Even after 60 samples of VAD minSpeech latency past start=40, [10..39] is intact
        float[] preRoll = buf.sliceBefore(40L);
        assertEquals(30, preRoll.length);
        assertEquals(10f, preRoll[0], 1e-6f);
        assertEquals(39f, preRoll[29], 1e-6f);
    }
}
