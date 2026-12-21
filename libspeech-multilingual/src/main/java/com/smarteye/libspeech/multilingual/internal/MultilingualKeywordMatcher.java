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
 *   foto|tomar foto|sacar foto @拍照 #0.75
 *   start recording|begin recording @StartRecording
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

        Variant(MultilingualTextNormalizer.NormalizedText norm, boolean continuousScript) {
            this.spaced = norm.spaced;
            this.compact = norm.compact;
            this.words = norm.spaced.isEmpty() ? new String[0] : norm.spaced.split(" ");
            this.continuousScript = continuousScript;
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
    private final float defaultThreshold;

    private MultilingualKeywordMatcher(List<Rule> rules, float defaultThreshold) {
        this.rules = rules;
        this.defaultThreshold = defaultThreshold;
    }

    static MultilingualKeywordMatcher compile(String rawKeywords, float defaultThreshold) {
        if (rawKeywords == null || rawKeywords.trim().isEmpty()) {
            return new MultilingualKeywordMatcher(Collections.emptyList(), defaultThreshold);
        }
        String[] rawLines = rawKeywords.split("[\\r\\n/]+");
        List<Rule> compiled = new ArrayList<>();

        for (String rawLine : rawLines) {
            String trimmed = rawLine.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            Rule rule = parseRuleLine(trimmed, defaultThreshold);
            if (rule != null) {
                compiled.add(rule);
            }
        }
        return new MultilingualKeywordMatcher(compiled, defaultThreshold);
    }

    boolean isEmpty() {
        return rules.isEmpty();
    }

    int size() {
        return rules.size();
    }

    float getDefaultThreshold() {
        return defaultThreshold;
    }

    MatchResult match(String rawRecognizedText) {
        if (rules.isEmpty() || rawRecognizedText == null || rawRecognizedText.trim().isEmpty()) {
            return null;
        }
        MultilingualTextNormalizer.NormalizedText input = MultilingualTextNormalizer.normalize(rawRecognizedText);
        if (input.compact.isEmpty()) {
            return null;
        }
        String[] inputWords = input.spaced.isEmpty() ? new String[0] : input.spaced.split(" ");
        String paddedInputSpaced = " " + input.spaced + " ";

        Rule bestRule = null;
        float bestScore = -1f;
        int bestVariantLen = -1;

        for (Rule rule : rules) {
            for (Variant v : rule.variants) {
                float score = scoreVariant(input, inputWords, paddedInputSpaced, v);
                if (score >= rule.threshold) {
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
            Variant v) {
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
            if (wCount > vwCount && vwCount >= 1 && wCount <= 24) {
                int minWin = Math.max(1, vwCount - 1);
                int maxWin = Math.min(wCount, vwCount + 1);
                for (int win = minWin; win <= maxWin; win++) {
                    for (int start = 0; start <= wCount - win; start++) {
                        StringBuilder sub = new StringBuilder();
                        for (int k = 0; k < win; k++) {
                            if (k > 0) {
                                sub.append(' ');
                            }
                            sub.append(inputWords[start + k]);
                        }
                        float sim = normalizedSimilarity(sub.toString(), v.spaced);
                        if (sim > best) {
                            best = sim;
                        }
                    }
                }
            }
        }
        return best;
    }

    private static Rule parseRuleLine(String line, float defaultThreshold) {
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
                // 兼容旧 KWS :score 语法，Whisper 模式下忽略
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
            variants.add(new Variant(norm, continuous));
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
