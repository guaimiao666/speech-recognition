package com.smarteye.libspeech.internal;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class KeywordsValidationTest {

    @Test
    public void testNormalizeKeywordsFiltersCommentsBlanksAndPreservesThresholds() {
        String raw = "\n  # 注释行\r\n"
                + "  n ǐ h ǎo ān q uán m ào @你好安全帽 / "
                + "k āi sh ǐ l ù x iàng :1.8 #0.30 @开始录像  \n"
                + "   \n"
                + "# another comment\n"
                + "  p āi zh ào :1.5 #0.35 @拍照";

        String expected = "n ǐ h ǎo ān q uán m ào @你好安全帽\n"
                + "k āi sh ǐ l ù x iàng :1.8 #0.30 @开始录像\n"
                + "p āi zh ào :1.5 #0.35 @拍照";

        assertEquals(expected, KwsEngine.normalizeKeywords(raw));
        assertEquals("", KwsEngine.normalizeKeywords("# only comment\n  /  "));
        assertEquals("", KwsEngine.normalizeKeywords(null));
    }

    @Test
    public void testBundledKwsAssetsValidAgainstTokens() throws IOException {
        File kwsDir = resolveKwsDir();
        assertTrue("Missing kws asset dir: " + kwsDir.getAbsolutePath(), kwsDir.isDirectory());

        File emptyFile = new File(kwsDir, "empty_keywords.txt");
        assertTrue("empty_keywords.txt must exist", emptyFile.isFile());
        assertEquals("empty_keywords.txt must be 0 bytes", 0L, emptyFile.length());

        Set<String> vocab = loadTokens(new File(kwsDir, "tokens.txt"));
        assertTrue("tokens.txt should contain tokens", vocab.size() > 200);

        Set<String> wakeupTags = validateKeywordFile(new File(kwsDir, "wakeup_keywords.txt"), vocab);
        assertTrue(wakeupTags.contains("你好安全帽"));

        Set<String> commandTags = validateKeywordFile(new File(kwsDir, "command_keywords.txt"), vocab);
        List<String> expectedCommands = Arrays.asList("开始录像", "结束录像", "拍照", "紧急报警");
        assertTrue("Expected default commands missing: " + commandTags, commandTags.containsAll(expectedCommands));
    }

    private static File resolveKwsDir() {
        File direct = new File("src/main/assets/speech_models/kws");
        if (direct.isDirectory()) {
            return direct;
        }
        return new File("libspeech/src/main/assets/speech_models/kws");
    }

    private static Set<String> loadTokens(File tokensFile) throws IOException {
        Set<String> vocab = new HashSet<>();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(tokensFile), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty()) {
                    String[] parts = trimmed.split("\\s+");
                    vocab.add(parts[0]);
                }
            }
        }
        return vocab;
    }

    private static Set<String> validateKeywordFile(File file, Set<String> vocab) throws IOException {
        assertTrue("Keyword file missing: " + file.getAbsolutePath(), file.isFile());
        Set<String> tags = new HashSet<>();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                String[] parts = trimmed.split("\\s+");
                int phoneCount = 0;
                for (String p : parts) {
                    if (p.startsWith(":")) {
                        float score = Float.parseFloat(p.substring(1));
                        assertTrue("Boosting score must be > 0", score > 0f);
                    } else if (p.startsWith("#")) {
                        float threshold = Float.parseFloat(p.substring(1));
                        assertTrue("Threshold must be in (0, 1)", threshold > 0f && threshold < 1f);
                    } else if (p.startsWith("@")) {
                        String tag = p.substring(1);
                        assertTrue("Tag must not be empty", !tag.isEmpty());
                        tags.add(tag);
                    } else {
                        assertTrue("Unknown token '" + p + "' in " + file.getName(), vocab.contains(p));
                        phoneCount++;
                    }
                }
                assertTrue("Line has no phonetic tokens: " + trimmed, phoneCount > 0);
            }
        }
        return tags;
    }
}
