package com.smarteye.libspeech.multilingual.internal;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.SystemClock;
import android.util.Log;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.smarteye.libspeech.multilingual.AsrResult;
import com.smarteye.libspeech.multilingual.ModelSource;
import com.smarteye.libspeech.multilingual.MultilingualSpeechConfig;
import com.smarteye.libspeech.multilingual.SpeechLanguage;
import com.smarteye.libspeech.multilingual.WakeupResult;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 基于 Sherpa-ONNX OfflineRecognizer 的 SenseVoice-Small 离线解码与关键词匹配引擎。
 * 原生支持 zh / en / ja / ko / yue / auto，极速低延迟；
 * 中文/自动检测模式下附带无调拼音兜底，日语/自动检测模式下附带常用汉字→平假名读音兜底。
 */
public final class SenseVoiceEngine {

    private static final String TAG = "LibSpeechMulti";
    private static final int MIN_DECODE_SAMPLES = 2560; // 160ms @ 16kHz
    private static final int LEAD_SILENCE_SAMPLES = 1600; // 100ms @ 16kHz
    private static final int TAIL_SILENCE_SAMPLES = 1600; // 100ms @ 16kHz

    // 轻量峰值归一化（AGC）参数：提升远场/轻声录音可懂度
    private static final float MIN_SPEECH_PEAK = 0.008f;
    private static final float TARGET_PEAK = 0.80f;
    private static final float GAIN_TRIGGER_PEAK = 0.75f;
    private static final float MAX_AUTO_GAIN = 8.0f;

    // 剥离模型偶发输出的非语音占位标签（<|...|> / [...] / (...) / 音符）
    private static final Pattern NON_SPEECH_TAG_PATTERN =
            Pattern.compile("(<\\|[^|]*\\|>|\\[[^\\]]*\\]|\\([^\\)]*\\)|♪+|♫+)");

    private OfflineRecognizer recognizer;
    private Context appContext;
    private MultilingualSpeechConfig activeConfig;
    private ZhPinyinTable zhPinyinTable;
    private JaKanaTable jaKanaTable;
    private String currentLanguageCode = "";
    private float wakeupDefaultThreshold = 0.74f;
    private float commandDefaultThreshold = 0.66f;
    private MultilingualKeywordMatcher wakeupMatcher;
    private MultilingualKeywordMatcher commandMatcher;
    private boolean wakeupEnabled;
    private boolean asrEnabled;
    private boolean debug;

    public synchronized void init(Context appContext, MultilingualSpeechConfig config) throws IOException {
        if (appContext == null || config == null) {
            throw new IllegalArgumentException("Context and MultilingualSpeechConfig must not be null");
        }
        release();

        boolean useAssets = config.getModelSource() == ModelSource.ASSETS;
        AssetManager assetManager = appContext.getAssets();
        boolean enableWakeup = config.isWakeupEnabled();
        boolean enableAsr = config.isAsrEnabled();

        ZhPinyinTable loadedPinyin = null;
        try {
            loadedPinyin = ZhPinyinTable.loadFromAssets(assetManager, ZhPinyinTable.DEFAULT_ASSET_PATH);
        } catch (Throwable t) {
            if (config.isDebug()) {
                Log.w(TAG, "Optional zh_char_ppinyin.bin not loaded: " + t.getMessage());
            }
        }

        JaKanaTable loadedJaKana = null;
        try {
            loadedJaKana = JaKanaTable.loadFromAssets(assetManager, JaKanaTable.DEFAULT_ASSET_PATH);
        } catch (Throwable t) {
            if (config.isDebug()) {
                Log.w(TAG, "Optional ja_kanji_kana.bin not loaded: " + t.getMessage());
            }
        }

        MultilingualKeywordMatcher wMatcher = null;
        if (enableWakeup) {
            String rawWakeup = loadKeywords(
                    useAssets,
                    assetManager,
                    config.getInlineWakeupKeywords(),
                    config.getWakeupKeywordsFilePath());
            wMatcher = MultilingualKeywordMatcher.compile(
                    rawWakeup, config.getWakeupMatchThreshold(), loadedPinyin, loadedJaKana);
            if (wMatcher.isEmpty()) {
                throw new IllegalArgumentException("Wakeup keywords must not be empty");
            }
        }

        MultilingualKeywordMatcher cMatcher = null;
        if (enableAsr) {
            String rawCommand = loadKeywords(
                    useAssets,
                    assetManager,
                    config.getInlineCommandKeywords(),
                    config.getCommandKeywordsFilePath());
            cMatcher = MultilingualKeywordMatcher.compile(
                    rawCommand, config.getCommandMatchThreshold(), loadedPinyin, loadedJaKana);
            if (cMatcher.isEmpty()) {
                throw new IllegalArgumentException("Command keywords must not be empty");
            }
        }

        String langCode = config.getEffectiveLanguageCode();
        OfflineRecognizer created = createRecognizer(appContext, config, langCode);
        this.recognizer = created;
        this.appContext = appContext;
        this.activeConfig = config;
        this.zhPinyinTable = loadedPinyin;
        this.jaKanaTable = loadedJaKana;
        this.currentLanguageCode = langCode;
        this.wakeupDefaultThreshold = config.getWakeupMatchThreshold();
        this.commandDefaultThreshold = config.getCommandMatchThreshold();
        this.wakeupMatcher = wMatcher;
        this.commandMatcher = cMatcher;
        this.wakeupEnabled = enableWakeup;
        this.asrEnabled = enableAsr;
        this.debug = config.isDebug();
    }

    private static OfflineRecognizer createRecognizer(
            Context appContext,
            MultilingualSpeechConfig config,
            String langCode) {
        boolean useAssets = config.getModelSource() == ModelSource.ASSETS;
        AssetManager assetManager = appContext.getAssets();

        FeatureConfig featConfig = new FeatureConfig();
        featConfig.setSampleRate(PcmConverter.TARGET_SAMPLE_RATE);
        featConfig.setFeatureDim(80);

        OfflineSenseVoiceModelConfig svConfig = new OfflineSenseVoiceModelConfig();
        svConfig.setModel(config.getSenseVoiceModelPath());
        svConfig.setLanguage(langCode);
        svConfig.setUseInverseTextNormalization(config.isSenseVoiceUseItn());

        OfflineModelConfig modelConfig = new OfflineModelConfig();
        modelConfig.setSenseVoice(svConfig);
        modelConfig.setTokens(config.getSenseVoiceTokensPath());
        modelConfig.setNumThreads(config.getAsrNumThreads());
        modelConfig.setProvider("cpu");
        modelConfig.setDebug(config.isDebug());

        OfflineRecognizerConfig recognizerConfig = new OfflineRecognizerConfig();
        recognizerConfig.setFeatConfig(featConfig);
        recognizerConfig.setModelConfig(modelConfig);
        recognizerConfig.setDecodingMethod("greedy_search");

        return new OfflineRecognizer(useAssets ? assetManager : null, recognizerConfig);
    }

    /**
     * 切换 SenseVoice 解码语种：
     * 同语种仅热换词表免重载；语种变化时安全释放旧实例并按新语种重建，失败时尝试回滚原语种。
     * {@code wakeupRules} 或 {@code commandRules} 传 {@code null} 时保留原有词表。
     */
    public synchronized boolean switchLanguageInPlace(
            String isoCode,
            String wakeupRules,
            String commandRules) {
        if (isoCode == null || isoCode.trim().isEmpty()) {
            return false;
        }
        if (recognizer == null && (appContext == null || activeConfig == null)) {
            return false;
        }
        String normalizedCode = isoCode.trim().toLowerCase(Locale.ROOT);
        int sepIdx = normalizedCode.indexOf('-');
        if (sepIdx < 0) {
            sepIdx = normalizedCode.indexOf('_');
        }
        if (sepIdx > 0) {
            normalizedCode = normalizedCode.substring(0, sepIdx);
        }
        if (!SpeechLanguage.isSenseVoiceSupported(normalizedCode)) {
            if (debug) {
                Log.w(TAG, "Unsupported SenseVoice language on switchLanguage: " + normalizedCode);
            }
            return false;
        }

        // 先编译并校验新词表，避免失败后状态不一致
        MultilingualKeywordMatcher nextWakeup = this.wakeupMatcher;
        if (wakeupEnabled && wakeupRules != null) {
            try {
                MultilingualKeywordMatcher compiled =
                        MultilingualKeywordMatcher.compile(
                                wakeupRules, wakeupDefaultThreshold, zhPinyinTable, jaKanaTable);
                if (compiled.isEmpty()) {
                    return false;
                }
                nextWakeup = compiled;
            } catch (Throwable t) {
                if (debug) {
                    Log.w(TAG, "Invalid wakeup rules on switchLanguage: " + t.getMessage());
                }
                return false;
            }
        }

        MultilingualKeywordMatcher nextCommand = this.commandMatcher;
        if (asrEnabled && commandRules != null) {
            try {
                MultilingualKeywordMatcher compiled =
                        MultilingualKeywordMatcher.compile(
                                commandRules, commandDefaultThreshold, zhPinyinTable, jaKanaTable);
                if (compiled.isEmpty()) {
                    return false;
                }
                nextCommand = compiled;
            } catch (Throwable t) {
                if (debug) {
                    Log.w(TAG, "Invalid command rules on switchLanguage: " + t.getMessage());
                }
                return false;
            }
        }

        if (recognizer == null || !normalizedCode.equals(this.currentLanguageCode)) {
            // SenseVoice 不支持 SetConfig，先释放旧实例避免峰值内存翻倍，再按新语种重建；失败时尝试回滚原语种
            if (appContext == null || activeConfig == null) {
                return false;
            }
            String prevLang = this.currentLanguageCode;
            if (recognizer != null) {
                try {
                    recognizer.release();
                } catch (Throwable ignored) {
                }
                recognizer = null;
            }
            try {
                this.recognizer = createRecognizer(appContext, activeConfig, normalizedCode);
            } catch (Throwable t) {
                if (debug) {
                    Log.e(TAG, "Failed to reload SenseVoice for language " + normalizedCode + ": " + t.getMessage());
                }
                if (prevLang != null && !prevLang.isEmpty()) {
                    try {
                        this.recognizer = createRecognizer(appContext, activeConfig, prevLang);
                    } catch (Throwable ignored) {
                    }
                }
                return false;
            }
        }

        this.currentLanguageCode = normalizedCode;
        this.wakeupMatcher = nextWakeup;
        this.commandMatcher = nextCommand;
        if (debug) {
            Log.i(TAG, "Switched SenseVoice language to: " + normalizedCode);
        }
        return true;
    }

    public synchronized String getCurrentLanguageCode() {
        return currentLanguageCode;
    }

    public synchronized WakeupResult decodeAndMatchWakeup(float[] samples16k) {
        return decodeAndMatchWakeup(samples16k, false);
    }

    public synchronized WakeupResult decodeAndMatchWakeup(float[] samples16k, boolean returnOnMiss) {
        if (recognizer == null || !wakeupEnabled || wakeupMatcher == null
                || samples16k == null || samples16k.length < MIN_DECODE_SAMPLES) {
            return null;
        }
        long startMs = SystemClock.elapsedRealtime();
        String rawText = decodeRawTextLocked(samples16k);
        long inferenceMs = Math.max(0L, SystemClock.elapsedRealtime() - startMs);
        if (rawText.isEmpty()) {
            if (debug) {
                Log.i(TAG, "[Wakeup][" + currentLanguageCode + "] rawText='' (" + inferenceMs + "ms)");
            }
            return returnOnMiss ? new WakeupResult("", "", System.currentTimeMillis(), false) : null;
        }
        boolean enableZhPinyin = isChinesePinyinLanguage(currentLanguageCode);
        boolean enableJaKana = isJapaneseKanaLanguage(currentLanguageCode);
        MultilingualKeywordMatcher.MatchResult hit = wakeupMatcher.match(rawText, enableZhPinyin, enableJaKana);
        if (debug) {
            MultilingualKeywordMatcher.MatchResult best = hit != null
                    ? hit
                    : wakeupMatcher.matchBest(rawText, enableZhPinyin, enableJaKana);
            String bestInfo = best == null
                    ? "none"
                    : String.format(Locale.ROOT, "%s:%.2f", best.label, best.score);
            Log.i(TAG, "[Wakeup][" + currentLanguageCode + "] rawText='" + rawText
                    + "' hit=" + (hit == null ? "MISS" : hit.label)
                    + " best=" + bestInfo + " (" + inferenceMs + "ms)");
        }
        if (hit == null) {
            return returnOnMiss ? new WakeupResult("", rawText, System.currentTimeMillis(), false) : null;
        }
        return new WakeupResult(hit.label, rawText, System.currentTimeMillis(), true);
    }

    public synchronized AsrResult decodeAndMatchCommand(float[] samples16k) {
        if (recognizer == null || !asrEnabled || commandMatcher == null
                || samples16k == null || samples16k.length == 0) {
            return new AsrResult("", "", 0L, 0L);
        }
        long audioDurationMs = (samples16k.length * 1000L) / PcmConverter.TARGET_SAMPLE_RATE;
        if (samples16k.length < MIN_DECODE_SAMPLES) {
            return new AsrResult("", "", audioDurationMs, 0L);
        }
        long startMs = SystemClock.elapsedRealtime();
        String rawText = decodeRawTextLocked(samples16k);
        long inferenceMs = Math.max(0L, SystemClock.elapsedRealtime() - startMs);
        if (rawText.isEmpty()) {
            if (debug) {
                Log.i(TAG, "[Command][" + currentLanguageCode + "] rawText='' (" + inferenceMs + "ms)");
            }
            return new AsrResult("", "", audioDurationMs, inferenceMs);
        }
        boolean enableZhPinyin = isChinesePinyinLanguage(currentLanguageCode);
        boolean enableJaKana = isJapaneseKanaLanguage(currentLanguageCode);
        MultilingualKeywordMatcher.MatchResult hit = commandMatcher.match(rawText, enableZhPinyin, enableJaKana);
        if (debug) {
            MultilingualKeywordMatcher.MatchResult best = hit != null
                    ? hit
                    : commandMatcher.matchBest(rawText, enableZhPinyin, enableJaKana);
            String bestInfo = best == null
                    ? "none"
                    : String.format(Locale.ROOT, "%s:%.2f", best.label, best.score);
            Log.i(TAG, "[Command][" + currentLanguageCode + "] rawText='" + rawText
                    + "' hit=" + (hit == null ? "MISS" : hit.label)
                    + " best=" + bestInfo + " (" + inferenceMs + "ms)");
        }
        String matched = hit == null ? "" : hit.label;
        return new AsrResult(matched, rawText, audioDurationMs, inferenceMs);
    }

    public synchronized boolean updateWakeupKeywords(String inlineKeywords) {
        if (!wakeupEnabled || recognizer == null) {
            return false;
        }
        try {
            MultilingualKeywordMatcher next =
                    MultilingualKeywordMatcher.compile(
                            inlineKeywords, wakeupDefaultThreshold, zhPinyinTable, jaKanaTable);
            if (next.isEmpty()) {
                return false;
            }
            this.wakeupMatcher = next;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public synchronized boolean updateCommandKeywords(String inlineKeywords) {
        if (!asrEnabled || recognizer == null) {
            return false;
        }
        try {
            MultilingualKeywordMatcher next =
                    MultilingualKeywordMatcher.compile(
                            inlineKeywords, commandDefaultThreshold, zhPinyinTable, jaKanaTable);
            if (next.isEmpty()) {
                return false;
            }
            this.commandMatcher = next;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isChinesePinyinLanguage(String langCode) {
        return "zh".equals(langCode) || "auto".equals(langCode);
    }

    private static boolean isJapaneseKanaLanguage(String langCode) {
        return "ja".equals(langCode) || "auto".equals(langCode);
    }

    public synchronized void release() {
        wakeupMatcher = null;
        commandMatcher = null;
        zhPinyinTable = null;
        jaKanaTable = null;
        appContext = null;
        activeConfig = null;
        currentLanguageCode = "";
        wakeupEnabled = false;
        asrEnabled = false;
        if (recognizer != null) {
            try {
                recognizer.release();
            } catch (Throwable ignored) {
            }
            recognizer = null;
        }
    }

    /**
     * 对输入人声做峰值自动增益归一化（AGC）与前后短静音填充；
     * 接近底噪（maxAbs &lt; {@link #MIN_SPEECH_PEAK}）时返回 {@code null} 以跳过解码并防幻觉。
     */
    static float[] preparePaddedAudio(float[] samples16k) {
        if (samples16k == null || samples16k.length == 0) {
            return null;
        }
        float maxAbs = 0f;
        for (int i = 0; i < samples16k.length; i++) {
            float a = Math.abs(samples16k[i]);
            if (a > maxAbs) {
                maxAbs = a;
            }
        }
        if (maxAbs < MIN_SPEECH_PEAK) {
            return null;
        }
        float gain = (maxAbs < GAIN_TRIGGER_PEAK)
                ? Math.min(MAX_AUTO_GAIN, TARGET_PEAK / maxAbs)
                : 1.0f;
        float[] padded = new float[LEAD_SILENCE_SAMPLES + samples16k.length + TAIL_SILENCE_SAMPLES];
        for (int i = 0; i < samples16k.length; i++) {
            float v = samples16k[i] * gain;
            if (v > 0.99f) {
                v = 0.99f;
            } else if (v < -0.99f) {
                v = -0.99f;
            }
            padded[LEAD_SILENCE_SAMPLES + i] = v;
        }
        return padded;
    }

    private String decodeRawTextLocked(float[] samples16k) {
        float[] padded = preparePaddedAudio(samples16k);
        if (padded == null) {
            return "";
        }

        OfflineStream stream = recognizer.createStream();
        if (stream == null || stream.getPtr() == 0L) {
            if (stream != null) {
                try {
                    stream.release();
                } catch (Throwable ignored) {
                }
            }
            return "";
        }
        try {
            stream.acceptWaveform(padded, PcmConverter.TARGET_SAMPLE_RATE);
            recognizer.decode(stream);
            OfflineRecognizerResult result = recognizer.getResult(stream);
            if (result == null || result.getText() == null) {
                return "";
            }
            String origText = result.getText();
            String cleaned = stripNonSpeechTags(origText);
            if (debug && cleaned.isEmpty()) {
                String lang = result.getLang();
                String event = result.getEvent();
                Log.i(TAG, "[Decode][" + currentLanguageCode + "] empty text: orig='" + origText
                        + "' lang='" + (lang == null ? "" : lang)
                        + "' event='" + (event == null ? "" : event) + "'");
            }
            return cleaned;
        } finally {
            try {
                stream.release();
            } catch (Throwable ignored) {
            }
        }
    }

    static String stripNonSpeechTags(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        return NON_SPEECH_TAG_PATTERN.matcher(raw).replaceAll(" ").replaceAll("\\s+", " ").trim();
    }

    private static String loadKeywords(
            boolean useAssets,
            AssetManager assetManager,
            String inlineKeywords,
            String filePath) throws IOException {
        if (inlineKeywords != null && !inlineKeywords.trim().isEmpty()) {
            return inlineKeywords;
        }
        if (filePath == null || filePath.trim().isEmpty()) {
            return "";
        }
        try (InputStream is = useAssets ? assetManager.open(filePath) : new FileInputStream(filePath);
             BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder raw = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                raw.append(line).append('\n');
            }
            return raw.toString();
        }
    }
}
