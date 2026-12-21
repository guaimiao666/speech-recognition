package com.smarteye.libspeech.multilingual.internal;

import android.content.res.AssetManager;

import com.k2fsa.sherpa.onnx.SpeechSegment;
import com.k2fsa.sherpa.onnx.TenVadModelConfig;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;
import com.smarteye.libspeech.multilingual.ModelSource;
import com.smarteye.libspeech.multilingual.MultilingualSpeechConfig;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class VadEngine {

    static final class VadSegment {
        final long startSample;
        final float[] samples;

        VadSegment(long startSample, float[] samples) {
            this.startSample = startSample;
            this.samples = samples;
        }
    }

    private static final int WINDOW_SIZE = 256;

    private Vad vad;
    private float[] pendingBuffer = new float[WINDOW_SIZE * 4];
    private int pendingCount = 0;

    public synchronized void init(AssetManager assetManager, MultilingualSpeechConfig config) {
        release();

        TenVadModelConfig ten = new TenVadModelConfig();
        ten.setModel(config.getVadModelPath());
        ten.setThreshold(config.getVadThreshold());
        ten.setMinSilenceDuration(config.getVadMinSilenceDuration());
        ten.setMinSpeechDuration(config.getVadMinSpeechDuration());
        ten.setMaxSpeechDuration(config.getVadMaxSpeechDuration());
        ten.setWindowSize(WINDOW_SIZE);

        VadModelConfig vadConfig = new VadModelConfig();
        vadConfig.setTenVadModelConfig(ten);
        vadConfig.setSampleRate(PcmConverter.TARGET_SAMPLE_RATE);
        vadConfig.setNumThreads(config.getVadNumThreads());
        vadConfig.setProvider("cpu");
        vadConfig.setDebug(config.isDebug());

        AssetManager am = (config.getModelSource() == ModelSource.ASSETS) ? assetManager : null;
        this.vad = new Vad(am, vadConfig);
        this.pendingCount = 0;
    }

    public synchronized void feed(float[] samples16k) {
        if (vad == null || samples16k == null || samples16k.length == 0) {
            return;
        }
        int needed = pendingCount + samples16k.length;
        if (needed > pendingBuffer.length) {
            pendingBuffer = Arrays.copyOf(pendingBuffer, Math.max(needed, pendingBuffer.length * 2));
        }
        System.arraycopy(samples16k, 0, pendingBuffer, pendingCount, samples16k.length);
        pendingCount += samples16k.length;

        int offset = 0;
        while (pendingCount - offset >= WINDOW_SIZE) {
            vad.acceptWaveform(Arrays.copyOfRange(pendingBuffer, offset, offset + WINDOW_SIZE));
            offset += WINDOW_SIZE;
        }
        if (offset > 0) {
            int remaining = pendingCount - offset;
            if (remaining > 0) {
                System.arraycopy(pendingBuffer, offset, pendingBuffer, 0, remaining);
            }
            pendingCount = remaining;
        }
    }

    public synchronized boolean isSpeechDetected() {
        return vad != null && vad.isSpeechDetected();
    }

    synchronized VadSegment pollCompletedVadSegment() {
        if (vad == null || vad.empty()) {
            return null;
        }
        SpeechSegment seg = vad.front();
        vad.pop();
        if (seg == null || seg.getSamples() == null || seg.getSamples().length == 0) {
            return null;
        }
        return new VadSegment(seg.getStart(), seg.getSamples());
    }

    synchronized VadSegment flushAndPollAllVadSegment() {
        if (vad == null) {
            return null;
        }
        if (pendingCount > 0) {
            float[] padded = new float[WINDOW_SIZE];
            System.arraycopy(pendingBuffer, 0, padded, 0, Math.min(pendingCount, WINDOW_SIZE));
            vad.acceptWaveform(padded);
            pendingCount = 0;
        }
        vad.flush();

        int totalLen = 0;
        long firstStart = 0L;
        boolean hasFirstStart = false;
        List<float[]> segments = new ArrayList<>();
        while (!vad.empty()) {
            SpeechSegment seg = vad.front();
            vad.pop();
            if (seg != null && seg.getSamples() != null && seg.getSamples().length > 0) {
                if (!hasFirstStart) {
                    firstStart = seg.getStart();
                    hasFirstStart = true;
                }
                segments.add(seg.getSamples());
                totalLen += seg.getSamples().length;
            }
        }
        if (totalLen == 0) {
            return null;
        }
        if (segments.size() == 1) {
            return new VadSegment(firstStart, segments.get(0));
        }
        float[] merged = new float[totalLen];
        int pos = 0;
        for (float[] s : segments) {
            System.arraycopy(s, 0, merged, pos, s.length);
            pos += s.length;
        }
        return new VadSegment(firstStart, merged);
    }

    public synchronized void reset() {
        pendingCount = 0;
        if (vad != null) {
            vad.clear();
            vad.reset();
        }
    }

    public synchronized void release() {
        pendingCount = 0;
        if (vad != null) {
            try {
                vad.release();
            } catch (Throwable ignored) {
            }
            vad = null;
        }
    }
}
