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
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig;
import com.smarteye.libspeech.multilingual.AsrResult;
import com.smarteye.libspeech.multilingual.ModelSource;
import com.smarteye.libspeech.multilingual.MultilingualSpeechConfig;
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
 * 基于 Sherpa-ONNX Whisper (OfflineRecognizer) 的多语种离线解码与关键词匹配引擎。
 * 支持运行时通过 {@link OfflineRecognizer#setConfig(OfflineRecognizerConfig)} 原地热切换语种（免重载 ONNX）。
 */
public final class WhisperEngine {

    private static final String TAG = "LibSpeechMulti";
    private static final int MIN_DECODE_SAMPLES = 2560; // 160ms @ 16kHz
    private static final int LEAD_SILENCE_SAMPLES = 2400; // 150ms @ 16kHz
    private static final int TAIL_SILENCE_SAMPLES = 4000; // 250ms @ 16kHz

    // Whisper 偶发输出的非语音占位标签
    private static final Pattern NON_SPEECH_TAG_PATTERN =
            Pattern.compile("(\\[[^\\]]*\\]|\\([^\\)]*\\)|♪+|♫+)");

    private OfflineRecognizer recognizer;
    private String currentLanguageCode = "";
    private float wakeupDefaultThreshold = 0.78f;
    private float commandDefaultThreshold = 0.72f;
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

        MultilingualKeywordMatcher wMatcher = null;
        if (enableWakeup) {
            String rawWakeup = loadKeywords(
                    useAssets,
                    assetManager,
                    config.getInlineWakeupKeywords(),
                    config.getWakeupKeywordsFilePath());
            wMatcher = MultilingualKeywordMatcher.compile(rawWakeup, config.getWakeupMatchThreshold());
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
            cMatcher = MultilingualKeywordMatcher.compile(rawCommand, config.getCommandMatchThreshold());
            if (cMatcher.isEmpty()) {
                throw new IllegalArgumentException("Command keywords must not be empty");
            }
        }

        FeatureConfig featConfig = new FeatureConfig();
        featConfig.setSampleRate(PcmConverter.TARGET_SAMPLE_RATE);
        featConfig.setFeatureDim(80);

        String langCode = config.getEffectiveLanguageCode();
        OfflineWhisperModelConfig whisperConfig = new OfflineWhisperModelConfig();
        whisperConfig.setEncoder(config.getWhisperEncoderPath());
        whisperConfig.setDecoder(config.getWhisperDecoderPath());
        whisperConfig.setLanguage(langCode);
        whisperConfig.setTask("transcribe");
        whisperConfig.setTailPaddings(config.getWhisperTailPaddings());

        OfflineModelConfig modelConfig = new OfflineModelConfig();
        modelConfig.setWhisper(whisperConfig);
        modelConfig.setTokens(config.getWhisperTokensPath());
        modelConfig.setNumThreads(config.getWhisperNumThreads());
        modelConfig.setProvider("cpu");
        modelConfig.setDebug(config.isDebug());

        OfflineRecognizerConfig recognizerConfig = new OfflineRecognizerConfig();
        recognizerConfig.setFeatConfig(featConfig);
        recognizerConfig.setModelConfig(modelConfig);
        recognizerConfig.setDecodingMethod("greedy_search");

        OfflineRecognizer created = new OfflineRecognizer(useAssets ? assetManager : null, recognizerConfig);
        this.recognizer = created;
        this.currentLanguageCode = langCode;
        this.wakeupDefaultThreshold = config.getWakeupMatchThreshold();
        this.commandDefaultThreshold = config.getCommandMatchThreshold();
        this.wakeupMatcher = wMatcher;
        this.commandMatcher = cMatcher;
        this.wakeupEnabled = enableWakeup;
        this.asrEnabled = enableAsr;
        this.debug = config.isDebug();
    }

    /**
     * 原地切换 Whisper 解码语种（免重载 ONNX 模型）。
     * {@code wakeupRules} 或 {@code commandRules} 传 {@code null} 时保留原有词表。
     */
    public synchronized boolean switchLanguageInPlace(
            String isoCode,
            String wakeupRules,
            String commandRules) {
        if (recognizer == null || isoCode == null || isoCode.trim().isEmpty()) {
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

        // 先编译并校验新词表，避免失败后状态不一致
        MultilingualKeywordMatcher nextWakeup = this.wakeupMatcher;
        if (wakeupEnabled && wakeupRules != null) {
            try {
                MultilingualKeywordMatcher compiled =
                        MultilingualKeywordMatcher.compile(wakeupRules, wakeupDefaultThreshold);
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
                        MultilingualKeywordMatcher.compile(commandRules, commandDefaultThreshold);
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

        OfflineRecognizerConfig cfg = recognizer.getConfig();
        cfg.getModelConfig().getWhisper().setLanguage(normalizedCode);
        recognizer.setConfig(cfg);

        this.currentLanguageCode = normalizedCode;
        this.wakeupMatcher = nextWakeup;
        this.commandMatcher = nextCommand;
        if (debug) {
            Log.d(TAG, "Switched Whisper language in-place to: " + normalizedCode);
        }
        return true;
    }

    public synchronized String getCurrentLanguageCode() {
        return currentLanguageCode;
    }

    public synchronized WakeupResult decodeAndMatchWakeup(float[] samples16k) {
        if (recognizer == null || !wakeupEnabled || wakeupMatcher == null
                || samples16k == null || samples16k.length < MIN_DECODE_SAMPLES) {
            return null;
        }
        String rawText = decodeRawTextLocked(samples16k);
        if (debug) {
            Log.d(TAG, "[Wakeup][" + currentLanguageCode + "] rawText='" + rawText + "'");
        }
        if (rawText.isEmpty()) {
            return null;
        }
        MultilingualKeywordMatcher.MatchResult hit = wakeupMatcher.match(rawText);
        if (hit == null) {
            return null;
        }
        return new WakeupResult(hit.label, rawText, System.currentTimeMillis());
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
        if (debug) {
            Log.d(TAG, "[Command][" + currentLanguageCode + "] rawText='" + rawText + "' (" + inferenceMs + "ms)");
        }
        if (rawText.isEmpty()) {
            return new AsrResult("", "", audioDurationMs, inferenceMs);
        }
        MultilingualKeywordMatcher.MatchResult hit = commandMatcher.match(rawText);
        String matched = hit == null ? "" : hit.label;
        return new AsrResult(matched, rawText, audioDurationMs, inferenceMs);
    }

    public synchronized boolean updateWakeupKeywords(String inlineKeywords) {
        if (!wakeupEnabled || recognizer == null) {
            return false;
        }
        try {
            MultilingualKeywordMatcher next =
                    MultilingualKeywordMatcher.compile(inlineKeywords, wakeupDefaultThreshold);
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
                    MultilingualKeywordMatcher.compile(inlineKeywords, commandDefaultThreshold);
            if (next.isEmpty()) {
                return false;
            }
            this.commandMatcher = next;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public synchronized void release() {
        wakeupMatcher = null;
        commandMatcher = null;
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

    private String decodeRawTextLocked(float[] samples16k) {
        float[] padded = new float[LEAD_SILENCE_SAMPLES + samples16k.length + TAIL_SILENCE_SAMPLES];
        System.arraycopy(samples16k, 0, padded, LEAD_SILENCE_SAMPLES, samples16k.length);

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
            return stripWhisperArtifacts(result.getText());
        } finally {
            try {
                stream.release();
            } catch (Throwable ignored) {
            }
        }
    }

    static String stripWhisperArtifacts(String raw) {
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
