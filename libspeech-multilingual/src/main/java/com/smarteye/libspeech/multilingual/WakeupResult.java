package com.smarteye.libspeech.multilingual;

/** 多语种语音唤醒结果。 */
public class WakeupResult {

    private final String keyword;
    private final String rawText;
    private final long timestampMs;
    private final boolean matched;

    public WakeupResult(String keyword, long timestampMs) {
        this(keyword, keyword, timestampMs);
    }

    public WakeupResult(String keyword, String rawText, long timestampMs) {
        this(keyword, rawText, timestampMs, keyword != null && !keyword.isEmpty());
    }

    public WakeupResult(String keyword, String rawText, long timestampMs, boolean matched) {
        this.keyword = keyword == null ? "" : keyword;
        this.rawText = rawText == null ? "" : rawText;
        this.timestampMs = timestampMs;
        this.matched = matched;
    }

    /** 命中的唤醒词或 @Tag 显示标签；未命中时为空串。 */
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

    /** 是否命中预设唤醒词。 */
    public boolean isMatched() {
        return matched;
    }

    @Override
    public String toString() {
        return "WakeupResult{keyword='" + keyword + "', rawText='" + rawText
                + "', timestampMs=" + timestampMs + ", matched=" + matched + '}';
    }
}
