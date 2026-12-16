package com.smarteye.libspeech.internal;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.SystemClock;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.KeywordSpotter;
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig;
import com.k2fsa.sherpa.onnx.KeywordSpotterResult;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;
import com.smarteye.libspeech.AsrResult;
import com.smarteye.libspeech.ModelSource;
import com.smarteye.libspeech.SpeechConfig;
import com.smarteye.libspeech.WakeupResult;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * 单模型双词表关键词引擎：共用同一份 KeywordSpotter 模型，按独立 OnlineStream 隔离唤醒词与命令词。
 */
public final class KwsEngine {

    private static final int TAIL_SILENCE_SAMPLES = 6400; // 400ms @ 16kHz，确保 Zipformer2 尾帧刷出

    private KeywordSpotter spotter;
    private OnlineStream wakeupStream;
    private String commandKeywords;
    private KeywordConverter keywordConverter;
    private boolean wakeupEnabled;
    private boolean asrEnabled;

    public synchronized void init(Context appContext, SpeechConfig config) throws IOException {
        if (appContext == null || config == null) {
            throw new IllegalArgumentException("Context and SpeechConfig must not be null");
        }
        release();

        boolean enableWakeup = config.isWakeupEnabled();
        boolean enableAsr = config.isAsrEnabled();
        boolean useAssets = config.getModelSource() == ModelSource.ASSETS;
        AssetManager assetManager = appContext.getAssets();
        KeywordConverter converter = KeywordConverter.forConfig(assetManager, config);

        String initialWakeup = enableWakeup ? loadKeywords(
                useAssets,
                assetManager,
                config.getInlineWakeupKeywords(),
                config.getWakeupKeywordsFilePath()) : "";
        String initialCommand = enableAsr ? loadKeywords(
                useAssets,
                assetManager,
                config.getInlineCommandKeywords(),
                config.getCommandKeywordsFilePath()) : "";

        if (enableWakeup) {
            initialWakeup = converter.convertKeywords(initialWakeup);
            if (initialWakeup.isEmpty()) {
                throw new IllegalArgumentException("Wakeup keywords must not be empty");
            }
        }
        if (enableAsr) {
            initialCommand = converter.convertKeywords(initialCommand);
            if (initialCommand.isEmpty()) {
                throw new IllegalArgumentException("Command keywords must not be empty");
            }
        }

        // 传入 0 字节空文件作为底座，避免 CreateStream(keywords) 混入固定词导致词表无法完全替换
        String baseEmptyFile = useAssets
                ? SpeechConfig.DEFAULT_EMPTY_KEYWORDS_FILE
                : ensureEmptyFile(appContext);

        FeatureConfig featConfig = new FeatureConfig();
        featConfig.setSampleRate(PcmConverter.TARGET_SAMPLE_RATE);
        featConfig.setFeatureDim(80);

        OnlineTransducerModelConfig transducer = new OnlineTransducerModelConfig();
        transducer.setEncoder(config.getKwsEncoderPath());
        transducer.setDecoder(config.getKwsDecoderPath());
        transducer.setJoiner(config.getKwsJoinerPath());

        OnlineModelConfig modelConfig = new OnlineModelConfig();
        modelConfig.setTransducer(transducer);
        modelConfig.setTokens(config.getKwsTokensPath());
        modelConfig.setNumThreads(config.getKwsNumThreads());
        modelConfig.setDebug(config.isDebug());
        modelConfig.setProvider("cpu");
        modelConfig.setModelType("zipformer2");

        KeywordSpotterConfig kwsConfig = new KeywordSpotterConfig();
        kwsConfig.setFeatConfig(featConfig);
        kwsConfig.setModelConfig(modelConfig);
        kwsConfig.setMaxActivePaths(config.getKwsMaxActivePaths());
        kwsConfig.setKeywordsScore(config.getKeywordsScore());
        kwsConfig.setKeywordsThreshold(config.getKeywordsThreshold());
        kwsConfig.setKeywordsFile(baseEmptyFile);

        KeywordSpotter createdSpotter = new KeywordSpotter(useAssets ? assetManager : null, kwsConfig);
        OnlineStream ws = null;
        try {
            if (enableWakeup) {
                ws = createdSpotter.createStream(initialWakeup);
                if (ws == null || ws.getPtr() == 0L) {
                    throw new IllegalStateException("Invalid wakeup keywords syntax or tokens");
                }
            }
            if (enableAsr && !validateKeywordsStream(createdSpotter, initialCommand)) {
                throw new IllegalStateException("Invalid command keywords syntax or tokens");
            }
            this.spotter = createdSpotter;
            this.wakeupStream = ws;
            this.commandKeywords = enableAsr ? initialCommand : null;
            this.keywordConverter = converter;
            this.wakeupEnabled = enableWakeup;
            this.asrEnabled = enableAsr;
        } catch (Throwable t) {
            safeReleaseStream(ws);
            try {
                createdSpotter.release();
            } catch (Throwable ignored) {
            }
            throw t;
        }
    }

    public synchronized WakeupResult acceptAndDetectWakeup(float[] samples16k) {
        if (spotter == null || wakeupStream == null || samples16k == null || samples16k.length == 0) {
            return null;
        }
        wakeupStream.acceptWaveform(samples16k, PcmConverter.TARGET_SAMPLE_RATE);
        while (spotter.isReady(wakeupStream)) {
            spotter.decode(wakeupStream);
            KeywordSpotterResult result = spotter.getResult(wakeupStream);
            if (result != null && result.getKeyword() != null && !result.getKeyword().trim().isEmpty()) {
                String kw = result.getKeyword().trim();
                spotter.reset(wakeupStream);
                return new WakeupResult(kw, System.currentTimeMillis());
            }
        }
        return null;
    }

    public synchronized AsrResult recognizeCommandSegment(float[] samples16k) {
        if (spotter == null || samples16k == null || samples16k.length == 0
                || commandKeywords == null || commandKeywords.isEmpty()) {
            return new AsrResult("", 0L, 0L);
        }
        long audioDurationMs = (samples16k.length * 1000L) / PcmConverter.TARGET_SAMPLE_RATE;
        long startMs = SystemClock.elapsedRealtime();

        OnlineStream cmdStream = spotter.createStream(commandKeywords);
        if (cmdStream == null || cmdStream.getPtr() == 0L) {
            safeReleaseStream(cmdStream);
            return new AsrResult("", audioDurationMs, 0L);
        }
        try {
            cmdStream.acceptWaveform(samples16k, PcmConverter.TARGET_SAMPLE_RATE);
            cmdStream.acceptWaveform(new float[TAIL_SILENCE_SAMPLES], PcmConverter.TARGET_SAMPLE_RATE);
            cmdStream.inputFinished();

            String matched = "";
            while (spotter.isReady(cmdStream)) {
                spotter.decode(cmdStream);
                KeywordSpotterResult result = spotter.getResult(cmdStream);
                if (result != null && result.getKeyword() != null) {
                    String kw = result.getKeyword().trim();
                    if (!kw.isEmpty()) {
                        matched = kw;
                        break;
                    }
                }
            }
            return new AsrResult(matched, audioDurationMs, SystemClock.elapsedRealtime() - startMs);
        } finally {
            safeReleaseStream(cmdStream);
        }
    }

    public synchronized boolean updateWakeupKeywords(String inlineKeywords) {
        if (!wakeupEnabled || spotter == null || keywordConverter == null) {
            return false;
        }
        String normalized;
        try {
            normalized = keywordConverter.convertKeywords(inlineKeywords);
        } catch (Throwable t) {
            return false;
        }
        if (normalized.isEmpty()) {
            return false;
        }
        OnlineStream next = spotter.createStream(normalized);
        if (next == null || next.getPtr() == 0L) {
            safeReleaseStream(next);
            return false;
        }
        safeReleaseStream(this.wakeupStream);
        this.wakeupStream = next;
        return true;
    }

    public synchronized boolean updateCommandKeywords(String inlineKeywords) {
        if (!asrEnabled || spotter == null || keywordConverter == null) {
            return false;
        }
        String normalized;
        try {
            normalized = keywordConverter.convertKeywords(inlineKeywords);
        } catch (Throwable t) {
            return false;
        }
        if (normalized.isEmpty()) {
            return false;
        }
        if (!validateKeywordsStream(spotter, normalized)) {
            return false;
        }
        this.commandKeywords = normalized;
        return true;
    }

    public synchronized String convertKeywords(String rawKeywords) {
        if (keywordConverter == null) {
            return "";
        }
        try {
            return keywordConverter.convertKeywords(rawKeywords);
        } catch (Throwable t) {
            return "";
        }
    }

    public synchronized void resetWakeup() {
        if (spotter != null && wakeupStream != null) {
            spotter.reset(wakeupStream);
        }
    }

    public synchronized void release() {
        safeReleaseStream(wakeupStream);
        wakeupStream = null;
        commandKeywords = null;
        keywordConverter = null;
        wakeupEnabled = false;
        asrEnabled = false;
        if (spotter != null) {
            try {
                spotter.release();
            } catch (Throwable ignored) {
            }
            spotter = null;
        }
    }

    static String normalizeKeywords(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "";
        }
        String[] parts = raw.split("[\\r\\n/]+");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            String line = part.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(line);
        }
        return sb.toString();
    }

    private static boolean validateKeywordsStream(KeywordSpotter spotter, String normalizedKeywords) {
        OnlineStream test = null;
        try {
            test = spotter.createStream(normalizedKeywords);
            return test != null && test.getPtr() != 0L;
        } finally {
            safeReleaseStream(test);
        }
    }

    private static void safeReleaseStream(OnlineStream stream) {
        if (stream != null) {
            try {
                stream.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String ensureEmptyFile(Context context) throws IOException {
        File emptyFile = new File(context.getCacheDir(), "libspeech_empty_keywords.txt");
        try (FileOutputStream fos = new FileOutputStream(emptyFile, false)) {
            fos.write(new byte[0]);
        }
        return emptyFile.getAbsolutePath();
    }

    private static String loadKeywords(
            boolean useAssets,
            AssetManager assetManager,
            String inlineKeywords,
            String filePath) throws IOException {
        if (inlineKeywords != null && !inlineKeywords.trim().isEmpty()) {
            return normalizeKeywords(inlineKeywords);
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
            return normalizeKeywords(raw.toString());
        }
    }
}
