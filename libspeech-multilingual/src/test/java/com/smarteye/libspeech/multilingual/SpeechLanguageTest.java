package com.smarteye.libspeech.multilingual;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class SpeechLanguageTest {

    @Test
    public void fromCode_matchesExactAndRegionVariants() {
        assertEquals(SpeechLanguage.ZH, SpeechLanguage.fromCode("zh"));
        assertEquals(SpeechLanguage.ZH, SpeechLanguage.fromCode("zh-CN"));
        assertEquals(SpeechLanguage.ZH, SpeechLanguage.fromCode("zh_TW"));
        assertEquals(SpeechLanguage.JA, SpeechLanguage.fromCode("ja-JP"));
        assertEquals(SpeechLanguage.KO, SpeechLanguage.fromCode("ko_KR"));
        assertEquals(SpeechLanguage.YUE, SpeechLanguage.fromCode("yue"));
        assertEquals(SpeechLanguage.AUTO, SpeechLanguage.fromCode("auto"));
        assertEquals(SpeechLanguage.EN, SpeechLanguage.fromCode(" en-US "));
    }

    @Test
    public void isSenseVoiceSupported_checksSupportedCodes() {
        assertEquals(true, SpeechLanguage.isSenseVoiceSupported("zh"));
        assertEquals(true, SpeechLanguage.isSenseVoiceSupported("zh-CN"));
        assertEquals(true, SpeechLanguage.isSenseVoiceSupported("en-US"));
        assertEquals(true, SpeechLanguage.isSenseVoiceSupported("ja"));
        assertEquals(true, SpeechLanguage.isSenseVoiceSupported("ko_KR"));
        assertEquals(true, SpeechLanguage.isSenseVoiceSupported("yue"));
        assertEquals(true, SpeechLanguage.isSenseVoiceSupported("auto"));
        assertEquals(false, SpeechLanguage.isSenseVoiceSupported("es"));
        assertEquals(false, SpeechLanguage.isSenseVoiceSupported("fr"));
        assertEquals(false, SpeechLanguage.isSenseVoiceSupported(""));
        assertEquals(false, SpeechLanguage.isSenseVoiceSupported(null));
    }

    @Test
    public void fromCode_returnsNullForUnknownOrBlank() {
        assertNull(SpeechLanguage.fromCode(null));
        assertNull(SpeechLanguage.fromCode(""));
        assertNull(SpeechLanguage.fromCode("   "));
        assertNull(SpeechLanguage.fromCode("es"));
        assertNull(SpeechLanguage.fromCode("fr"));
        assertNull(SpeechLanguage.fromCode("xx-YY"));
    }
}
