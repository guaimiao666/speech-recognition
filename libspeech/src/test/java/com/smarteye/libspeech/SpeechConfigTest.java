package com.smarteye.libspeech;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SpeechConfigTest {

    @Test
    public void testCreateDefaultAssetsConfig() {
        SpeechConfig cfg = SpeechConfig.createDefault();

        assertEquals(ModelSource.ASSETS, cfg.getModelSource());
        assertEquals(AudioInputMode.INTERNAL_MIC, cfg.getAudioInputMode());
        assertEquals(SpeechConfig.DEFAULT_KWS_ENCODER, cfg.getKwsEncoderPath());
        assertEquals(SpeechConfig.DEFAULT_KWS_DECODER, cfg.getKwsDecoderPath());
        assertEquals(SpeechConfig.DEFAULT_KWS_JOINER, cfg.getKwsJoinerPath());
        assertEquals(SpeechConfig.DEFAULT_KWS_TOKENS, cfg.getKwsTokensPath());
        assertEquals(SpeechConfig.DEFAULT_WAKEUP_KEYWORDS_FILE, cfg.getWakeupKeywordsFilePath());
        assertEquals(SpeechConfig.DEFAULT_COMMAND_KEYWORDS_FILE, cfg.getCommandKeywordsFilePath());
        assertEquals(SpeechConfig.DEFAULT_VAD_MODEL, cfg.getVadModelPath());
        assertEquals(1, cfg.getKwsNumThreads());
        assertEquals(1, cfg.getVadNumThreads());
        assertEquals(8000L, cfg.getWakeupListenTimeoutMs());
        assertTrue(cfg.isAutoResumeWakeupAfterAsr());
    }

    @Test
    public void testCustomFilePathWithInlineKeywords() {
        SpeechConfig cfg = new SpeechConfig.Builder()
                .setModelSource(ModelSource.FILE_PATH)
                .setAudioInputMode(AudioInputMode.EXTERNAL_PCM)
                .setKwsModelPaths("/m/e.onnx", "/m/d.onnx", "/m/j.onnx", "/m/t.txt")
                .setWakeupKeywordsFilePath("")
                .setInlineWakeupKeywords("n ǐ h ǎo ān q uán m ào @你好安全帽")
                .setCommandKeywordsFilePath("")
                .setInlineCommandKeywords("p āi zh ào @拍照")
                .setVadModelPath("/m/ten-vad.onnx")
                .build();

        assertEquals(ModelSource.FILE_PATH, cfg.getModelSource());
        assertEquals(AudioInputMode.EXTERNAL_PCM, cfg.getAudioInputMode());
        assertEquals("n ǐ h ǎo ān q uán m ào @你好安全帽", cfg.getInlineWakeupKeywords());
        assertEquals("p āi zh ào @拍照", cfg.getInlineCommandKeywords());
    }

    @Test(expected = IllegalArgumentException.class)
    public void testMissingWakeupKeywordsThrows() {
        new SpeechConfig.Builder()
                .setWakeupKeywordsFilePath("")
                .setInlineWakeupKeywords("")
                .build();
    }

    @Test(expected = IllegalArgumentException.class)
    public void testMissingCommandKeywordsThrows() {
        new SpeechConfig.Builder()
                .setCommandKeywordsFilePath("")
                .setInlineCommandKeywords("")
                .build();
    }
}
