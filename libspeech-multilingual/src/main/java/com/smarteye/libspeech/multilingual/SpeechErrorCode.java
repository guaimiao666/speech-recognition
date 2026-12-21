package com.smarteye.libspeech.multilingual;

/** 多语种语音 SDK 错误码常量。 */
public final class SpeechErrorCode {

    private SpeechErrorCode() {
    }

    public static final int ERR_INVALID_CONFIG = 1001;
    public static final int ERR_MODEL_NOT_FOUND = 1002;
    public static final int ERR_INIT_VAD_FAILED = 1004;
    public static final int ERR_INIT_ASR_FAILED = 1005;
    public static final int ERR_AUDIO_RECORD_FAILED = 1006;
    public static final int ERR_PERMISSION_DENIED = 1007;
    public static final int ERR_RECOGNIZE_FAILED = 1008;
    public static final int ERR_INVALID_STATE = 1009;
    public static final int ERR_AUDIO_TIMEOUT = 1010;
    public static final int ERR_SWITCH_LANGUAGE_FAILED = 1011;
}
