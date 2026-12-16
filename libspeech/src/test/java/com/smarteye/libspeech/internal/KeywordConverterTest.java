package com.smarteye.libspeech.internal;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class KeywordConverterTest {

    private static File kwsDir;
    private static KeywordConverter converter;
    private static Set<String> validTokens;

    @BeforeClass
    public static void setUpClass() throws IOException {
        kwsDir = resolveKwsDir();
        assertTrue("Missing kws asset dir: " + kwsDir.getAbsolutePath(), kwsDir.isDirectory());
        converter = KeywordConverter.fromDirectory(kwsDir);
        validTokens = converter.getValidTokens();
    }

    @Test
    public void testPlainChineseDefaultWakeupAndCommands() throws IOException {
        assertEquals("n ǐ h ǎo ān q uán m ào @你好安全帽",
                converter.convertKeywords("你好安全帽"));
        assertEquals("k āi sh ǐ l ù x iàng :1.8 #0.30 @开始录像",
                converter.convertKeywords("开始录像 :1.8 #0.30"));
        assertEquals("j ié sh ù l ù x iàng :1.8 #0.30 @结束录像",
                converter.convertKeywords("结束录像 :1.8 #0.30"));
        assertEquals("p āi zh ào :1.5 #0.35 @拍照",
                converter.convertKeywords("拍照 :1.5 #0.35"));
        assertEquals("j ǐn j í b ào j ǐng :2.0 #0.35 @紧急报警",
                converter.convertKeywords("紧急报警 :2.0 #0.35"));
    }

    @Test
    public void testPolyphonePhraseDisambiguation() throws IOException {
        String reStart = converter.convertKeywords("重新开始");
        assertTrue(reStart, reStart.startsWith("ch óng x īn k āi sh ǐ"));

        String weight = converter.convertKeywords("重量");
        assertTrue(weight, weight.startsWith("zh òng l iàng"));

        String bank = converter.convertKeywords("银行");
        assertTrue(bank, bank.startsWith("y ín h áng"));

        String walk = converter.convertKeywords("行走");
        assertTrue(walk, walk.startsWith("x íng z ǒu"));

        String music = converter.convertKeywords("音乐");
        assertTrue(music, music.startsWith("y īn y uè"));

        String happy = converter.convertKeywords("快乐");
        assertTrue(happy, happy.startsWith("k uài l è"));

        String chongqing = converter.convertKeywords("重庆");
        assertTrue(chongqing, chongqing.startsWith("ch óng q ìng"));

        String length = converter.convertKeywords("长短");
        assertTrue(length, length.startsWith("ch áng d uǎn"));

        String grow = converter.convertKeywords("成长");
        assertTrue(grow, grow.startsWith("ch éng zh ǎng"));
    }

    @Test
    public void testCustomSynonymTag() throws IOException {
        assertEquals("p āi zh āng zh ào p iàn @拍照",
                converter.convertKeywords("拍张照片 @拍照"));
    }

    @Test
    public void testNumberedPinyinOverrides() throws IOException {
        assertEquals("ch óng q ìng @重庆",
                converter.convertKeywords("chong2 qing4 @重庆"));
        assertEquals("l ǜ s è @绿色",
                converter.convertKeywords("lv4 se4 @绿色"));
    }

    @Test
    public void testPlainEnglishAndMixedZhEn() throws IOException {
        assertEquals("HH EY1 K AE1 M ER0 AH0 @hey_camera",
                converter.convertKeywords("hey camera"));

        String startRec = converter.convertKeywords("start recording :1.8 #0.30 @START_RECORDING");
        assertTrue(startRec, startRec.endsWith(":1.8 #0.30 @START_RECORDING"));
        assertAllRuleTokensValid(startRec);

        assertEquals("n ǐ h ǎo K AE1 M ER0 AH0 @你好Camera",
                converter.convertKeywords("你好 Camera @你好Camera"));

        String openWifi = converter.convertKeywords("打开WiFi");
        assertTrue(openWifi, openWifi.startsWith("d ǎ k āi W AY1 F AY2"));
        assertTrue(openWifi, openWifi.endsWith("@打开WiFi"));
        assertAllRuleTokensValid(openWifi);
    }

    @Test
    public void testOovCompoundAcronymsFallbackAndDigits() throws IOException {
        String smarteye = converter.convertKeywords("hey smarteye");
        assertEquals("HH EY1 S M AA1 R T AY1 @hey_smarteye", smarteye);
        assertAllRuleTokensValid(smarteye);

        String sos = converter.convertKeywords("SOS");
        assertTrue(sos.endsWith("@SOS"));
        assertAllRuleTokensValid(sos);

        String oov = converter.convertKeywords("zorblax");
        assertTrue(oov.endsWith("@zorblax"));
        assertAllRuleTokensValid(oov);

        String alarm110 = converter.convertKeywords("110报警");
        assertEquals("y ī y ī l íng b ào j ǐng @110报警", alarm110);
        assertAllRuleTokensValid(alarm110);

        String mixedRaw = converter.convertKeywords("n ǐ h ǎo Camera @你好Camera");
        assertEquals("n ǐ h ǎo K AE1 M ER0 AH0 @你好Camera", mixedRaw);
    }

    @Test
    public void testBackwardCompatibleRawPhonemesPassThrough() throws IOException {
        String rawZh = "n ǐ h ǎo ān q uán m ào @你好安全帽";
        assertEquals(rawZh, converter.convertKeywords(rawZh));

        String rawEn = "HH EY1 K AE1 M ER0 AH0 @HEY_CAMERA";
        assertEquals(rawEn, converter.convertKeywords(rawEn));

        String multi = converter.convertKeywords("你好安全帽 / 开始录像 :1.8 #0.30\n# comment\nhey camera");
        String expected = "n ǐ h ǎo ān q uán m ào @你好安全帽\n"
                + "k āi sh ǐ l ù x iàng :1.8 #0.30 @开始录像\n"
                + "HH EY1 K AE1 M ER0 AH0 @hey_camera";
        assertEquals(expected, multi);
    }

    @Test
    public void testAllBundledDictionaryAssetsContainOnlyValidTokens() throws IOException {
        // 1. Validate zh_char_ppinyin.bin
        File binFile = new File(kwsDir, "zh_char_ppinyin.bin");
        assertTrue("Missing zh_char_ppinyin.bin", binFile.isFile());
        try (DataInputStream dis = new DataInputStream(new FileInputStream(binFile))) {
            byte[] magic = new byte[4];
            dis.readFully(magic);
            assertEquals("ZHPP", new String(magic, StandardCharsets.US_ASCII));
            assertEquals(1, dis.readShort());
            int syllableCount = dis.readUnsignedShort();
            assertTrue("Expected > 1000 syllables", syllableCount > 1000);
            for (int i = 0; i < syllableCount; i++) {
                String syl = dis.readUTF();
                assertAllPhonesInVocab(syl, "zh_char_ppinyin.bin");
            }
        }

        // 2. Validate zh_phrase_ppinyin.txt
        validateTsvDictionary(new File(kwsDir, "zh_phrase_ppinyin.txt"), 5000);

        // 3. Validate en_cmudict.txt
        validateTsvDictionary(new File(kwsDir, "en_cmudict.txt"), 100000);
    }

    private static void validateTsvDictionary(File file, int minLines) throws IOException {
        assertTrue("Missing dictionary file: " + file.getAbsolutePath(), file.isFile());
        int count = 0;
        String prevKey = null;
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty()) {
                    continue;
                }
                int tab = line.indexOf('\t');
                assertTrue("Expected tab separator in " + file.getName() + ": " + line, tab > 0);
                String key = line.substring(0, tab);
                String phones = line.substring(tab + 1);
                if (prevKey != null) {
                    assertTrue("Dictionary not sorted in " + file.getName() + ": " + prevKey + " > " + key,
                            prevKey.compareTo(key) < 0);
                }
                prevKey = key;
                assertAllPhonesInVocab(phones, file.getName() + ":" + key);
                count++;
            }
        }
        assertTrue("Expected at least " + minLines + " entries in " + file.getName() + ", got " + count,
                count >= minLines);
    }

    private static void assertAllRuleTokensValid(String convertedRule) {
        assertFalse(convertedRule == null || convertedRule.trim().isEmpty());
        for (String tok : convertedRule.trim().split("\\s+")) {
            if (tok.startsWith(":") || tok.startsWith("#") || tok.startsWith("@")) {
                continue;
            }
            assertTrue("Invalid token '" + tok + "' in rule: " + convertedRule, validTokens.contains(tok));
        }
    }

    private static void assertAllPhonesInVocab(String phones, String source) {
        String[] parts = phones.trim().split("\\s+");
        assertTrue("Empty phones at " + source, parts.length > 0 && !parts[0].isEmpty());
        for (String p : parts) {
            assertTrue("Unknown token '" + p + "' at " + source, validTokens.contains(p));
        }
    }

    private static File resolveKwsDir() {
        File direct = new File("src/main/assets/speech_models/kws");
        if (direct.isDirectory()) {
            return direct;
        }
        return new File("libspeech/src/main/assets/speech_models/kws");
    }
}
