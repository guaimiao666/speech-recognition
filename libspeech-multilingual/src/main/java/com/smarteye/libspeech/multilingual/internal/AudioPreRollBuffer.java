package com.smarteye.libspeech.multilingual.internal;

/**
 * 环形预录音缓冲（Pre-roll Ring Buffer），用于在 TEN-VAD 触发人声起点时回溯保留前 N 毫秒音频，
 * 避免短促清辅音（如 Foto / Photo / Stopp）被截头。
 */
final class AudioPreRollBuffer {

    private final float[] buffer;
    private int writePos = 0;
    private int filled = 0;

    AudioPreRollBuffer(int preRollMs, int sampleRate) {
        int capacity = Math.max(0, (int) (((long) preRollMs * sampleRate) / 1000L));
        this.buffer = new float[capacity];
    }

    int capacity() {
        return buffer.length;
    }

    void append(float[] samples) {
        if (buffer.length == 0 || samples == null || samples.length == 0) {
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

    float[] snapshot() {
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

    void reset() {
        writePos = 0;
        filled = 0;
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
