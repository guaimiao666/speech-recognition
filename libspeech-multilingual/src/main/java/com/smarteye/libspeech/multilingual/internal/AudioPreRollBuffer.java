package com.smarteye.libspeech.multilingual.internal;

/**
 * 环形预录音缓冲（Pre-roll Ring Buffer），用于在 TEN-VAD 触发人声起点时回溯保留前 N 毫秒音频，
 * 避免短促清辅音（如 Photo / Stop / 拍照）被截头。
 */
final class AudioPreRollBuffer {

    private final float[] buffer;
    private final int preRollSamples;
    private int writePos = 0;
    private int filled = 0;
    private long totalWrittenSamples = 0L;

    AudioPreRollBuffer(int preRollMs, int sampleRate) {
        int capacity = Math.max(0, (int) (((long) preRollMs * sampleRate) / 1000L));
        this.preRollSamples = capacity;
        this.buffer = new float[capacity];
    }

    /**
     * 构造带历史余量的预录音环形缓冲，确保在 VAD {@code minSpeechDuration} 延迟触发后
     * 仍能按 {@code segmentStartSample} 精确截取人声起点之前的 {@code preRollMs} 音频。
     */
    AudioPreRollBuffer(int preRollMs, int historyMarginMs, int sampleRate) {
        int preRoll = Math.max(0, (int) (((long) preRollMs * sampleRate) / 1000L));
        int margin = Math.max(0, (int) (((long) historyMarginMs * sampleRate) / 1000L));
        this.preRollSamples = preRoll;
        this.buffer = new float[preRoll == 0 ? 0 : (preRoll + margin)];
    }

    int capacity() {
        return buffer.length;
    }

    synchronized void append(float[] samples) {
        if (samples == null || samples.length == 0) {
            return;
        }
        totalWrittenSamples += samples.length;
        if (buffer.length == 0) {
            return;
        }
        if (samples.length >= buffer.length) {
            System.arraycopy(samples, samples.length - buffer.length, buffer, 0, buffer.length);
            writePos = 0;
            filled = buffer.length;
            return;
        }
        int firstPart = Math.min(samples.length, buffer.length - writePos);
        System.arraycopy(samples, 0, buffer, writePos, firstPart);
        int secondPart = samples.length - firstPart;
        if (secondPart > 0) {
            System.arraycopy(samples, firstPart, buffer, 0, secondPart);
        }
        writePos = (writePos + samples.length) % buffer.length;
        filled = Math.min(buffer.length, filled + samples.length);
    }

    synchronized float[] snapshot() {
        if (filled == 0) {
            return new float[0];
        }
        float[] out = new float[filled];
        int start = (filled < buffer.length) ? 0 : writePos;
        int firstPart = Math.min(filled, buffer.length - start);
        System.arraycopy(buffer, start, out, 0, firstPart);
        int secondPart = filled - firstPart;
        if (secondPart > 0) {
            System.arraycopy(buffer, 0, out, firstPart, secondPart);
        }
        return out;
    }

    /**
     * 按 VAD 返回的 {@code segmentStartSample}（样本绝对偏移）精确截取其之前的 pre-roll 音频，
     * 避免与 VAD 自身缓存的语音段发生头部重叠或短句尾段倒拼。
     */
    synchronized float[] sliceBefore(long segmentStartSample) {
        if (preRollSamples == 0 || buffer.length == 0 || filled == 0) {
            return new float[0];
        }
        long availableEnd = totalWrittenSamples;
        long availableStart = totalWrittenSamples - filled;
        if (segmentStartSample <= availableStart || segmentStartSample > availableEnd) {
            return new float[0];
        }
        long sliceStart = Math.max(availableStart, segmentStartSample - preRollSamples);
        int count = (int) (segmentStartSample - sliceStart);
        if (count <= 0) {
            return new float[0];
        }
        int oldestIdx = (filled < buffer.length) ? 0 : writePos;
        int offsetFromOldest = (int) (sliceStart - availableStart);
        int startIdx = (oldestIdx + offsetFromOldest) % buffer.length;
        float[] out = new float[count];
        int firstPart = Math.min(count, buffer.length - startIdx);
        System.arraycopy(buffer, startIdx, out, 0, firstPart);
        int secondPart = count - firstPart;
        if (secondPart > 0) {
            System.arraycopy(buffer, 0, out, firstPart, secondPart);
        }
        return out;
    }

    synchronized void reset() {
        writePos = 0;
        filled = 0;
        totalWrittenSamples = 0L;
    }

    static float[] prepend(float[] prefix, float[] segment) {
        if (prefix == null || prefix.length == 0) {
            return segment == null ? new float[0] : segment;
        }
        if (segment == null || segment.length == 0) {
            return prefix;
        }
        float[] merged = new float[prefix.length + segment.length];
        System.arraycopy(prefix, 0, merged, 0, prefix.length);
        System.arraycopy(segment, 0, merged, prefix.length, segment.length);
        return merged;
    }
}
