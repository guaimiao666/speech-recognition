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
}
