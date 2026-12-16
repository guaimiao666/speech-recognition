package com.smarteye.libspeech;

/** 语音引擎工作模式。 */
public enum SpeechWorkMode {
    /** 语音唤醒 + 固定命令词识别（默认）：唤醒命中后自动进入 TEN-VAD 端点检测与命令词识别 */
    WAKEUP_AND_ASR,
    /** 仅使用语音唤醒：仅加载唤醒词流（不加载命令词表与 TEN-VAD），命中后仅回调 onWakeup */
    WAKEUP_ONLY,
    /** 仅使用语音识别：仅加载命令词表与 TEN-VAD（不加载唤醒词流），支持持续监听识别、单次识别与离线音频识别 */
    ASR_ONLY;

    public boolean isWakeupEnabled() {
        return this != ASR_ONLY;
    }

    public boolean isAsrEnabled() {
        return this != WAKEUP_ONLY;
    }
}
