package com.smarteye.libspeech.multilingual.internal;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class SenseVoiceEngineTest {

    @Test
    public void skipsNearSilence() {
        float[] silence = new float[]{0.001f, -0.002f, 0.005f, -0.004f};
        assertNull(SenseVoiceEngine.preparePaddedAudio(silence));
    }

    @Test
    public void boostsQuietSpeechWithMaxGainCapAndAddsPadding() {
        float[] quiet = new float[]{0.0f, 0.08f, -0.04f, 0.02f};
        float[] out = SenseVoiceEngine.preparePaddedAudio(quiet);
        assertNotNull(out);
        assertEquals(1600 + quiet.length + 1600, out.length);
        // peak=0.08 -> target 0.80 requires 10x, capped at 8x => 0.64
        assertEquals(0.64f, out[1601], 1e-4f);
        assertEquals(-0.32f, out[1602], 1e-4f);
        assertEquals(0f, out[0], 1e-6f);
        assertEquals(0f, out[out.length - 1], 1e-6f);
    }

    @Test
    public void leavesLoudSpeechUnchangedAndUnclipped() {
        float[] loud = new float[]{0.0f, 0.85f, -0.60f};
        float[] out = SenseVoiceEngine.preparePaddedAudio(loud);
        assertNotNull(out);
        assertEquals(0.85f, out[1601], 1e-4f);
        assertEquals(-0.60f, out[1602], 1e-4f);
    }

    @Test
    public void stripsNonSpeechTags() {
        assertEquals("こんにちは", SenseVoiceEngine.stripNonSpeechTags("<|ja|><|NEUTRAL|>こんにちは(笑)♪"));
        assertEquals("", SenseVoiceEngine.stripNonSpeechTags("<|nospeech|>[Music]"));
    }
}
