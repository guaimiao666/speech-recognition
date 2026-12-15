package com.smarteye.libspeech;

import com.smarteye.libspeech.internal.PcmConverter;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class PcmConverterTest {

    @Test
    public void testPcm16LeToFloat() {
        // 0, 16384 (~0.5), -32768 (-1.0)
        byte[] pcm = new byte[] {
                0x00, 0x00,
                0x00, 0x40,
                0x00, (byte) 0x80
        };
        float[] out = PcmConverter.pcm16LeToFloat(pcm, pcm.length);
        assertEquals(3, out.length);
        assertEquals(0.0f, out[0], 1e-5f);
        assertEquals(0.5f, out[1], 1e-5f);
        assertEquals(-1.0f, out[2], 1e-5f);
    }

    @Test
    public void testPcm16LeToFloatOddLengthAndNull() {
        assertEquals(0, PcmConverter.pcm16LeToFloat(null, 4).length);
        assertEquals(0, PcmConverter.pcm16LeToFloat(new byte[] {0x01}, 1).length);
        byte[] odd = new byte[] {0x00, 0x40, 0x7F};
        float[] out = PcmConverter.pcm16LeToFloat(odd, 3);
        assertEquals(1, out.length);
        assertEquals(0.5f, out[0], 1e-5f);
    }

    @Test
    public void testShortToFloat() {
        short[] samples = new short[] {0, 32767, -32768};
        float[] out = PcmConverter.shortToFloat(samples, samples.length);
        assertEquals(3, out.length);
        assertEquals(0.0f, out[0], 1e-5f);
        assertEquals(32767 / 32768.0f, out[1], 1e-5f);
        assertEquals(-1.0f, out[2], 1e-5f);
    }

    @Test
    public void testResampleLinear8kTo16k() {
        float[] input = new float[] {0.0f, 0.5f, 1.0f, 0.5f};
        float[] resampled = PcmConverter.resampleLinear(input, 8000, 16000);
        assertEquals(8, resampled.length);
        assertEquals(0.0f, resampled[0], 1e-5f);
        assertEquals(0.5f, resampled[resampled.length - 1], 1e-5f);
    }

    @Test
    public void testResampleSameRateReturnsOriginal() {
        float[] input = new float[] {0.1f, -0.2f, 0.3f};
        float[] out = PcmConverter.resampleLinear(input, 16000, 16000);
        assertEquals(input.length, out.length);
        assertEquals(-0.2f, out[1], 1e-6f);
    }
}
