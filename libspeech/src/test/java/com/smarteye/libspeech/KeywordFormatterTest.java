package com.smarteye.libspeech;

import com.smarteye.libspeech.util.KeywordFormatter;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;

public class KeywordFormatterTest {

    @Test
    public void testJoinKeywordsFiltersCommentsAndBlanks() {
        String joined = KeywordFormatter.joinKeywords(Arrays.asList(
                "# comment",
                "   ",
                "n ǐ h ǎo x iǎo y ǎn @你好小眼",
                null,
                "k āi sh ǐ l ù x iàng @开始录像"
        ));
        assertEquals("n ǐ h ǎo x iǎo y ǎn @你好小眼\nk āi sh ǐ l ù x iàng @开始录像", joined);
    }

    @Test
    public void testToInlineFormat() {
        String inline = KeywordFormatter.toInlineFormat(Arrays.asList(
                "n ǐ h ǎo @你好",
                "k āi sh ǐ @开始"
        ));
        assertEquals("n ǐ h ǎo @你好 / k āi sh ǐ @开始", inline);
        assertEquals("", KeywordFormatter.toInlineFormat(Collections.emptyList()));
    }

    @Test
    public void testFormatRule() {
        String rule = KeywordFormatter.formatRule("k āi sh ǐ l ù x iàng", 1.8f, 0.3f, "开始录像");
        assertEquals("k āi sh ǐ l ù x iàng :1.8 #0.3 @开始录像", rule);

        String minimal = KeywordFormatter.formatRule("n ǐ h ǎo", 0f, 0f, "@你好");
        assertEquals("n ǐ h ǎo @你好", minimal);
    }
}
