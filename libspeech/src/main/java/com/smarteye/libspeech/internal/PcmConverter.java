package com.smarteye.libspeech.internal;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * PCM / WAV 音频格式转换与轻量化重采样工具。
 */
public final class PcmConverter {

    public static final int TARGET_SAMPLE_RATE = 16000;

    private PcmConverter() {
    }

    /**
     * 16-bit Little-Endian PCM 字节数组转为归一化 float[]（[-1.0, 1.0]）。
     */
    public static float[] pcm16LeToFloat(byte[] pcm, int length) {
        if (pcm == null || length <= 1) {
            return new float[0];
        }
        int validLen = Math.min(length, pcm.length);
        int sampleCount = validLen / 2;
        float[] out = new float[sampleCount];
        for (int i = 0; i < sampleCount; i++) {
            int low = pcm[i * 2] & 0xFF;
            int high = pcm[i * 2 + 1];
            short sample = (short) ((high << 8) | low);
            out[i] = sample / 32768.0f;
        }
        return out;
    }

    /**
     * 16-bit short[] 转为归一化 float[]（[-1.0, 1.0]）。
     */
    public static float[] shortToFloat(short[] pcm, int length) {
        if (pcm == null || length <= 0) {
            return new float[0];
        }
        int sampleCount = Math.min(length, pcm.length);
        float[] out = new float[sampleCount];
        for (int i = 0; i < sampleCount; i++) {
            out[i] = pcm[i] / 32768.0f;
        }
        return out;
    }

    /**
     * 线性插值重采样（用于将 8kHz / 44.1kHz / 48kHz 等音频转换为模型所需的 16kHz）。
     */
    public static float[] resampleLinear(float[] input, int srcRate, int dstRate) {
        if (input == null || input.length == 0) {
            return new float[0];
        }
        if (srcRate <= 0 || dstRate <= 0 || srcRate == dstRate) {
            return input;
        }
        int outLen = (int) Math.round((double) input.length * dstRate / srcRate);
        if (outLen <= 0) {
            return new float[0];
        }
        float[] out = new float[outLen];
        double ratio = (double) (input.length - 1) / Math.max(1, outLen - 1);
        for (int i = 0; i < outLen; i++) {
            double srcPos = i * ratio;
            int idx0 = (int) srcPos;
            int idx1 = Math.min(idx0 + 1, input.length - 1);
            float frac = (float) (srcPos - idx0);
            out[i] = input[idx0] * (1.0f - frac) + input[idx1] * frac;
        }
        return out;
    }

    /**
     * 读取标准 PCM 16-bit WAV 文件，自动混音为单声道并重采样为 16kHz float[]。
     */
    public static float[] readWav16kMono(String wavPath) throws IOException {
        if (wavPath == null || wavPath.trim().isEmpty()) {
            throw new IOException("WAV path is empty");
        }
        File file = new File(wavPath);
        if (!file.exists() || !file.isFile()) {
            throw new IOException("WAV file does not exist: " + wavPath);
        }

        byte[] allBytes;
        try (InputStream is = new BufferedInputStream(new FileInputStream(file));
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            allBytes = bos.toByteArray();
        }

        if (allBytes.length < 44
                || allBytes[0] != 'R' || allBytes[1] != 'I'
                || allBytes[2] != 'F' || allBytes[3] != 'F'
                || allBytes[8] != 'W' || allBytes[9] != 'A'
                || allBytes[10] != 'V' || allBytes[11] != 'E') {
            throw new IOException("Unsupported or invalid WAV header: " + wavPath);
        }

        int channels = 1;
        int sampleRate = TARGET_SAMPLE_RATE;
        int bitsPerSample = 16;
        int dataOffset = -1;
        int dataSize = 0;

        int pos = 12;
        while (pos + 8 <= allBytes.length) {
            String chunkId = new String(allBytes, pos, 4);
            int chunkSize = readIntLE(allBytes, pos + 4);
            int chunkDataStart = pos + 8;
            if (chunkSize < 0 || chunkDataStart + chunkSize > allBytes.length) {
                chunkSize = Math.max(0, allBytes.length - chunkDataStart);
            }
            if ("fmt ".equals(chunkId) && chunkSize >= 16) {
                int audioFormat = readShortLE(allBytes, chunkDataStart);
                if (audioFormat != 1) {
                    throw new IOException("Only PCM (format=1) WAV is supported, got: " + audioFormat);
                }
                channels = readShortLE(allBytes, chunkDataStart + 2);
                sampleRate = readIntLE(allBytes, chunkDataStart + 4);
                bitsPerSample = readShortLE(allBytes, chunkDataStart + 14);
            } else if ("data".equals(chunkId)) {
                dataOffset = chunkDataStart;
                dataSize = chunkSize;
                break;
            }
            pos = chunkDataStart + chunkSize + (chunkSize & 1);
        }

        if (dataOffset < 0 || dataSize <= 0) {
            throw new IOException("WAV data chunk not found: " + wavPath);
        }
        if (bitsPerSample != 16) {
            throw new IOException("Only 16-bit PCM WAV is supported, got: " + bitsPerSample);
        }
        if (channels < 1) {
            channels = 1;
        }

        int frameSize = channels * 2;
        int totalFrames = dataSize / frameSize;
        float[] mono = new float[totalFrames];
        for (int i = 0; i < totalFrames; i++) {
            float sum = 0f;
            int frameOffset = dataOffset + i * frameSize;
            for (int c = 0; c < channels; c++) {
                int sampleOffset = frameOffset + c * 2;
                int low = allBytes[sampleOffset] & 0xFF;
                int high = allBytes[sampleOffset + 1];
                short s = (short) ((high << 8) | low);
                sum += s / 32768.0f;
            }
            mono[i] = sum / channels;
        }
        return resampleLinear(mono, sampleRate, TARGET_SAMPLE_RATE);
    }

    private static int readShortLE(byte[] b, int offset) {
        return (b[offset] & 0xFF) | ((b[offset + 1] & 0xFF) << 8);
    }

    private static int readIntLE(byte[] b, int offset) {
        return (b[offset] & 0xFF)
                | ((b[offset + 1] & 0xFF) << 8)
                | ((b[offset + 2] & 0xFF) << 16)
                | ((b[offset + 3] & 0xFF) << 24);
    }
}
