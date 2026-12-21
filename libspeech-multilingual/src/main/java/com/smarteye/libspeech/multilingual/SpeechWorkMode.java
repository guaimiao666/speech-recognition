package com.smarteye.libspeech.multilingual;

/** SDK 工作模式。 */
public enum SpeechWorkMode {
    /** 唤醒待机 + 唤醒后识别固定命令词（默认）。 */
    WAKEUP_AND_ASR(true, true),
    /** 仅多语种语音唤醒。 */
    WAKEUP_ONLY(true, false),
    /** 仅多语种固定命令词识别（跳过唤醒词检测）。 */
    ASR_ONLY(false, true);

    private final boolean wakeupEnabled;
    private final boolean asrEnabled;

    SpeechWorkMode(boolean wakeupEnabled, boolean asrEnabled) {
        this.wakeupEnabled = wakeupEnabled;
        this.asrEnabled = asrEnabled;
    }

    public boolean isWakeupEnabled() {
        return wakeupEnabled;
    }

    public boolean isAsrEnabled() {
        return asrEnabled;
    }
}
