package com.smarteye.libspeech.multilingual.internal;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.smarteye.libspeech.multilingual.AsrResult;
import com.smarteye.libspeech.multilingual.AudioInputMode;
import com.smarteye.libspeech.multilingual.ModelSource;
import com.smarteye.libspeech.multilingual.MultilingualSpeechConfig;
import com.smarteye.libspeech.multilingual.SpeechCallback;
import com.smarteye.libspeech.multilingual.SpeechErrorCode;
import com.smarteye.libspeech.multilingual.SpeechLanguage;
import com.smarteye.libspeech.multilingual.SpeechState;
import com.smarteye.libspeech.multilingual.SpeechWorkMode;
import com.smarteye.libspeech.multilingual.WakeupResult;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 多语种离线语音流水线状态机：
 * TEN-VAD 低功耗端点检测 + 300ms 环形预录音缓冲（防清辅音截头） + SenseVoice-Small (int8) 解码 + 模糊关键词匹配。
 */
public final class MultilingualSpeechPipeline {

    private static final String TAG = "LibSpeechMulti";
    private static final int AUDIO_QUEUE_CAPACITY = 64;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ArrayBlockingQueue<float[]> audioQueue = new ArrayBlockingQueue<>(AUDIO_QUEUE_CAPACITY);
    private final Object micLock = new Object();

    private final SenseVoiceEngine senseVoiceEngine = new SenseVoiceEngine();
    private final VadEngine vadEngine = new VadEngine();

    private volatile SpeechState state = SpeechState.UNINITIALIZED;
    private volatile MultilingualSpeechConfig config;
    private volatile SpeechCallback callback;
    private volatile boolean wakeupLoopEnabled = false;
    private volatile boolean asrLoopEnabled = false;
    private volatile boolean paused = false;
    private volatile boolean workerRunning = false;
    private volatile boolean switchingLanguage = false;

    private final AtomicBoolean forceStopListenFlag = new AtomicBoolean(false);
    private AudioPreRollBuffer preRollBuffer =
            new AudioPreRollBuffer(300, 1000, PcmConverter.TARGET_SAMPLE_RATE);

    private volatile long wakeupSpeechStartElapsedMs = 0L;
    private volatile boolean wakeupSpeechStarted = false;

    private volatile long listenStartElapsedMs = 0L;
    private volatile long speechStartElapsedMs = 0L;
    private volatile boolean speechStarted = false;

    private Context appContext;
    private AudioRecorderLoop recorderLoop;
    private Thread workerThread;
    private ExecutorService asyncExecutor;

    public synchronized boolean init(Context context, MultilingualSpeechConfig cfg, SpeechCallback cb) {
        if (context == null || cfg == null) {
            dispatchError(cb, true, SpeechErrorCode.ERR_INVALID_CONFIG, "Context or MultilingualSpeechConfig is null");
            return false;
        }
        try {
            cfg.validate();
        } catch (IllegalArgumentException e) {
            dispatchError(cb, cfg.isCallbackOnMainThread(), SpeechErrorCode.ERR_INVALID_CONFIG, e.getMessage());
            return false;
        }

        releaseInternal(false);

        this.appContext = context.getApplicationContext();
        this.config = cfg;
        this.callback = cb;
        int historyMarginMs = Math.max(1000, (int) (cfg.getVadMinSpeechDuration() * 1000f) + 500);
        this.preRollBuffer =
                new AudioPreRollBuffer(cfg.getPreRollMs(), historyMarginMs, PcmConverter.TARGET_SAMPLE_RATE);

        if (cfg.getModelSource() == ModelSource.FILE_PATH) {
            List<String> missing = checkMissingFiles(cfg);
            if (!missing.isEmpty()) {
                dispatchError(
                        cb,
                        cfg.isCallbackOnMainThread(),
                        SpeechErrorCode.ERR_MODEL_NOT_FOUND,
                        "Missing model files: " + missing);
                return false;
            }
        }

        try {
            senseVoiceEngine.init(appContext, cfg);
        } catch (Throwable t) {
            releaseInternal(false);
            dispatchError(
                    cb,
                    cfg.isCallbackOnMainThread(),
                    SpeechErrorCode.ERR_INIT_ASR_FAILED,
                    "ASR init failed: " + t.getMessage());
            return false;
        }

        // 所有工作模式（含 WAKEUP_ONLY）均需要 TEN-VAD 做人声切分
        try {
            vadEngine.init(appContext.getAssets(), cfg);
        } catch (Throwable t) {
            releaseInternal(false);
            dispatchError(
                    cb,
                    cfg.isCallbackOnMainThread(),
                    SpeechErrorCode.ERR_INIT_VAD_FAILED,
                    "VAD init failed: " + t.getMessage());
            return false;
        }

        asyncExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "LibSpeechMulti-Async");
            t.setDaemon(true);
            return t;
        });

        startWorkerThread();
        transitionState(SpeechState.IDLE);
        return true;
    }

    public synchronized boolean start() {
        if (!isInitialized()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "Engine is not initialized");
            return false;
        }
        if (config.getWorkMode() == SpeechWorkMode.ASR_ONLY) {
            return startAsr();
        }
        return startWakeup();
    }

    public synchronized void stop() {
        if (!isInitialized()) {
            return;
        }
        wakeupLoopEnabled = false;
        asrLoopEnabled = false;
        paused = false;
        forceStopListenFlag.set(false);
        resetVadAndPreRoll();
        stopMicInternal();
        audioQueue.clear();
        transitionState(SpeechState.IDLE);
    }

    public synchronized boolean startWakeup() {
        if (!isInitialized()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "Engine is not initialized");
            return false;
        }
        if (!config.isWakeupEnabled()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "Wakeup is disabled in ASR_ONLY mode");
            return false;
        }
        if (config.getAudioInputMode() == AudioInputMode.INTERNAL_MIC && !ensureMicStarted()) {
            return false;
        }
        audioQueue.clear();
        resetVadAndPreRoll();
        forceStopListenFlag.set(false);
        paused = false;
        asrLoopEnabled = false;
        wakeupLoopEnabled = true;
        transitionState(SpeechState.WAKEUP_STANDBY);
        return true;
    }

    public synchronized void stopWakeup() {
        stop();
    }

    public synchronized boolean startAsr() {
        if (!isInitialized()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "Engine is not initialized");
            return false;
        }
        if (!config.isAsrEnabled()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "ASR is disabled in WAKEUP_ONLY mode");
            return false;
        }
        if (state == SpeechState.RECOGNIZING) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "Already recognizing");
            return false;
        }
        if (config.getAudioInputMode() == AudioInputMode.INTERNAL_MIC && !ensureMicStarted()) {
            return false;
        }
        audioQueue.clear();
        resetVadAndPreRoll();
        forceStopListenFlag.set(false);
        paused = false;
        wakeupLoopEnabled = false;
        asrLoopEnabled = true;
        listenStartElapsedMs = SystemClock.elapsedRealtime();
        transitionState(SpeechState.LISTENING);
        return true;
    }

    public synchronized void stopAsr() {
        stop();
    }

    public synchronized void pause() {
        if (!isInitialized()) {
            return;
        }
        if (state == SpeechState.WAKEUP_STANDBY
                || state == SpeechState.LISTENING
                || state == SpeechState.RECOGNIZING) {
            paused = true;
            forceStopListenFlag.set(false);
            stopMicInternal();
            audioQueue.clear();
            resetVadAndPreRoll();
            transitionState(SpeechState.IDLE);
        }
    }

    public synchronized boolean resume() {
        if (!isInitialized()) {
            return false;
        }
        if (state == SpeechState.IDLE) {
            paused = false;
            if (asrLoopEnabled && config.isAsrEnabled()) {
                return startAsr();
            }
            if (wakeupLoopEnabled && config.isWakeupEnabled()) {
                return startWakeup();
            }
            return start();
        }
        return state == SpeechState.WAKEUP_STANDBY || state == SpeechState.LISTENING;
    }

    public synchronized boolean triggerAsrOnce() {
        if (!isInitialized()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "Engine is not initialized");
            return false;
        }
        if (!config.isAsrEnabled()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "ASR is disabled in WAKEUP_ONLY mode");
            return false;
        }
        if (state == SpeechState.RECOGNIZING) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "Already recognizing");
            return false;
        }
        if (config.getAudioInputMode() == AudioInputMode.INTERNAL_MIC && !ensureMicStarted()) {
            return false;
        }
        paused = false;
        asrLoopEnabled = false;
        audioQueue.clear();
        resetVadAndPreRoll();
        forceStopListenFlag.set(false);
        listenStartElapsedMs = SystemClock.elapsedRealtime();
        transitionState(SpeechState.LISTENING);
        return true;
    }

    public void stopListeningAndRecognize() {
        if (state == SpeechState.LISTENING) {
            forceStopListenFlag.set(true);
            enqueueAudio(new float[0]);
        }
    }

    public void feedFloat(float[] samples, int sampleRate) {
        SpeechState cur = state;
        if (switchingLanguage
                || (cur != SpeechState.WAKEUP_STANDBY && cur != SpeechState.LISTENING)
                || samples == null || samples.length == 0) {
            return;
        }
        float[] samples16k = (sampleRate == PcmConverter.TARGET_SAMPLE_RATE || sampleRate <= 0)
                ? samples
                : PcmConverter.resampleLinear(samples, sampleRate, PcmConverter.TARGET_SAMPLE_RATE);
        enqueueAudio(samples16k);
    }

    public boolean updateWakeupKeywords(String inlineKeywords) {
        if (!isInitialized() || !config.isWakeupEnabled()) {
            return false;
        }
        return senseVoiceEngine.updateWakeupKeywords(inlineKeywords);
    }

    public boolean updateCommandKeywords(String inlineKeywords) {
        if (!isInitialized() || !config.isAsrEnabled()) {
            return false;
        }
        return senseVoiceEngine.updateCommandKeywords(inlineKeywords);
    }

    public synchronized boolean switchLanguage(String isoCode, String wakeupKeywords, String commandKeywords) {
        if (!isInitialized()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "Engine is not initialized");
            return false;
        }
        SpeechState prevState = this.state;
        switchingLanguage = true;
        try {
            audioQueue.clear();
            boolean ok = senseVoiceEngine.switchLanguageInPlace(isoCode, wakeupKeywords, commandKeywords);
            if (!ok) {
                dispatchError(
                        SpeechErrorCode.ERR_SWITCH_LANGUAGE_FAILED,
                        "Failed to switch language to: " + isoCode);
                return false;
            }
            resetVadAndPreRoll();
            audioQueue.clear();
            if (prevState == SpeechState.LISTENING) {
                listenStartElapsedMs = SystemClock.elapsedRealtime();
            }
            return true;
        } catch (Throwable t) {
            dispatchError(
                    SpeechErrorCode.ERR_SWITCH_LANGUAGE_FAILED,
                    "Switch language error: " + t.getMessage());
            return false;
        } finally {
            switchingLanguage = false;
        }
    }

    public SpeechLanguage getCurrentLanguage() {
        return SpeechLanguage.fromCode(getCurrentLanguageCode());
    }

    public String getCurrentLanguageCode() {
        return isInitialized() ? senseVoiceEngine.getCurrentLanguageCode() : "";
    }

    public boolean isCallbackOnMainThread() {
        MultilingualSpeechConfig cfg = config;
        return cfg == null || cfg.isCallbackOnMainThread();
    }

    public void recognizePcmAsync(byte[] pcm16Le, int length, int sampleRate) {
        if (!isInitialized()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "Engine is not initialized");
            return;
        }
        if (!config.isAsrEnabled()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "ASR is disabled in WAKEUP_ONLY mode");
            return;
        }
        float[] floatSamples = PcmConverter.pcm16LeToFloat(pcm16Le, length);
        float[] samples16k = PcmConverter.resampleLinear(
                floatSamples, sampleRate, PcmConverter.TARGET_SAMPLE_RATE);
        submitOneShotCommand(samples16k);
    }

    public void recognizeWavFileAsync(String wavPath) {
        if (!isInitialized()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "Engine is not initialized");
            return;
        }
        if (!config.isAsrEnabled()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "ASR is disabled in WAKEUP_ONLY mode");
            return;
        }
        ExecutorService exec = asyncExecutor;
        if (exec == null || exec.isShutdown()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "Executor unavailable");
            return;
        }
        exec.execute(() -> {
            try {
                AsrResult result = senseVoiceEngine.decodeAndMatchCommand(PcmConverter.readWav16kMono(wavPath));
                dispatchAsrResult(result);
            } catch (IOException ioe) {
                dispatchError(SpeechErrorCode.ERR_RECOGNIZE_FAILED, "Read WAV failed: " + ioe.getMessage());
            } catch (Throwable t) {
                dispatchError(SpeechErrorCode.ERR_RECOGNIZE_FAILED, "Command decode failed: " + t.getMessage());
            }
        });
    }

    private void submitOneShotCommand(float[] samples16k) {
        ExecutorService exec = asyncExecutor;
        if (exec == null || exec.isShutdown()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "Executor unavailable");
            return;
        }
        exec.execute(() -> {
            try {
                dispatchAsrResult(senseVoiceEngine.decodeAndMatchCommand(samples16k));
            } catch (Throwable t) {
                dispatchError(SpeechErrorCode.ERR_RECOGNIZE_FAILED, "Command decode failed: " + t.getMessage());
            }
        });
    }

    public SpeechState getState() {
        return state;
    }

    public SpeechWorkMode getWorkMode() {
        MultilingualSpeechConfig cfg = config;
        return cfg == null ? null : cfg.getWorkMode();
    }

    public boolean isInitialized() {
        SpeechState s = state;
        return s != SpeechState.UNINITIALIZED && s != SpeechState.RELEASED;
    }

    public synchronized void release() {
        releaseInternal(true);
    }

    private void releaseInternal(boolean notifyReleased) {
        wakeupLoopEnabled = false;
        asrLoopEnabled = false;
        paused = false;
        switchingLanguage = false;
        forceStopListenFlag.set(false);
        stopMicInternal();
        stopWorkerThread();
        audioQueue.clear();
        resetVadAndPreRoll();

        if (asyncExecutor != null) {
            asyncExecutor.shutdownNow();
            asyncExecutor = null;
        }
        senseVoiceEngine.release();
        vadEngine.release();
        if (notifyReleased) {
            transitionState(SpeechState.RELEASED);
        }
    }

    private void resetVadAndPreRoll() {
        wakeupSpeechStarted = false;
        wakeupSpeechStartElapsedMs = 0L;
        speechStarted = false;
        speechStartElapsedMs = 0L;
        preRollBuffer.reset();
        vadEngine.reset();
    }

    private boolean ensureMicStarted() {
        synchronized (micLock) {
            if (recorderLoop != null && recorderLoop.isRunning()) {
                return true;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                    && appContext.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                dispatchError(SpeechErrorCode.ERR_PERMISSION_DENIED, "RECORD_AUDIO permission not granted");
                return false;
            }
            recorderLoop = new AudioRecorderLoop(config.getAudioSource(), new AudioRecorderLoop.FrameConsumer() {
                @Override
                public void onPcmFrame(short[] pcm, int readCount) {
                    SpeechState cur = state;
                    if (!switchingLanguage
                            && (cur == SpeechState.WAKEUP_STANDBY || cur == SpeechState.LISTENING)) {
                        enqueueAudio(PcmConverter.shortToFloat(pcm, readCount));
                    }
                }

                @Override
                public void onRecordError(int errorCode, String message) {
                    dispatchError(errorCode, message);
                }
            });
            return recorderLoop.start();
        }
    }

    private void stopMicInternal() {
        synchronized (micLock) {
            if (recorderLoop != null) {
                recorderLoop.stop();
                recorderLoop = null;
            }
        }
    }

    private void enqueueAudio(float[] samples) {
        if (!workerRunning) {
            return;
        }
        if (!audioQueue.offer(samples)) {
            audioQueue.poll();
            audioQueue.offer(samples);
        }
    }

    private void startWorkerThread() {
        workerRunning = true;
        workerThread = new Thread(this::workerLoop, "LibSpeechMulti-Worker");
        workerThread.start();
    }

    private void stopWorkerThread() {
        workerRunning = false;
        if (workerThread != null && workerThread != Thread.currentThread()) {
            workerThread.interrupt();
            try {
                workerThread.join(600);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            workerThread = null;
        }
    }

    private void workerLoop() {
        while (workerRunning) {
            float[] samples;
            try {
                samples = audioQueue.poll(100, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                if (!workerRunning) {
                    break;
                }
                continue;
            }

            if (switchingLanguage) {
                continue;
            }

            SpeechState cur = state;
            if (cur == SpeechState.WAKEUP_STANDBY) {
                handleWakeupFrame(samples);
            } else if (cur == SpeechState.LISTENING) {
                handleListeningFrame(samples);
            }
        }
    }

    private void handleWakeupFrame(float[] samples) {
        MultilingualSpeechConfig cfg = config;
        if (cfg == null) {
            return;
        }
        long now = SystemClock.elapsedRealtime();

        if (samples != null && samples.length > 0) {
            if (!wakeupSpeechStarted) {
                preRollBuffer.append(samples);
            }
            vadEngine.feed(samples);
        }

        if (!wakeupSpeechStarted && vadEngine.isSpeechDetected()) {
            wakeupSpeechStarted = true;
            wakeupSpeechStartElapsedMs = now;
        }

        VadEngine.VadSegment vadSeg = vadEngine.pollCompletedVadSegment();
        float maxWakeupSec = cfg.getMaxWakeupSpeechDurationSec();
        long maxWakeupMs = (long) (maxWakeupSec * 1000f);

        // 嘈杂环境或长对话下主动截断，防止待机态一直不结算
        if (vadSeg == null && wakeupSpeechStarted && (now - wakeupSpeechStartElapsedMs) >= maxWakeupMs) {
            vadSeg = vadEngine.flushAndPollAllVadSegment();
            if (vadSeg == null || vadSeg.samples.length == 0) {
                resetVadAndPreRoll();
                return;
            }
        }

        if (vadSeg == null || vadSeg.samples.length == 0) {
            return;
        }

        float[] preRoll = preRollBuffer.sliceBefore(vadSeg.startSample);
        float[] audioWithPreRoll = AudioPreRollBuffer.prepend(preRoll, vadSeg.samples);
        if (cfg.isDebug()) {
            Log.i(TAG, "VAD wakeup segment: start=" + vadSeg.startSample
                    + ", preRoll=" + preRoll.length + ", seg=" + vadSeg.samples.length);
        }
        resetVadAndPreRoll();

        float maxAllowedSamples = maxWakeupSec * 1.5f * PcmConverter.TARGET_SAMPLE_RATE;
        if (audioWithPreRoll.length > maxAllowedSamples) {
            if (cfg.isDebug()) {
                Log.i(TAG, "Skip wakeup decode: segment too long (" + audioWithPreRoll.length + " samples)");
            }
            return;
        }

        try {
            String langBefore = senseVoiceEngine.getCurrentLanguageCode();
            WakeupResult wakeup = senseVoiceEngine.decodeAndMatchWakeup(audioWithPreRoll, cfg.isCallbackOnWakeupMiss());
            if (wakeup != null) {
                if (switchingLanguage || !langBefore.equals(senseVoiceEngine.getCurrentLanguageCode())) {
                    return;
                }
                if (!wakeup.isMatched()) {
                    dispatchWakeup(wakeup);
                    while (audioQueue.size() > 3) {
                        audioQueue.poll();
                    }
                    return;
                }
                if (cfg.isDebug()) {
                    Log.i(TAG, "Wakeup hit: " + wakeup);
                }
                dispatchWakeup(wakeup);
                audioQueue.clear();
                if (!workerRunning || paused || state != SpeechState.WAKEUP_STANDBY) {
                    return;
                }
                if (!cfg.isAsrEnabled()) {
                    if (!cfg.isAutoResumeWakeupAfterAsr() || !wakeupLoopEnabled) {
                        wakeupLoopEnabled = false;
                        if (cfg.getAudioInputMode() == AudioInputMode.INTERNAL_MIC) {
                            stopMicInternal();
                        }
                        transitionState(SpeechState.IDLE);
                    }
                    return;
                }
                resetVadAndPreRoll();
                forceStopListenFlag.set(false);
                listenStartElapsedMs = SystemClock.elapsedRealtime();
                transitionState(SpeechState.LISTENING);
            } else {
                // 丢弃离线解码同步解码期间堆积的过期音频，仅保留最近约 300ms 缓冲
                while (audioQueue.size() > 3) {
                    audioQueue.poll();
                }
            }
        } catch (Throwable t) {
            dispatchError(SpeechErrorCode.ERR_RECOGNIZE_FAILED, "Wakeup decode error: " + t.getMessage());
        }
    }

    private void handleListeningFrame(float[] samples) {
        MultilingualSpeechConfig cfg = config;
        if (cfg == null) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        boolean forcedStop = forceStopListenFlag.getAndSet(false);

        if (samples != null && samples.length > 0) {
            if (!speechStarted) {
                preRollBuffer.append(samples);
            }
            vadEngine.feed(samples);
        }

        if (!speechStarted && vadEngine.isSpeechDetected()) {
            speechStarted = true;
            speechStartElapsedMs = now;
            dispatchSpeechStart();
        }

        VadEngine.VadSegment vadSeg = vadEngine.pollCompletedVadSegment();

        if (vadSeg == null && forcedStop) {
            vadSeg = vadEngine.flushAndPollAllVadSegment();
            if (vadSeg == null || vadSeg.samples.length == 0) {
                finishListeningWithoutSpeech(true);
                return;
            }
        }

        if (vadSeg == null && speechStarted) {
            long maxMs = (long) (cfg.getVadMaxSpeechDuration() * 1000f) + 1000L;
            if (now - speechStartElapsedMs >= maxMs) {
                vadSeg = vadEngine.flushAndPollAllVadSegment();
                if (vadSeg == null || vadSeg.samples.length == 0) {
                    resetVadAndPreRoll();
                    if (!asrLoopEnabled) {
                        finishListeningWithoutSpeech(true);
                        return;
                    }
                }
            }
        }

        if (vadSeg == null && !speechStarted && !asrLoopEnabled) {
            if (now - listenStartElapsedMs >= cfg.getWakeupListenTimeoutMs()) {
                finishListeningWithoutSpeech(true);
                return;
            }
        }

        if (vadSeg != null && vadSeg.samples.length > 0) {
            if (!speechStarted) {
                speechStarted = true;
                dispatchSpeechStart();
            }
            dispatchSpeechEnd();
            float[] preRoll = preRollBuffer.sliceBefore(vadSeg.startSample);
            float[] audioWithPreRoll = AudioPreRollBuffer.prepend(preRoll, vadSeg.samples);
            if (cfg.isDebug()) {
                Log.i(TAG, "VAD command segment: start=" + vadSeg.startSample
                        + ", preRoll=" + preRoll.length + ", seg=" + vadSeg.samples.length);
            }
            finalizeListeningCommand(audioWithPreRoll);
        }
    }

    private void finishListeningWithoutSpeech(boolean isTimeout) {
        resetVadAndPreRoll();
        audioQueue.clear();
        if (isTimeout) {
            dispatchAsrTimeout();
        }
        resumeOrIdleAfterSession();
    }

    private void finalizeListeningCommand(float[] audioWithPreRoll) {
        transitionState(SpeechState.RECOGNIZING);
        audioQueue.clear();
        try {
            String langBefore = senseVoiceEngine.getCurrentLanguageCode();
            AsrResult result = senseVoiceEngine.decodeAndMatchCommand(audioWithPreRoll);
            if (!switchingLanguage && langBefore.equals(senseVoiceEngine.getCurrentLanguageCode())) {
                dispatchAsrResult(result);
            }
        } catch (Throwable t) {
            dispatchError(SpeechErrorCode.ERR_RECOGNIZE_FAILED, "Command decode failed: " + t.getMessage());
        } finally {
            resetVadAndPreRoll();
            audioQueue.clear();
            resumeOrIdleAfterSession();
        }
    }

    private void resumeOrIdleAfterSession() {
        if (!workerRunning || state == SpeechState.RELEASED) {
            return;
        }
        MultilingualSpeechConfig cfg = config;
        if (paused || cfg == null) {
            if (cfg != null && cfg.getAudioInputMode() == AudioInputMode.INTERNAL_MIC) {
                stopMicInternal();
            }
            transitionState(SpeechState.IDLE);
            return;
        }
        if (asrLoopEnabled && cfg.isAsrEnabled()) {
            if (cfg.isAutoResumeWakeupAfterAsr()) {
                resetVadAndPreRoll();
                listenStartElapsedMs = SystemClock.elapsedRealtime();
                forceStopListenFlag.set(false);
                transitionState(SpeechState.LISTENING);
            } else {
                asrLoopEnabled = false;
                if (cfg.getAudioInputMode() == AudioInputMode.INTERNAL_MIC) {
                    stopMicInternal();
                }
                transitionState(SpeechState.IDLE);
            }
            return;
        }
        if (cfg.isAutoResumeWakeupAfterAsr() && wakeupLoopEnabled && cfg.isWakeupEnabled()) {
            transitionState(SpeechState.WAKEUP_STANDBY);
        } else {
            if (cfg.getAudioInputMode() == AudioInputMode.INTERNAL_MIC && !wakeupLoopEnabled) {
                stopMicInternal();
            }
            transitionState(SpeechState.IDLE);
        }
    }

    static List<String> checkMissingFiles(MultilingualSpeechConfig cfg) {
        List<String> missing = new ArrayList<>();
        checkFile(cfg.getSenseVoiceModelPath(), missing);
        checkFile(cfg.getSenseVoiceTokensPath(), missing);
        checkFile(cfg.getVadModelPath(), missing);
        if (cfg.isWakeupEnabled()
                && (cfg.getInlineWakeupKeywords() == null || cfg.getInlineWakeupKeywords().trim().isEmpty())) {
            checkFile(cfg.getWakeupKeywordsFilePath(), missing);
        }
        if (cfg.isAsrEnabled()
                && (cfg.getInlineCommandKeywords() == null || cfg.getInlineCommandKeywords().trim().isEmpty())) {
            checkFile(cfg.getCommandKeywordsFilePath(), missing);
        }
        return missing;
    }

    private static void checkFile(String path, List<String> missing) {
        if (path == null || path.trim().isEmpty()) {
            missing.add("<empty>");
            return;
        }
        File f = new File(path);
        if (!f.exists() || !f.isFile() || !f.canRead()) {
            missing.add(path);
        }
    }

    private void transitionState(SpeechState newState) {
        SpeechState old = this.state;
        if (old == newState) {
            return;
        }
        this.state = newState;
        SpeechCallback cb = this.callback;
        if (cb != null) {
            postToCallback(() -> cb.onStateChanged(old, newState));
        }
    }

    private void dispatchWakeup(WakeupResult result) {
        SpeechCallback cb = this.callback;
        if (cb != null) {
            postToCallback(() -> cb.onWakeup(result));
        }
    }

    private void dispatchSpeechStart() {
        SpeechCallback cb = this.callback;
        if (cb != null) {
            postToCallback(cb::onSpeechStart);
        }
    }

    private void dispatchSpeechEnd() {
        SpeechCallback cb = this.callback;
        if (cb != null) {
            postToCallback(cb::onSpeechEnd);
        }
    }

    private void dispatchAsrResult(AsrResult result) {
        SpeechCallback cb = this.callback;
        if (cb != null) {
            postToCallback(() -> cb.onAsrResult(result));
        }
    }

    private void dispatchAsrTimeout() {
        SpeechCallback cb = this.callback;
        if (cb != null) {
            postToCallback(cb::onAsrTimeout);
        }
    }

    private void dispatchError(int code, String message) {
        Log.e(TAG, "Error [" + code + "]: " + message);
        SpeechCallback cb = this.callback;
        MultilingualSpeechConfig cfg = this.config;
        dispatchError(cb, cfg == null || cfg.isCallbackOnMainThread(), code, message);
    }

    private void dispatchError(SpeechCallback cb, boolean onMain, int code, String message) {
        if (cb == null) {
            return;
        }
        if (onMain && Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(() -> cb.onError(code, message));
        } else {
            cb.onError(code, message);
        }
    }

    private void postToCallback(Runnable r) {
        MultilingualSpeechConfig cfg = this.config;
        boolean onMain = cfg == null || cfg.isCallbackOnMainThread();
        if (onMain && Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(r);
        } else {
            r.run();
        }
    }
}
