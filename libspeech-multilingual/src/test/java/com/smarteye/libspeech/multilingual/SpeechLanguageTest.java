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
        assertEquals(SpeechLanguage.ES, SpeechLanguage.fromCode("ES-MX"));
        assertEquals(SpeechLanguage.FR, SpeechLanguage.fromCode("fr_FR"));
        assertEquals(SpeechLanguage.DE, SpeechLanguage.fromCode("de-DE"));
        assertEquals(SpeechLanguage.RU, SpeechLanguage.fromCode("ru"));
        assertEquals(SpeechLanguage.JA, SpeechLanguage.fromCode("ja-JP"));
        assertEquals(SpeechLanguage.KO, SpeechLanguage.fromCode("ko_KR"));
        assertEquals(SpeechLanguage.AR, SpeechLanguage.fromCode("ar-SA"));
        assertEquals(SpeechLanguage.EN, SpeechLanguage.fromCode(" en-US "));
    }

    @Test
    public void fromCode_returnsNullForUnknownOrBlank() {
        assertNull(SpeechLanguage.fromCode(null));
        assertNull(SpeechLanguage.fromCode(""));
        assertNull(SpeechLanguage.fromCode("   "));
        assertNull(SpeechLanguage.fromCode("xx-YY"));
    }
}
