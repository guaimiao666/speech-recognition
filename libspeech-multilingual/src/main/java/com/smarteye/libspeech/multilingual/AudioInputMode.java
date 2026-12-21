package com.smarteye.libspeech.multilingual;

/** 音频输入模式。 */
public enum AudioInputMode {
    /** 使用 SDK 内部 AudioRecord 采集 16kHz 单声道 PCM。 */
    INTERNAL_MIC,
    /** 由宿主 App 通过 feedPcm16 / feedPcmShort / feedPcmFloat 外部送入音频流。 */
    EXTERNAL_PCM
}
