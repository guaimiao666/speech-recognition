package com.smarteye.libspeech;

/** 固定命令词解码结果（未命中任何预设命令词时 {@link #getText()} 返回空字符串）。 */
public class AsrResult {

    private final String text;
    private final long audioDurationMs;
    private final long inferenceTimeMs;

    public AsrResult(String text, long audioDurationMs, long inferenceTimeMs) {
        this.text = text == null ? "" : text;
        this.audioDurationMs = audioDurationMs;
        this.inferenceTimeMs = inferenceTimeMs;
    }

    public String getText() {
        return text;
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
        return "AsrResult{text='" + text + "', audioDurationMs=" + audioDurationMs
                + ", inferenceTimeMs=" + inferenceTimeMs + '}';
    }
}
