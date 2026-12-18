# 离线语音唤醒与固定命令词 SDK 接口文档（`:libspeech`）

## 1. 模块概述

`:libspeech` 是面向低算力 Android 设备（如执法记录仪、智能安全帽、嵌入式 ARM 终端）设计的**纯离线、开箱即用、中英双语**语音唤醒与固定命令词识别 SDK，底层基于开源可商用的 **Sherpa-ONNX v2.0.4**（Apache 2.0 协议）。

### 内置模型组合（已直接打包进 `assets/speech_models/`）
- **语音唤醒与命令词检索 (KWS)**：`sherpa-onnx-kws-zipformer-zh-en-3M`（约 5.2 MB）—— 单模型内存下通过两条独立流式 `OnlineStream`（`wakeupStream` + `commandStream`）隔离**唤醒词表**与**命令词表**，唤醒与命令词均支持实时流式检测（避免 VAD 截头漏字），并支持无需重启的独立热更新。
- **端点检测 (VAD)**：`ten-vad.onnx`（约 324 KB）—— 极低功耗实时检测人声起止，配合无语音超时判断及句末刷出兜底，实现完整交互状态机。

### 核心特性
- **三种工作模式按需裁剪**：支持 `WAKEUP_AND_ASR`（唤醒 + 识别，默认）、`WAKEUP_ONLY`（仅语音唤醒，不加载命令词表与 TEN-VAD）以及 `ASR_ONLY`（仅语音识别，不加载唤醒词流，支持持续监听识别或单次识别）。
- **极致轻量化与低内存**：模型总体积约 **5.5 MB**（移除 78 MB Paraformer 大模型），运行时峰值内存约 **30 MB**，单句命令解码耗时仅**几十毫秒**。
- **中英直传自动转写（免手写音素）**：内置轻量离线中文 `ppinyin` 词库（单字 + 8000+ 多音词组）与 CMUdict 英文发音词典（12 万+ 词条 + OOV 规则回退），传入中文、英文、中英混合或数字拼音即可自动转写，同时 100% 兼容原有手写音素格式。
- **双词表彻底隔离 & 独立热更新**：唤醒词（默认 `你好安全帽`）与命令词（默认 `开始录像`、`结束录像`、`拍照`、`紧急报警`）互不干扰，支持运行时分别调用 `updateWakeupKeywords(...)` / `updateCommandKeywords(...)` 毫秒级热更新。
- **零配置开箱即用**：模型与默认词表已内置在 `libspeech/src/main/assets/speech_models/`，零 AndroidX / Support Library 依赖，纯 Java 8 实现；配置文件仅启用 `arm64-v8a`（已预置 `armeabi-v7a` `.so` 库但默认不启用）。
- **防麦克风冲突**：支持 SDK 内部录音（`INTERNAL_MIC`）与外部音频推流（`EXTERNAL_PCM`，对接 `AudioHelper`）。

---

## 2. 状态机与线程模型

```mermaid
stateDiagram-v2
    [*] --> UNINITIALIZED
    UNINITIALIZED --> IDLE : init() / initAsync() 成功
    IDLE --> WAKEUP_STANDBY : start() [WAKEUP_AND_ASR / WAKEUP_ONLY] 或 startWakeup()
    IDLE --> LISTENING : start() [ASR_ONLY] 或 startAsr() 或 triggerAsrOnce()
    WAKEUP_STANDBY --> LISTENING : KWS 唤醒词流命中 (onWakeup) [WAKEUP_AND_ASR]
    WAKEUP_STANDBY --> WAKEUP_STANDBY : 命中 onWakeup [WAKEUP_ONLY 且 autoResume=true]
    WAKEUP_STANDBY --> IDLE : 命中 onWakeup [WAKEUP_ONLY 且 autoResume=false] / stop() / stopWakeup() / pause()
    LISTENING --> RECOGNIZING : 流式命令词命中 / TEN-VAD 检测到说完 / 达最大时长 / stopListeningAndRecognize()
    LISTENING --> WAKEUP_STANDBY : 超时未说话 (onAsrTimeout) [非持续识别] 且 autoResume=true
    LISTENING --> IDLE : 超时未说话且 autoResume=false / stop() / stopAsr() / pause()
    RECOGNIZING --> WAKEUP_STANDBY : 命令词解码完成 (onAsrResult) 且非持续识别且 autoResume=true
    RECOGNIZING --> LISTENING : 命令词解码完成 [持续识别 startAsr] 且 autoResume=true
    RECOGNIZING --> IDLE : 解码完成且 autoResume=false / stop() / pause()
    IDLE --> RELEASED : release()
    WAKEUP_STANDBY --> RELEASED : release()
    LISTENING --> RELEASED : release()
    RECOGNIZING --> RELEASED : release()
```

- **音频采集线程 (`LibSpeech-AudioRecord`)**：`INTERNAL_MIC` 模式下采集 16kHz / 16-bit PCM / 单声道（100ms 帧长）。
- **单工作消费线程 (`LibSpeech-Worker`)**：容量 64 帧有界队列，队列满时丢弃最旧帧，**永不阻塞录音线程**。
- **回调线程**：默认自动切回 Android 主线程（可通过 `setCallbackOnMainThread(false)` 关闭）。

---

## 3. 核心入口：`SpeechEngine`

包名：`com.smarteye.libspeech.SpeechEngine`

支持单例 `SpeechEngine.getInstance()` 或独立多实例 `new SpeechEngine()`。

### 3.1 生命周期与控制方法

| 方法签名 | 说明 |
| :--- | :--- |
| `static SpeechEngine getInstance()` | 获取全局单例 |
| `boolean init(Context context, SpeechConfig config, SpeechCallback callback)` | 同步初始化引擎（按 `workMode` 按需加载 KWS 与 TEN-VAD，建议在子线程调用） |
| `void initAsync(Context context, SpeechConfig config, SpeechCallback callback, InitListener listener)` | **推荐**：异步初始化，默认配置传 `SpeechConfig.createDefault()`；仅唤醒传 `createWakeupOnly()`；仅识别传 `createAsrOnly()` |
| `boolean start()` | **推荐**：按当前 `SpeechWorkMode` 自动启动待机唤醒（`WAKEUP_AND_ASR`/`WAKEUP_ONLY`）或持续语音识别（`ASR_ONLY`） |
| `void stop()` | 停止当前监听（唤醒或持续识别）与内部录音，回到 `IDLE` |
| `boolean startWakeup()` | 启动待机语音唤醒监听（进入 `WAKEUP_STANDBY`；`ASR_ONLY` 模式下不可用） |
| `void stopWakeup()` | 停止监听与内部录音，回到 `IDLE` |
| `boolean startAsr()` | 启动持续语音识别监听（跳过唤醒，实时流式匹配命令词并由 TEN-VAD 辅助句末判停与刷出兜底；`WAKEUP_ONLY` 模式下不可用） |
| `void stopAsr()` | 停止持续语音识别监听与内部录音，回到 `IDLE` |
| `void pause()` | 临时暂停监听（例如通话或对讲抢占麦克风时） |
| `boolean resume()` | 从暂停状态恢复先前工作模式下的监听 |
| `boolean triggerAsrOnce()` | 跳过唤醒词，直接进入 `LISTENING` 听取单条命令并匹配（`WAKEUP_ONLY` 模式下不可用） |
| `void stopListeningAndRecognize()` | 在 `LISTENING` 状态下手动结束录音，立即刷出 VAD 并补足尾静音刷出解码流中待匹配命令词 |
| `SpeechState getState()` | 获取当前状态 |
| `SpeechWorkMode getWorkMode()` | 获取当前工作模式 |
| `boolean isInitialized()` | 判断是否已初始化且未释放 |
| `void release()` | 停止线程并彻底释放原生 ONNX 内存 |

### 3.2 外部 PCM 推流（`EXTERNAL_PCM` 模式）

| 方法签名 | 说明 |
| :--- | :--- |
| `void feedPcm16(byte[] pcm16Le, int length, int sampleRate)` | 推入 16-bit 小端单声道 PCM 字节流（非 16kHz 自动线性重采样） |
| `void feedPcmShort(short[] pcm, int length, int sampleRate)` | 推入 16-bit `short[]` 单声道 PCM 采样 |
| `void feedPcmFloat(float[] samples, int sampleRate)` | 推入归一化至 `[-1.0, 1.0]` 的 `float[]` 采样 |

### 3.3 唤醒词 / 命令词独立热更新与离线文件识别

| 方法签名 | 说明 |
| :--- | :--- |
| `boolean updateWakeupKeywords(String inlineKeywords)` | 运行时热更新**唤醒词表**（支持直接传中文、英文、中英混合、数字拼音或原始音素，多条用 `\n` 或 `/` 分隔），不影响命令词，失败时保留原词表并返回 `false` |
| `boolean updateCommandKeywords(String inlineKeywords)` | 运行时热更新**命令词表**（支持直接传中文、英文、中英混合、数字拼音或原始音素，多条用 `\n` 或 `/` 分隔），不影响唤醒词，失败时保留原词表并返回 `false` |
| `String convertKeywords(String rawKeywords)` | 将中文、英文或数字拼音词组转换为底层 KWS 音素规则（用于调试或预览；失败或未初始化返回 `""`） |
| `void recognizePcmAsync(byte[] pcm16Le, int length, int sampleRate)` | 对完整 PCM16 字节缓冲执行一次性异步命令词匹配（自动补 200ms 前导静音与 660ms 尾静音），结果通过 `onAsrResult` 返回 |
| `void recognizeWavFileAsync(String wavFilePath)` | 对本地标准 16-bit PCM WAV 文件执行一次性异步命令词匹配（自动单声道化、16kHz 重采样并补 200ms 前导静音与 660ms 尾静音） |

---

## 4. 配置类：`SpeechConfig`

包名：`com.smarteye.libspeech.SpeechConfig`

- **极简默认配置**：
  - `SpeechConfig.createDefault()`：默认 `WAKEUP_AND_ASR`（唤醒 + 命令词识别）
  - `SpeechConfig.createWakeupOnly()`：`WAKEUP_ONLY`（仅语音唤醒，不加载命令词表与 TEN-VAD）
  - `SpeechConfig.createAsrOnly()`：`ASR_ONLY`（仅语音识别，不加载唤醒词流）
- **自定义配置**：`new SpeechConfig.Builder()...build()`（`build()` 时按 `workMode` 自动校验合法性）。

| Builder 方法 | 说明 | 默认值 |
| :--- | :--- | :--- |
| `setWorkMode(SpeechWorkMode)` | 工作模式：`WAKEUP_AND_ASR`、`WAKEUP_ONLY` 或 `ASR_ONLY` | `WAKEUP_AND_ASR` |
| `setModelSource(ModelSource)` | 模型来源：`ASSETS`（内置）或 `FILE_PATH`（外置文件） | `ASSETS` |
| `setAudioInputMode(AudioInputMode)` | 音频输入：`INTERNAL_MIC` 或 `EXTERNAL_PCM` | `INTERNAL_MIC` |
| `setKwsModelPaths(enc, dec, joiner, tokens)` | 自定义 KWS 模型与词表路径 | 内置 `speech_models/kws/*` |
| `setWakeupKeywordsFilePath(String)` | 唤醒词文件路径 | `speech_models/kws/wakeup_keywords.txt` |
| `setInlineWakeupKeywords(String)` | 代码内联唤醒词（非空时优先生效，覆盖文件规则） | `""` |
| `setCommandKeywordsFilePath(String)` | 命令词文件路径 | `speech_models/kws/command_keywords.txt` |
| `setInlineCommandKeywords(String)` | 代码内联命令词（非空时优先生效，覆盖文件规则） | `""` |
| `setKwsNumThreads(int)` | KWS 推理线程数 | `1` |
| `setKeywordsScore(float)` | 唤醒/命令词默认加权得分 | `1.5f` |
| `setKeywordsThreshold(float)` | 唤醒/命令词默认触发阈值（越大越防误触发） | `0.25f` |
| `setKwsMaxActivePaths(int)` | KWS 解码活跃路径数 | `8` |
| `setVadModelPath(String)` | TEN-VAD 模型路径 | `speech_models/vad/ten-vad.onnx` |
| `setVadThreshold(float)` | VAD 人声判定阈值 `(0, 1)` | `0.5f` |
| `setVadMinSilenceDuration(float)` | 判定说完所需的静音时长（秒） | `0.6f` |
| `setVadMinSpeechDuration(float)` | 过滤短暂噪声的最短人声时长（秒） | `0.25f` |
| `setVadMaxSpeechDuration(float)` | 单句最大说话时长（秒） | `15.0f` |
| `setVadNumThreads(int)` | VAD 推理线程数 | `1` |
| `setWakeupListenTimeoutMs(long)` | 唤醒后等待开口说话超时（毫秒，`>= 1000`） | `8000L` |
| `setAutoResumeWakeupAfterAsr(boolean)` | 唤醒/识别后是否自动继续：`WAKEUP_AND_ASR` 回到待机、`WAKEUP_ONLY` 保持唤醒、`ASR_ONLY` 持续监听 | `true` |
| `setCallbackOnMainThread(boolean)` | 是否切回主线程回调 | `true` |
| `setAudioSource(int)` | `INTERNAL_MIC` 下的 `MediaRecorder.AudioSource` | `VOICE_RECOGNITION` |
| `setDebug(boolean)` | 是否输出调试日志 | `false` |

---

## 5. 回调、结果与错误码

### 5.1 `SpeechCallback`（可继承 `SpeechCallback.SimpleSpeechCallback`）
- `onStateChanged(SpeechState oldState, SpeechState newState)`：状态变更
- `onWakeup(WakeupResult result)`：唤醒词命中（`result.getKeyword()`、`result.getTimestampMs()`）
- `onSpeechStart()` / `onSpeechEnd()`：TEN-VAD 检测到说话开始 / 结束（若 `LISTENING` 期间流式命令词提前命中，也会在触发 `onAsrResult` 前确保状态回调成对触发）
- `onAsrResult(AsrResult result)`：固定命令词解码完成（流式命中时立即返回；若句末由 TEN-VAD 判停仍未命中，则自动补 660ms 尾静音刷出命令词流后返回。`result.getText()` 为命中的命令 `@标签`，若未命中任何预设命令词则返回空字符串 `""`，`result.isEmpty()` 为 `true`；另含 `getAudioDurationMs()`、`getInferenceTimeMs()`）
- `onAsrTimeout()`：唤醒后超时无人说话
- `onError(int errorCode, String message)`：运行异常

### 5.2 `SpeechErrorCode`

| 常量 | 数值 | 说明 |
| :--- | :---: | :--- |
| `ERR_INVALID_CONFIG` | `1001` | 配置参数不合法 |
| `ERR_MODEL_NOT_FOUND` | `1002` | `FILE_PATH` 模式下缺失模型文件 |
| `ERR_INIT_KWS_FAILED` | `1003` | KWS 引擎初始化或默认词表校验失败 |
| `ERR_INIT_VAD_FAILED` | `1004` | TEN-VAD 引擎初始化失败 |
| `ERR_AUDIO_RECORD_FAILED` | `1006` | `AudioRecord` 启动/读取失败（麦克风可能被占用） |
| `ERR_PERMISSION_DENIED` | `1007` | 缺少 `RECORD_AUDIO` 权限 |
| `ERR_RECOGNIZE_FAILED` | `1008` | 离线解码失败或 WAV 格式不支持 |
| `ERR_INVALID_STATE` | `1009` | 当前状态不允许此操作 |
| `ERR_AUDIO_TIMEOUT` | `1010` | 音频读取超时 |

### 5.3 `KeywordFormatter`
- `KeywordFormatter.joinKeywords(List<String>)` / `toInlineFormat(List<String>)`：拼接多条唤醒词或命令词规则。
- `KeywordFormatter.formatRule(phrase, boostingScore, threshold, displayTag)`：生成带加权和阈值的单条规则。
  > **说明**：`phrase` 可直接传入中文（如 `"开始录像"`）、英文（如 `"hey camera"`）、数字拼音（如 `"chong2 qing4"`）或手工 `ppinyin`/ARPAbet 音素；`displayTag` 不可包含空格（未指定时 SDK 会自动生成 `@标签`）。详细转写规则见 [Android项目集成指南.md](./Android项目集成指南.md#2-自定义唤醒词与命令词)。

---

## 6. 典型代码示例

### 场景 1：极简开箱即用（默认“你好安全帽”唤醒 + 4 个固定命令）

```java
SpeechEngine.getInstance().initAsync(
        this,
        SpeechConfig.createDefault(),
        new SpeechCallback.SimpleSpeechCallback() {
            @Override
            public void onWakeup(WakeupResult result) {
                Log.i("Speech", "唤醒词: " + result.getKeyword());
            }

            @Override
            public void onAsrResult(AsrResult result) {
                if (result.isEmpty()) {
                    Log.i("Speech", "未匹配到预设命令词");
                    return;
                }
                Log.i("Speech", "命中命令: " + result.getText()
                        + " (耗时 " + result.getInferenceTimeMs() + " ms)");
            }
        },
        success -> {
            if (success) {
                SpeechEngine.getInstance().startWakeup();
            }
        });
```

### 场景 2：执法仪录像/对讲防冲突（主工程 `SpeechAssistantManager`）

```java
// useExternalAudioHelper = true：复用 AudioHelper 音频流，零麦克风冲突
SpeechAssistantManager.getInstance().initAndStart(
        getApplicationContext(),
        true,
        new SpeechCallback.SimpleSpeechCallback() {
            @Override
            public void onWakeup(WakeupResult result) {
                // 播放“滴”提示音
            }

            @Override
            public void onAsrResult(AsrResult result) {
                switch (result.getText()) {
                    case "开始录像": /* ... */ break;
                    case "结束录像": /* ... */ break;
                    case "拍照":     /* ... */ break;
                    case "紧急报警": /* ... */ break;
                }
            }
        },
        success -> Log.i("Speech", "init=" + success));
```

### 场景 3：实体按键单次命令识别（跳过唤醒词）

```java
SpeechEngine.getInstance().triggerAsrOnce();
// 若按住说话、松手立刻识别，在松手时调用：
SpeechEngine.getInstance().stopListeningAndRecognize();
```

### 场景 4：运行时独立热更新唤醒词与命令词（支持直接传中英文，无需重启）

```java
// 1. 单独热更新唤醒词（直接传中文 / 英文，自动转写并生成 @标签）
boolean wakeupOk = SpeechEngine.getInstance().updateWakeupKeywords(
        "你好安全帽\nhey camera @HEY_CAMERA");

// 2. 单独热更新命令词（支持直接传中文 + 可选加权/阈值，或数字拼音指定冷门多音字）
boolean cmdOk = SpeechEngine.getInstance().updateCommandKeywords(
        "开始录像 :1.8 #0.30\n"
      + "结束录像 :1.8 #0.30\n"
      + "拍张照片 :1.5 #0.35 @拍照\n"
      + "chong2 qing4 @重庆");
```

### 场景 5：仅使用语音唤醒（`WAKEUP_ONLY`）

```java
// 不加载 TEN-VAD 和命令词表，唤醒命中后仅触发 onWakeup，不进入识别状态
SpeechEngine.getInstance().initAsync(
        this,
        SpeechConfig.createWakeupOnly(),
        new SpeechCallback.SimpleSpeechCallback() {
            @Override
            public void onWakeup(WakeupResult result) {
                Log.i("Speech", "仅唤醒命中: " + result.getKeyword());
            }
        },
        success -> {
            if (success) {
                SpeechEngine.getInstance().start();
            }
        });
```

### 场景 6：仅使用语音识别（`ASR_ONLY`，支持持续监听与单次按键识别）

```java
// 不加载唤醒词流；调用 start()/startAsr() 持续监听说话并识别，或调用 triggerAsrOnce() 单次识别
SpeechEngine.getInstance().initAsync(
        this,
        SpeechConfig.createAsrOnly(),
        new SpeechCallback.SimpleSpeechCallback() {
            @Override
            public void onAsrResult(AsrResult result) {
                if (!result.isEmpty()) {
                    Log.i("Speech", "命中命令: " + result.getText());
                }
            }
        },
        success -> {
            if (success) {
                SpeechEngine.getInstance().start(); // 持续识别模式；若仅按键触发则按需调用 triggerAsrOnce()
            }
        });
```
