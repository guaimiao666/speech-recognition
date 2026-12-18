# Sherpa-ONNX 原始开源项目 Android 接口参考（v2.0.4）

本文档整理自上游开源项目 [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)（Apache License 2.0），接口签名严格对应本模块内置的 `libspeech/libs/sherpa-onnx-api-2.0.4.jar`（包名 `com.k2fsa.sherpa.onnx`），供直接查阅底层原始 API、扩展能力（流式/离线识别、TTS、降噪、声纹识别等）及二次开发参考。

- **上游 GitHub 仓库**：<https://github.com/k2-fsa/sherpa-onnx>
- **官方文档站点**：<https://k2-fsa.github.io/sherpa/onnx/index.html>
- **预训练模型发布页**：<https://github.com/k2-fsa/sherpa-onnx/releases>
- **本模块底层库文件**：`libspeech/libs/sherpa-onnx-api-2.0.4.jar` 与 `libspeech/src/main/jniLibs/{arm64-v8a,armeabi-v7a}/`（`libonnxruntime.so`、`libsherpa-onnx-c-api.so`、`libsherpa-onnx-cxx-api.so`、`libsherpa-onnx-jni.so`）

---

## 1. 通用使用约定

1. **`AssetManager` 参数约定**：
   - 构造核心引擎（如 `KeywordSpotter`、`Vad`、`OnlineRecognizer`、`OfflineRecognizer`、`OfflineTts` 等）时，第一个参数为 `android.content.res.AssetManager`。
   - 传入 `context.getAssets()`：表示模型与词表路径相对 APK `assets/` 目录解析。
   - 传入 `null`：表示模型与词表路径为设备文件系统绝对路径（如 `/sdcard/...`）。
2. **原生内存释放**：
   - 所有持有 C++ 句柄的引擎与流对象（`KeywordSpotter`、`Vad`、`OnlineStream`、`OfflineStream`、`OnlineRecognizer`、`OfflineRecognizer`、`OfflineTts` 等）均需在使用完成后显式调用 `release()` 释放底层内存。
3. **Java 调用 Kotlin 数据类**：
   - `*Config` 类均由 Kotlin data class 编译生成，在 Java 中统一使用无参构造 `new XxxConfig()` 搭配 `setXxx(...)` 方法赋值。
4. **音频采样格式**：
   - 除特殊说明外，传入 `acceptWaveform` / `run` / `process` 的样本为归一化至 `[-1.0f, 1.0f]` 的单声道 `float[]` PCM（通常为 16 kHz）。

---

## 2. 关键词唤醒与检索（KWS：`KeywordSpotter`）

> 本仓库 `:libspeech` 的唤醒词与固定命令词识别均基于此接口封装。

### 2.1 核心类方法：`KeywordSpotter`

| 方法签名 | 说明 |
| :--- | :--- |
| `KeywordSpotter(AssetManager assetManager, KeywordSpotterConfig config)` | 初始化关键词检索器 |
| `KeywordSpotterConfig getConfig()` | 获取当前配置对象 |
| `OnlineStream createStream(String keywords)` | 创建独立检测流；`keywords` 为空则读取 `KeywordSpotterConfig.keywordsFile`，非空则以换行分隔多条自定义规则动态创建 |
| `boolean isReady(OnlineStream stream)` | 判断流中累积的音频帧是否足够执行一次解码 |
| `void decode(OnlineStream stream)` | 执行一步声学解码 |
| `KeywordSpotterResult getResult(OnlineStream stream)` | 读取当前命中结果 |
| `void reset(OnlineStream stream)` | 重置流内部解码状态（命中唤醒词后通常需调用） |
| `void release()` | 释放底层原生对象与模型内存 |

### 2.2 配置类：`KeywordSpotterConfig`

| 字段 / Setter | 类型 | 说明 |
| :--- | :--- | :--- |
| `setFeatConfig(FeatureConfig)` | `FeatureConfig` | 音频特征参数（通常 `sampleRate=16000`、`featureDim=80`） |
| `setModelConfig(OnlineModelConfig)` | `OnlineModelConfig` | 在线模型配置（KWS 使用 `transducer` + `tokens` + `modelType="zipformer2"`） |
| `setMaxActivePaths(int)` | `int` | Beam Search 最大活跃路径数（常用 `4`） |
| `setKeywordsFile(String)` | `String` | 基础词表文件路径（若后续通过 `createStream(inlineKeywords)` 动态传词表，可传入 0 字节空文件避免词表混入） |
| `setKeywordsScore(float)` | `float` | 关键词默认加权得分（boosting score） |
| `setKeywordsThreshold(float)` | `float` | 关键词默认触发阈值（trigger threshold） |
| `setNumTrailingBlanks(int)` | `int` | 尾部空白帧数设置 |

### 2.3 结果类：`KeywordSpotterResult` & 输入流：`OnlineStream`

- **`KeywordSpotterResult`**：
  - `String getKeyword()`：命中的关键词文本（若规则末尾带 `@标签`，返回标签内容；未命中时为空字符串 `""`）
  - `String[] getTokens()`：命中的音素/Token 序列
  - `float[] getTimestamps()`：对应 Token 的时间戳（秒）
- **`OnlineStream`**：
  - `void acceptWaveform(float[] samples, int sampleRate)`：送入音频采样
  - `void inputFinished()`：通知输入结束，刷出末尾缓冲帧（一次性音频段解码时必须调用）
  - `void setOption(String key, String value)` / `String getOption(String key)`：读写流级扩展选项
  - `long getPtr()`：底层原生指针（`0L` 表示无效流，例如关键词语法或音素拼写不合法时 `createStream` 返回无效指针）
  - `void release()`：释放流对象

### 2.4 Java 调用示例

```java
FeatureConfig feat = new FeatureConfig();
feat.setSampleRate(16000);
feat.setFeatureDim(80);

OnlineTransducerModelConfig transducer = new OnlineTransducerModelConfig();
transducer.setEncoder("speech_models/kws/encoder.int8.onnx");
transducer.setDecoder("speech_models/kws/decoder.onnx");
transducer.setJoiner("speech_models/kws/joiner.int8.onnx");

OnlineModelConfig model = new OnlineModelConfig();
model.setTransducer(transducer);
model.setTokens("speech_models/kws/tokens.txt");
model.setNumThreads(1);
model.setProvider("cpu");
model.setModelType("zipformer2");

KeywordSpotterConfig config = new KeywordSpotterConfig();
config.setFeatConfig(feat);
config.setModelConfig(model);
config.setKeywordsScore(1.5f);
config.setKeywordsThreshold(0.25f);
config.setKeywordsFile("speech_models/kws/empty_keywords.txt");

KeywordSpotter spotter = new KeywordSpotter(context.getAssets(), config);
OnlineStream stream = spotter.createStream("n ǐ h ǎo ān q uán m ào @你好安全帽");

// 循环喂入 16kHz float[] PCM：
stream.acceptWaveform(samples16k, 16000);
while (spotter.isReady(stream)) {
    spotter.decode(stream);
    KeywordSpotterResult res = spotter.getResult(stream);
    if (res != null && !res.getKeyword().isEmpty()) {
        // 命中唤醒词：res.getKeyword()
        spotter.reset(stream);
        break;
    }
}

stream.release();
spotter.release();
```

---

## 3. 语音端点检测（VAD：`Vad`）

> 本仓库 `:libspeech` 使用 `Vad` + `TenVadModelConfig` 切分说话起止。

### 3.1 核心类方法：`Vad`

| 方法签名 | 说明 |
| :--- | :--- |
| `Vad(AssetManager assetManager, VadModelConfig config)` | 初始化 VAD 引擎（支持 TEN-VAD 与 Silero-VAD） |
| `void acceptWaveform(float[] samples)` | 送入固定窗口长度的音频帧（`windowSize` 个采样） |
| `float compute(float[] samples)` | 计算单帧语音概率 |
| `boolean isSpeechDetected()` | 当前是否正处于说话状态 |
| `boolean empty()` | 已切分完成的语音段队列是否为空 |
| `SpeechSegment front()` | 读取队头已切分完成的语音段（含 `getStart()` 与 `getSamples()`） |
| `void pop()` | 弹出队头语音段（读取 `front()` 后需调用） |
| `void flush()` | 强制刷出当前尚未结束的语音段到队列 |
| `void clear()` | 清空已缓存语音段队列 |
| `void reset()` | 重置 VAD 内部状态 |
| `void release()` | 释放底层原生资源 |

### 3.2 配置类：`VadModelConfig`、`TenVadModelConfig`、`SileroVadModelConfig`

- **`VadModelConfig`**：
  - `setTenVadModelConfig(TenVadModelConfig)`：配置 TEN-VAD 模型
  - `setSileroVadModelConfig(SileroVadModelConfig)`：配置 Silero-VAD 模型（二者选其一）
  - `setSampleRate(int)`：采样率（常用 `16000`）
  - `setNumThreads(int)`、`setProvider(String)`（`"cpu"`）、`setDebug(boolean)`
- **`TenVadModelConfig` / `SileroVadModelConfig`**：
  - `setModel(String)`：`.onnx` 模型路径
  - `setThreshold(float)`：人声判定阈值 `(0, 1)`，常用 `0.5f`
  - `setMinSilenceDuration(float)`：判定一句话结束的最小静音时长（秒）
  - `setMinSpeechDuration(float)`：过滤短脉冲噪声的最短人声时长（秒）
  - `setWindowSize(int)`：每次 `acceptWaveform` 传入的采样点数（TEN-VAD 常用 `256`，即 16ms@16kHz；Silero-VAD 常用 `512`）
  - `setMaxSpeechDuration(float)`：单句最大人声时长（秒）
- **`SpeechSegment`**：
  - `long getStart()`：该语音段起始采样索引
  - `float[] getSamples()`：切分出的完整语音段音频样本

### 3.3 Java 调用示例

```java
TenVadModelConfig ten = new TenVadModelConfig();
ten.setModel("speech_models/vad/ten-vad.onnx");
ten.setThreshold(0.5f);
ten.setMinSilenceDuration(0.6f);
ten.setMinSpeechDuration(0.25f);
ten.setMaxSpeechDuration(15.0f);
ten.setWindowSize(256);

VadModelConfig vadCfg = new VadModelConfig();
vadCfg.setTenVadModelConfig(ten);
vadCfg.setSampleRate(16000);
vadCfg.setNumThreads(1);
vadCfg.setProvider("cpu");

Vad vad = new Vad(context.getAssets(), vadCfg);
// 每次送入 windowSize (256) 个 float 采样：
vad.acceptWaveform(frame256);
while (!vad.empty()) {
    SpeechSegment seg = vad.front();
    vad.pop();
    float[] speechSamples = seg.getSamples();
}
vad.release();
```

---

## 4. 流式语音识别（Streaming ASR：`OnlineRecognizer`）

适用于实时字幕、流式边说边出字（需配套流式模型，如 Zipformer / Paraformer-streaming / NeMo CTC 等）。

### 4.1 核心类方法：`OnlineRecognizer`

| 方法签名 | 说明 |
| :--- | :--- |
| `OnlineRecognizer(AssetManager assetManager, OnlineRecognizerConfig config)` | 创建流式识别器 |
| `OnlineStream createStream(String hotwords)` | 创建流式输入会话（可传热词字符串或 `""`） |
| `boolean isReady(OnlineStream stream)` | 判断是否达到解码帧长 |
| `void decode(OnlineStream stream)` | 解码一步 |
| `boolean isEndpoint(OnlineStream stream)` | 基于 `EndpointConfig` 判断当前句是否已结束 |
| `OnlineRecognizerResult getResult(OnlineStream stream)` | 获取当前流式识别文本与时间戳 |
| `void reset(OnlineStream stream)` | 检测到端点后重置流以开始下一句 |
| `void release()` | 释放引擎内存 |

### 4.2 主要配置项

- **`OnlineRecognizerConfig`**：
  - `setFeatConfig(FeatureConfig)`、`setModelConfig(OnlineModelConfig)`
  - `setEndpointConfig(EndpointConfig)` + `setEnableEndpoint(boolean)`：配置端点规则（`EndpointRule(mustContainNonSilence, minTrailingSilence, minUtteranceLength)`）
  - `setDecodingMethod(String)`：`"greedy_search"` 或 `"modified_beam_search"`
  - `setMaxActivePaths(int)`、`setHotwordsFile(String)`、`setHotwordsScore(float)`、`setBlankPenalty(float)`
  - `setLmConfig(OnlineLMConfig)`、`setCtcFstDecoderConfig(OnlineCtcFstDecoderConfig)`、`setHr(HomophoneReplacerConfig)`、`setRuleFsts(String)`、`setRuleFars(String)`
- **`OnlineModelConfig`**：
  - 模型架构子配置：`setTransducer(OnlineTransducerModelConfig)`、`setParaformer(OnlineParaformerModelConfig)`、`setZipformer2Ctc(OnlineZipformer2CtcModelConfig)`、`setNeMoCtc(OnlineNeMoCtcModelConfig)`、`setToneCtc(OnlineToneCtcModelConfig)`、`setKaldi(KaldiModelConfig)`
  - 公共字段：`setTokens(String)`、`setNumThreads(int)`、`setProvider(String)`、`setDebug(boolean)`、`setModelType(String)`、`setModelingUnit(String)`、`setBpeVocab(String)`
- **`OnlineRecognizerResult`**：`getText()`、`getTokens()`、`getTimestamps()`、`getYsProbs()`

---

## 5. 离线非流式语音识别（Non-Streaming ASR：`OfflineRecognizer`）

适用于对完整句段（通常先经 `Vad` 切分）或音频文件进行一次性高精度识别（如 Paraformer、SenseVoice、Whisper、Moonshine、FireRedASR 等模型）。

### 5.1 核心类方法：`OfflineRecognizer` & `OfflineStream`

| 类 | 方法签名 | 说明 |
| :--- | :--- | :--- |
| `OfflineRecognizer` | `OfflineRecognizer(AssetManager, OfflineRecognizerConfig)` | 初始化离线识别器 |
| `OfflineRecognizer` | `OfflineStream createStream()` / `createStream(String hotwords)` | 创建离线输入流 |
| `OfflineRecognizer` | `void decode(OfflineStream stream)` | 对整段音频执行离线解码 |
| `OfflineRecognizer` | `OfflineRecognizerResult getResult(OfflineStream stream)` | 读取识别文本及附加标签 |
| `OfflineRecognizer` | `void setConfig(OfflineRecognizerConfig)` | 动态更新配置 |
| `OfflineRecognizer` | `void release()` | 释放原生资源 |
| `OfflineStream` | `void acceptWaveform(float[] samples, int sampleRate)` | 一次性或分段写入音频样本 |
| `OfflineStream` | `void setOption(String, String)` / `String getOption(String)` | 流选项配置 |
| `OfflineStream` | `void release()` | 释放流对象 |

### 5.2 主要配置与结果

- **`OfflineModelConfig` 支持的模型子配置**：
  - `setParaformer(OfflineParaformerModelConfig)`（`model`、`qnnConfig`）
  - `setSenseVoice(OfflineSenseVoiceModelConfig)`（`model`、`language`、`useInverseTextNormalization`、`qnnConfig`）
  - `setWhisper(OfflineWhisperModelConfig)`（`encoder`、`decoder`、`language`、`task`、`tailPaddings`、`enableTokenTimestamps`、`enableSegmentTimestamps`、`qnnConfig`）
  - 以及 `transducer`、`moonshine`、`fireRedAsr`、`fireRedAsrCtc`、`nemo`、`dolphin`、`zipformerCtc`、`wenetCtc`、`omnilingual`、`medasr`、`funasrNano`、`qwen3Asr`、`canary`、`cohereTranscribe`、`w2vBertCtc`、`kaldi`、`teleSpeech` 等。
  - 公共字段：`setTokens(String)`、`setNumThreads(int)`、`setProvider(String)`、`setDebug(boolean)`、`setModelType(String)`、`setModelingUnit(String)`、`setBpeVocab(String)`
- **`OfflineRecognizerResult`**：
  - `getText()`、`getTokens()`、`getTimestamps()`、`getDurations()`、`getWords()`
  - `getLang()`、`getEmotion()`、`getEvent()`（SenseVoice 等模型可同时输出语种、情感与事件标签）

---

## 6. 离线语音合成（TTS：`OfflineTts`）

| 类 | 方法签名 | 说明 |
| :--- | :--- | :--- |
| `OfflineTts` | `OfflineTts(AssetManager, OfflineTtsConfig)` | 初始化离线 TTS 引擎 |
| `OfflineTts` | `int sampleRate()` / `int numSpeakers()` / `String lang()` | 查询合成采样率、说话人数、语种 |
| `OfflineTts` | `GeneratedAudio generate(String text, int sid, float speed)` | 同步合成整段语音 |
| `OfflineTts` | `GeneratedAudio generateWithCallback(String text, int sid, float speed, Function1<float[], Integer> cb)` | 边生成边回调流式音频块 |
| `OfflineTts` | `GeneratedAudio generateWithConfig(String text, GenerationConfig cfg)` | 按 `GenerationConfig` 合成 |
| `OfflineTts` | `GeneratedAudio generateWithConfigAndCallback(...)` | 按配置合成并流式回调 |
| `OfflineTts` | `void allocate(AssetManager)` / `void free()` / `void release()` | 内存分配与释放 |
| `GeneratedAudio` | `float[] getSamples()` / `int getSampleRate()` / `boolean save(String path)` | 获取采样或直接保存为 WAV 文件 |

`OfflineTtsModelConfig` 支持 `vits`（`OfflineTtsVitsModelConfig`）、`matcha`、`kokoro`、`kitten`、`zipvoice`、`pocket`、`supertonic` 等模型族。

---

## 7. 语音降噪（Speech Denoiser）

| 类 | 方法签名 | 说明 |
| :--- | :--- | :--- |
| `OfflineSpeechDenoiser` | `OfflineSpeechDenoiser(AssetManager, OfflineSpeechDenoiserConfig)` | 初始化离线语音降噪器 |
| `OfflineSpeechDenoiser` | `DenoisedAudio run(float[] samples, int sampleRate)` | 对音频执行降噪 |
| `OfflineSpeechDenoiser` | `int getSampleRate()` / `void release()` | 查询采样率 / 释放内存 |
| `OnlineSpeechDenoiser` | `OnlineSpeechDenoiser(AssetManager, OnlineSpeechDenoiserConfig)` | 初始化实时流式语音降噪器 |
| `OnlineSpeechDenoiser` | `DenoisedAudio run(float[] samples, int sampleRate)` / `flush()` / `reset()` | 流式降噪、刷出与重置 |
| `OnlineSpeechDenoiser` | `int getSampleRate()` / `int getFrameShiftInSamples()` / `void release()` | 查询参数 / 释放内存 |
| `DenoisedAudio` | `float[] getSamples()` / `int getSampleRate()` / `boolean save(String path)` | 获取降噪结果或保存为 WAV |

`OfflineSpeechDenoiserModelConfig` 支持 `gtcrn`、`dpdfNet`、`voxLock` 模型配置。

---

## 8. 声纹识别与说话人日志（Speaker Recognition & Diarization）

- **声纹特征提取（`SpeakerEmbeddingExtractor`）**：
  - `SpeakerEmbeddingExtractor(AssetManager, SpeakerEmbeddingExtractorConfig)`
  - `OnlineStream createStream()`、`boolean isReady(OnlineStream)`、`float[] compute(OnlineStream)`、`int dim()`、`void release()`
- **声纹库管理与检索（`SpeakerEmbeddingManager`）**：
  - `SpeakerEmbeddingManager(int dim)`
  - `boolean add(String name, float[] v)` / `boolean add(String name, float[][] vList)`
  - `boolean remove(String name)`、`boolean contains(String name)`、`int numSpeakers()`、`String[] allSpeakerNames()`
  - `String search(float[] v, float threshold)`：检索最匹配的说话人名称
  - `boolean verify(String name, float[] v, float threshold)`：1:1 声纹核验
  - `void release()`
- **离线说话人分离（`OfflineSpeakerDiarization`）**：
  - `OfflineSpeakerDiarization(AssetManager, OfflineSpeakerDiarizationConfig)`
  - `int sampleRate()`、`OfflineSpeakerDiarizationSegment[] process(float[] samples)`、`processWithCallback(...)`、`setConfig(...)`、`release()`

---

## 9. 其他扩展能力一览

| 能力 | 核心类 | 配置类 | 核心方法 |
| :--- | :--- | :--- | :--- |
| **离线/在线标点恢复** | `OfflinePunctuation` / `OnlinePunctuation` | `OfflinePunctuationConfig` / `OnlinePunctuationConfig` | `String addPunctuation(String text)` |
| **口语语种识别 (LID)** | `SpokenLanguageIdentification` | `SpokenLanguageIdentificationConfig` | `OfflineStream createStream()` / `String compute(OfflineStream)` |
| **音频事件检测 (Tagging)** | `AudioTagging` | `AudioTaggingConfig` | `OfflineStream createStream()` / `AudioEvent[] compute(OfflineStream, int topK)` |
| **语音文本强制对齐** | `ForcedAligner` | `ForcedAlignerConfig` | `OfflineStream createStream()` / `ForcedAlignmentResult compute(OfflineStream, String text)` |

---

## 10. 通用基础类与工具

- **`FeatureConfig`**：声学特征参数配置，`setSampleRate(int)`（16000）、`setFeatureDim(int)`（80）、`setDither(float)`。
- **`WaveReader`**：WAV 文件读取工具，Java 中可通过 `WaveReader.Companion.readWave(AssetManager, String)` 或 `WaveReader.Companion.readWave(String)` 读取为 `WaveData`（`getSamples()`、`getSampleRate()`）。
- **`VersionInfo`**：查询库版本信息，`VersionInfo.Companion.getVersion()`、`getGitSha1()`、`getGitDate()`、`getOnnxruntimeVersion()`。
- **`QnnConfig`**：高通 QNN NPU 后端加速配置（`setBackendLib`、`setContextBinary`、`setSystemLib`、`setHtpPerfMode`）。

---

## 11. 与本仓库 `:libspeech` 的封装对照

`:libspeech` 屏蔽了底层 JNI 指针管理、线程安全、队列背压与多流状态切换复杂度：

- `com.smarteye.libspeech.internal.KwsEngine` 封装了 `KeywordSpotter` 与双独立流式 `OnlineStream`（通过 `empty_keywords.txt` 空底座隔离唤醒词流 `wakeupStream` 与命令词流 `commandStream`，支持实时流式命令词识别、句末 660ms 尾静音刷出并重建流、离线片段 200ms/660ms 首尾补零及安全热更新）。
- `com.smarteye.libspeech.internal.VadEngine` 封装了 `Vad`、`TenVadModelConfig` 与 `SpeechSegment`（自动完成 256 采样点滑窗检测，配合 `SpeechPipeline` 实现说话起止感知、句末刷出兜底与无语音超时判断）。
- `com.smarteye.libspeech.internal.SpeechPipeline` 调度 `WAKEUP_AND_ASR`、`WAKEUP_ONLY`、`ASR_ONLY` 三种工作模式与单工作线程流式状态机。

业务接入请优先参考本仓库上层 SDK 文档：
- [离线语音唤醒与固定命令词 SDK 接口文档](./语音唤醒与识别SDK接口文档.md)
- [Android 项目离线语音唤醒与固定命令词集成指南](./Android项目集成指南.md)
