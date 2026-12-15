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

    private final KwsEngine kwsEngine = new KwsEngine();
    private final VadEngine vadEngine = new VadEngine();

    private volatile SpeechState state = SpeechState.UNINITIALIZED;
    private volatile SpeechConfig config;
    private volatile SpeechCallback callback;
    private volatile boolean wakeupLoopEnabled = false;
    private volatile boolean workerRunning = false;

    private final AtomicBoolean forceStopListenFlag = new AtomicBoolean(false);
    private volatile long listenStartElapsedMs = 0L;
    private volatile long speechStartElapsedMs = 0L;
    private volatile boolean speechStarted = false;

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
            Thread t = new Thread(r, "LibSpeech-Async");
            t.setDaemon(true);
            return t;
        });

        startWorkerThread();
        transitionState(SpeechState.IDLE);
        return true;
    }

    public synchronized boolean startWakeup() {
        if (!isInitialized()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "Engine is not initialized");
            return false;
        }
        if (config.getAudioInputMode() == AudioInputMode.INTERNAL_MIC && !ensureMicStarted()) {
            return false;
        }
        audioQueue.clear();
        kwsEngine.resetWakeup();
        vadEngine.reset();
        forceStopListenFlag.set(false);
        wakeupLoopEnabled = true;
        transitionState(SpeechState.WAKEUP_STANDBY);
        return true;
    }

    public synchronized void stopWakeup() {
        if (!isInitialized()) {
            return;
        }
        wakeupLoopEnabled = false;
        forceStopListenFlag.set(false);
        stopMicInternal();
        audioQueue.clear();
        kwsEngine.resetWakeup();
        vadEngine.reset();
        transitionState(SpeechState.IDLE);
    }

    public synchronized void pause() {
        if (!isInitialized()) {
            return;
        }
        if (state == SpeechState.WAKEUP_STANDBY || state == SpeechState.LISTENING) {
            stopMicInternal();
            audioQueue.clear();
            kwsEngine.resetWakeup();
            vadEngine.reset();
            transitionState(SpeechState.IDLE);
        }
    }

    public synchronized boolean resume() {
        if (!isInitialized()) {
            return false;
        }
        if (state == SpeechState.IDLE) {
            return startWakeup();
        }
        return state == SpeechState.WAKEUP_STANDBY || state == SpeechState.LISTENING;
    }

    public synchronized boolean triggerAsrOnce() {
        if (!isInitialized()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "Engine is not initialized");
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
        vadEngine.reset();
        forceStopListenFlag.set(false);
        listenStartElapsedMs = SystemClock.elapsedRealtime();
        speechStartElapsedMs = 0L;
        speechStarted = false;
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
        if (!isInitialized()) {
            return false;
        }
        return kwsEngine.updateWakeupKeywords(inlineKeywords);
    }

    public boolean updateCommandKeywords(String inlineKeywords) {
        if (!isInitialized()) {
            return false;
        }
        return kwsEngine.updateCommandKeywords(inlineKeywords);
    }

    public void recognizePcmAsync(byte[] pcm16Le, int length, int sampleRate) {
        if (!isInitialized()) {
            dispatchError(SpeechErrorCode.ERR_INVALID_STATE, "Engine is not initialized");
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

    public boolean isInitialized() {
        SpeechState s = state;
        return s != SpeechState.UNINITIALIZED && s != SpeechState.RELEASED;
    }

    public synchronized void release() {
        releaseInternal(true);
    }

    private void releaseInternal(boolean notifyReleased) {
        wakeupLoopEnabled = false;
        forceStopListenFlag.set(false);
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

    private void stopMicInternal() {
        if (recorderLoop != null) {
            recorderLoop.stop();
            recorderLoop = null;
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
        if (workerThread != null) {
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
                vadEngine.reset();
                forceStopListenFlag.set(false);
                listenStartElapsedMs = SystemClock.elapsedRealtime();
                speechStartElapsedMs = 0L;
                speechStarted = false;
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
                finishListeningWithoutSpeech(true);
                return;
            }
        }

        if (segment == null && speechStarted) {
            long maxMs = (long) (config.getVadMaxSpeechDuration() * 1000f) + 1000L;
            if (now - speechStartElapsedMs >= maxMs) {
                segment = vadEngine.flushAndPollAll();
            }
        }

        if (segment == null && !speechStarted) {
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
            decodeSegment(segment);
        }
    }

    private void finishListeningWithoutSpeech(boolean isTimeout) {
        vadEngine.reset();
        kwsEngine.resetWakeup();
        audioQueue.clear();
        speechStarted = false;
        if (isTimeout) {
            dispatchAsrTimeout();
        }
        resumeOrIdleAfterSession();
    }

    private void decodeSegment(float[] segment) {
        transitionState(SpeechState.RECOGNIZING);
        audioQueue.clear();
        try {
            AsrResult result = kwsEngine.recognizeCommandSegment(segment);
            if (config != null && config.isDebug()) {
                Log.d(TAG, "Command result: " + result);
            }
            dispatchAsrResult(result);
        } catch (Throwable t) {
            dispatchError(SpeechErrorCode.ERR_RECOGNIZE_FAILED, "Command decode failed: " + t.getMessage());
        } finally {
            vadEngine.reset();
            kwsEngine.resetWakeup();
            audioQueue.clear();
            speechStarted = false;
            resumeOrIdleAfterSession();
        }
    }

    private void resumeOrIdleAfterSession() {
        if (!workerRunning || state == SpeechState.RELEASED) {
            return;
        }
        SpeechConfig cfg = config;
        if (cfg != null && cfg.isAutoResumeWakeupAfterAsr() && wakeupLoopEnabled) {
            transitionState(SpeechState.WAKEUP_STANDBY);
        } else {
            if (cfg != null && cfg.getAudioInputMode() == AudioInputMode.INTERNAL_MIC && !wakeupLoopEnabled) {
                stopMicInternal();
            }
            transitionState(SpeechState.IDLE);
        }
    }

    private static List<String> checkMissingFiles(SpeechConfig cfg) {
        List<String> missing = new ArrayList<>();
        String[] paths = new String[] {
                cfg.getKwsEncoderPath(),
                cfg.getKwsDecoderPath(),
                cfg.getKwsJoinerPath(),
                cfg.getKwsTokensPath(),
                cfg.getVadModelPath()
        };
        for (String p : paths) {
            checkFile(p, missing);
        }
        if (cfg.getInlineWakeupKeywords() == null || cfg.getInlineWakeupKeywords().trim().isEmpty()) {
            checkFile(cfg.getWakeupKeywordsFilePath(), missing);
        }
        if (cfg.getInlineCommandKeywords() == null || cfg.getInlineCommandKeywords().trim().isEmpty()) {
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
