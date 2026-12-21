package com.smarteye.libspeech.multilingual;

/** 多语种固定命令词解码结果（未命中任何预设命令词时 {@link #getText()} 返回空字符串，{@link #getRawText()} 保留 SenseVoice 原始转写）。 */
public class AsrResult {

    private final String text;
    private final String rawText;
    private final long audioDurationMs;
    private final long inferenceTimeMs;

    public AsrResult(String text, long audioDurationMs, long inferenceTimeMs) {
        this(text, text, audioDurationMs, inferenceTimeMs);
    }

    public AsrResult(String text, String rawText, long audioDurationMs, long inferenceTimeMs) {
        this.text = text == null ? "" : text;
        this.rawText = rawText == null ? "" : rawText;
        this.audioDurationMs = audioDurationMs;
        this.inferenceTimeMs = inferenceTimeMs;
    }

    /** 命中的规范命令词或 @Tag 显示标签（未命中时为空字符串）。 */
    public String getText() {
        return text;
    }

    /** SenseVoice 模型解码得到的原始转写文本（便于调试阈值与口语别名）。 */
    public String getRawText() {
        return rawText;
    }

    public long getAudioDurationMs() {
        return audioDurationMs;
    }

    public long getInferenceTimeMs() {
        return inferenceTimeMs;
    }

    public boolean isEmpty() {
        return text.trim().isEmpty();
    }

    @Override
    public String toString() {
        return "AsrResult{text='" + text + "', rawText='" + rawText
                + "', audioDurationMs=" + audioDurationMs
                + ", inferenceTimeMs=" + inferenceTimeMs + '}';
    }
}
