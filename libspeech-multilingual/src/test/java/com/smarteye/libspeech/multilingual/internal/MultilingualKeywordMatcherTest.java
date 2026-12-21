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

    @Test
    public void matchesTraditionalChineseAndAllowsOneCharToleranceForFourCharWakeup() {
        MultilingualKeywordMatcher wakeup = MultilingualKeywordMatcher.compile(
                "你好助手 @你好助手",
                0.74f);

        assertEquals("你好助手", wakeup.match("妳好助手").label);
        assertEquals("你好助手", wakeup.match("你好住手").label);
        assertNull(wakeup.match("今天天气很好"));

        MultilingualKeywordMatcher cmd = MultilingualKeywordMatcher.compile(
                "开始录像 @开始录像\n"
                        + "结束录像 @结束录像\n"
                        + "紧急报警 @紧急报警\n",
                0.72f);
        assertEquals("开始录像", cmd.match("開始錄像").label);
        assertEquals("结束录像", cmd.match("結束錄像").label);
        assertEquals("紧急报警", cmd.match("緊急報警").label);
    }

    @Test
    public void matchesMergedAndSplitWordsInSpaceDelimitedScripts() {
        MultilingualKeywordMatcher wakeup = MultilingualKeywordMatcher.compile(
                "hello assistant|hey assistant @HelloAssistant",
                0.74f);

        MultilingualKeywordMatcher.MatchResult merged = wakeup.match("oh helloassistant");
        assertNotNull(merged);
        assertEquals("HelloAssistant", merged.label);

        MultilingualKeywordMatcher.MatchResult split = wakeup.match("uh hello a sistant");
        assertNotNull(split);
        assertEquals("HelloAssistant", split.label);
    }

    @Test
    public void matchesRealDeviceChineseHomophoneOutputsViaPinyin() throws Exception {
        ZhPinyinTable pinyin = ZhPinyinTableTest.loadDefaultTable();

        MultilingualKeywordMatcher wakeup = MultilingualKeywordMatcher.compile(
                "你好助手|你好小安 @你好助手",
                0.74f,
                pinyin);

        assertEquals("你好助手", wakeup.match("你好著手", true).label);
        assertEquals("你好助手", wakeup.match("你好住手", true).label);
        assertEquals("你好助手", wakeup.match("你好主手", true).label);
        assertEquals("你好助手", wakeup.match("妳好住手", true).label);
        assertEquals("你好助手", wakeup.match("你好小艾", true).label);
        assertEquals("你好助手", wakeup.match("你好小欸", true).label);
        assertNull(wakeup.match("今天天气很好", true));
        assertNull(wakeup.match("我们去吃饭吧", true));

        MultilingualKeywordMatcher cmd = MultilingualKeywordMatcher.compile(
                "开始录像 @开始录像\n"
                        + "结束录像|停止录像 @结束录像\n"
                        + "拍照|拍张照片 @拍照\n"
                        + "紧急报警|报警 @紧急报警\n",
                0.72f,
                pinyin);

        assertEquals("开始录像", cmd.match("開始路向", true).label);
        assertEquals("开始录像", cmd.match("开始路向", true).label);
        assertEquals("开始录像", cmd.match("開始如何向", true).label);
        assertEquals("开始录像", cmd.match("请开始路向", true).label);
        assertEquals("结束录像", cmd.match("結束路向", true).label);
        assertNull(cmd.match("请打开灯光", true));

        // 非中文语种模式下不得启用中文拼音兜底（避免跨语种汉字误触）
        MultilingualKeywordMatcher ja = MultilingualKeywordMatcher.compile(
                "開始录像 @StartRec",
                0.72f,
                pinyin);
        assertNull(ja.match("開始路向", false));
    }

    @Test
    public void matchesJapaneseWakeupVariants() {
        MultilingualKeywordMatcher wakeup = MultilingualKeywordMatcher.compile(
                "こんにちはアシスタント|こんにちは|今日は|こんにちわ|こんちは|こんちわ @こんにちは",
                0.78f);

        assertEquals("こんにちは", wakeup.match("こんにちは", false).label);
        assertEquals("こんにちは", wakeup.match("こんにちは。", false).label);
        assertEquals("こんにちは", wakeup.match("今日は", false).label);
        assertEquals("こんにちは", wakeup.match("こんにちわ", false).label);
        assertEquals("こんにちは", wakeup.match("コンニチハ", false).label);
        assertEquals("こんにちは", wakeup.match("こんちわ", false).label);
        assertNull(wakeup.match("おはようございます", false));
        assertNull(wakeup.match("ありがとう", false));
    }

    @Test
    public void defaultWakeupThresholdRejectsNonHomophoneAndAcceptsHomophone() throws Exception {
        ZhPinyinTable pinyin = ZhPinyinTableTest.loadDefaultTable();
        MultilingualKeywordMatcher defaultWakeup = MultilingualKeywordMatcher.compile(
                "你好助手|你好小安 @你好助手",
                0.74f,
                pinyin);

        assertEquals("你好助手", defaultWakeup.match("你好住手", true).label);
        assertNull(defaultWakeup.match("你好朋友", true));
        assertNull(defaultWakeup.match("今天天气很好", true));

        MultilingualKeywordMatcher strictWakeup = MultilingualKeywordMatcher.compile(
                "你好助手|你好小安 @你好助手",
                0.78f,
                pinyin);
        assertEquals("你好助手", strictWakeup.match("你好住手", true).label);
        assertNull(strictWakeup.match("你好助教", true));
    }

    @Test
    public void matchesRealDeviceJapaneseHomophoneOutputsViaKana() throws Exception {
        JaKanaTable jaKana = JaKanaTableTest.loadDefaultTable();

        // 仅写汉字规则，不手工枚举假名/同音错别字别名（使用默认命令词阈值 0.66f）
        MultilingualKeywordMatcher cmd = MultilingualKeywordMatcher.compile(
                "録画開始 @StartRecording\n"
                        + "録画停止 @StopRecording\n"
                        + "写真を撮って @TakePhoto\n",
                0.66f,
                null,
                jaKana);

        assertEquals("StartRecording", cmd.match("六ろ開始", false, true).label);
        assertEquals("StartRecording", cmd.match("六六開始", false, true).label);
        assertEquals("StartRecording", cmd.match("六画開始", false, true).label);
        assertEquals("StartRecording", cmd.match("六か開始", false, true).label);
        assertEquals("StartRecording", cmd.match("ろくが開始", false, true).label);
        assertEquals("StartRecording", cmd.match("録画かいし", false, true).label);

        assertEquals("StopRecording", cmd.match("六ろ停止", false, true).label);
        assertEquals("StopRecording", cmd.match("録画ていし", false, true).label);

        assertEquals("TakePhoto", cmd.match("写真撮って", false, true).label);
        assertEquals("TakePhoto", cmd.match("写しん撮って", false, true).label);

        // 使用默认唤醒词阈值 0.74f
        MultilingualKeywordMatcher wakeup = MultilingualKeywordMatcher.compile(
                "こんにちは @こんにちは",
                0.74f,
                null,
                jaKana);
        assertEquals("こんにちは", wakeup.match("今日は", false, true).label);
        assertEquals("こんにちは", wakeup.match("こんにちわ", false, true).label);
        assertNull(wakeup.match("何も大ビに案", false, true));
        assertNull(wakeup.match("うん", false, true));
        assertNull(wakeup.match("おはようございます", false, true));
        assertNull(wakeup.match("ありがとう", false, true));

        // 关闭日语假名兜底时，六ろ開始不得通过假名路径误命中
        assertNull(cmd.match("六ろ開始", false, false));
    }
}
