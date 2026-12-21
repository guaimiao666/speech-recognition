package com.smarteye.libspeech.multilingual;

import java.util.Locale;

/**
 * SenseVoice-Small 原生支持的语种枚举（zh / en / ja / ko / yue / auto）。
 */
public enum SpeechLanguage {
    ZH("zh", "中文"),
    EN("en", "English"),
    JA("ja", "日本語"),
    KO("ko", "한국어"),
    YUE("yue", "粤语"),
    AUTO("auto", "自动检测 (Auto)");

    private final String code;
    private final String displayName;

    SpeechLanguage(String code, String displayName) {
        this.code = code;
        this.displayName = displayName;
    }

    /** 返回 SenseVoice 语种代码。 */
    public String getCode() {
        return code;
    }

    /** 返回该语种的自称显示名称。 */
    public String getDisplayName() {
        return displayName;
    }

    /**
     * 判断语种代码是否被内置 SenseVoice-Small 模型原生支持（auto / zh / en / ja / ko / yue）。
     */
    public static boolean isSenseVoiceSupported(String code) {
        return fromCode(code) != null;
    }

    /**
     * 按语种代码解析枚举（忽略大小写，自动剥离地区后缀，如 {@code zh-CN}/{@code en_US} -> {@code ZH}/{@code EN}）。
     * 未匹配时返回 {@code null}。
     */
    public static SpeechLanguage fromCode(String code) {
        if (code == null) {
            return null;
        }
        String normalized = normalizeCode(code);
        if (normalized.isEmpty()) {
            return null;
        }
        for (SpeechLanguage lang : values()) {
            if (lang.code.equals(normalized)) {
                return lang;
            }
        }
        return null;
    }

    private static String normalizeCode(String code) {
        String normalized = code.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return "";
        }
        int sepIdx = normalized.indexOf('-');
        if (sepIdx < 0) {
            sepIdx = normalized.indexOf('_');
        }
        if (sepIdx > 0) {
            normalized = normalized.substring(0, sepIdx);
        }
        return normalized;
    }
}
