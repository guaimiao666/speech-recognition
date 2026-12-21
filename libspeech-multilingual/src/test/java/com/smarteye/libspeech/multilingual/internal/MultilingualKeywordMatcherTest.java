package com.smarteye.libspeech.multilingual.internal;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class MultilingualKeywordMatcherTest {

    @Test
    public void matchesExactSynonymsTagAndLegacyScore() {
        MultilingualKeywordMatcher matcher = MultilingualKeywordMatcher.compile(
                "# comment line\n"
                        + "foto|tomar foto|sacar foto :1.5 #0.75 @TakePhoto\n"
                        + "empezar a grabar|iniciar grabacion @StartRecording\n",
                0.72f);

        MultilingualKeywordMatcher.MatchResult r1 = matcher.match("¡Tomar foto!");
        assertNotNull(r1);
        assertEquals("TakePhoto", r1.label);

        MultilingualKeywordMatcher.MatchResult r2 = matcher.match("Iniciar grabación.");
        assertNotNull(r2);
        assertEquals("StartRecording", r2.label);
    }

    @Test
    public void matchesFuzzySpellingAndFillerWords() {
        MultilingualKeywordMatcher wakeup = MultilingualKeywordMatcher.compile(
                "hola asistente|oye asistente @HolaAsistente",
                0.78f);

        // 含前置语气词与 1 字符拼写偏差
        MultilingualKeywordMatcher.MatchResult hit1 = wakeup.match("eh hola asistent por favor");
        assertNotNull(hit1);
        assertEquals("HolaAsistente", hit1.label);

        // 无关语料不得误触发
        assertNull(wakeup.match("hoy hace buen tiempo en madrid"));
    }

    @Test
    public void matchesJapaneseKoreanArabicRussianAndGerman() {
        MultilingualKeywordMatcher matcher = MultilingualKeywordMatcher.compile(
                "録画開始|ろくがかいし @StartRec\n"
                        + "사진 찍어|사진 촬영 @TakePhoto\n"
                        + "التقاط صورة @TakePhotoAr\n"
                        + "включить запись @StartRecRu\n"
                        + "aufnahme starten @StartRecDe\n",
                0.72f);

        assertEquals("StartRec", matcher.match("はい、録画開始してください").label);
        assertEquals("TakePhoto", matcher.match("사진 찍어!").label);
        assertEquals("TakePhotoAr", matcher.match("إلتقاط صورة").label);
        assertEquals("StartRecRu", matcher.match("включить запись видео").label);
        assertEquals("StartRecDe", matcher.match("bitte Aufnahme starten").label);
    }

    @Test
    public void prefersLongerSpecificRuleOnTie() {
        MultilingualKeywordMatcher matcher = MultilingualKeywordMatcher.compile(
                "stop @Stop\n"
                        + "stop recording @StopRecording\n",
                0.72f);
        MultilingualKeywordMatcher.MatchResult res = matcher.match("stop recording now");
        assertNotNull(res);
        assertEquals("StopRecording", res.label);
    }
}
