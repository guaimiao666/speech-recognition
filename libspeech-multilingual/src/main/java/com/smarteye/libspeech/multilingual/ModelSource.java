package com.smarteye.libspeech.multilingual;

/** 模型加载来源。 */
public enum ModelSource {
    /** 从 AAR / App 内置 assets 加载（默认）。 */
    ASSETS,
    /** 从外部文件系统绝对路径加载（适用于热替换 Whisper-base 等自定义模型）。 */
    FILE_PATH
}
