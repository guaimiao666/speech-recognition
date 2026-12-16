package com.smarteye.libspeech.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 英文未登录词（OOV）规则回退转写器，输出符合 tokens.txt 的 CMUdict ARPAbet 音素与数字读法。
 */
final class EnglishG2pFallback {

    private static final String[] LETTER_ARPABET = {
            "EY1",                   // A
            "B IY1",                 // B
            "S IY1",                 // C
            "D IY1",                 // D
            "IY1",                   // E
            "EH1 F",                 // F
            "JH IY1",                // G
            "EY1 CH",                // H
            "AY1",                   // I
            "JH EY1",                // J
            "K EY1",                 // K
            "EH1 L",                 // L
            "EH1 M",                 // M
            "EH1 N",                 // N
            "OW1",                   // O
            "P IY1",                 // P
            "K Y UW1",               // Q
            "AA1 R",                 // R
            "EH1 S",                 // S
            "T IY1",                 // T
            "Y UW1",                 // U
            "V IY1",                 // V
            "D AH1 B AH0 L Y UW0",   // W
            "EH1 K S",               // X
            "W AY1",                 // Y
            "Z IY1"                  // Z
    };

    private static final String[] DIGIT_ZH_PPINYIN = {
            "l íng", "y ī", "èr", "s ān", "s ì",
            "w ǔ", "l iù", "q ī", "b ā", "j iǔ"
    };

    private static final String[] DIGIT_EN_ARPABET = {
            "Z IH1 R OW0", "W AH1 N", "T UW1", "TH R IY1", "F AO1 R",
            "F AY1 V", "S IH1 K S", "S EH1 V AH0 N", "EY1 T", "N AY1 N"
    };

    private EnglishG2pFallback() {
    }

    static String letterToArpabet(char c) {
        char upper = Character.toUpperCase(c);
        if (upper >= 'A' && upper <= 'Z') {
            return LETTER_ARPABET[upper - 'A'];
        }
        return null;
    }

    static String digitToMandarinPpinyin(char d) {
        if (d >= '0' && d <= '9') {
            return DIGIT_ZH_PPINYIN[d - '0'];
        }
        return null;
    }

    static String digitToEnglishArpabet(char d) {
        if (d >= '0' && d <= '9') {
            return DIGIT_EN_ARPABET[d - '0'];
        }
        return null;
    }

    static String wordToArpabet(String rawWord, Set<String> validTokens) {
        if (rawWord == null || rawWord.isEmpty() || validTokens == null) {
            return null;
        }
        if (isAllUpperAscii(rawWord) && rawWord.length() >= 1 && rawWord.length() <= 4) {
            StringBuilder acronym = new StringBuilder();
            for (int i = 0; i < rawWord.length(); i++) {
                String p = letterToArpabet(rawWord.charAt(i));
                if (p == null) {
                    acronym = null;
                    break;
                }
                if (acronym.length() > 0) {
                    acronym.append(' ');
                }
                acronym.append(p);
            }
            if (acronym != null && allTokensValid(acronym.toString(), validTokens)) {
                return acronym.toString();
            }
        }

        StringBuilder clean = new StringBuilder(rawWord.length());
        String lower = rawWord.toLowerCase(Locale.ROOT);
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c >= 'a' && c <= 'z') {
                clean.append(c);
            }
        }
        String w = clean.toString();
        if (w.isEmpty()) {
            return null;
        }
        if (w.length() == 1) {
            String single = letterToArpabet(w.charAt(0));
            return (single != null && allTokensValid(single, validTokens)) ? single : null;
        }

        List<String> phones = new ArrayList<>();
        int n = w.length();
        int i = 0;
        while (i < n) {
            if (i + 4 <= n && ("tion".equals(w.substring(i, i + 4)) || "sion".equals(w.substring(i, i + 4)))) {
                addPhones(phones, "SH AH0 N");
                i += 4;
                continue;
            }
            if (i + 3 <= n && "igh".equals(w.substring(i, i + 3))) {
                addPhones(phones, "AY1");
                i += 3;
                continue;
            }
            if (i + 3 <= n && "tch".equals(w.substring(i, i + 3))) {
                addPhones(phones, "CH");
                i += 3;
                continue;
            }
            if (i + 3 <= n && "dge".equals(w.substring(i, i + 3))) {
                addPhones(phones, "JH");
                i += 3;
                continue;
            }
            if (i == 0 && i + 2 <= n && ("kn".equals(w.substring(0, 2)) || "gn".equals(w.substring(0, 2)))) {
                addPhones(phones, "N");
                i += 2;
                continue;
            }
            if (i == 0 && i + 2 <= n && "wr".equals(w.substring(0, 2))) {
                addPhones(phones, "R");
                i += 2;
                continue;
            }
            if (i + 2 <= n) {
                String two = w.substring(i, i + 2);
                String mappedTwo = mapDigraph(two);
                if (mappedTwo != null) {
                    addPhones(phones, mappedTwo);
                    i += 2;
                    continue;
                }
            }

            char c = w.charAt(i);
            // Skip silent trailing 'e' when preceded by a consonant and there is already a vowel
            if (c == 'e' && i == n - 1 && n >= 3 && !isVowel(w.charAt(i - 1)) && hasVowelBefore(w, i - 1)) {
                i++;
                continue;
            }
            // Collapse doubled consonants
            if (!isVowel(c) && i + 1 < n && w.charAt(i + 1) == c) {
                i++;
            }

            String singlePhone = mapSingle(w, i, c);
            if (singlePhone != null) {
                addPhones(phones, singlePhone);
            }
            i++;
        }

        if (phones.isEmpty()) {
            return null;
        }
        String joined = joinList(phones);
        return allTokensValid(joined, validTokens) ? joined : null;
    }

    private static String mapDigraph(String two) {
        switch (two) {
            case "ch":
                return "CH";
            case "sh":
                return "SH";
            case "th":
                return "TH";
            case "ph":
                return "F";
            case "wh":
                return "W";
            case "ck":
                return "K";
            case "qu":
                return "K W";
            case "ng":
                return "NG";
            case "ee":
            case "ea":
            case "ie":
                return "IY1";
            case "oo":
                return "UW1";
            case "ai":
            case "ay":
            case "ei":
            case "ey":
                return "EY1";
            case "oi":
            case "oy":
                return "OY1";
            case "ou":
            case "ow":
                return "AW1";
            case "au":
            case "aw":
                return "AO1";
            case "ar":
                return "AA1 R";
            case "er":
            case "ir":
            case "ur":
                return "ER1";
            case "or":
                return "AO1 R";
            default:
                return null;
        }
    }

    private static String mapSingle(String w, int idx, char c) {
        switch (c) {
            case 'a':
                return "AE1";
            case 'e':
                return "EH1";
            case 'i':
                return "IH1";
            case 'o':
                return "AA1";
            case 'u':
                return "AH1";
            case 'b':
                return "B";
            case 'c': {
                if (idx + 1 < w.length()) {
                    char next = w.charAt(idx + 1);
                    if (next == 'e' || next == 'i' || next == 'y') {
                        return "S";
                    }
                }
                return "K";
            }
            case 'd':
                return "D";
            case 'f':
                return "F";
            case 'g':
                return "G";
            case 'h':
                return "HH";
            case 'j':
                return "JH";
            case 'k':
                return "K";
            case 'l':
                return "L";
            case 'm':
                return "M";
            case 'n':
                return "N";
            case 'p':
                return "P";
            case 'q':
                return "K";
            case 'r':
                return "R";
            case 's':
                return "S";
            case 't':
                return "T";
            case 'v':
                return "V";
            case 'w':
                return "W";
            case 'x':
                return "K S";
            case 'y':
                if (idx == 0) {
                    return "Y";
                }
                if (idx == w.length() - 1) {
                    return "IY0";
                }
                return "IH1";
            case 'z':
                return "Z";
            default:
                return null;
        }
    }

    private static boolean isVowel(char c) {
        return c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u' || c == 'y';
    }

    private static boolean hasVowelBefore(String w, int endExclusive) {
        for (int j = 0; j < endExclusive; j++) {
            if (isVowel(w.charAt(j))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAllUpperAscii(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 'A' || c > 'Z') {
                return false;
            }
        }
        return true;
    }

    private static void addPhones(List<String> out, String spaceSeparated) {
        String[] parts = spaceSeparated.split(" ");
        for (String p : parts) {
            if (!p.isEmpty()) {
                out.add(p);
            }
        }
    }

    private static String joinList(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(s);
        }
        return sb.toString();
    }

    private static boolean allTokensValid(String str, Set<String> validTokens) {
        String[] parts = str.split("\\s+");
        if (parts.length == 0) {
            return false;
        }
        for (String p : parts) {
            if (!validTokens.contains(p)) {
                return false;
            }
        }
        return true;
    }
}
