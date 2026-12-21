package com.smarteye.libspeech.multilingual.internal;

import android.content.res.AssetManager;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 离线中文单字拼音表（解析 ZHPP v1 二进制字典，支持简/繁体 CJK 字符 O(1) 转无调拼音与模糊音）。
 * 用于解决离线 ASR 在中文短句下输出同音字/近音字（如“開始路向”“你好著手”）导致的命令词/唤醒词拒识。
 */
final class ZhPinyinTable {

    static final String DEFAULT_ASSET_PATH = "speech_models_multilingual/keywords/zh_char_ppinyin.bin";

    static final class PinyinSequence {
        final String plainSpaced;
        final String plainCompact;
        final String[] plainSyllables;
        final String fuzzySpaced;
        final String fuzzyCompact;
        final String[] fuzzySyllables;
        final int cjkCount;

        PinyinSequence(
                String plainSpaced,
                String plainCompact,
                String[] plainSyllables,
                String fuzzySpaced,
                String fuzzyCompact,
                String[] fuzzySyllables,
                int cjkCount) {
            this.plainSpaced = plainSpaced;
            this.plainCompact = plainCompact;
            this.plainSyllables = plainSyllables;
            this.fuzzySpaced = fuzzySpaced;
            this.fuzzyCompact = fuzzyCompact;
            this.fuzzySyllables = fuzzySyllables;
            this.cjkCount = cjkCount;
        }
    }

    private final String[] plainSyllables;
    private final String[] fuzzySyllables;
    private final int rangeStart;
    private final short[] bmpIndices;
    private final int[] extraCodePoints;
    private final short[] extraIndices;

    private ZhPinyinTable(
            String[] plainSyllables,
            String[] fuzzySyllables,
            int rangeStart,
            short[] bmpIndices,
            int[] extraCodePoints,
            short[] extraIndices) {
        this.plainSyllables = plainSyllables;
        this.fuzzySyllables = fuzzySyllables;
        this.rangeStart = rangeStart;
        this.bmpIndices = bmpIndices;
        this.extraCodePoints = extraCodePoints;
        this.extraIndices = extraIndices;
    }

    static ZhPinyinTable loadFromAssets(AssetManager assetManager, String assetPath) throws IOException {
        if (assetManager == null || assetPath == null || assetPath.trim().isEmpty()) {
            throw new IllegalArgumentException("AssetManager and assetPath must not be empty");
        }
        try (InputStream is = assetManager.open(assetPath)) {
            return loadFromStream(is);
        }
    }

    static ZhPinyinTable loadFromStream(InputStream is) throws IOException {
        if (is == null) {
            throw new IllegalArgumentException("InputStream must not be null");
        }
        try (DataInputStream dis = new DataInputStream(is)) {
            byte[] magic = new byte[4];
            dis.readFully(magic);
            if (magic[0] != 'Z' || magic[1] != 'H' || magic[2] != 'P' || magic[3] != 'P') {
                throw new IOException("Invalid zh_char_ppinyin.bin header");
            }
            int version = dis.readShort();
            if (version != 1) {
                throw new IOException("Unsupported zh_char_ppinyin.bin version: " + version);
            }
            int syllableCount = dis.readUnsignedShort();
            String[] plain = new String[syllableCount];
            String[] fuzzy = new String[syllableCount];
            for (int i = 0; i < syllableCount; i++) {
                String p = toPlainSyllable(dis.readUTF());
                plain[i] = p;
                fuzzy[i] = toFuzzySyllable(p);
            }
            int rangeStart = dis.readInt();
            int rangeCount = dis.readInt();
            short[] bmpIndices = new short[rangeCount];
            for (int i = 0; i < rangeCount; i++) {
                bmpIndices[i] = dis.readShort();
            }
            int extraCount = dis.readUnsignedShort();
            int[] extraCps = new int[extraCount];
            short[] extraIdx = new short[extraCount];
            for (int i = 0; i < extraCount; i++) {
                extraCps[i] = dis.readInt();
                extraIdx[i] = dis.readShort();
            }
            return new ZhPinyinTable(plain, fuzzy, rangeStart, bmpIndices, extraCps, extraIdx);
        }
    }

    private int lookupIndex(int codePoint) {
        int offset = codePoint - rangeStart;
        if (offset >= 0 && offset < bmpIndices.length) {
            return (bmpIndices[offset] & 0xFFFF) - 1;
        }
        int pos = Arrays.binarySearch(extraCodePoints, codePoint);
        if (pos >= 0) {
            return (extraIndices[pos] & 0xFFFF) - 1;
        }
        return -1;
    }

    PinyinSequence convert(String normalizedText) {
        if (normalizedText == null || normalizedText.isEmpty()) {
            return null;
        }
        List<String> plainList = new ArrayList<>();
        List<String> fuzzyList = new ArrayList<>();
        StringBuilder plainSpaced = new StringBuilder();
        StringBuilder plainCompact = new StringBuilder();
        StringBuilder fuzzySpaced = new StringBuilder();
        StringBuilder fuzzyCompact = new StringBuilder();
        int cjkCount = 0;

        int n = normalizedText.length();
        for (int i = 0; i < n; ) {
            int cp = normalizedText.codePointAt(i);
            i += Character.charCount(cp);

            int idx = lookupIndex(cp);
            if (idx >= 0) {
                String p = plainSyllables[idx];
                String f = fuzzySyllables[idx];
                if (!p.isEmpty()) {
                    if (plainSpaced.length() > 0) {
                        plainSpaced.append(' ');
                        fuzzySpaced.append(' ');
                    }
                    plainSpaced.append(p);
                    plainCompact.append(p);
                    fuzzySpaced.append(f);
                    fuzzyCompact.append(f);
                    plainList.add(p);
                    fuzzyList.add(f);
                    cjkCount++;
                }
            }
        }
        if (cjkCount == 0) {
            return null;
        }
        return new PinyinSequence(
                plainSpaced.toString(),
                plainCompact.toString(),
                plainList.toArray(new String[0]),
                fuzzySpaced.toString(),
                fuzzyCompact.toString(),
                fuzzyList.toArray(new String[0]),
                cjkCount);
    }

    static String toPlainSyllable(String ppinyin) {
        if (ppinyin == null || ppinyin.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(ppinyin.length());
        for (int i = 0; i < ppinyin.length(); i++) {
            char c = ppinyin.charAt(i);
            if (c == ' ' || c == '\t') {
                continue;
            }
            sb.append(stripTone(c));
        }
        return sb.toString();
    }

    static String toFuzzySyllable(String plain) {
        if (plain == null || plain.isEmpty()) {
            return "";
        }
        String s = plain;
        // 常见声母模糊音折叠：zh/ch/sh -> z/c/s, r -> l
        if (s.startsWith("zh")) {
            s = "z" + s.substring(2);
        } else if (s.startsWith("ch")) {
            s = "c" + s.substring(2);
        } else if (s.startsWith("sh")) {
            s = "s" + s.substring(2);
        } else if (s.startsWith("r") && s.length() > 1) {
            s = "l" + s.substring(1);
        }
        // 常见前后鼻音韵母折叠：ing/eng/ang -> in/en/an
        if (s.endsWith("ing") && s.length() > 3) {
            s = s.substring(0, s.length() - 1);
        } else if (s.endsWith("eng") && s.length() > 3) {
            s = s.substring(0, s.length() - 1);
        } else if (s.endsWith("ang") && s.length() > 3) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static char stripTone(char c) {
        switch (c) {
            case 'ā':
            case 'á':
            case 'ǎ':
            case 'à':
                return 'a';
            case 'ē':
            case 'é':
            case 'ě':
            case 'è':
            case 'ê':
            case 'ế':
            case 'ề':
                return 'e';
            case 'ī':
            case 'í':
            case 'ǐ':
            case 'ì':
                return 'i';
            case 'ō':
            case 'ó':
            case 'ǒ':
            case 'ò':
                return 'o';
            case 'ū':
            case 'ú':
            case 'ǔ':
            case 'ù':
                return 'u';
            case 'ǖ':
            case 'ǘ':
            case 'ǚ':
            case 'ǜ':
            case 'ü':
                return 'v';
            case 'ń':
            case 'ň':
            case 'ǹ':
                return 'n';
            case 'ḿ':
                return 'm';
            default:
                return Character.toLowerCase(c);
        }
    }
}
