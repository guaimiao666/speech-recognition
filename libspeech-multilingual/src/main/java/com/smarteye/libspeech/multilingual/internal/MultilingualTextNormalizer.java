package com.smarteye.libspeech.multilingual.internal;

import java.text.Normalizer;
import java.util.Locale;

/**
 * 多语种文本归一化器（纯 Java 实现，零第三方依赖）。
 * 处理拉丁重音折叠、德语 ß、俄语 ё、阿拉伯语变音符与字母变体、日语片假名转平假名、标点与空白统一；
 * 严格避免对韩语 Hangul 音节与日语浊音假名（が/だ/ぱ 等）做全串 NFD 分解。
 */
final class MultilingualTextNormalizer {

    static final class NormalizedText {
        final String spaced;
        final String compact;

        NormalizedText(String spaced, String compact) {
            this.spaced = spaced;
            this.compact = compact;
        }
    }

    private MultilingualTextNormalizer() {
    }

    static NormalizedText normalize(String input) {
        if (input == null || input.trim().isEmpty()) {
            return new NormalizedText("", "");
        }
        String s = Normalizer.normalize(input.trim(), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(s.length());
        boolean lastSpace = true;

        int n = s.length();
        for (int i = 0; i < n; ) {
            int cp = s.codePointAt(i);
            int charLen = Character.charCount(cp);
            i += charLen;

            // 德语 sharp-s
            if (cp == 0x00DF) {
                sb.append("ss");
                lastSpace = false;
                continue;
            }
            // 俄语 ё -> е
            if (cp == 0x0451) {
                sb.append('\u0435');
                lastSpace = false;
                continue;
            }
            // 阿拉伯语变音符 / 拉长符直接跳过
            if (isArabicDiacriticOrTatweel(cp)) {
                continue;
            }
            // 阿拉伯语常见等价字母归一化
            int mappedArabic = mapArabicVariant(cp);
            if (mappedArabic != 0) {
                sb.append((char) mappedArabic);
                lastSpace = false;
                continue;
            }
            // 日语片假名 (U+30A1..U+30F6) -> 平假名 (U+3041..U+3096)
            if (cp >= 0x30A1 && cp <= 0x30F6) {
                sb.append((char) (cp - 0x60));
                lastSpace = false;
                continue;
            }
            // 仅对拉丁字符区执行 NFD 剥离音标，防止破坏韩语音节与日语浊音/半浊音假名
            if (isLatinExtendedOrBasic(cp)) {
                String decomposed = Normalizer.normalize(new String(Character.toChars(cp)), Normalizer.Form.NFD);
                for (int j = 0; j < decomposed.length(); ) {
                    int dcp = decomposed.codePointAt(j);
                    int dLen = Character.charCount(dcp);
                    j += dLen;
                    if (Character.getType(dcp) == Character.NON_SPACING_MARK) {
                        continue;
                    }
                    if (Character.isLetterOrDigit(dcp)) {
                        sb.appendCodePoint(dcp);
                        lastSpace = false;
                    }
                }
                continue;
            }
            // 保留其他语种的字母、数字、日语浊音/长音符号与韩语/CJK 字符
            if (Character.isLetterOrDigit(cp) || cp == 0x30FC) {
                sb.appendCodePoint(cp);
                lastSpace = false;
                continue;
            }
            // 独立组合音标（非拉丁区如日语浊音合成符，已附在假名后）保留；其余标点/空白折叠为单空格
            if (Character.getType(cp) == Character.NON_SPACING_MARK) {
                continue;
            }
            if (!lastSpace) {
                sb.append(' ');
                lastSpace = true;
            }
        }

        while (sb.length() > 0 && sb.charAt(sb.length() - 1) == ' ') {
            sb.setLength(sb.length() - 1);
        }
        String spaced = sb.toString();
        String compact = spaced.replace(" ", "");
        return new NormalizedText(spaced, compact);
    }

    private static boolean isLatinExtendedOrBasic(int cp) {
        return (cp >= 0x0080 && cp <= 0x024F) || (cp >= 0x1E00 && cp <= 0x1EFF);
    }

    private static boolean isArabicDiacriticOrTatweel(int cp) {
        return cp == 0x0640
                || (cp >= 0x064B && cp <= 0x065F)
                || cp == 0x0670
                || (cp >= 0x06D6 && cp <= 0x06ED);
    }

    private static int mapArabicVariant(int cp) {
        switch (cp) {
            case 0x0623: // أ
            case 0x0625: // إ
            case 0x0622: // آ
            case 0x0671: // ٱ
                return 0x0627; // ا
            case 0x0629: // ة
                return 0x0647; // ه
            case 0x0649: // ى
                return 0x064A; // ي
            case 0x0624: // ؤ
                return 0x0648; // و
            case 0x0626: // ئ
                return 0x064A; // ي
            default:
                return 0;
        }
    }

    /** 判断文本是否主要由无空格连写脚本（中/日/韩）组成。 */
    static boolean isContinuousScript(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        int cjkOrJko = 0;
        int total = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp)) {
                continue;
            }
            total++;
            if (isCjkJapaneseKorean(cp)) {
                cjkOrJko++;
            }
        }
        return total > 0 && cjkOrJko * 2 >= total;
    }

    private static boolean isCjkJapaneseKorean(int cp) {
        return (cp >= 0x3040 && cp <= 0x30FF) // Hiragana / Katakana
                || (cp >= 0x3400 && cp <= 0x4DBF) // CJK Ext A
                || (cp >= 0x4E00 && cp <= 0x9FFF) // CJK Unified
                || (cp >= 0xF900 && cp <= 0xFAFF) // CJK Compatibility
                || (cp >= 0xAC00 && cp <= 0xD7AF); // Hangul Syllables
    }
}
