package com.smarteye.libspeech.multilingual;

import android.media.MediaRecorder;

import java.util.Locale;

/**
 * 独立多语种离线语音唤醒与固定命令词识别配置（内置 TEN-VAD + Pre-roll + SenseVoice-Small int8）。
 * 支持 zh / en / ja / ko / yue / auto。
 */
public final class MultilingualSpeechConfig {

    public static final String DEFAULT_SENSE_VOICE_MODEL = "speech_models_multilingual/sense_voice/model.int8.onnx";
    public static final String DEFAULT_SENSE_VOICE_TOKENS = "speech_models_multilingual/sense_voice/tokens.txt";
    public static final String DEFAULT_VAD_MODEL = "speech_models_multilingual/vad/ten-vad.onnx";
    public static final String DEFAULT_WAKEUP_KEYWORDS_FILE = "speech_models_multilingual/keywords/default_wakeup_keywords.txt";
    public static final String DEFAULT_COMMAND_KEYWORDS_FILE = "speech_models_multilingual/keywords/default_command_keywords.txt";

    private final ModelSource modelSource;
    private final AudioInputMode audioInputMode;
    private final SpeechWorkMode workMode;

    private final SpeechLanguage language;
    private final String customLanguageCode;

    private final String senseVoiceModelPath;
    private final String senseVoiceTokensPath;
    private final boolean senseVoiceUseItn;
    private final int asrNumThreads;

    private final String wakeupKeywordsFilePath;
    private final String inlineWakeupKeywords;
    private final String commandKeywordsFilePath;
    private final String inlineCommandKeywords;

    private final float wakeupMatchThreshold;
    private final float commandMatchThreshold;
    private final float maxWakeupSpeechDurationSec;

    private final String vadModelPath;
    private final float vadThreshold;
    private final float vadMinSilenceDuration;
    private final float vadMinSpeechDuration;
    private final float vadMaxSpeechDuration;
    private final int vadNumThreads;
    private final int preRollMs;

    private final long wakeupListenTimeoutMs;
    private final boolean autoResumeWakeupAfterAsr;
    private final boolean callbackOnWakeupMiss;
    private final boolean callbackOnMainThread;
    private final int audioSource;
    private final boolean debug;

    private MultilingualSpeechConfig(Builder b) {
        this.modelSource = b.modelSource;
        this.audioInputMode = b.audioInputMode;
        this.workMode = b.workMode;
        this.language = b.language;
        this.customLanguageCode = b.customLanguageCode;
        this.senseVoiceModelPath = b.senseVoiceModelPath;
        this.senseVoiceTokensPath = b.senseVoiceTokensPath;
        this.senseVoiceUseItn = b.senseVoiceUseItn;
        this.asrNumThreads = b.asrNumThreads;
        this.wakeupKeywordsFilePath = b.wakeupKeywordsFilePath;
        this.inlineWakeupKeywords = b.inlineWakeupKeywords;
        this.commandKeywordsFilePath = b.commandKeywordsFilePath;
        this.inlineCommandKeywords = b.inlineCommandKeywords;
        this.wakeupMatchThreshold = b.wakeupMatchThreshold;
        this.commandMatchThreshold = b.commandMatchThreshold;
        this.maxWakeupSpeechDurationSec = b.maxWakeupSpeechDurationSec;
        this.vadModelPath = b.vadModelPath;
        this.vadThreshold = b.vadThreshold;
        this.vadMinSilenceDuration = b.vadMinSilenceDuration;
        this.vadMinSpeechDuration = b.vadMinSpeechDuration;
        this.vadMaxSpeechDuration = b.vadMaxSpeechDuration;
        this.vadNumThreads = b.vadNumThreads;
        this.preRollMs = b.preRollMs;
        this.wakeupListenTimeoutMs = b.wakeupListenTimeoutMs;
        this.autoResumeWakeupAfterAsr = b.autoResumeWakeupAfterAsr;
        this.callbackOnWakeupMiss = b.callbackOnWakeupMiss;
        this.callbackOnMainThread = b.callbackOnMainThread;
        this.audioSource = b.audioSource;
        this.debug = b.debug;
    }

    /** 创建默认开箱即用配置（English，内置 SenseVoice-Small int8 + TEN-VAD）。 */
    public static MultilingualSpeechConfig createDefault() {
        return new Builder().build();
    }

    /** 创建指定语种的唤醒 + 命令词配置。 */
    public static MultilingualSpeechConfig createForLanguage(
            SpeechLanguage language,
            String wakeupKeywords,
            String commandKeywords) {
        return new Builder()
                .setLanguage(language)
                .setInlineWakeupKeywords(wakeupKeywords == null ? "" : wakeupKeywords)
                .setInlineCommandKeywords(commandKeywords == null ? "" : commandKeywords)
                .build();
    }

    /** 创建指定语种的仅唤醒配置。 */
    public static MultilingualSpeechConfig createWakeupOnly(
            SpeechLanguage language,
            String wakeupKeywords) {
        return new Builder()
                .setWorkMode(SpeechWorkMode.WAKEUP_ONLY)
                .setLanguage(language)
                .setInlineWakeupKeywords(wakeupKeywords == null ? "" : wakeupKeywords)
                .build();
    }

    /** 创建指定语种的仅命令词识别配置。 */
    public static MultilingualSpeechConfig createAsrOnly(
            SpeechLanguage language,
            String commandKeywords) {
        return new Builder()
                .setWorkMode(SpeechWorkMode.ASR_ONLY)
                .setLanguage(language)
                .setInlineCommandKeywords(commandKeywords == null ? "" : commandKeywords)
                .build();
    }

    public ModelSource getModelSource() {
        return modelSource;
    }

    public String getSenseVoiceModelPath() {
        return senseVoiceModelPath;
    }

    public String getSenseVoiceTokensPath() {
        return senseVoiceTokensPath;
    }

    public boolean isSenseVoiceUseItn() {
        return senseVoiceUseItn;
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

    public SpeechLanguage getLanguage() {
        return language;
    }

    public String getCustomLanguageCode() {
        return customLanguageCode;
    }

    /** 返回实际生效的 SenseVoice 语种代码（customLanguageCode 非空优先）。 */
    public String getEffectiveLanguageCode() {
        if (!isBlank(customLanguageCode)) {
            return customLanguageCode.trim().toLowerCase(Locale.ROOT);
        }
        return language == null ? "" : language.getCode();
    }

    public int getAsrNumThreads() {
        return asrNumThreads;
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

    public float getWakeupMatchThreshold() {
        return wakeupMatchThreshold;
    }

    public float getCommandMatchThreshold() {
        return commandMatchThreshold;
    }

    public float getMaxWakeupSpeechDurationSec() {
        return maxWakeupSpeechDurationSec;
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

    public int getPreRollMs() {
        return preRollMs;
    }

    public long getWakeupListenTimeoutMs() {
        return wakeupListenTimeoutMs;
    }

    public boolean isAutoResumeWakeupAfterAsr() {
        return autoResumeWakeupAfterAsr;
    }

    /**
     * 唤醒阶段未命中预设唤醒词时是否也回调 {@link SpeechCallback#onWakeup(WakeupResult)}。
     * 开启后未命中时 {@link WakeupResult#isMatched()} 为 {@code false}、{@link WakeupResult#getKeyword()} 为空串、
     * {@link WakeupResult#getRawText()} 为本次解码文本，且引擎保持在 {@link SpeechState#WAKEUP_STANDBY}。
     */
    public boolean isCallbackOnWakeupMiss() {
        return callbackOnWakeupMiss;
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
        String effLang = getEffectiveLanguageCode();
        if (isBlank(effLang)) {
            throw new IllegalArgumentException("language or customLanguageCode must not be empty");
        }
        if (isBlank(senseVoiceModelPath) || isBlank(senseVoiceTokensPath)) {
            throw new IllegalArgumentException("SenseVoice model paths must not be empty");
        }
        if (!SpeechLanguage.isSenseVoiceSupported(effLang)) {
            throw new IllegalArgumentException(
                    "Unsupported SenseVoice language: '" + effLang
                            + "'. Valid values are: auto, zh, en, ja, ko, yue");
        }
        if (asrNumThreads < 1) {
            throw new IllegalArgumentException("asrNumThreads must be >= 1");
        }
        // 多语种模式所有工作模式（含 WAKEUP_ONLY）都依赖 TEN-VAD 做人声切分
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
        if (preRollMs < 0 || preRollMs > 1500) {
            throw new IllegalArgumentException("preRollMs must be in [0, 1500]");
        }
        if (wakeupMatchThreshold <= 0f || wakeupMatchThreshold > 1f) {
            throw new IllegalArgumentException("wakeupMatchThreshold must be in (0, 1]");
        }
        if (commandMatchThreshold <= 0f || commandMatchThreshold > 1f) {
            throw new IllegalArgumentException("commandMatchThreshold must be in (0, 1]");
        }
        if (maxWakeupSpeechDurationSec < 1.0f) {
            throw new IllegalArgumentException("maxWakeupSpeechDurationSec must be >= 1.0");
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

        private SpeechLanguage language = SpeechLanguage.EN;
        private String customLanguageCode = "";

        private String senseVoiceModelPath = DEFAULT_SENSE_VOICE_MODEL;
        private String senseVoiceTokensPath = DEFAULT_SENSE_VOICE_TOKENS;
        private boolean senseVoiceUseItn = true;
        private int asrNumThreads = 2;

        private String wakeupKeywordsFilePath = DEFAULT_WAKEUP_KEYWORDS_FILE;
        private String inlineWakeupKeywords = "";
        private String commandKeywordsFilePath = DEFAULT_COMMAND_KEYWORDS_FILE;
        private String inlineCommandKeywords = "";

        private float wakeupMatchThreshold = 0.74f;
        private float commandMatchThreshold = 0.66f;
        private float maxWakeupSpeechDurationSec = 4.5f;

        private String vadModelPath = DEFAULT_VAD_MODEL;
        private float vadThreshold = 0.40f;
        private float vadMinSilenceDuration = 0.40f;
        private float vadMinSpeechDuration = 0.18f;
        private float vadMaxSpeechDuration = 15.0f;
        private int vadNumThreads = 1;
        private int preRollMs = 300;

        private long wakeupListenTimeoutMs = 8000L;
        private boolean autoResumeWakeupAfterAsr = true;
        private boolean callbackOnWakeupMiss = false;
        private boolean callbackOnMainThread = true;
        private int audioSource = MediaRecorder.AudioSource.VOICE_RECOGNITION;
        private boolean debug = false;

        public Builder setModelSource(ModelSource modelSource) {
            this.modelSource = modelSource;
            return this;
        }

        public Builder setSenseVoiceModelPaths(String modelPath, String tokensPath) {
            this.senseVoiceModelPath = modelPath;
            this.senseVoiceTokensPath = tokensPath;
            return this;
        }

        public Builder setSenseVoiceUseItn(boolean useItn) {
            this.senseVoiceUseItn = useItn;
            return this;
        }

        public Builder setAsrNumThreads(int numThreads) {
            this.asrNumThreads = numThreads;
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

        public Builder setLanguage(SpeechLanguage language) {
            this.language = language;
            if (language != null) {
                this.customLanguageCode = "";
            }
            return this;
        }

        public Builder setCustomLanguageCode(String customLanguageCode) {
            this.customLanguageCode = customLanguageCode == null ? "" : customLanguageCode;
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

        public Builder setWakeupMatchThreshold(float wakeupMatchThreshold) {
            this.wakeupMatchThreshold = wakeupMatchThreshold;
            return this;
        }

        public Builder setCommandMatchThreshold(float commandMatchThreshold) {
            this.commandMatchThreshold = commandMatchThreshold;
            return this;
        }

        public Builder setMaxWakeupSpeechDurationSec(float maxWakeupSpeechDurationSec) {
            this.maxWakeupSpeechDurationSec = maxWakeupSpeechDurationSec;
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

        public Builder setPreRollMs(int preRollMs) {
            this.preRollMs = preRollMs;
            return this;
        }

        public Builder setWakeupListenTimeoutMs(long wakeupListenTimeoutMs) {
            this.wakeupListenTimeoutMs = wakeupListenTimeoutMs;
            return this;
        }

        public Builder setAutoResumeWakeupAfterAsr(boolean autoResumeWakeupAfterAsr) {
            this.autoResumeWakeupAfterAsr = autoResumeWakeupAfterAsr;
            return this;
        }

        /**
         * 设置唤醒阶段未命中预设唤醒词时是否也回调 {@link SpeechCallback#onWakeup(WakeupResult)}（默认 {@code false}）。
         * 开启后未命中时 {@link WakeupResult#isMatched()} 为 {@code false}、{@link WakeupResult#getKeyword()} 为空串、
         * {@link WakeupResult#getRawText()} 为本次解码出的原始文本，且引擎保持在 {@link SpeechState#WAKEUP_STANDBY}。
         */
        public Builder setCallbackOnWakeupMiss(boolean callbackOnWakeupMiss) {
            this.callbackOnWakeupMiss = callbackOnWakeupMiss;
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

        public MultilingualSpeechConfig build() {
            MultilingualSpeechConfig cfg = new MultilingualSpeechConfig(this);
            cfg.validate();
            return cfg;
        }
    }
}
