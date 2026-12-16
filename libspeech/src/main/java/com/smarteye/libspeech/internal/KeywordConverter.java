package com.smarteye.libspeech.internal;

import android.content.res.AssetManager;

import com.smarteye.libspeech.ModelSource;
import com.smarteye.libspeech.SpeechConfig;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 离线关键词自动转写器：将中文、英文、中英混合与数字拼音自动转换为 KWS tokens.txt 音素序列。
 * 保持向后兼容：若整行已是合法音素序列则原样透传。
 */
final class KeywordConverter {

    private static final String ASSET_KWS_PREFIX = "speech_models/kws/";
    private static final String FILE_TOKENS = "tokens.txt";
    private static final String FILE_ZH_CHAR_BIN = "zh_char_ppinyin.bin";
    private static final String FILE_ZH_PHRASE = "zh_phrase_ppinyin.txt";
    private static final String FILE_EN_CMUDICT = "en_cmudict.txt";

    private static final Pattern SCORE_TOKEN_PATTERN = Pattern.compile("^:[0-9]+(\\.[0-9]+)?$");
    private static final Pattern THRESHOLD_TOKEN_PATTERN = Pattern.compile("^#[0-9]+(\\.[0-9]+)?$");
    private static final int MAX_PHRASE_LEN = 4;

    interface AssetOpener {
        InputStream open(String fileName) throws IOException;
    }

    private final AssetOpener assetOpener;
    private final Set<String> validTokens;
    private volatile ZhCharTable zhCharTable;

    KeywordConverter(AssetOpener assetOpener) throws IOException {
        if (assetOpener == null) {
            throw new IllegalArgumentException("assetOpener cannot be null");
        }
        this.assetOpener = assetOpener;
        this.validTokens = loadValidTokens(assetOpener);
    }

    static KeywordConverter fromAssets(final AssetManager assetManager) throws IOException {
        if (assetManager == null) {
            throw new IllegalArgumentException("AssetManager cannot be null");
        }
        return new KeywordConverter(fileName -> assetManager.open(ASSET_KWS_PREFIX + fileName));
    }

    static KeywordConverter forConfig(final AssetManager assetManager, final SpeechConfig config) throws IOException {
        if (assetManager == null || config == null) {
            throw new IllegalArgumentException("AssetManager and SpeechConfig cannot be null");
        }
        if (config.getModelSource() == ModelSource.ASSETS) {
            return fromAssets(assetManager);
        }
        final String customTokensPath = config.getKwsTokensPath();
        return new KeywordConverter(fileName -> {
            if (FILE_TOKENS.equals(fileName) && customTokensPath != null && !customTokensPath.trim().isEmpty()) {
                return new FileInputStream(customTokensPath);
            }
            return assetManager.open(ASSET_KWS_PREFIX + fileName);
        });
    }

    static KeywordConverter fromDirectory(final File kwsDir) throws IOException {
        if (kwsDir == null || !kwsDir.isDirectory()) {
            throw new IllegalArgumentException("Invalid KWS directory: " + kwsDir);
        }
        return new KeywordConverter(fileName -> new FileInputStream(new File(kwsDir, fileName)));
    }

    Set<String> getValidTokens() {
        return validTokens;
    }

    /**
     * 将用户输入的规则（支持多行或 / 分隔的中文、英文、数字拼音或原始音素）统一转写为合法 KWS 规则。
     * 遇到空行与 # 注释行自动忽略；任一非空规则无法转换时抛出 IllegalArgumentException。
     */
    synchronized String convertKeywords(String rawKeywords) throws IOException {
        if (rawKeywords == null || rawKeywords.trim().isEmpty()) {
            return "";
        }
        String[] rawLines = rawKeywords.split("[\\r\\n/]+");
        List<ParsedLine> parsedLines = new ArrayList<>();
        Set<String> zhPhraseCandidates = new HashSet<>();
        Set<String> enWordCandidates = new HashSet<>();

        for (String rawLine : rawLines) {
            String trimmed = rawLine.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            ParsedLine parsed = parseRuleLine(trimmed);
            if (parsed.phrasePart.isEmpty()) {
                throw new IllegalArgumentException("Keyword phrase is empty: " + trimmed);
            }
            parsedLines.add(parsed);
            if (!parsed.alreadyValidTokens) {
                for (Segment seg : parsed.segments) {
                    if (seg.type == SegmentType.CJK) {
                        collectCjkSubstrings(seg.text, zhPhraseCandidates);
                    } else if (seg.type == SegmentType.WORD && !isInlineArpabet(seg, parsed.segments)) {
                        collectEnglishCandidates(seg.text, enWordCandidates);
                    }
                }
            }
        }

        if (parsedLines.isEmpty()) {
            return "";
        }

        Map<String, String> zhPhrases = zhPhraseCandidates.isEmpty()
                ? Collections.emptyMap()
                : lookupSortedTsv(FILE_ZH_PHRASE, zhPhraseCandidates);
        Map<String, String> enWords = enWordCandidates.isEmpty()
                ? Collections.emptyMap()
                : lookupSortedTsv(FILE_EN_CMUDICT, enWordCandidates);

        // 对未命中的英文词尝试两词复合拆分查询（如 smarteye -> smart + eye）
        Set<String> compoundCandidates = new HashSet<>();
        for (ParsedLine parsed : parsedLines) {
            if (parsed.alreadyValidTokens) {
                continue;
            }
            for (Segment seg : parsed.segments) {
                if (seg.type == SegmentType.WORD && !isInlineArpabet(seg, parsed.segments)) {
                    String lower = seg.text.toLowerCase(Locale.ROOT);
                    if (!enWords.containsKey(lower) && !lower.contains("-") && !lower.contains("'")
                            && lower.length() >= 4) {
                        for (int split = 2; split <= lower.length() - 2; split++) {
                            compoundCandidates.add(lower.substring(0, split));
                            compoundCandidates.add(lower.substring(split));
                        }
                    }
                }
            }
        }
        if (!compoundCandidates.isEmpty()) {
            compoundCandidates.removeAll(enWords.keySet());
            if (!compoundCandidates.isEmpty()) {
                enWords.putAll(lookupSortedTsv(FILE_EN_CMUDICT, compoundCandidates));
            }
        }

        StringBuilder out = new StringBuilder();
        for (ParsedLine parsed : parsedLines) {
            String convertedLine = convertSingleLine(parsed, zhPhrases, enWords);
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(convertedLine);
        }
        return out.toString();
    }

    private String convertSingleLine(
            ParsedLine parsed,
            Map<String, String> zhPhrases,
            Map<String, String> enWords) throws IOException {
        String phoneSequence;
        if (parsed.alreadyValidTokens) {
            phoneSequence = parsed.phrasePart;
        } else {
            if (parsed.segments.isEmpty()) {
                throw new IllegalArgumentException("No convertible tokens in: " + parsed.originalLine);
            }
            boolean lineHasCjk = false;
            for (Segment seg : parsed.segments) {
                if (seg.type == SegmentType.CJK) {
                    lineHasCjk = true;
                    break;
                }
            }

            List<String> emitted = new ArrayList<>();
            for (int i = 0; i < parsed.segments.size(); i++) {
                Segment seg = parsed.segments.get(i);
                String segPhones = convertSegment(seg, i, parsed.segments, lineHasCjk, zhPhrases, enWords);
                if (segPhones == null || segPhones.isEmpty()) {
                    throw new IllegalArgumentException(
                            "Failed to convert '" + seg.text + "' in: " + parsed.originalLine);
                }
                for (String tok : segPhones.split("\\s+")) {
                    if (!tok.isEmpty()) {
                        if (!validTokens.contains(tok)) {
                            throw new IllegalArgumentException("Invalid token '" + tok + "' from: " + seg.text);
                        }
                        emitted.add(tok);
                    }
                }
            }
            if (emitted.isEmpty()) {
                throw new IllegalArgumentException("Converted rule is empty: " + parsed.originalLine);
            }
            phoneSequence = joinTokens(emitted);
        }

        StringBuilder line = new StringBuilder(phoneSequence);
        if (parsed.boostingScore != null) {
            line.append(' ').append(parsed.boostingScore);
        }
        if (parsed.threshold != null) {
            line.append(' ').append(parsed.threshold);
        }
        if (parsed.displayTag != null) {
            line.append(' ').append(parsed.displayTag);
        } else if (!parsed.alreadyValidTokens) {
            String autoTag = buildAutoTag(parsed.phrasePart);
            if (!autoTag.isEmpty()) {
                line.append(" @").append(autoTag);
            }
        }
        return line.toString();
    }

    private String convertSegment(
            Segment seg,
            int idx,
            List<Segment> all,
            boolean lineHasCjk,
            Map<String, String> zhPhrases,
            Map<String, String> enWords) throws IOException {
        switch (seg.type) {
            case CJK:
                return convertCjkRun(seg.text, zhPhrases);
            case PINYIN:
                return PinyinNormalizer.toPpinyin(seg.text, validTokens);
            case DIGIT: {
                boolean useMandarin = lineHasCjk && !isAdjacentToAsciiWord(idx, all);
                StringBuilder sb = new StringBuilder();
                for (int j = 0; j < seg.text.length(); j++) {
                    char d = seg.text.charAt(j);
                    String dp = useMandarin
                            ? EnglishG2pFallback.digitToMandarinPpinyin(d)
                            : EnglishG2pFallback.digitToEnglishArpabet(d);
                    if (dp == null) {
                        return null;
                    }
                    if (sb.length() > 0) {
                        sb.append(' ');
                    }
                    sb.append(dp);
                }
                return sb.toString();
            }
            case WORD:
                if (isInlineRawPhoneme(seg, idx, all)) {
                    return seg.text;
                }
                return convertEnglishWord(seg.text, enWords);
            default:
                return null;
        }
    }

    private String convertCjkRun(String cjk, Map<String, String> zhPhrases) throws IOException {
        ZhCharTable charTable = getOrLoadZhCharTable();
        StringBuilder sb = new StringBuilder();
        int[] cps = toCodePoints(cjk);
        int i = 0;
        while (i < cps.length) {
            String matched = null;
            int matchedLen = 0;
            int maxTry = Math.min(MAX_PHRASE_LEN, cps.length - i);
            for (int len = maxTry; len >= 2; len--) {
                String sub = new String(cps, i, len);
                String p = zhPhrases.get(sub);
                if (p != null) {
                    matched = p;
                    matchedLen = len;
                    break;
                }
            }
            if (matched != null) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(matched);
                i += matchedLen;
            } else {
                String charPhones = charTable.get(cps[i]);
                if (charPhones == null) {
                    return null;
                }
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(charPhones);
                i++;
            }
        }
        return sb.toString();
    }

    private String convertEnglishWord(String word, Map<String, String> enWords) {
        String lower = word.toLowerCase(Locale.ROOT);
        String direct = enWords.get(lower);
        if (direct != null) {
            return direct;
        }
        if (lower.contains("-")) {
            String[] parts = lower.split("-+");
            StringBuilder sb = new StringBuilder();
            for (String part : parts) {
                if (part.isEmpty()) {
                    continue;
                }
                String p = convertEnglishWord(part, enWords);
                if (p == null) {
                    return null;
                }
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(p);
            }
            return sb.length() > 0 ? sb.toString() : null;
        }
        if (lower.length() >= 4 && !lower.contains("'")) {
            int bestSplit = -1;
            int bestScore = Integer.MIN_VALUE;
            for (int split = 2; split <= lower.length() - 2; split++) {
                String left = lower.substring(0, split);
                String right = lower.substring(split);
                if (enWords.containsKey(left) && enWords.containsKey(right)) {
                    int score = Math.min(left.length(), right.length()) * 10 - Math.abs(left.length() - right.length());
                    if (score > bestScore) {
                        bestScore = score;
                        bestSplit = split;
                    }
                }
            }
            if (bestSplit > 0) {
                return enWords.get(lower.substring(0, bestSplit)) + " " + enWords.get(lower.substring(bestSplit));
            }
        }
        return EnglishG2pFallback.wordToArpabet(word, validTokens);
    }

    private ParsedLine parseRuleLine(String line) {
        String[] tokens = line.split("\\s+");
        String boostingScore = null;
        String threshold = null;
        String displayTag = null;
        int end = tokens.length;

        while (end > 0) {
            String tok = tokens[end - 1];
            if (displayTag == null && tok.startsWith("@") && tok.length() > 1) {
                displayTag = tok;
                end--;
            } else if (threshold == null && THRESHOLD_TOKEN_PATTERN.matcher(tok).matches()) {
                threshold = tok;
                end--;
            } else if (boostingScore == null && SCORE_TOKEN_PATTERN.matcher(tok).matches()) {
                boostingScore = tok;
                end--;
            } else {
                break;
            }
        }

        StringBuilder phraseSb = new StringBuilder();
        boolean allValid = end > 0;
        for (int i = 0; i < end; i++) {
            if (i > 0) {
                phraseSb.append(' ');
            }
            phraseSb.append(tokens[i]);
            if (!validTokens.contains(tokens[i])) {
                allValid = false;
            }
        }
        String phrasePart = phraseSb.toString();
        List<Segment> segments = allValid ? Collections.emptyList() : tokenizePhrase(phrasePart);
        return new ParsedLine(line, phrasePart, boostingScore, threshold, displayTag, allValid, segments);
    }

    private List<Segment> tokenizePhrase(String phrasePart) {
        List<Segment> segments = new ArrayList<>();
        int n = phrasePart.length();
        int i = 0;
        while (i < n) {
            int cp = phrasePart.codePointAt(i);
            int charLen = Character.charCount(cp);

            if (Character.isWhitespace(cp) || isIgnoredPunctuation(cp)) {
                i += charLen;
                continue;
            }
            if (isCjkCodePoint(cp)) {
                int start = i;
                i += charLen;
                while (i < n) {
                    int nextCp = phrasePart.codePointAt(i);
                    if (!isCjkCodePoint(nextCp)) {
                        break;
                    }
                    i += Character.charCount(nextCp);
                }
                segments.add(new Segment(SegmentType.CJK, phrasePart.substring(start, i), true));
                continue;
            }
            if (cp >= '0' && cp <= '9') {
                int start = i;
                i += charLen;
                while (i < n) {
                    char nextCh = phrasePart.charAt(i);
                    if (nextCh < '0' || nextCh > '9') {
                        break;
                    }
                    i++;
                }
                boolean attachedToPrev = start > 0 && !Character.isWhitespace(phrasePart.charAt(start - 1));
                segments.add(new Segment(SegmentType.DIGIT, phrasePart.substring(start, i), !attachedToPrev));
                continue;
            }
            if (isWordOrPinyinChar(cp)) {
                int start = i;
                i += charLen;
                while (i < n) {
                    int nextCp = phrasePart.codePointAt(i);
                    if (!isWordOrPinyinChar(nextCp)) {
                        break;
                    }
                    i += Character.charCount(nextCp);
                }
                String word = phrasePart.substring(start, i);
                boolean separatedBefore = start == 0 || Character.isWhitespace(phrasePart.charAt(start - 1));
                // Check if followed by a single tone digit (e.g. chong2, qing4, lu:4)
                if (i < n && phrasePart.charAt(i) >= '1' && phrasePart.charAt(i) <= '5') {
                    boolean followedByBoundary = (i + 1 == n)
                            || Character.isWhitespace(phrasePart.charAt(i + 1))
                            || isIgnoredPunctuation(phrasePart.codePointAt(i + 1));
                    String candidatePinyin = word + phrasePart.charAt(i);
                    if (followedByBoundary && PinyinNormalizer.looksLikeNumberedPinyin(candidatePinyin, validTokens)) {
                        segments.add(new Segment(SegmentType.PINYIN, candidatePinyin, separatedBefore));
                        i++;
                        continue;
                    }
                }
                if (PinyinNormalizer.containsToneMark(word)
                        && PinyinNormalizer.toPpinyin(word, validTokens) != null) {
                    segments.add(new Segment(SegmentType.PINYIN, word, separatedBefore));
                } else {
                    segments.add(new Segment(SegmentType.WORD, word, separatedBefore));
                }
                continue;
            }
            // Skip unknown punctuation/symbols
            i += charLen;
        }
        return segments;
    }

    private boolean isInlineRawPhoneme(Segment seg, int idx, List<Segment> all) {
        if (isInlineArpabet(seg, all)) {
            return true;
        }
        if (seg.type != SegmentType.WORD || !validTokens.contains(seg.text)) {
            return false;
        }
        if (isPinyinInitial(seg.text) && idx + 1 < all.size()) {
            Segment next = all.get(idx + 1);
            if (next.separatedBefore && (next.type == SegmentType.PINYIN
                    || (next.type == SegmentType.WORD && PinyinNormalizer.containsToneMark(next.text)))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPinyinInitial(String tok) {
        switch (tok) {
            case "b":
            case "p":
            case "m":
            case "f":
            case "d":
            case "t":
            case "n":
            case "l":
            case "g":
            case "k":
            case "h":
            case "j":
            case "q":
            case "x":
            case "zh":
            case "ch":
            case "sh":
            case "r":
            case "z":
            case "c":
            case "s":
            case "y":
            case "w":
                return true;
            default:
                return false;
        }
    }

    private boolean isInlineArpabet(Segment seg, List<Segment> all) {
        if (seg.type != SegmentType.WORD || !validTokens.contains(seg.text)) {
            return false;
        }
        // Tokens with stress digit (AE1, ER0, etc.) are unambiguously ARPAbet
        for (int i = 0; i < seg.text.length(); i++) {
            char c = seg.text.charAt(i);
            if (c >= '0' && c <= '2') {
                return true;
            }
        }
        // All-uppercase 1-2 char consonant phone adjacent to another ARPAbet phone token (e.g. "HH EY1")
        if (isAllUpperAscii(seg.text)) {
            int idx = all.indexOf(seg);
            if (idx > 0 && isUnambiguousArpabet(all.get(idx - 1))) {
                return true;
            }
            if (idx >= 0 && idx + 1 < all.size() && isUnambiguousArpabet(all.get(idx + 1))) {
                return true;
            }
        }
        return false;
    }

    private boolean isUnambiguousArpabet(Segment seg) {
        if (seg.type != SegmentType.WORD || !validTokens.contains(seg.text)) {
            return false;
        }
        for (int i = 0; i < seg.text.length(); i++) {
            char c = seg.text.charAt(i);
            if (c >= '0' && c <= '2') {
                return true;
            }
        }
        return false;
    }

    private static boolean isAdjacentToAsciiWord(int idx, List<Segment> all) {
        if (idx > 0 && all.get(idx - 1).type == SegmentType.WORD && !all.get(idx).separatedBefore) {
            return true;
        }
        if (idx + 1 < all.size() && all.get(idx + 1).type == SegmentType.WORD && !all.get(idx + 1).separatedBefore) {
            return true;
        }
        return false;
    }

    private static void collectCjkSubstrings(String cjk, Set<String> out) {
        int[] cps = toCodePoints(cjk);
        for (int i = 0; i < cps.length; i++) {
            int maxLen = Math.min(MAX_PHRASE_LEN, cps.length - i);
            for (int len = 2; len <= maxLen; len++) {
                out.add(new String(cps, i, len));
            }
        }
    }

    private static void collectEnglishCandidates(String word, Set<String> out) {
        String lower = word.toLowerCase(Locale.ROOT);
        out.add(lower);
        if (lower.contains("-")) {
            for (String part : lower.split("-+")) {
                if (!part.isEmpty()) {
                    out.add(part);
                }
            }
        }
    }

    private Map<String, String> lookupSortedTsv(String fileName, Set<String> candidates) throws IOException {
        if (candidates.isEmpty()) {
            return Collections.emptyMap();
        }
        String maxKey = null;
        for (String c : candidates) {
            if (maxKey == null || c.compareTo(maxKey) > 0) {
                maxKey = c;
            }
        }
        Map<String, String> hits = new HashMap<>(Math.min(candidates.size() * 2, 64));
        try (InputStream is = assetOpener.open(fileName);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab <= 0) {
                    continue;
                }
                String key = line.substring(0, tab);
                if (key.compareTo(maxKey) > 0) {
                    break;
                }
                if (candidates.contains(key)) {
                    hits.put(key, line.substring(tab + 1));
                    if (hits.size() == candidates.size()) {
                        break;
                    }
                }
            }
        }
        return hits;
    }

    private ZhCharTable getOrLoadZhCharTable() throws IOException {
        ZhCharTable t = zhCharTable;
        if (t == null) {
            t = ZhCharTable.load(assetOpener);
            zhCharTable = t;
        }
        return t;
    }

    private static Set<String> loadValidTokens(AssetOpener opener) throws IOException {
        Set<String> tokens = new HashSet<>(512);
        try (InputStream is = opener.open(FILE_TOKENS);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                String[] parts = trimmed.split("\\s+");
                String tok = parts[0];
                if (!"<blk>".equals(tok) && !"<sos/eos>".equals(tok) && !"<unk>".equals(tok)) {
                    tokens.add(tok);
                }
            }
        }
        return tokens;
    }

    private static String buildAutoTag(String phrasePart) {
        String trimmed = phrasePart.trim();
        StringBuilder sb = new StringBuilder(trimmed.length());
        boolean lastUnderscore = false;
        for (int i = 0; i < trimmed.length(); ) {
            int cp = trimmed.codePointAt(i);
            int charLen = Character.charCount(cp);
            if (Character.isWhitespace(cp)) {
                if (sb.length() > 0 && !lastUnderscore) {
                    sb.append('_');
                    lastUnderscore = true;
                }
            } else if (!isIgnoredPunctuation(cp)) {
                sb.appendCodePoint(cp);
                lastUnderscore = false;
            }
            i += charLen;
        }
        while (sb.length() > 0 && sb.charAt(sb.length() - 1) == '_') {
            sb.setLength(sb.length() - 1);
        }
        return sb.toString();
    }

    private static boolean isCjkCodePoint(int cp) {
        return (cp >= 0x4E00 && cp <= 0x9FA5)
                || (cp >= 0x3400 && cp <= 0x4DBF)
                || (cp >= 0xF900 && cp <= 0xFAFF)
                || (cp >= 0x20000 && cp <= 0x2EBEF)
                || cp == 0x3007;
    }

    private static boolean isWordOrPinyinChar(int cp) {
        if ((cp >= 'a' && cp <= 'z') || (cp >= 'A' && cp <= 'Z')) {
            return true;
        }
        if (cp == '\'' || cp == '-' || cp == ':' || cp == 'ü' || cp == 'Ü') {
            return true;
        }
        return "āáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜńňǹḿêếề".indexOf(cp) >= 0;
    }

    private static boolean isIgnoredPunctuation(int cp) {
        switch (cp) {
            case ',':
            case '.':
            case '!':
            case '?':
            case '，':
            case '。':
            case '！':
            case '？':
            case '、':
            case '；':
            case ';':
                return true;
            default:
                return false;
        }
    }

    private static boolean isAllUpperAscii(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 'A' || c > 'Z') {
                return false;
            }
        }
        return !s.isEmpty();
    }

    private static int[] toCodePoints(String str) {
        int count = str.codePointCount(0, str.length());
        int[] cps = new int[count];
        int idx = 0;
        for (int i = 0; i < str.length(); ) {
            int cp = str.codePointAt(i);
            cps[idx++] = cp;
            i += Character.charCount(cp);
        }
        return cps;
    }

    private static String joinTokens(List<String> tokens) {
        StringBuilder sb = new StringBuilder();
        for (String t : tokens) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(t);
        }
        return sb.toString();
    }

    private enum SegmentType {
        CJK,
        PINYIN,
        WORD,
        DIGIT
    }

    private static final class Segment {
        final SegmentType type;
        final String text;
        final boolean separatedBefore;

        Segment(SegmentType type, String text, boolean separatedBefore) {
            this.type = type;
            this.text = text;
            this.separatedBefore = separatedBefore;
        }
    }

    private static final class ParsedLine {
        final String originalLine;
        final String phrasePart;
        final String boostingScore;
        final String threshold;
        final String displayTag;
        final boolean alreadyValidTokens;
        final List<Segment> segments;

        ParsedLine(
                String originalLine,
                String phrasePart,
                String boostingScore,
                String threshold,
                String displayTag,
                boolean alreadyValidTokens,
                List<Segment> segments) {
            this.originalLine = originalLine;
            this.phrasePart = phrasePart;
            this.boostingScore = boostingScore;
            this.threshold = threshold;
            this.displayTag = displayTag;
            this.alreadyValidTokens = alreadyValidTokens;
            this.segments = segments;
        }
    }

    private static final class ZhCharTable {
        private final String[] syllables;
        private final int rangeStart;
        private final short[] bmpIndices;
        private final int[] extraCodePoints;
        private final short[] extraIndices;

        private ZhCharTable(
                String[] syllables,
                int rangeStart,
                short[] bmpIndices,
                int[] extraCodePoints,
                short[] extraIndices) {
            this.syllables = syllables;
            this.rangeStart = rangeStart;
            this.bmpIndices = bmpIndices;
            this.extraCodePoints = extraCodePoints;
            this.extraIndices = extraIndices;
        }

        static ZhCharTable load(AssetOpener opener) throws IOException {
            try (InputStream is = opener.open(FILE_ZH_CHAR_BIN);
                 DataInputStream dis = new DataInputStream(is)) {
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
                String[] syllables = new String[syllableCount];
                for (int i = 0; i < syllableCount; i++) {
                    syllables[i] = dis.readUTF();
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
                return new ZhCharTable(syllables, rangeStart, bmpIndices, extraCps, extraIdx);
            }
        }

        String get(int codePoint) {
            int offset = codePoint - rangeStart;
            if (offset >= 0 && offset < bmpIndices.length) {
                int idx = bmpIndices[offset] & 0xFFFF;
                return idx == 0 ? null : syllables[idx - 1];
            }
            int pos = java.util.Arrays.binarySearch(extraCodePoints, codePoint);
            if (pos >= 0) {
                int idx = extraIndices[pos] & 0xFFFF;
                return idx == 0 ? null : syllables[idx - 1];
            }
            return null;
        }
    }
}
