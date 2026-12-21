package com.smarteye.libspeech.multilingual;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.smarteye.libspeech.multilingual.internal.MultilingualSpeechPipeline;
import com.smarteye.libspeech.multilingual.internal.PcmConverter;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 独立多语种离线语音唤醒与固定命令词识别 SDK 入口（基于 TEN-VAD + 300ms Pre-roll + Whisper-tiny int8）。
 * 与轻量级中英 KWS 模块 {@code :libspeech} 完全解耦，支持运行时毫秒级语种热切换。
 */
public final class MultilingualSpeechEngine {

    public interface InitListener {
        void onInitResult(boolean success);
    }

    private static volatile MultilingualSpeechEngine sInstance;

    private final MultilingualSpeechPipeline pipeline = new MultilingualSpeechPipeline();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService initExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "LibSpeechMulti-Init");
        t.setDaemon(true);
        return t;
    });

    public MultilingualSpeechEngine() {
    }

    public static MultilingualSpeechEngine getInstance() {
        if (sInstance == null) {
            synchronized (MultilingualSpeechEngine.class) {
                if (sInstance == null) {
                    sInstance = new MultilingualSpeechEngine();
                }
            }
        }
        return sInstance;
    }

    /** 同步初始化（会加载 Whisper-tiny int8 模型，建议在子线程调用）。 */
    public boolean init(Context context, MultilingualSpeechConfig config, SpeechCallback callback) {
        return pipeline.init(context, config, callback);
    }

    /** 异步初始化（推荐）。 */
    public void initAsync(
            final Context context,
            final MultilingualSpeechConfig config,
            final SpeechCallback callback,
            final InitListener initListener) {
        initExecutor.execute(() -> {
            boolean ok = pipeline.init(context, config, callback);
            notifyListener(initListener, config == null || config.isCallbackOnMainThread(), ok);
        });
    }

    /** 按当前 {@link MultilingualSpeechConfig#getWorkMode()} 启动监听流程。 */
    public boolean start() {
        return pipeline.start();
    }

    /** 停止当前监听与内部录音，回到 IDLE。 */
    public void stop() {
        pipeline.stop();
    }

    public boolean startWakeup() {
        return pipeline.startWakeup();
    }

    public void stopWakeup() {
        pipeline.stopWakeup();
    }

    public boolean startAsr() {
        return pipeline.startAsr();
    }

    public void stopAsr() {
        pipeline.stopAsr();
    }

    public void pause() {
        pipeline.pause();
    }

    public boolean resume() {
        return pipeline.resume();
    }

    public boolean triggerAsrOnce() {
        return pipeline.triggerAsrOnce();
    }

    public void stopListeningAndRecognize() {
        pipeline.stopListeningAndRecognize();
    }

    public void feedPcm16(byte[] pcm16Le, int length, int sampleRate) {
        if (pcm16Le == null || length <= 1) {
            return;
        }
        pipeline.feedFloat(PcmConverter.pcm16LeToFloat(pcm16Le, length), sampleRate);
    }

    public void feedPcmShort(short[] pcm, int length, int sampleRate) {
        if (pcm == null || length <= 0) {
            return;
        }
        pipeline.feedFloat(PcmConverter.shortToFloat(pcm, length), sampleRate);
    }

    public void feedPcmFloat(float[] samples, int sampleRate) {
        pipeline.feedFloat(samples, sampleRate);
    }

    /** 运行时热更新唤醒词（支持自然文本、| 别名、@Tag、#threshold 单独阈值）。 */
    public boolean updateWakeupKeywords(String inlineKeywords) {
        return pipeline.updateWakeupKeywords(inlineKeywords);
    }

    /** 运行时热更新命令词（支持自然文本、| 别名、@Tag、#threshold 单独阈值）。 */
    public boolean updateCommandKeywords(String inlineKeywords) {
        return pipeline.updateCommandKeywords(inlineKeywords);
    }

    public void recognizePcmAsync(byte[] pcm16Le, int length, int sampleRate) {
        pipeline.recognizePcmAsync(pcm16Le, length, sampleRate);
    }

    public void recognizeWavFileAsync(String wavFilePath) {
        pipeline.recognizeWavFileAsync(wavFilePath);
    }

    /** 返回当前激活的语种枚举（若使用自定义 ISO 代码且不在枚举内，可能返回 null）。 */
    public SpeechLanguage getCurrentLanguage() {
        return pipeline.getCurrentLanguage();
    }

    /** 返回当前激活的 ISO-639-1 语种代码（未初始化时返回空串）。 */
    public String getCurrentLanguageCode() {
        return pipeline.getCurrentLanguageCode();
    }

    /** 同步运行时切换语种（免重载 Whisper ONNX 模型）。词表参数传 null 表示保留当前词表。 */
    public boolean switchLanguage(SpeechLanguage language, String wakeupKeywords, String commandKeywords) {
        if (language == null) {
            return false;
        }
        return pipeline.switchLanguage(language.getCode(), wakeupKeywords, commandKeywords);
    }

    /** 异步运行时切换语种（免重载 Whisper ONNX 模型）。 */
    public void switchLanguageAsync(
            final SpeechLanguage language,
            final String wakeupKeywords,
            final String commandKeywords,
            final InitListener listener) {
        initExecutor.execute(() -> {
            boolean ok = language != null
                    && pipeline.switchLanguage(language.getCode(), wakeupKeywords, commandKeywords);
            notifyListener(listener, pipeline.isCallbackOnMainThread(), ok);
        });
    }

    /** 按任意 Whisper ISO-639-1 代码同步切换语种（如 "pl", "nl", "uk"）。 */
    public boolean switchLanguageByCode(String isoCode, String wakeupKeywords, String commandKeywords) {
        return pipeline.switchLanguage(isoCode, wakeupKeywords, commandKeywords);
    }

    /** 按任意 Whisper ISO-639-1 代码异步切换语种。 */
    public void switchLanguageByCodeAsync(
            final String isoCode,
            final String wakeupKeywords,
            final String commandKeywords,
            final InitListener listener) {
        initExecutor.execute(() -> {
            boolean ok = pipeline.switchLanguage(isoCode, wakeupKeywords, commandKeywords);
            notifyListener(listener, pipeline.isCallbackOnMainThread(), ok);
        });
    }

    public SpeechState getState() {
        return pipeline.getState();
    }

    public SpeechWorkMode getWorkMode() {
        return pipeline.getWorkMode();
    }

    public boolean isInitialized() {
        return pipeline.isInitialized();
    }

    public void release() {
        pipeline.release();
    }

    private void notifyListener(InitListener listener, boolean onMain, boolean ok) {
        if (listener == null) {
            return;
        }
        if (onMain && Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(() -> listener.onInitResult(ok));
        } else {
            listener.onInitResult(ok);
        }
    }
}
