package com.smarteye.libspeech.multilingual;

/** 多语种语音唤醒结果。 */
public class WakeupResult {

    private final String keyword;
    private final String rawText;
    private final long timestampMs;

    public WakeupResult(String keyword, long timestampMs) {
        this(keyword, keyword, timestampMs);
    }

    public WakeupResult(String keyword, String rawText, long timestampMs) {
        this.keyword = keyword == null ? "" : keyword;
        this.rawText = rawText == null ? "" : rawText;
        this.timestampMs = timestampMs;
    }

    /** 命中的唤醒词或 @Tag 显示标签。 */
    public String getKeyword() {
        return keyword;
    }

    /** SenseVoice 解码出的原始文本（便于调优与排查）。 */
    public String getRawText() {
        return rawText;
    }

    public long getTimestampMs() {
        return timestampMs;
    }

    @Override
    public String toString() {
        return "WakeupResult{keyword='" + keyword + "', rawText='" + rawText
                + "', timestampMs=" + timestampMs + '}';
    }
}
