package com.smarteye.libspeech;

/** 语音唤醒结果。 */
public class WakeupResult {

    private final String keyword;
    private final long timestampMs;

    public WakeupResult(String keyword, long timestampMs) {
        this.keyword = keyword == null ? "" : keyword;
        this.timestampMs = timestampMs;
    }

    public String getKeyword() {
        return keyword;
    }

    public long getTimestampMs() {
        return timestampMs;
    }

    @Override
    public String toString() {
        return "WakeupResult{keyword='" + keyword + "', timestampMs=" + timestampMs + '}';
    }
}
