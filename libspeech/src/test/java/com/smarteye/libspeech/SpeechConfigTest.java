package com.smarteye.libspeech;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SpeechConfigTest {

    @Test
    public void testCreateDefaultAssetsConfig() {
        SpeechConfig cfg = SpeechConfig.createDefault();

        assertEquals(ModelSource.ASSETS, cfg.getModelSource());
        assertEquals(AudioInputMode.INTERNAL_MIC, cfg.getAudioInputMode());
        assertEquals(SpeechWorkMode.WAKEUP_AND_ASR, cfg.getWorkMode());
        assertTrue(cfg.isWakeupEnabled());
        assertTrue(cfg.isAsrEnabled());
        assertEquals(SpeechConfig.DEFAULT_KWS_ENCODER, cfg.getKwsEncoderPath());
        assertEquals(SpeechConfig.DEFAULT_KWS_DECODER, cfg.getKwsDecoderPath());
        assertEquals(SpeechConfig.DEFAULT_KWS_JOINER, cfg.getKwsJoinerPath());
        assertEquals(SpeechConfig.DEFAULT_KWS_TOKENS, cfg.getKwsTokensPath());
        assertEquals(SpeechConfig.DEFAULT_WAKEUP_KEYWORDS_FILE, cfg.getWakeupKeywordsFilePath());
        assertEquals(SpeechConfig.DEFAULT_COMMAND_KEYWORDS_FILE, cfg.getCommandKeywordsFilePath());
        assertEquals(SpeechConfig.DEFAULT_VAD_MODEL, cfg.getVadModelPath());
        assertEquals(1, cfg.getKwsNumThreads());
        assertEquals(8, cfg.getKwsMaxActivePaths());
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

    @Test
    public void testCreateWakeupOnlyConfig() {
        SpeechConfig cfg = SpeechConfig.createWakeupOnly();
        assertEquals(SpeechWorkMode.WAKEUP_ONLY, cfg.getWorkMode());
        assertTrue(cfg.isWakeupEnabled());
        assertFalse(cfg.isAsrEnabled());
    }

    @Test
    public void testCreateAsrOnlyConfig() {
        SpeechConfig cfg = SpeechConfig.createAsrOnly();
        assertEquals(SpeechWorkMode.ASR_ONLY, cfg.getWorkMode());
        assertFalse(cfg.isWakeupEnabled());
        assertTrue(cfg.isAsrEnabled());
    }

    @Test
    public void testWakeupOnlyAllowsEmptyCommandKeywordsAndVadPath() {
        SpeechConfig cfg = new SpeechConfig.Builder()
                .setWorkMode(SpeechWorkMode.WAKEUP_ONLY)
                .setCommandKeywordsFilePath("")
                .setInlineCommandKeywords("")
                .setVadModelPath("")
                .build();

        assertEquals(SpeechWorkMode.WAKEUP_ONLY, cfg.getWorkMode());
        assertTrue(cfg.isWakeupEnabled());
        assertFalse(cfg.isAsrEnabled());
    }

    @Test(expected = IllegalArgumentException.class)
    public void testWakeupOnlyRequiresWakeupKeywords() {
        new SpeechConfig.Builder()
                .setWorkMode(SpeechWorkMode.WAKEUP_ONLY)
                .setWakeupKeywordsFilePath("")
                .setInlineWakeupKeywords("")
                .build();
    }

    @Test
    public void testAsrOnlyAllowsEmptyWakeupKeywords() {
        SpeechConfig cfg = new SpeechConfig.Builder()
                .setWorkMode(SpeechWorkMode.ASR_ONLY)
                .setWakeupKeywordsFilePath("")
                .setInlineWakeupKeywords("")
                .build();

        assertEquals(SpeechWorkMode.ASR_ONLY, cfg.getWorkMode());
        assertFalse(cfg.isWakeupEnabled());
        assertTrue(cfg.isAsrEnabled());
    }

    @Test(expected = IllegalArgumentException.class)
    public void testAsrOnlyRequiresCommandKeywords() {
        new SpeechConfig.Builder()
                .setWorkMode(SpeechWorkMode.ASR_ONLY)
                .setCommandKeywordsFilePath("")
                .setInlineCommandKeywords("")
                .build();
    }

    @Test(expected = IllegalArgumentException.class)
    public void testAsrOnlyRequiresVadModelPath() {
        new SpeechConfig.Builder()
                .setWorkMode(SpeechWorkMode.ASR_ONLY)
                .setVadModelPath("")
                .build();
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNullWorkModeThrows() {
        new SpeechConfig.Builder()
                .setWorkMode(null)
                .build();
    }
}
