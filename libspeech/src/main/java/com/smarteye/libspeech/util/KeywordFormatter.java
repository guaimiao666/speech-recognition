package com.smarteye.libspeech.util;

import java.util.List;

/** 唤醒词格式拼接工具。 */
public final class KeywordFormatter {

    private KeywordFormatter() {
    }

    public static String joinKeywords(List<String> keywordLines) {
        return joinInternal(keywordLines, "\n");
    }

    public static String toInlineFormat(List<String> keywordLines) {
        return joinInternal(keywordLines, " / ");
    }

    /**
     * 拼接单条关键词规则；{@code tokenizedPhrase} 可为中文、英文、中英混合、数字拼音，或已拆分好的 ppinyin/ARPAbet 音素。
     */
    public static String formatRule(
            String tokenizedPhrase,
            float boostingScore,
            float threshold,
            String displayTag) {
        if (tokenizedPhrase == null || tokenizedPhrase.trim().isEmpty()) {
            throw new IllegalArgumentException("tokenizedPhrase cannot be empty");
        }
        StringBuilder sb = new StringBuilder(tokenizedPhrase.trim());
        if (boostingScore > 0f) {
            sb.append(" :").append(boostingScore);
        }
        if (threshold > 0f) {
            sb.append(" #").append(threshold);
        }
        if (displayTag != null && !displayTag.trim().isEmpty()) {
            String tag = displayTag.trim();
            sb.append(tag.startsWith("@") ? " " : " @").append(tag);
        }
        return sb.toString();
    }

    private static String joinInternal(List<String> lines, String sep) {
        if (lines == null || lines.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            if (line == null) {
                continue;
            }
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(sep);
            }
            sb.append(trimmed);
        }
        return sb.toString();
    }
}
