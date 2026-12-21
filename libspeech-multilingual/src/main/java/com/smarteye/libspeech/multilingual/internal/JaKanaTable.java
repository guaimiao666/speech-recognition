package com.smarteye.libspeech.multilingual.internal;

import android.content.res.AssetManager;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 离线日语常用汉字/熟语 -> 平假名读音表（解析 JAKN v1 二进制字典）。
 * 用于解决离线 ASR 在日语短句下输出同音/近音汉字或混写（如“六ろ開始”“六画開始” -> “録画開始”）导致的拒识。
 */
final class JaKanaTable {

    static final String DEFAULT_ASSET_PATH = "speech_models_multilingual/keywords/ja_kanji_kana.bin";

    private static final class PhraseEntry {
        final String key;
        final String kana;

        PhraseEntry(String key, String kana) {
            this.key = key;
            this.kana = kana;
        }
    }

    static final class KanaSequence {
        final String plainKana;
        final String fuzzyKana;

        KanaSequence(String plainKana, String fuzzyKana) {
            this.plainKana = plainKana;
            this.fuzzyKana = fuzzyKana;
        }
    }

    private final Map<Character, PhraseEntry[]> phrasesByFirstChar;
    private final String[] readingPool;
    private final int[] charCodePoints;
    private final short[] charReadingIndices;

    private JaKanaTable(
            Map<Character, PhraseEntry[]> phrasesByFirstChar,
            String[] readingPool,
            int[] charCodePoints,
            short[] charReadingIndices) {
        this.phrasesByFirstChar = phrasesByFirstChar;
        this.readingPool = readingPool;
        this.charCodePoints = charCodePoints;
        this.charReadingIndices = charReadingIndices;
    }

    static JaKanaTable loadFromAssets(AssetManager assetManager, String assetPath) throws IOException {
        if (assetManager == null || assetPath == null || assetPath.trim().isEmpty()) {
            throw new IllegalArgumentException("AssetManager and assetPath must not be empty");
        }
        try (InputStream is = assetManager.open(assetPath)) {
            return loadFromStream(is);
        }
    }

    static JaKanaTable loadFromStream(InputStream is) throws IOException {
        if (is == null) {
            throw new IllegalArgumentException("InputStream must not be null");
        }
        try (DataInputStream dis = new DataInputStream(is)) {
            byte[] magic = new byte[4];
            dis.readFully(magic);
            if (magic[0] != 'J' || magic[1] != 'A' || magic[2] != 'K' || magic[3] != 'N') {
                throw new IOException("Invalid ja_kanji_kana.bin header");
            }
            int version = dis.readShort();
            if (version != 1) {
                throw new IOException("Unsupported ja_kanji_kana.bin version: " + version);
            }

            int phraseCount = dis.readUnsignedShort();
            Map<Character, List<PhraseEntry>> buckets = new HashMap<>();
            for (int i = 0; i < phraseCount; i++) {
                String key = dis.readUTF();
                String kana = dis.readUTF();
                if (!key.isEmpty()) {
                    char first = key.charAt(0);
                    List<PhraseEntry> list = buckets.get(first);
                    if (list == null) {
                        list = new ArrayList<>();
                        buckets.put(first, list);
                    }
                    list.add(new PhraseEntry(key, kana));
                }
            }
            Map<Character, PhraseEntry[]> phrasesByFirstChar = new HashMap<>(buckets.size() * 2);
            for (Map.Entry<Character, List<PhraseEntry>> entry : buckets.entrySet()) {
                List<PhraseEntry> list = entry.getValue();
                // 按键长度降序，确保最长词组优先匹配
                list.sort((a, b) -> Integer.compare(b.key.length(), a.key.length()));
                phrasesByFirstChar.put(entry.getKey(), list.toArray(new PhraseEntry[0]));
            }

            int readingCount = dis.readUnsignedShort();
            String[] readingPool = new String[readingCount];
            for (int i = 0; i < readingCount; i++) {
                readingPool[i] = dis.readUTF();
            }

            int charCount = dis.readUnsignedShort();
            int[] charCodePoints = new int[charCount];
            short[] charReadingIndices = new short[charCount];
            for (int i = 0; i < charCount; i++) {
                charCodePoints[i] = dis.readInt();
                charReadingIndices[i] = dis.readShort();
            }

            return new JaKanaTable(phrasesByFirstChar, readingPool, charCodePoints, charReadingIndices);
        }
    }

    KanaSequence convert(String normalizedCompact) {
        if (normalizedCompact == null || normalizedCompact.isEmpty()) {
            return null;
        }
        StringBuilder plainSb = new StringBuilder(normalizedCompact.length() * 2);
        boolean hasKana = false;

        int n = normalizedCompact.length();
        for (int i = 0; i < n; ) {
            char ch = normalizedCompact.charAt(i);
            PhraseEntry matched = matchLongestPhrase(normalizedCompact, i, ch);
            if (matched != null) {
                appendPlainNormalized(plainSb, matched.kana);
                if (!matched.kana.isEmpty()) {
                    hasKana = true;
                }
                i += matched.key.length();
                continue;
            }

            int cp = normalizedCompact.codePointAt(i);
            i += Character.charCount(cp);

            int idx = lookupReadingIndex(cp);
            if (idx >= 0) {
                String reading = readingPool[idx];
                appendPlainNormalized(plainSb, reading);
                if (!reading.isEmpty()) {
                    hasKana = true;
                }
            } else if (isHiraganaOrProlonged(cp)) {
                plainSb.append(normalizePlainKanaChar((char) cp));
                hasKana = true;
            } else {
                // 保留未映射字符（如拉丁字母、纯中文特有字），避免 auto 模式下因丢字造成误高分
                plainSb.appendCodePoint(cp);
            }
        }

        if (!hasKana) {
            return null;
        }
        String plain = plainSb.toString();
        String fuzzy = toFuzzyKana(plain);
        return new KanaSequence(plain, fuzzy);
    }

    private PhraseEntry matchLongestPhrase(String text, int offset, char firstChar) {
        PhraseEntry[] entries = phrasesByFirstChar.get(firstChar);
        if (entries == null) {
            return null;
        }
        for (PhraseEntry entry : entries) {
            if (text.startsWith(entry.key, offset)) {
                return entry;
            }
        }
        return null;
    }

    private int lookupReadingIndex(int codePoint) {
        int pos = Arrays.binarySearch(charCodePoints, codePoint);
        if (pos >= 0) {
            return charReadingIndices[pos] & 0xFFFF;
        }
        return -1;
    }

    private static void appendPlainNormalized(StringBuilder sb, String s) {
        for (int i = 0; i < s.length(); i++) {
            sb.append(normalizePlainKanaChar(s.charAt(i)));
        }
    }

    private static char normalizePlainKanaChar(char c) {
        switch (c) {
            case 'ぢ':
                return 'じ';
            case 'づ':
                return 'ず';
            case 'を':
                return 'お';
            default:
                return c;
        }
    }

    private static String toFuzzyKana(String plain) {
        if (plain == null || plain.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(plain.length());
        for (int i = 0; i < plain.length(); i++) {
            char c = plain.charAt(i);
            if (c == 'ー' || c == 'っ') {
                continue;
            }
            sb.append(foldFuzzyKanaChar(c));
        }
        // 覆盖 こんにちは <-> こんにちわ、こんばんは <-> こんばんわ
        int len = sb.length();
        if (len >= 4 && sb.charAt(len - 1) == 'は') {
            sb.setCharAt(len - 1, 'わ');
        }
        return sb.toString();
    }

    private static char foldFuzzyKanaChar(char c) {
        switch (c) {
            case 'ぁ':
                return 'あ';
            case 'ぃ':
                return 'い';
            case 'ぅ':
                return 'う';
            case 'ぇ':
                return 'え';
            case 'ぉ':
                return 'お';
            case 'ゃ':
                return 'や';
            case 'ゅ':
                return 'ゆ';
            case 'ょ':
                return 'よ';
            case 'が':
                return 'か';
            case 'ぎ':
                return 'き';
            case 'ぐ':
                return 'く';
            case 'げ':
                return 'け';
            case 'ご':
                return 'こ';
            case 'ざ':
                return 'さ';
            case 'じ':
                return 'し';
            case 'ず':
                return 'す';
            case 'ぜ':
                return 'せ';
            case 'ぞ':
                return 'そ';
            case 'だ':
                return 'た';
            case 'で':
                return 'て';
            case 'ど':
                return 'と';
            case 'ば':
            case 'ぱ':
                return 'は';
            case 'び':
            case 'ぴ':
                return 'ひ';
            case 'ぶ':
            case 'ぷ':
                return 'ふ';
            case 'べ':
            case 'ぺ':
                return 'へ';
            case 'ぼ':
            case 'ぽ':
                return 'ほ';
            default:
                return c;
        }
    }

    private static boolean isHiraganaOrProlonged(int cp) {
        return (cp >= 0x3041 && cp <= 0x3096) || cp == 0x30FC;
    }
}
