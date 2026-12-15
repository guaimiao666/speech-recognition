package com.smarteye.libspeech;

/** 语音引擎运行状态。 */
public enum SpeechState {
    UNINITIALIZED,
    IDLE,
    WAKEUP_STANDBY,
    LISTENING,
    RECOGNIZING,
    RELEASED
}
