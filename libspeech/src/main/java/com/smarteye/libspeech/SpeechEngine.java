package com.smarteye.libspeech;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.smarteye.libspeech.internal.PcmConverter;
import com.smarteye.libspeech.internal.SpeechPipeline;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 离线语音唤醒与固定命令词识别 SDK 核心入口（基于 KWS + TEN-VAD 双词表架构）。
 */
public final class SpeechEngine {

    public interface InitListener {
        void onInitResult(boolean success);
    }

    private static volatile SpeechEngine sInstance;

    private final SpeechPipeline pipeline = new SpeechPipeline();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService initExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "LibSpeech-Init");
        t.setDaemon(true);
        return t;
    });

    public SpeechEngine() {
    }

    public static SpeechEngine getInstance() {
        if (sInstance == null) {
            synchronized (SpeechEngine.class) {
                if (sInstance == null) {
                    sInstance = new SpeechEngine();
                }
            }
        }
        return sInstance;
    }

    /** 同步初始化（会加载模型，建议在子线程调用）。 */
    public boolean init(Context context, SpeechConfig config, SpeechCallback callback) {
        return pipeline.init(context, config, callback);
    }

    /** 异步初始化（推荐，使用默认内置 assets 模型时 config 可传 {@link SpeechConfig#createDefault()}）。 */
    public void initAsync(
            final Context context,
            final SpeechConfig config,
            final SpeechCallback callback,
            final InitListener initListener) {
        initExecutor.execute(() -> {
            boolean ok = pipeline.init(context, config, callback);
            if (initListener != null) {
                boolean onMain = config == null || config.isCallbackOnMainThread();
                if (onMain && Looper.myLooper() != Looper.getMainLooper()) {
                    mainHandler.post(() -> initListener.onInitResult(ok));
                } else {
                    initListener.onInitResult(ok);
                }
            }
        });
    }

    /** 按当前 {@link SpeechConfig#getWorkMode()} 启动默认监听流程。 */
    public boolean start() {
        return pipeline.start();
    }

    /** 停止当前监听（唤醒待机或持续语音识别）与内部录音，回到 IDLE。 */
    public void stop() {
        pipeline.stop();
    }

    public boolean startWakeup() {
        return pipeline.startWakeup();
    }

    public void stopWakeup() {
        pipeline.stopWakeup();
    }

    /** 启动持续语音识别监听（跳过唤醒，直接由 TEN-VAD 连续切分说话并匹配命令词）。 */
    public boolean startAsr() {
        return pipeline.startAsr();
    }

    /** 停止持续语音识别监听与内部录音，回到 IDLE。 */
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

    /** 运行时热更新唤醒词（支持直接传中文、英文、中英混合、数字拼音或原始音素，多条用 \n 或 / 分隔），返回是否成功。 */
    public boolean updateWakeupKeywords(String inlineKeywords) {
        return pipeline.updateWakeupKeywords(inlineKeywords);
    }

    /** 运行时热更新命令词（支持直接传中文、英文、中英混合、数字拼音或原始音素，多条用 \n 或 / 分隔），返回是否成功。 */
    public boolean updateCommandKeywords(String inlineKeywords) {
        return pipeline.updateCommandKeywords(inlineKeywords);
    }

    /** 将中文、英文或数字拼音词组转换为底层 KWS 音素规则（失败或未初始化返回空字符串）。 */
    public String convertKeywords(String rawKeywords) {
        return pipeline.convertKeywords(rawKeywords);
    }

    public void recognizePcmAsync(byte[] pcm16Le, int length, int sampleRate) {
        pipeline.recognizePcmAsync(pcm16Le, length, sampleRate);
    }

    public void recognizeWavFileAsync(String wavFilePath) {
        pipeline.recognizeWavFileAsync(wavFilePath);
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
}
