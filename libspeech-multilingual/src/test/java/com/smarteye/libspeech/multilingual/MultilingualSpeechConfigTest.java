package com.smarteye.libspeech.multilingual;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class MultilingualSpeechConfigTest {

    @Test
    public void createDefault_hasExpectedDefaults() {
        MultilingualSpeechConfig cfg = MultilingualSpeechConfig.createDefault();
        assertEquals(SpeechLanguage.EN, cfg.getLanguage());
        assertEquals("en", cfg.getEffectiveLanguageCode());
        assertEquals(MultilingualSpeechConfig.DEFAULT_SENSE_VOICE_MODEL, cfg.getSenseVoiceModelPath());
        assertEquals(MultilingualSpeechConfig.DEFAULT_SENSE_VOICE_TOKENS, cfg.getSenseVoiceTokensPath());
        assertTrue(cfg.isSenseVoiceUseItn());
        assertEquals(ModelSource.ASSETS, cfg.getModelSource());
        assertEquals(SpeechWorkMode.WAKEUP_AND_ASR, cfg.getWorkMode());
        assertEquals(2, cfg.getAsrNumThreads());
        assertEquals(300, cfg.getPreRollMs());
        assertEquals(0.74f, cfg.getWakeupMatchThreshold(), 1e-4f);
        assertEquals(0.66f, cfg.getCommandMatchThreshold(), 1e-4f);
        assertEquals(4.5f, cfg.getMaxWakeupSpeechDurationSec(), 1e-4f);
        assertEquals(0.40f, cfg.getVadThreshold(), 1e-4f);
        assertEquals(0.40f, cfg.getVadMinSilenceDuration(), 1e-4f);
        assertEquals(0.18f, cfg.getVadMinSpeechDuration(), 1e-4f);
        assertTrue(cfg.isWakeupEnabled());
        assertTrue(cfg.isAsrEnabled());
    }

    @Test
    public void customLanguageCode_overridesEnumCode() {
        MultilingualSpeechConfig cfg = new MultilingualSpeechConfig.Builder()
                .setLanguage(SpeechLanguage.EN)
                .setCustomLanguageCode(" JA ")
                .build();
        assertEquals("ja", cfg.getEffectiveLanguageCode());
    }

    @Test(expected = IllegalArgumentException.class)
    public void validate_rejectsUnsupportedSenseVoiceLanguage() {
        new MultilingualSpeechConfig.Builder()
                .setCustomLanguageCode("es")
                .build();
    }

    @Test(expected = IllegalArgumentException.class)
    public void validate_rejectsInvalidPreRoll() {
        new MultilingualSpeechConfig.Builder().setPreRollMs(2000).build();
    }

    @Test(expected = IllegalArgumentException.class)
    public void validate_rejectsZeroMatchThreshold() {
        new MultilingualSpeechConfig.Builder().setWakeupMatchThreshold(0f).build();
    }

    @Test(expected = IllegalArgumentException.class)
    public void validate_requiresVadEvenInWakeupOnlyMode() {
        new MultilingualSpeechConfig.Builder()
                .setWorkMode(SpeechWorkMode.WAKEUP_ONLY)
                .setVadModelPath("")
                .build();
    }

    @Test
    public void asrResult_preservesRawTextAndEmptyFlag() {
        AsrResult miss = new AsrResult("", "hola mundo", 900L, 420L);
        assertTrue(miss.isEmpty());
        assertEquals("hola mundo", miss.getRawText());

        AsrResult hit = new AsrResult("TakePhoto", "tomar foto", 800L, 380L);
        assertEquals("TakePhoto", hit.getText());
        assertEquals("tomar foto", hit.getRawText());
    }
}
