package com.smarteye.libspeech.multilingual.internal;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.os.Process;

import com.smarteye.libspeech.multilingual.SpeechErrorCode;

/**
 * 内部 16kHz / 16-bit PCM / 单声道麦克风采集循环（INTERNAL_MIC 模式使用）。
 */
public final class AudioRecorderLoop {

    public interface FrameConsumer {
        void onPcmFrame(short[] pcm, int readCount);

        void onRecordError(int errorCode, String message);
    }

    private static final int SAMPLE_RATE = PcmConverter.TARGET_SAMPLE_RATE;
    private static final int CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO;
    private static final int AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT;
    private static final int FRAME_SAMPLES = 1600; // 100ms @ 16kHz

    private final int audioSource;
    private final FrameConsumer consumer;

    private volatile boolean running = false;
    private Thread recordThread;
    private AudioRecord audioRecord;

    public AudioRecorderLoop(int audioSource, FrameConsumer consumer) {
        this.audioSource = audioSource;
        this.consumer = consumer;
    }

    public synchronized boolean start() {
        if (running) {
            return true;
        }
        int minBufBytes = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT);
        if (minBufBytes == AudioRecord.ERROR || minBufBytes == AudioRecord.ERROR_BAD_VALUE) {
            consumer.onRecordError(
                    SpeechErrorCode.ERR_AUDIO_RECORD_FAILED,
                    "AudioRecord.getMinBufferSize failed: " + minBufBytes);
            return false;
        }
        int bufferSizeBytes = Math.max(minBufBytes * 2, FRAME_SAMPLES * 2 * 4);
        try {
            audioRecord = new AudioRecord(
                    audioSource, SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT, bufferSizeBytes);
            if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
                releaseRecordInternal();
                consumer.onRecordError(
                        SpeechErrorCode.ERR_AUDIO_RECORD_FAILED,
                        "AudioRecord failed to initialize (microphone may be occupied)");
                return false;
            }
            audioRecord.startRecording();
        } catch (SecurityException se) {
            releaseRecordInternal();
            consumer.onRecordError(
                    SpeechErrorCode.ERR_PERMISSION_DENIED,
                    "Missing RECORD_AUDIO permission: " + se.getMessage());
            return false;
        } catch (Throwable t) {
            releaseRecordInternal();
            consumer.onRecordError(
                    SpeechErrorCode.ERR_AUDIO_RECORD_FAILED,
                    "Failed to start AudioRecord: " + t.getMessage());
            return false;
        }

        running = true;
        recordThread = new Thread(this::loop, "LibSpeechMulti-AudioRecord");
        recordThread.start();
        return true;
    }

    private void loop() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        } catch (Throwable ignored) {
        }
        short[] frame = new short[FRAME_SAMPLES];
        while (running) {
            AudioRecord rec = audioRecord;
            if (rec == null) {
                break;
            }
            int read = rec.read(frame, 0, frame.length);
            if (read > 0) {
                consumer.onPcmFrame(frame, read);
            } else if (read == AudioRecord.ERROR_INVALID_OPERATION
                    || read == AudioRecord.ERROR_BAD_VALUE
                    || read == AudioRecord.ERROR_DEAD_OBJECT) {
                if (running) {
                    consumer.onRecordError(
                            SpeechErrorCode.ERR_AUDIO_RECORD_FAILED,
                            "AudioRecord read failed with code: " + read);
                }
                break;
            }
        }
    }

    public synchronized void stop() {
        running = false;
        stopRecordOnlyInternal();
        if (recordThread != null) {
            recordThread.interrupt();
            try {
                recordThread.join(500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            recordThread = null;
        }
        releaseRecordInternal();
    }

    public boolean isRunning() {
        return running;
    }

    private void stopRecordOnlyInternal() {
        AudioRecord rec = audioRecord;
        if (rec != null) {
            try {
                if (rec.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private void releaseRecordInternal() {
        if (audioRecord != null) {
            try {
                if (audioRecord.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                    audioRecord.stop();
                }
            } catch (Throwable ignored) {
            }
            try {
                audioRecord.release();
            } catch (Throwable ignored) {
            }
            audioRecord = null;
        }
    }
}
