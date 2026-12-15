package com.smarteye.libspeech;

/** 音频输入模式。 */
public enum AudioInputMode {
    /** SDK 内部 AudioRecord 采集 */
    INTERNAL_MIC,
    /** 外部业务层通过 feedPcm* 推送 PCM 流 */
    EXTERNAL_PCM
}
