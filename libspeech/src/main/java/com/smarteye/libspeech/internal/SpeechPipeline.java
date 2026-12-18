package com.smarteye.libspeech.internal;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.smarteye.libspeech.AsrResult;
import com.smarteye.libspeech.AudioInputMode;
import com.smarteye.libspeech.ModelSource;
import com.smarteye.libspeech.SpeechCallback;
import com.smarteye.libspeech.SpeechConfig;
import com.smarteye.libspeech.SpeechErrorCode;
import com.smarteye.libspeech.SpeechState;
import com.smarteye.libspeech.SpeechWorkMode;
import com.smarteye.libspeech.WakeupResult;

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
 * 语音唤醒（KWS）-> 端点检测（TEN-VAD）-> 固定命令词解码（KWS）调度状态机。
 */
public final class SpeechPipeline {

    private static final String TAG = "LibSpeech";
    private static final int AUDIO_QUEUE_CAPACITY = 64;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ArrayBlockingQueue<float[]> audioQueue = new ArrayBlockingQueue<>(AUDIO_QUEUE_CAPACITY);
    private final Object micLock = new Object();

    private final KwsEngine kwsEngine = new KwsEngine();
    private final VadEngine vadEngine = new VadEngine();

    private volatile SpeechState state = SpeechState.UNINITIALIZED;
    private volatile SpeechConfig config;
    private volatile SpeechCallback callback;
    private volatile boolean wakeupLoopEnabled = false;
    private volatile boolean asrLoopEnabled = false;
    private volatile boolean paused = false;
    private volatile boolean workerRunning = false;

    private final AtomicBoolean forceStopListenFlag = new AtomicBoolean(false);
    private volatile long listenStartElapsedMs = 0L;
    private volatile long speechStartElapsedMs = 0L;
    private volatile boolean speechStarted = false;
    private volatile long listeningSamplesCount = 0L;

    private Context appContext;
    private AudioRecorderLoop recorderLoop;
    private Thread workerThread;
    private ExecutorService asyncExecutor;

    public synchronized boolean init(Context context, SpeechConfig cfg, SpeechCallback cb) {
        if (context == null || cfg == null) {
            dispatchError(cb, true, SpeechErrorCode.ERR_INVALID_CONFIG, "Context or SpeechConfig is null");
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
            kwsEngine.init(appContext, cfg);
        } catch (Throwable t) {
            releaseInternal(false);
            dispatchError(
                    cb,
                    cfg.isCallbackOnMainThread(),
                    SpeechErrorCode.ERR_INIT_KWS_FAILED,
                    "KWS init failed: " + t.getMessage());
            return false;
        }

        if (cfg.isAsrEnabled()) {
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
        }

        asyncExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "LibSpeech-Async");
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
        speechStarted = false;
        listeningSamplesCount = 0L;
        stopMicInternal();
        audioQueue.clear();
        kwsEngine.resetWakeup();
        kwsEngine.resetCommand();
        vadEngine.reset();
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
        kwsEngine.resetWakeup();
        kwsEngine.resetCommand();
        vadEngine.reset();
        forceStopListenFlag.set(false);
        speechStarted = false;
        listeningSamplesCount = 0L;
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
        kwsEngine.resetCommand();
        vadEngine.reset();
        forceStopListenFlag.set(false);
        paused = false;
        wakeupLoopEnabled = false;
        asrLoopEnabled = true;
        listenStartElapsedMs = SystemClock.elapsedRealtime();
        speechStartElapsedMs = 0L;
        speechStarted = false;
        listeningSamplesCount = 0L;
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
            speechStarted = false;
            listeningSamplesCount = 0L;
            stopMicInternal();
            audioQueue.clear();
            kwsEngine.resetWakeup();
            kwsEngine.resetCommand();
            vadEngine.reset();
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
        kwsEngine.resetCommand();
        vadEngine.reset();
        forceStopListenFlag.set(false);
        listenStartElapsedMs = SystemClock.elapsedRealtime();
        speechStartElapsedMs = 0L;
        speechStarted = false;
        listeningSamplesCount = 0L;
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
        if ((cur != SpeechState.WAKEUP_STANDBY && cur != SpeechState.LISTENING)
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
        return kwsEngine.updateWakeupKeywords(inlineKeywords);
    }

    public boolean updateCommandKeywords(String inlineKeywords) {
        if (!isInitialized() || !config.isAsrEnabled()) {
            return false;
        }
        return kwsEngine.updateCommandKeywords(inlineKeywords);
    }

    public String convertKeywords(String rawKeywords) {
        if (!isInitialized()) {
            return "";
        }
        return kwsEngine.convertKeywords(rawKeywords);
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
                AsrResult result = kwsEngine.recognizeCommandSegment(PcmConverter.readWav16kMono(wavPath));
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
                dispatchAsrResult(kwsEngine.recognizeCommandSegment(samples16k));
            } catch (Throwable t) {
                dispatchError(SpeechErrorCode.ERR_RECOGNIZE_FAILED, "Command decode failed: " + t.getMessage());
            }
        });
    }

    public SpeechState getState() {
        return state;
    }

    public SpeechWorkMode getWorkMode() {
        SpeechConfig cfg = config;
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
        forceStopListenFlag.set(false);
        speechStarted = false;
        listeningSamplesCount = 0L;
        stopMicInternal();
        stopWorkerThread();
        audioQueue.clear();

        if (asyncExecutor != null) {
            asyncExecutor.shutdownNow();
            asyncExecutor = null;
        }
        kwsEngine.release();
        vadEngine.release();
        if (notifyReleased) {
            transitionState(SpeechState.RELEASED);
        }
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
                    if (cur == SpeechState.WAKEUP_STANDBY || cur == SpeechState.LISTENING) {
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
        workerThread = new Thread(this::workerLoop, "LibSpeech-Worker");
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

            SpeechState cur = state;
            if (cur == SpeechState.WAKEUP_STANDBY) {
                if (samples != null && samples.length > 0) {
                    handleWakeupFrame(samples);
                }
            } else if (cur == SpeechState.LISTENING) {
                handleListeningFrame(samples);
            }
        }
    }

    private void handleWakeupFrame(float[] samples) {
        try {
            WakeupResult wakeup = kwsEngine.acceptAndDetectWakeup(samples);
            if (wakeup != null) {
                if (config.isDebug()) {
                    Log.d(TAG, "Wakeup detected: " + wakeup.getKeyword());
                }
                dispatchWakeup(wakeup);
                audioQueue.clear();
                if (!workerRunning || paused || state != SpeechState.WAKEUP_STANDBY) {
                    return;
                }
                SpeechConfig cfg = config;
                if (cfg != null && !cfg.isAsrEnabled()) {
                    if (!cfg.isAutoResumeWakeupAfterAsr() || !wakeupLoopEnabled) {
                        wakeupLoopEnabled = false;
                        if (cfg.getAudioInputMode() == AudioInputMode.INTERNAL_MIC) {
                            stopMicInternal();
                        }
                        transitionState(SpeechState.IDLE);
                    }
                    return;
                }
                vadEngine.reset();
                kwsEngine.resetCommand();
                forceStopListenFlag.set(false);
                listenStartElapsedMs = SystemClock.elapsedRealtime();
                speechStartElapsedMs = 0L;
                speechStarted = false;
                listeningSamplesCount = 0L;
                transitionState(SpeechState.LISTENING);
            }
        } catch (Throwable t) {
            dispatchError(SpeechErrorCode.ERR_RECOGNIZE_FAILED, "KWS decode error: " + t.getMessage());
        }
    }

    private void handleListeningFrame(float[] samples) {
        long now = SystemClock.elapsedRealtime();
        boolean forcedStop = forceStopListenFlag.getAndSet(false);

        if (samples != null && samples.length > 0) {
            listeningSamplesCount += samples.length;
            long decodeStartMs = SystemClock.elapsedRealtime();
            String hitKeyword;
            try {
                hitKeyword = kwsEngine.acceptAndDetectCommand(samples);
            } catch (Throwable t) {
                dispatchError(SpeechErrorCode.ERR_RECOGNIZE_FAILED, "Command decode failed: " + t.getMessage());
                resetAfterListeningSession();
                return;
            }
            if (hitKeyword != null && !hitKeyword.isEmpty()) {
                long audioDurationMs = (listeningSamplesCount * 1000L) / PcmConverter.TARGET_SAMPLE_RATE;
                long inferenceMs = Math.max(0L, SystemClock.elapsedRealtime() - decodeStartMs);
                completeStreamingCommandHit(hitKeyword, audioDurationMs, inferenceMs);
                return;
            }
            vadEngine.feed(samples);
        }

        if (!speechStarted && vadEngine.isSpeechDetected()) {
            speechStarted = true;
            speechStartElapsedMs = now;
            dispatchSpeechStart();
        }

        float[] segment = vadEngine.pollCompletedSegment();

        if (segment == null && forcedStop) {
            segment = vadEngine.flushAndPollAll();
            if (segment == null || segment.length == 0) {
                if (tryFlushListeningCommandOnNoSegment()) {
                    return;
                }
                finishListeningWithoutSpeech(true);
                return;
            }
        }

        if (segment == null && speechStarted) {
            long maxMs = (long) (config.getVadMaxSpeechDuration() * 1000f) + 1000L;
            if (now - speechStartElapsedMs >= maxMs) {
                segment = vadEngine.flushAndPollAll();
                if (segment == null || segment.length == 0) {
                    if (tryFlushListeningCommandOnNoSegment()) {
                        return;
                    }
                    speechStarted = false;
                    speechStartElapsedMs = 0L;
                    listeningSamplesCount = 0L;
                    vadEngine.reset();
                    kwsEngine.resetCommand();
                    if (!asrLoopEnabled) {
                        finishListeningWithoutSpeech(true);
                        return;
                    }
                }
            }
        }

        if (segment == null && !speechStarted && !asrLoopEnabled) {
            if (now - listenStartElapsedMs >= config.getWakeupListenTimeoutMs()) {
                finishListeningWithoutSpeech(true);
                return;
            }
        }

        if (segment != null && segment.length > 0) {
            if (!speechStarted) {
                speechStarted = true;
                dispatchSpeechStart();
            }
            dispatchSpeechEnd();
            finalizeListeningCommand(segment);
        }
    }

    private void finishListeningWithoutSpeech(boolean isTimeout) {
        vadEngine.reset();
        kwsEngine.resetCommand();
        kwsEngine.resetWakeup();
        audioQueue.clear();
        speechStarted = false;
        listeningSamplesCount = 0L;
        if (isTimeout) {
            dispatchAsrTimeout();
        }
        resumeOrIdleAfterSession();
    }

    private boolean tryFlushListeningCommandOnNoSegment() {
        if (listeningSamplesCount <= 0L) {
            return false;
        }
        long decodeStartMs = SystemClock.elapsedRealtime();
        try {
            String matched = kwsEngine.flushCommandStream();
            if (matched != null && !matched.isEmpty()) {
                long audioDurationMs = (listeningSamplesCount * 1000L) / PcmConverter.TARGET_SAMPLE_RATE;
                long inferenceMs = Math.max(0L, SystemClock.elapsedRealtime() - decodeStartMs);
                completeStreamingCommandHit(matched, audioDurationMs, inferenceMs);
                return true;
            }
        } catch (Throwable t) {
            dispatchError(SpeechErrorCode.ERR_RECOGNIZE_FAILED, "Command decode failed: " + t.getMessage());
            resetAfterListeningSession();
            return true;
        }
        return false;
    }

    private void completeStreamingCommandHit(String keyword, long audioDurationMs, long inferenceMs) {
        if (!speechStarted) {
            speechStarted = true;
            dispatchSpeechStart();
        }
        dispatchSpeechEnd();
        transitionState(SpeechState.RECOGNIZING);
        audioQueue.clear();
        AsrResult result = new AsrResult(keyword, audioDurationMs, inferenceMs);
        if (config != null && config.isDebug()) {
            Log.d(TAG, "Command result: " + result);
        }
        dispatchAsrResult(result);
        resetAfterListeningSession();
    }

    private void finalizeListeningCommand(float[] segment) {
        transitionState(SpeechState.RECOGNIZING);
        audioQueue.clear();
        long audioDurationMs = (segment.length * 1000L) / PcmConverter.TARGET_SAMPLE_RATE;
        long startMs = SystemClock.elapsedRealtime();
        try {
            String matched = kwsEngine.flushCommandStream();
            AsrResult result = new AsrResult(
                    matched,
                    audioDurationMs,
                    Math.max(0L, SystemClock.elapsedRealtime() - startMs));
            if (config != null && config.isDebug()) {
                Log.d(TAG, "Command result: " + result);
            }
            dispatchAsrResult(result);
        } catch (Throwable t) {
            dispatchError(SpeechErrorCode.ERR_RECOGNIZE_FAILED, "Command decode failed: " + t.getMessage());
        } finally {
            resetAfterListeningSession();
        }
    }

    private void resetAfterListeningSession() {
        vadEngine.reset();
        kwsEngine.resetCommand();
        kwsEngine.resetWakeup();
        audioQueue.clear();
        speechStarted = false;
        listeningSamplesCount = 0L;
        resumeOrIdleAfterSession();
    }

    private void resumeOrIdleAfterSession() {
        if (!workerRunning || state == SpeechState.RELEASED) {
            return;
        }
        SpeechConfig cfg = config;
        if (paused || cfg == null) {
            if (cfg != null && cfg.getAudioInputMode() == AudioInputMode.INTERNAL_MIC) {
                stopMicInternal();
            }
            transitionState(SpeechState.IDLE);
            return;
        }
        if (asrLoopEnabled && cfg.isAsrEnabled()) {
            if (cfg.isAutoResumeWakeupAfterAsr()) {
                kwsEngine.resetCommand();
                listenStartElapsedMs = SystemClock.elapsedRealtime();
                speechStartElapsedMs = 0L;
                speechStarted = false;
                listeningSamplesCount = 0L;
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

    static List<String> checkMissingFiles(SpeechConfig cfg) {
        List<String> missing = new ArrayList<>();
        String[] kwsPaths = new String[] {
                cfg.getKwsEncoderPath(),
                cfg.getKwsDecoderPath(),
                cfg.getKwsJoinerPath(),
                cfg.getKwsTokensPath()
        };
        for (String p : kwsPaths) {
            checkFile(p, missing);
        }
        if (cfg.isWakeupEnabled()
                && (cfg.getInlineWakeupKeywords() == null || cfg.getInlineWakeupKeywords().trim().isEmpty())) {
            checkFile(cfg.getWakeupKeywordsFilePath(), missing);
        }
        if (cfg.isAsrEnabled()) {
            checkFile(cfg.getVadModelPath(), missing);
            if (cfg.getInlineCommandKeywords() == null || cfg.getInlineCommandKeywords().trim().isEmpty()) {
                checkFile(cfg.getCommandKeywordsFilePath(), missing);
            }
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
            postCallback(() -> cb.onStateChanged(old, newState));
        }
    }

    private void dispatchWakeup(WakeupResult result) {
        SpeechCallback cb = this.callback;
        if (cb != null) {
            postCallback(() -> cb.onWakeup(result));
        }
    }

    private void dispatchSpeechStart() {
        SpeechCallback cb = this.callback;
        if (cb != null) {
            postCallback(cb::onSpeechStart);
        }
    }

    private void dispatchSpeechEnd() {
        SpeechCallback cb = this.callback;
        if (cb != null) {
            postCallback(cb::onSpeechEnd);
        }
    }

    private void dispatchAsrResult(AsrResult result) {
        SpeechCallback cb = this.callback;
        if (cb != null) {
            postCallback(() -> cb.onAsrResult(result));
        }
    }

    private void dispatchAsrTimeout() {
        SpeechCallback cb = this.callback;
        if (cb != null) {
            postCallback(cb::onAsrTimeout);
        }
    }

    private void dispatchError(int code, String message) {
        SpeechConfig cfg = this.config;
        boolean onMain = cfg == null || cfg.isCallbackOnMainThread();
        dispatchError(this.callback, onMain, code, message);
    }

    private void dispatchError(SpeechCallback cb, boolean onMain, int code, String message) {
        Log.e(TAG, "Error [" + code + "]: " + message);
        if (cb == null) {
            return;
        }
        if (onMain && Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(() -> cb.onError(code, message));
        } else {
            cb.onError(code, message);
        }
    }

    private void postCallback(Runnable action) {
        SpeechConfig cfg = this.config;
        boolean onMain = cfg == null || cfg.isCallbackOnMainThread();
        if (onMain && Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(action);
        } else {
            action.run();
        }
    }
}
