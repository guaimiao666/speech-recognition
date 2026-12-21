package com.smarteye.libspeech.multilingual.internal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 多语种关键词规则解析与分级模糊匹配器。
 * <p>
 * 规则语法（多条按换行或 / 分隔，忽略空行与 # 注释行）：
 * <pre>
 *   你好助手|你好小安 @你好助手 #0.74
 *   start recording|begin recording @StartRecording #0.66
 *   こんにちは @Wakeup
 * </pre>
 * 行尾可选修饰符：@显示标签、#单独阈值 (0, 1]（旧 :score 语法自动兼容忽略）。
 */
final class MultilingualKeywordMatcher {

    static final class MatchResult {
        final String label;
        final float score;

        MatchResult(String label, float score) {
            this.label = label;
            this.score = score;
        }
    }

    private static final Pattern SCORE_TOKEN_PATTERN = Pattern.compile("^:[0-9]+(\\.[0-9]+)?$");
    private static final Pattern THRESHOLD_TOKEN_PATTERN = Pattern.compile("^#[0-9]+(\\.[0-9]+)?$");
    private static final int MAX_CHAR_WINDOW_INPUT_LEN = 64;

    private static final class Variant {
        final String spaced;
        final String compact;
        final String[] words;
        final boolean continuousScript;
        final ZhPinyinTable.PinyinSequence pinyin;
        final JaKanaTable.KanaSequence jaKana;

        Variant(
                MultilingualTextNormalizer.NormalizedText norm,
                boolean continuousScript,
                ZhPinyinTable.PinyinSequence pinyin,
                JaKanaTable.KanaSequence jaKana) {
            this.spaced = norm.spaced;
            this.compact = norm.compact;
            this.words = norm.spaced.isEmpty() ? new String[0] : norm.spaced.split(" ");
            this.continuousScript = continuousScript;
            this.pinyin = pinyin;
            this.jaKana = jaKana;
        }
    }

    private static final class Rule {
        final String label;
        final float threshold;
        final List<Variant> variants;

        Rule(String label, float threshold, List<Variant> variants) {
            this.label = label;
            this.threshold = threshold;
            this.variants = variants;
        }
    }

    private final List<Rule> rules;
    private final ZhPinyinTable pinyinTable;
    private final JaKanaTable jaKanaTable;

    private MultilingualKeywordMatcher(
            List<Rule> rules,
            ZhPinyinTable pinyinTable,
            JaKanaTable jaKanaTable) {
        this.rules = rules;
        this.pinyinTable = pinyinTable;
        this.jaKanaTable = jaKanaTable;
    }

    static MultilingualKeywordMatcher compile(String rawKeywords, float defaultThreshold) {
        return compile(rawKeywords, defaultThreshold, null, null);
    }

    static MultilingualKeywordMatcher compile(
            String rawKeywords,
            float defaultThreshold,
            ZhPinyinTable pinyinTable) {
        return compile(rawKeywords, defaultThreshold, pinyinTable, null);
    }

    static MultilingualKeywordMatcher compile(
            String rawKeywords,
            float defaultThreshold,
            ZhPinyinTable pinyinTable,
            JaKanaTable jaKanaTable) {
        if (rawKeywords == null || rawKeywords.trim().isEmpty()) {
            return new MultilingualKeywordMatcher(Collections.emptyList(), pinyinTable, jaKanaTable);
        }
        String[] rawLines = rawKeywords.split("[\\r\\n/]+");
        List<Rule> compiled = new ArrayList<>();

        for (String rawLine : rawLines) {
            String trimmed = rawLine.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            Rule rule = parseRuleLine(trimmed, defaultThreshold, pinyinTable, jaKanaTable);
            if (rule != null) {
                compiled.add(rule);
            }
        }
        return new MultilingualKeywordMatcher(compiled, pinyinTable, jaKanaTable);
    }

    boolean isEmpty() {
        return rules.isEmpty();
    }

    MatchResult match(String rawRecognizedText) {
        return evaluate(rawRecognizedText, true, pinyinTable != null, jaKanaTable != null);
    }

    MatchResult match(String rawRecognizedText, boolean enableZhPinyin) {
        return evaluate(rawRecognizedText, true, enableZhPinyin && pinyinTable != null, false);
    }

    MatchResult match(String rawRecognizedText, boolean enableZhPinyin, boolean enableJaKana) {
        return evaluate(
                rawRecognizedText,
                true,
                enableZhPinyin && pinyinTable != null,
                enableJaKana && jaKanaTable != null);
    }

    /** 返回未加阈值过滤的最高得分规则，用于调试日志排查。 */
    MatchResult matchBest(String rawRecognizedText, boolean enableZhPinyin, boolean enableJaKana) {
        return evaluate(
                rawRecognizedText,
                false,
                enableZhPinyin && pinyinTable != null,
                enableJaKana && jaKanaTable != null);
    }

    private MatchResult evaluate(
            String rawRecognizedText,
            boolean applyThreshold,
            boolean useZhPinyin,
            boolean useJaKana) {
        if (rules.isEmpty() || rawRecognizedText == null || rawRecognizedText.trim().isEmpty()) {
            return null;
        }
        MultilingualTextNormalizer.NormalizedText input = MultilingualTextNormalizer.normalize(rawRecognizedText);
        if (input.compact.isEmpty()) {
            return null;
        }
        String[] inputWords = input.spaced.isEmpty() ? new String[0] : input.spaced.split(" ");
        String paddedInputSpaced = " " + input.spaced + " ";
        ZhPinyinTable.PinyinSequence inputPinyin = useZhPinyin ? pinyinTable.convert(input.compact) : null;
        JaKanaTable.KanaSequence inputKana = useJaKana ? jaKanaTable.convert(input.compact) : null;

        Rule bestRule = null;
        float bestScore = -1f;
        int bestVariantLen = -1;

        for (Rule rule : rules) {
            for (Variant v : rule.variants) {
                float score = scoreVariant(
                        input, inputWords, paddedInputSpaced, inputPinyin, inputKana, v, useZhPinyin, useJaKana);
                if (!applyThreshold || score >= rule.threshold) {
                    int vLen = v.compact.length();
                    if (score > bestScore + 1e-4f
                            || (Math.abs(score - bestScore) <= 1e-4f && vLen > bestVariantLen)) {
                        bestScore = score;
                        bestRule = rule;
                        bestVariantLen = vLen;
                    }
                }
            }
        }
        return bestRule == null ? null : new MatchResult(bestRule.label, bestScore);
    }

    private static float scoreVariant(
            MultilingualTextNormalizer.NormalizedText input,
            String[] inputWords,
            String paddedInputSpaced,
            ZhPinyinTable.PinyinSequence inputPinyin,
            JaKanaTable.KanaSequence inputKana,
            Variant v,
            boolean useZhPinyin,
            boolean useJaKana) {
        if (v.compact.isEmpty()) {
            return 0f;
        }
        // 1. 精确命中
        if (input.spaced.equals(v.spaced) || input.compact.equals(v.compact)) {
            return 1.0f;
        }
        // 单字符词仅允许精确命中，防止高误触发
        if (v.compact.length() < 2) {
            return 0f;
        }
        // 2. 边界子串 / 连续脚本子串命中
        if (v.continuousScript) {
            if (input.compact.contains(v.compact)) {
                return 0.95f;
            }
        } else if (v.compact.length() >= 3) {
            if (paddedInputSpaced.contains(" " + v.spaced + " ")) {
                return 0.95f;
            }
        }
        // 3. 归一化编辑距离模糊匹配（全串 + 滑动窗口）
        float best = Math.max(
                normalizedSimilarity(input.compact, v.compact),
                normalizedSimilarity(input.spaced, v.spaced));

        if (v.continuousScript) {
            int inputLen = input.compact.length();
            int vLen = v.compact.length();
            if (inputLen > vLen && inputLen <= MAX_CHAR_WINDOW_INPUT_LEN && vLen >= 2) {
                int minWin = Math.max(2, vLen - 1);
                int maxWin = Math.min(inputLen, vLen + 1);
                for (int win = minWin; win <= maxWin; win++) {
                    for (int start = 0; start <= inputLen - win; start++) {
                        String sub = input.compact.substring(start, start + win);
                        float sim = normalizedSimilarity(sub, v.compact);
                        if (sim > best) {
                            best = sim;
                        }
                    }
                }
            }
        } else {
            int wCount = inputWords.length;
            int vwCount = v.words.length;
            if (wCount >= 1 && vwCount >= 1 && wCount <= 24) {
                int minWin = Math.max(1, vwCount - 1);
                int maxWin = Math.min(wCount, vwCount + 1);
                for (int win = minWin; win <= maxWin; win++) {
                    for (int start = 0; start <= wCount - win; start++) {
                        StringBuilder subSpaced = new StringBuilder();
                        StringBuilder subCompact = new StringBuilder();
                        for (int k = 0; k < win; k++) {
                            if (k > 0) {
                                subSpaced.append(' ');
                            }
                            String word = inputWords[start + k];
                            subSpaced.append(word);
                            subCompact.append(word);
                        }
                        float simSpaced = normalizedSimilarity(subSpaced.toString(), v.spaced);
                        float simCompact = normalizedSimilarity(subCompact.toString(), v.compact);
                        float sim = Math.max(simSpaced, simCompact);
                        if (sim > best) {
                            best = sim;
                        }
                    }
                }
            }
        }

        // 4. 中文无调拼音 & 模糊音兜底匹配（仅在中文语种下启用，解决同音/近音错别字）
        if (useZhPinyin && inputPinyin != null && v.pinyin != null) {
            float pyScore = scoreChinesePinyin(inputPinyin, v.pinyin);
            if (pyScore > best) {
                best = pyScore;
            }
        }
        // 5. 日语汉字 -> 平假名读音 & 浊音/长音模糊兜底匹配（仅在 ja/auto 语种下启用）
        if (useJaKana && inputKana != null && v.jaKana != null) {
            float kanaScore = scoreJapaneseKana(inputKana, v.jaKana);
            if (kanaScore > best) {
                best = kanaScore;
            }
        }
        return best;
    }

    private static float scoreJapaneseKana(
            JaKanaTable.KanaSequence input,
            JaKanaTable.KanaSequence target) {
        int targetLen = target.plainKana.length();
        int inputLen = input.plainKana.length();
        if (targetLen < 3 || inputLen < 3) {
            return 0f;
        }
        // 完全同音（如 六画開始 -> 録画開始，今日は -> こんにちは）
        if (input.plainKana.equals(target.plainKana)) {
            return 0.96f;
        }
        if (targetLen >= 4) {
            if (input.fuzzyKana.equals(target.fuzzyKana)) {
                return 0.92f;
            }
            if (input.plainKana.contains(target.plainKana)) {
                return 0.92f;
            }
            if (input.fuzzyKana.contains(target.fuzzyKana)) {
                return 0.88f;
            }

            float best = Math.max(
                    normalizedSimilarity(input.plainKana, target.plainKana) * 0.94f,
                    normalizedSimilarity(input.fuzzyKana, target.fuzzyKana) * 0.90f);

            // 假名滑窗模糊匹配（兼容前后语气词或 1 假名口音偏差，如 六ろ開始 -> 録画開始）
            if (inputLen <= 48) {
                int minWin = Math.max(3, targetLen - 1);
                int maxWin = Math.min(inputLen, targetLen + 1);
                for (int win = minWin; win <= maxWin; win++) {
                    for (int start = 0; start <= inputLen - win; start++) {
                        String sub = input.plainKana.substring(start, start + win);
                        float pSim = normalizedSimilarity(sub, target.plainKana) * 0.94f;
                        if (pSim > best) {
                            best = pSim;
                        }
                    }
                }
            }
            int fInLen = input.fuzzyKana.length();
            int fTargetLen = target.fuzzyKana.length();
            if (fInLen <= 48 && fTargetLen >= 3) {
                int minWin = Math.max(3, fTargetLen - 1);
                int maxWin = Math.min(fInLen, fTargetLen + 1);
                for (int win = minWin; win <= maxWin; win++) {
                    for (int start = 0; start <= fInLen - win; start++) {
                        String sub = input.fuzzyKana.substring(start, start + win);
                        float fSim = normalizedSimilarity(sub, target.fuzzyKana) * 0.90f;
                        if (fSim > best) {
                            best = fSim;
                        }
                    }
                }
            }
            return best;
        }

        // 3 假名短词：仅允许模糊完全同音或高相似度全串匹配，防误触
        if (input.fuzzyKana.equals(target.fuzzyKana)) {
            return 0.86f;
        }
        float sim = normalizedSimilarity(input.plainKana, target.plainKana) * 0.92f;
        return sim >= 0.80f ? sim : 0f;
    }

    private static float scoreChinesePinyin(
            ZhPinyinTable.PinyinSequence input,
            ZhPinyinTable.PinyinSequence target) {
        if (target.cjkCount < 2 || target.plainCompact.length() < 4 || input.cjkCount < 2) {
            return 0f;
        }
        // 完全同音（如 你好住手 / 你好著手 -> 你好助手，開始路向 -> 开始录像）
        if (input.plainCompact.equals(target.plainCompact)) {
            return 0.96f;
        }
        // 仅 >= 3 字允许模糊音与音节滑窗，防止 2 字短词误触发
        if (target.cjkCount >= 3) {
            if (input.fuzzyCompact.equals(target.fuzzyCompact)) {
                return 0.92f;
            }
            String paddedInPlain = " " + input.plainSpaced + " ";
            if (paddedInPlain.contains(" " + target.plainSpaced + " ")) {
                return 0.92f;
            }
            String paddedInFuzzy = " " + input.fuzzySpaced + " ";
            if (paddedInFuzzy.contains(" " + target.fuzzySpaced + " ")) {
                return 0.88f;
            }

            float best = Math.max(
                    normalizedSimilarity(input.plainCompact, target.plainCompact) * 0.94f,
                    normalizedSimilarity(input.fuzzyCompact, target.fuzzyCompact) * 0.90f);

            int inCount = input.plainSyllables.length;
            int vCount = target.plainSyllables.length;
            if (inCount <= 24 && vCount >= 2) {
                int minWin = Math.max(2, vCount - 1);
                int maxWin = Math.min(inCount, vCount + 1);
                for (int win = minWin; win <= maxWin; win++) {
                    for (int start = 0; start <= inCount - win; start++) {
                        StringBuilder subPlain = new StringBuilder();
                        StringBuilder subFuzzy = new StringBuilder();
                        for (int k = 0; k < win; k++) {
                            subPlain.append(input.plainSyllables[start + k]);
                            subFuzzy.append(input.fuzzySyllables[start + k]);
                        }
                        float pSim = normalizedSimilarity(subPlain.toString(), target.plainCompact) * 0.94f;
                        float fSim = normalizedSimilarity(subFuzzy.toString(), target.fuzzyCompact) * 0.90f;
                        if (pSim > best) {
                            best = pSim;
                        }
                        if (fSim > best) {
                            best = fSim;
                        }
                    }
                }
            }
            return best;
        }

        // 2 字中文词：仅允许全串极高相似拼音（防误触发）
        float sim = normalizedSimilarity(input.plainCompact, target.plainCompact) * 0.92f;
        return sim >= 0.82f ? sim : 0f;
    }

    private static Rule parseRuleLine(
            String line,
            float defaultThreshold,
            ZhPinyinTable pinyinTable,
            JaKanaTable jaKanaTable) {
        String[] tokens = line.split("\\s+");
        String displayTag = null;
        Float customThreshold = null;
        int end = tokens.length;

        while (end > 0) {
            String tok = tokens[end - 1];
            if (displayTag == null && tok.startsWith("@") && tok.length() > 1) {
                displayTag = tok.substring(1).replace('_', ' ').trim();
                end--;
            } else if (customThreshold == null && THRESHOLD_TOKEN_PATTERN.matcher(tok).matches()) {
                float parsed = Float.parseFloat(tok.substring(1));
                if (parsed <= 0f || parsed > 1f) {
                    throw new IllegalArgumentException("Rule threshold must be in (0, 1]: " + tok);
                }
                customThreshold = parsed;
                end--;
            } else if (SCORE_TOKEN_PATTERN.matcher(tok).matches()) {
                // 兼容旧 KWS :score 语法，离线 ASR 模式下忽略
                end--;
            } else {
                break;
            }
        }

        if (end <= 0) {
            return null;
        }
        StringBuilder phraseSb = new StringBuilder();
        for (int i = 0; i < end; i++) {
            if (i > 0) {
                phraseSb.append(' ');
            }
            phraseSb.append(tokens[i]);
        }
        String phrasePart = phraseSb.toString().trim();
        if (phrasePart.isEmpty()) {
            return null;
        }

        String[] rawVariants = phrasePart.split("\\|");
        List<Variant> variants = new ArrayList<>();
        String firstRawVariant = null;
        for (String rv : rawVariants) {
            String trimmedVariant = rv.trim();
            if (trimmedVariant.isEmpty()) {
                continue;
            }
            MultilingualTextNormalizer.NormalizedText norm = MultilingualTextNormalizer.normalize(trimmedVariant);
            if (norm.compact.isEmpty()) {
                continue;
            }
            if (firstRawVariant == null) {
                firstRawVariant = trimmedVariant;
            }
            boolean continuous = MultilingualTextNormalizer.isContinuousScript(norm.spaced);
            ZhPinyinTable.PinyinSequence py = pinyinTable != null ? pinyinTable.convert(norm.compact) : null;
            JaKanaTable.KanaSequence jaKana = jaKanaTable != null ? jaKanaTable.convert(norm.compact) : null;
            variants.add(new Variant(norm, continuous, py, jaKana));
        }

        if (variants.isEmpty() || firstRawVariant == null) {
            return null;
        }
        String label = (displayTag != null && !displayTag.isEmpty()) ? displayTag : firstRawVariant;
        float threshold = customThreshold != null ? customThreshold : defaultThreshold;
        return new Rule(label, threshold, variants);
    }

    static float normalizedSimilarity(String a, String b) {
        if (a == null || b == null) {
            return 0f;
        }
        if (a.equals(b)) {
            return 1.0f;
        }
        int maxLen = Math.max(a.length(), b.length());
        if (maxLen == 0) {
            return 1.0f;
        }
        int dist = levenshteinDistance(a, b);
        return Math.max(0f, 1.0f - (float) dist / (float) maxLen);
    }

    static int levenshteinDistance(String a, String b) {
        int m = a.length();
        int n = b.length();
        if (m == 0) {
            return n;
        }
        if (n == 0) {
            return m;
        }
        int[] prev = new int[n + 1];
        int[] curr = new int[n + 1];
        for (int j = 0; j <= n; j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= m; i++) {
            curr[0] = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= n; j++) {
                int cost = (ca == b.charAt(j - 1)) ? 0 : 1;
                int del = prev[j] + 1;
                int ins = curr[j - 1] + 1;
                int sub = prev[j - 1] + cost;
                curr[j] = Math.min(Math.min(del, ins), sub);
            }
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[n];
    }
}
