package com.smarteye.libspeech.internal;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 将带调全拼或数字声调拼音（如 "chong2"、"lv4"、"zhòng"、"quán"）规范化为 KWS tokens.txt 对应的 ppinyin 音素序列。
 */
final class PinyinNormalizer {

    private static final String[] INITIALS_2 = {"zh", "ch", "sh"};
    private static final String[] INITIALS_1 = {
            "b", "p", "m", "f", "d", "t", "n", "l",
            "g", "k", "h", "j", "q", "x", "r", "z", "c", "s", "y", "w"
    };

    private static final Pattern NUMBERED_PINYIN_PATTERN = Pattern.compile("^[a-zA-ZüÜ:]+[1-5]$");
    private static final String TONE_MARKED_CHARS =
            "āáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜńňǹḿêếề";

    private static final Map<Character, String> TONE_TABLE = new HashMap<>();
    private static final Map<Character, Character> STRIP_TONE_MAP = new HashMap<>();

    static {
        TONE_TABLE.put('a', "āáǎàa");
        TONE_TABLE.put('e', "ēéěèe");
        TONE_TABLE.put('i', "īíǐìi");
        TONE_TABLE.put('o', "ōóǒòo");
        TONE_TABLE.put('u', "ūúǔùu");
        TONE_TABLE.put('ü', "ǖǘǚǜü");
        TONE_TABLE.put('n', "nńňǹn");
        TONE_TABLE.put('m', "mḿmmm");

        for (Map.Entry<Character, String> e : TONE_TABLE.entrySet()) {
            char plain = e.getKey();
            String toned = e.getValue();
            for (int i = 0; i < toned.length(); i++) {
                STRIP_TONE_MAP.put(toned.charAt(i), plain);
            }
        }
        STRIP_TONE_MAP.put('ê', 'e');
        STRIP_TONE_MAP.put('ế', 'e');
        STRIP_TONE_MAP.put('ề', 'e');
    }

    private PinyinNormalizer() {
    }

    static boolean containsToneMark(String token) {
        if (token == null || token.isEmpty()) {
            return false;
        }
        for (int i = 0; i < token.length(); i++) {
            if (TONE_MARKED_CHARS.indexOf(token.charAt(i)) >= 0) {
                return true;
            }
        }
        return false;
    }

    static boolean looksLikeNumberedPinyin(String token, Set<String> validTokens) {
        if (token == null || !NUMBERED_PINYIN_PATTERN.matcher(token).matches()) {
            return false;
        }
        return toPpinyin(token, validTokens) != null;
    }

    static String toPpinyin(String rawSyllable, Set<String> validTokens) {
        if (rawSyllable == null || validTokens == null) {
            return null;
        }
        String s = rawSyllable.trim().toLowerCase()
                .replace("u:", "ü")
                .replace("v", "ü");
        if (s.isEmpty()) {
            return null;
        }

        char last = s.charAt(s.length() - 1);
        if (last >= '1' && last <= '5' && s.length() > 1) {
            int tone = last - '0';
            String base = s.substring(0, s.length() - 1);
            s = applyToneToSyllable(base, tone);
            if (s == null) {
                return null;
            }
        } else if (s.contains("v") || s.contains(":")) {
            return null;
        }

        s = normalizeSpecialChars(s);

        if ("hng".equals(s)) {
            return validTokens.contains("hm") ? "hm" : null;
        }
        if ("ng".equals(s) || "ńg".equals(s) || "ňg".equals(s) || "ǹg".equals(s)) {
            String mapped = s.substring(0, 1);
            if (validTokens.contains(mapped)) {
                return mapped;
            }
            return validTokens.contains("ń") ? "ń" : null;
        }
        if ("m".equals(s) || "ḿ".equals(s) || "hm".equals(s)
                || "n".equals(s) || "ń".equals(s) || "ň".equals(s) || "ǹ".equals(s)) {
            return validTokens.contains(s) ? s : null;
        }
        if ("io".equals(s)) {
            return (validTokens.contains("y") && validTokens.contains("o")) ? "y o" : null;
        }

        String ini = "";
        String rest = s;
        for (String p2 : INITIALS_2) {
            if (s.startsWith(p2)) {
                ini = p2;
                rest = s.substring(2);
                break;
            }
        }
        if (ini.isEmpty()) {
            for (String p1 : INITIALS_1) {
                if (s.startsWith(p1)) {
                    ini = p1;
                    rest = s.substring(1);
                    break;
                }
            }
        }

        if (rest.isEmpty()) {
            return validTokens.contains(s) ? s : null;
        }

        if ("j".equals(ini) || "q".equals(ini) || "x".equals(ini)) {
            rest = rest.replace('ǖ', 'ū')
                    .replace('ǘ', 'ú')
                    .replace('ǚ', 'ǔ')
                    .replace('ǜ', 'ù')
                    .replace('ü', 'u');
        }

        if (ini.isEmpty()) {
            return fixFinalForTokens(rest, validTokens);
        }
        if (!validTokens.contains(ini)) {
            return null;
        }
        String fixedFinal = fixFinalForTokens(rest, validTokens);
        if (fixedFinal == null) {
            return null;
        }
        return ini + " " + fixedFinal;
    }

    private static String applyToneToSyllable(String base, int tone) {
        if (base.isEmpty()) {
            return null;
        }
        if (tone == 5) {
            return base;
        }
        int targetIdx = -1;
        int idxA = base.indexOf('a');
        int idxO = base.indexOf('o');
        int idxE = base.indexOf('e');
        if (idxA >= 0) {
            targetIdx = idxA;
        } else if (idxO >= 0) {
            targetIdx = idxO;
        } else if (idxE >= 0) {
            targetIdx = idxE;
        } else if (base.contains("iu")) {
            targetIdx = base.indexOf("iu") + 1;
        } else if (base.contains("ui")) {
            targetIdx = base.indexOf("ui") + 1;
        } else {
            for (int i = 0; i < base.length(); i++) {
                char c = base.charAt(i);
                if (c == 'i' || c == 'u' || c == 'ü') {
                    targetIdx = i;
                    break;
                }
            }
        }
        if (targetIdx < 0) {
            if ("n".equals(base) || "ng".equals(base)) {
                targetIdx = 0;
            } else if ("m".equals(base)) {
                targetIdx = 0;
            } else {
                return null;
            }
        }
        char vowel = base.charAt(targetIdx);
        String tonedSet = TONE_TABLE.get(vowel);
        if (tonedSet == null) {
            return null;
        }
        char tonedChar = tonedSet.charAt(tone - 1);
        return base.substring(0, targetIdx) + tonedChar + base.substring(targetIdx + 1);
    }

    private static String normalizeSpecialChars(String s) {
        return s.replace("ê̄", "ē")
                .replace("ê̌", "ě")
                .replace("ế", "é")
                .replace("ề", "è")
                .replace("ê", "e")
                .replace("m̀", "m")
                .replace('ɡ', 'g')
                .replace('ɑ', 'a');
    }

    private static String fixFinalForTokens(String finalPart, Set<String> validTokens) {
        if (validTokens.contains(finalPart)) {
            return finalPart;
        }
        String mapped = null;
        switch (finalPart) {
            case "üē":
                mapped = "uē";
                break;
            case "üé":
                mapped = "ué";
                break;
            case "üe":
                mapped = "ue";
                break;
            case "ǖ":
                mapped = "ū";
                break;
            case "ü":
                mapped = "u";
                break;
            case "ńg":
                mapped = "ń";
                break;
            case "ňg":
                mapped = "ň";
                break;
            case "ǹg":
                mapped = "ǹ";
                break;
            case "ēr":
                mapped = "er";
                break;
            default:
                break;
        }
        if (mapped != null && validTokens.contains(mapped)) {
            return mapped;
        }
        StringBuilder stripped = new StringBuilder(finalPart.length());
        for (int i = 0; i < finalPart.length(); i++) {
            char c = finalPart.charAt(i);
            Character plain = STRIP_TONE_MAP.get(c);
            stripped.append(plain != null ? plain : c);
        }
        String plainStr = stripped.toString();
        return validTokens.contains(plainStr) ? plainStr : null;
    }
}
