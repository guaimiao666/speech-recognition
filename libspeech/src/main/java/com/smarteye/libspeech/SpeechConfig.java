package com.smarteye.libspeech;

import android.media.MediaRecorder;

/**
 * 离线语音唤醒与固定命令词识别配置（默认指向内置 assets/speech_models，开箱即用）。
 */
public final class SpeechConfig {

    public static final String DEFAULT_KWS_ENCODER = "speech_models/kws/encoder.int8.onnx";
    public static final String DEFAULT_KWS_DECODER = "speech_models/kws/decoder.onnx";
    public static final String DEFAULT_KWS_JOINER = "speech_models/kws/joiner.int8.onnx";
    public static final String DEFAULT_KWS_TOKENS = "speech_models/kws/tokens.txt";
    public static final String DEFAULT_EMPTY_KEYWORDS_FILE = "speech_models/kws/empty_keywords.txt";
    public static final String DEFAULT_WAKEUP_KEYWORDS_FILE = "speech_models/kws/wakeup_keywords.txt";
    public static final String DEFAULT_COMMAND_KEYWORDS_FILE = "speech_models/kws/command_keywords.txt";
    public static final String DEFAULT_VAD_MODEL = "speech_models/vad/ten-vad.onnx";

    private final ModelSource modelSource;
    private final AudioInputMode audioInputMode;
    private final SpeechWorkMode workMode;

    private final String kwsEncoderPath;
    private final String kwsDecoderPath;
    private final String kwsJoinerPath;
    private final String kwsTokensPath;
    private final String wakeupKeywordsFilePath;
    private final String inlineWakeupKeywords;
    private final String commandKeywordsFilePath;
    private final String inlineCommandKeywords;
    private final int kwsNumThreads;
    private final float keywordsScore;
    private final float keywordsThreshold;
    private final int kwsMaxActivePaths;

    private final String vadModelPath;
    private final float vadThreshold;
    private final float vadMinSilenceDuration;
    private final float vadMinSpeechDuration;
    private final float vadMaxSpeechDuration;
    private final int vadNumThreads;

    private final long wakeupListenTimeoutMs;
    private final boolean autoResumeWakeupAfterAsr;
    private final boolean callbackOnMainThread;
    private final int audioSource;
    private final boolean debug;

    private SpeechConfig(Builder b) {
        this.modelSource = b.modelSource;
        this.audioInputMode = b.audioInputMode;
        this.workMode = b.workMode;
        this.kwsEncoderPath = b.kwsEncoderPath;
        this.kwsDecoderPath = b.kwsDecoderPath;
        this.kwsJoinerPath = b.kwsJoinerPath;
        this.kwsTokensPath = b.kwsTokensPath;
        this.wakeupKeywordsFilePath = b.wakeupKeywordsFilePath;
        this.inlineWakeupKeywords = b.inlineWakeupKeywords;
        this.commandKeywordsFilePath = b.commandKeywordsFilePath;
        this.inlineCommandKeywords = b.inlineCommandKeywords;
        this.kwsNumThreads = b.kwsNumThreads;
        this.keywordsScore = b.keywordsScore;
        this.keywordsThreshold = b.keywordsThreshold;
        this.kwsMaxActivePaths = b.kwsMaxActivePaths;
        this.vadModelPath = b.vadModelPath;
        this.vadThreshold = b.vadThreshold;
        this.vadMinSilenceDuration = b.vadMinSilenceDuration;
        this.vadMinSpeechDuration = b.vadMinSpeechDuration;
        this.vadMaxSpeechDuration = b.vadMaxSpeechDuration;
        this.vadNumThreads = b.vadNumThreads;
        this.wakeupListenTimeoutMs = b.wakeupListenTimeoutMs;
        this.autoResumeWakeupAfterAsr = b.autoResumeWakeupAfterAsr;
        this.callbackOnMainThread = b.callbackOnMainThread;
        this.audioSource = b.audioSource;
        this.debug = b.debug;
    }

    /** 创建默认开箱即用配置（加载内置 assets/speech_models，语音唤醒 + 命令词识别）。 */
    public static SpeechConfig createDefault() {
        return new Builder().build();
    }

    /** 创建仅语音唤醒配置（加载内置 assets/speech_models，不加载命令词与 TEN-VAD）。 */
    public static SpeechConfig createWakeupOnly() {
        return new Builder().setWorkMode(SpeechWorkMode.WAKEUP_ONLY).build();
    }

    /** 创建仅语音识别配置（加载内置 assets/speech_models，不加载唤醒词流）。 */
    public static SpeechConfig createAsrOnly() {
        return new Builder().setWorkMode(SpeechWorkMode.ASR_ONLY).build();
    }

    public ModelSource getModelSource() {
        return modelSource;
    }

    public AudioInputMode getAudioInputMode() {
        return audioInputMode;
    }

    public SpeechWorkMode getWorkMode() {
        return workMode;
    }

    public boolean isWakeupEnabled() {
        return workMode.isWakeupEnabled();
    }

    public boolean isAsrEnabled() {
        return workMode.isAsrEnabled();
    }

    public String getKwsEncoderPath() {
        return kwsEncoderPath;
    }

    public String getKwsDecoderPath() {
        return kwsDecoderPath;
    }

    public String getKwsJoinerPath() {
        return kwsJoinerPath;
    }

    public String getKwsTokensPath() {
        return kwsTokensPath;
    }

    public String getWakeupKeywordsFilePath() {
        return wakeupKeywordsFilePath;
    }

    public String getInlineWakeupKeywords() {
        return inlineWakeupKeywords;
    }

    public String getCommandKeywordsFilePath() {
        return commandKeywordsFilePath;
    }

    public String getInlineCommandKeywords() {
        return inlineCommandKeywords;
    }

    public int getKwsNumThreads() {
        return kwsNumThreads;
    }

    public float getKeywordsScore() {
        return keywordsScore;
    }

    public float getKeywordsThreshold() {
        return keywordsThreshold;
    }

    public int getKwsMaxActivePaths() {
        return kwsMaxActivePaths;
    }

    public String getVadModelPath() {
        return vadModelPath;
    }

    public float getVadThreshold() {
        return vadThreshold;
    }

    public float getVadMinSilenceDuration() {
        return vadMinSilenceDuration;
    }

    public float getVadMinSpeechDuration() {
        return vadMinSpeechDuration;
    }

    public float getVadMaxSpeechDuration() {
        return vadMaxSpeechDuration;
    }

    public int getVadNumThreads() {
        return vadNumThreads;
    }

    public long getWakeupListenTimeoutMs() {
        return wakeupListenTimeoutMs;
    }

    public boolean isAutoResumeWakeupAfterAsr() {
        return autoResumeWakeupAfterAsr;
    }

    public boolean isCallbackOnMainThread() {
        return callbackOnMainThread;
    }

    public int getAudioSource() {
        return audioSource;
    }

    public boolean isDebug() {
        return debug;
    }

    public void validate() {
        if (modelSource == null) {
            throw new IllegalArgumentException("modelSource cannot be null");
        }
        if (audioInputMode == null) {
            throw new IllegalArgumentException("audioInputMode cannot be null");
        }
        if (workMode == null) {
            throw new IllegalArgumentException("workMode cannot be null");
        }
        if (isBlank(kwsEncoderPath) || isBlank(kwsDecoderPath)
                || isBlank(kwsJoinerPath) || isBlank(kwsTokensPath)) {
            throw new IllegalArgumentException("KWS model paths must not be empty");
        }
        if (kwsNumThreads < 1) {
            throw new IllegalArgumentException("kwsNumThreads must be >= 1");
        }
        if (workMode.isWakeupEnabled()) {
            if (isBlank(wakeupKeywordsFilePath) && isBlank(inlineWakeupKeywords)) {
                throw new IllegalArgumentException("wakeupKeywordsFilePath or inlineWakeupKeywords is required");
            }
        }
        if (workMode.isAsrEnabled()) {
            if (isBlank(commandKeywordsFilePath) && isBlank(inlineCommandKeywords)) {
                throw new IllegalArgumentException("commandKeywordsFilePath or inlineCommandKeywords is required");
            }
            if (isBlank(vadModelPath)) {
                throw new IllegalArgumentException("vadModelPath must not be empty");
            }
            if (vadNumThreads < 1) {
                throw new IllegalArgumentException("vadNumThreads must be >= 1");
            }
            if (vadThreshold <= 0f || vadThreshold >= 1f) {
                throw new IllegalArgumentException("vadThreshold must be in (0, 1)");
            }
            if (vadMinSilenceDuration <= 0f || vadMinSpeechDuration <= 0f || vadMaxSpeechDuration <= 0f) {
                throw new IllegalArgumentException("VAD durations must be > 0");
            }
            if (wakeupListenTimeoutMs < 1000L) {
                throw new IllegalArgumentException("wakeupListenTimeoutMs must be >= 1000ms");
            }
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    public static final class Builder {
        private ModelSource modelSource = ModelSource.ASSETS;
        private AudioInputMode audioInputMode = AudioInputMode.INTERNAL_MIC;
        private SpeechWorkMode workMode = SpeechWorkMode.WAKEUP_AND_ASR;

        private String kwsEncoderPath = DEFAULT_KWS_ENCODER;
        private String kwsDecoderPath = DEFAULT_KWS_DECODER;
        private String kwsJoinerPath = DEFAULT_KWS_JOINER;
        private String kwsTokensPath = DEFAULT_KWS_TOKENS;
        private String wakeupKeywordsFilePath = DEFAULT_WAKEUP_KEYWORDS_FILE;
        private String inlineWakeupKeywords = "";
        private String commandKeywordsFilePath = DEFAULT_COMMAND_KEYWORDS_FILE;
        private String inlineCommandKeywords = "";
        private int kwsNumThreads = 1;
        private float keywordsScore = 1.5f;
        private float keywordsThreshold = 0.25f;
        private int kwsMaxActivePaths = 8;

        private String vadModelPath = DEFAULT_VAD_MODEL;
        private float vadThreshold = 0.5f;
        private float vadMinSilenceDuration = 0.6f;
        private float vadMinSpeechDuration = 0.25f;
        private float vadMaxSpeechDuration = 15.0f;
        private int vadNumThreads = 1;

        private long wakeupListenTimeoutMs = 8000L;
        private boolean autoResumeWakeupAfterAsr = true;
        private boolean callbackOnMainThread = true;
        private int audioSource = MediaRecorder.AudioSource.VOICE_RECOGNITION;
        private boolean debug = false;

        public Builder setModelSource(ModelSource modelSource) {
            this.modelSource = modelSource;
            return this;
        }

        public Builder setAudioInputMode(AudioInputMode audioInputMode) {
            this.audioInputMode = audioInputMode;
            return this;
        }

        public Builder setWorkMode(SpeechWorkMode workMode) {
            this.workMode = workMode;
            return this;
        }

        public Builder setKwsModelPaths(
                String encoderPath,
                String decoderPath,
                String joinerPath,
                String tokensPath) {
            this.kwsEncoderPath = encoderPath;
            this.kwsDecoderPath = decoderPath;
            this.kwsJoinerPath = joinerPath;
            this.kwsTokensPath = tokensPath;
            return this;
        }

        public Builder setWakeupKeywordsFilePath(String wakeupKeywordsFilePath) {
            this.wakeupKeywordsFilePath = wakeupKeywordsFilePath;
            return this;
        }

        public Builder setInlineWakeupKeywords(String inlineWakeupKeywords) {
            this.inlineWakeupKeywords = inlineWakeupKeywords;
            return this;
        }

        public Builder setCommandKeywordsFilePath(String commandKeywordsFilePath) {
            this.commandKeywordsFilePath = commandKeywordsFilePath;
            return this;
        }

        public Builder setInlineCommandKeywords(String inlineCommandKeywords) {
            this.inlineCommandKeywords = inlineCommandKeywords;
            return this;
        }

        public Builder setKwsNumThreads(int kwsNumThreads) {
            this.kwsNumThreads = kwsNumThreads;
            return this;
        }

        public Builder setKeywordsScore(float keywordsScore) {
            this.keywordsScore = keywordsScore;
            return this;
        }

        public Builder setKeywordsThreshold(float keywordsThreshold) {
            this.keywordsThreshold = keywordsThreshold;
            return this;
        }

        public Builder setKwsMaxActivePaths(int kwsMaxActivePaths) {
            this.kwsMaxActivePaths = kwsMaxActivePaths;
            return this;
        }

        public Builder setVadModelPath(String vadModelPath) {
            this.vadModelPath = vadModelPath;
            return this;
        }

        public Builder setVadThreshold(float vadThreshold) {
            this.vadThreshold = vadThreshold;
            return this;
        }

        public Builder setVadMinSilenceDuration(float vadMinSilenceDuration) {
            this.vadMinSilenceDuration = vadMinSilenceDuration;
            return this;
        }

        public Builder setVadMinSpeechDuration(float vadMinSpeechDuration) {
            this.vadMinSpeechDuration = vadMinSpeechDuration;
            return this;
        }

        public Builder setVadMaxSpeechDuration(float vadMaxSpeechDuration) {
            this.vadMaxSpeechDuration = vadMaxSpeechDuration;
            return this;
        }

        public Builder setVadNumThreads(int vadNumThreads) {
            this.vadNumThreads = vadNumThreads;
            return this;
        }

        public Builder setWakeupListenTimeoutMs(long wakeupListenTimeoutMs) {
            this.wakeupListenTimeoutMs = wakeupListenTimeoutMs;
            return this;
        }

        /**
         * 设置单轮识别或唤醒后的自动恢复行为：
         * - {@link SpeechWorkMode#WAKEUP_AND_ASR}：识别完成或超时后是否自动回到 {@link SpeechState#WAKEUP_STANDBY}；
         * - {@link SpeechWorkMode#WAKEUP_ONLY}：命中 {@code onWakeup} 后是否保持在 {@link SpeechState#WAKEUP_STANDBY} 继续待机唤醒；
         * - {@link SpeechWorkMode#ASR_ONLY} / 持续识别模式：每次识别完成后是否自动保持在 {@link SpeechState#LISTENING} 继续下一轮识别。
         */
        public Builder setAutoResumeWakeupAfterAsr(boolean autoResumeWakeupAfterAsr) {
            this.autoResumeWakeupAfterAsr = autoResumeWakeupAfterAsr;
            return this;
        }

        public Builder setCallbackOnMainThread(boolean callbackOnMainThread) {
            this.callbackOnMainThread = callbackOnMainThread;
            return this;
        }

        public Builder setAudioSource(int audioSource) {
            this.audioSource = audioSource;
            return this;
        }

        public Builder setDebug(boolean debug) {
            this.debug = debug;
            return this;
        }

        public SpeechConfig build() {
            SpeechConfig config = new SpeechConfig(this);
            config.validate();
            return config;
        }
    }
}
