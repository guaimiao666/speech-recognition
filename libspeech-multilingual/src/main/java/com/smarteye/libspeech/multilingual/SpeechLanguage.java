package com.smarteye.libspeech.multilingual;

import java.util.Locale;

/**
 * 常用语种枚举（映射 Whisper ISO-639-1 语种代码）。
 * 如需枚举外其他语种，可通过 {@link MultilingualSpeechConfig.Builder#setCustomLanguageCode(String)} 传入 ISO 代码。
 */
public enum SpeechLanguage {
    ZH("zh", "中文"),
    EN("en", "English"),
    ES("es", "Español"),
    FR("fr", "Français"),
    DE("de", "Deutsch"),
    RU("ru", "Русский"),
    JA("ja", "日本語"),
    KO("ko", "한국어"),
    AR("ar", "العربية"),
    PT("pt", "Português"),
    IT("it", "Italiano"),
    TR("tr", "Türkçe"),
    VI("vi", "Tiếng Việt"),
    TH("th", "ไทย"),
    ID("id", "Bahasa Indonesia");

    private final String code;
    private final String displayName;

    SpeechLanguage(String code, String displayName) {
        this.code = code;
        this.displayName = displayName;
    }

    /** 返回 Whisper 标准 ISO-639-1 语种代码。 */
    public String getCode() {
        return code;
    }

    /** 返回该语种的自称显示名称。 */
    public String getDisplayName() {
        return displayName;
    }

    /**
     * 按语种代码解析枚举（忽略大小写，自动剥离地区后缀，如 {@code zh-CN}/{@code es_MX} -> {@code ZH}/{@code ES}）。
     * 未匹配时返回 {@code null}。
     */
    public static SpeechLanguage fromCode(String code) {
        if (code == null) {
            return null;
        }
        String normalized = code.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return null;
        }
        int sepIdx = normalized.indexOf('-');
        if (sepIdx < 0) {
            sepIdx = normalized.indexOf('_');
        }
        if (sepIdx > 0) {
            normalized = normalized.substring(0, sepIdx);
        }
        for (SpeechLanguage lang : values()) {
            if (lang.code.equals(normalized)) {
                return lang;
            }
        }
        return null;
    }
}
