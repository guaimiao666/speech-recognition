# 离线语音唤醒与固定命令词 SDK 接口文档（`:libspeech`）

## 1. 模块概述

`:libspeech` 是面向低算力 Android 设备（如执法记录仪、智能安全帽、嵌入式 ARM 终端）设计的**纯离线、开箱即用、中英双语**语音唤醒与固定命令词识别 SDK，底层基于开源可商用的 **Sherpa-ONNX v2.0.4**（Apache 2.0 协议）。

### 内置模型组合（已直接打包进 `assets/speech_models/`）
- **语音唤醒与命令词检索 (KWS)**：`sherpa-onnx-kws-zipformer-zh-en-3M`（约 5.2 MB）—— 单模型内存下通过两条独立 `OnlineStream` 隔离**唤醒词表**与**命令词表**，无需重新训练即可免训练自定义及动态更新。
- **端点检测 (VAD)**：`ten-vad.onnx`（约 324 KB）—— 极低功耗实时切分人声起止，配合超时判断实现完整交互状态机。

### 核心特性
- **极致轻量化与低内存**：模型总体积约 **5.5 MB**（移除 78 MB Paraformer 大模型），运行时峰值内存约 **30 MB**，单句命令解码耗时仅**几十毫秒**。
- **双词表彻底隔离 & 独立热更新**：唤醒词（默认 `你好安全帽`）与命令词（默认 `开始录像`、`结束录像`、`拍照`、`紧急报警`）互不干扰，支持运行时分别调用 `updateWakeupKeywords(...)` / `updateCommandKeywords(...)` 毫秒级热更新。
- **零配置开箱即用**：模型与默认词表已内置在 `libspeech/src/main/assets/speech_models/`，零 AndroidX / Support Library 依赖，纯 Java 8 实现；配置文件仅启用 `arm64-v8a`（已预置 `armeabi-v7a` `.so` 库但默认不启用）。
- **防麦克风冲突**：支持 SDK 内部录音（`INTERNAL_MIC`）与外部音频推流（`EXTERNAL_PCM`，对接 `AudioHelper`）。

---

## 2. 状态机与线程模型

```mermaid
stateDiagram-v2
    [*] --> UNINITIALIZED
    UNINITIALIZED --> IDLE : init() / initAsync() 成功
    IDLE --> WAKEUP_STANDBY : startWakeup()
    IDLE --> LISTENING : triggerAsrOnce()
    WAKEUP_STANDBY --> LISTENING : KWS 唤醒词流命中 (onWakeup)
    WAKEUP_STANDBY --> IDLE : stopWakeup() / pause()
    LISTENING --> RECOGNIZING : TEN-VAD 检测到说完 / 达最大时长 / stopListeningAndRecognize()
    LISTENING --> WAKEUP_STANDBY : 超时未说话 (onAsrTimeout) 且 autoResume=true
    LISTENING --> IDLE : 超时未说话且 autoResume=false / stopWakeup()
    RECOGNIZING --> WAKEUP_STANDBY : KWS 命令词流解码完成 (onAsrResult) 且 autoResume=true
    RECOGNIZING --> IDLE : 解码完成且 autoResume=false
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
| `boolean init(Context context, SpeechConfig config, SpeechCallback callback)` | 同步初始化引擎（加载 KWS 与 TEN-VAD 模型，建议在子线程调用） |
| `void initAsync(Context context, SpeechConfig config, SpeechCallback callback, InitListener listener)` | **推荐**：异步初始化，默认配置传 `SpeechConfig.createDefault()` |
| `boolean startWakeup()` | 启动待机语音唤醒监听（进入 `WAKEUP_STANDBY`） |
| `void stopWakeup()` | 停止唤醒监听与内部录音，回到 `IDLE` |
| `void pause()` | 临时暂停监听（例如通话或对讲抢占麦克风时） |
| `boolean resume()` | 从暂停状态恢复待机唤醒 |
| `boolean triggerAsrOnce()` | 跳过唤醒词，直接进入 `LISTENING` 听取一条命令并匹配（适合按键触发） |
| `void stopListeningAndRecognize()` | 在 `LISTENING` 状态下手动结束录音，立即刷出 VAD 并解码命令词 |
| `SpeechState getState()` | 获取当前状态 |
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
| `boolean updateWakeupKeywords(String inlineKeywords)` | 运行时热更新**唤醒词表**（多条用 `\n` 或 `/` 分隔），不影响命令词，失败时保留原词表并返回 `false` |
| `boolean updateCommandKeywords(String inlineKeywords)` | 运行时热更新**命令词表**（多条用 `\n` 或 `/` 分隔），不影响唤醒词，失败时保留原词表并返回 `false` |
| `void recognizePcmAsync(byte[] pcm16Le, int length, int sampleRate)` | 对完整 PCM16 字节缓冲执行一次性异步命令词匹配，结果通过 `onAsrResult` 返回 |
| `void recognizeWavFileAsync(String wavFilePath)` | 对本地标准 16-bit PCM WAV 文件执行一次性异步命令词匹配（自动单声道化与 16kHz 重采样） |

---

## 4. 配置类：`SpeechConfig`

包名：`com.smarteye.libspeech.SpeechConfig`

- **极简默认配置**：`SpeechConfig.createDefault()`（默认 `ModelSource.ASSETS`、`INTERNAL_MIC`，指向内置 `speech_models/` 全套模型与默认唤醒/命令词表）。
- **自定义配置**：`new SpeechConfig.Builder()...build()`（`build()` 时自动校验合法性）。

| Builder 方法 | 说明 | 默认值 |
| :--- | :--- | :--- |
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
| `setKwsMaxActivePaths(int)` | KWS 解码活跃路径数 | `4` |
| `setVadModelPath(String)` | TEN-VAD 模型路径 | `speech_models/vad/ten-vad.onnx` |
| `setVadThreshold(float)` | VAD 人声判定阈值 `(0, 1)` | `0.5f` |
| `setVadMinSilenceDuration(float)` | 判定说完所需的静音时长（秒） | `0.6f` |
| `setVadMinSpeechDuration(float)` | 过滤短暂噪声的最短人声时长（秒） | `0.25f` |
| `setVadMaxSpeechDuration(float)` | 单句最大说话时长（秒） | `15.0f` |
| `setVadNumThreads(int)` | VAD 推理线程数 | `1` |
| `setWakeupListenTimeoutMs(long)` | 唤醒后等待开口说话超时（毫秒，`>= 1000`） | `8000L` |
| `setAutoResumeWakeupAfterAsr(boolean)` | 命令识别完成或超时后是否自动回到 `WAKEUP_STANDBY` | `true` |
| `setCallbackOnMainThread(boolean)` | 是否切回主线程回调 | `true` |
| `setAudioSource(int)` | `INTERNAL_MIC` 下的 `MediaRecorder.AudioSource` | `VOICE_RECOGNITION` |
| `setDebug(boolean)` | 是否输出调试日志 | `false` |

---

## 5. 回调、结果与错误码

### 5.1 `SpeechCallback`（可继承 `SpeechCallback.SimpleSpeechCallback`）
- `onStateChanged(SpeechState oldState, SpeechState newState)`：状态变更
- `onWakeup(WakeupResult result)`：唤醒词命中（`result.getKeyword()`、`result.getTimestampMs()`）
- `onSpeechStart()` / `onSpeechEnd()`：TEN-VAD 检测到说话开始 / 结束
- `onAsrResult(AsrResult result)`：固定命令词解码完成（`result.getText()` 为命中的命令 `@标签`，若未命中任何预设命令词则返回空字符串 `""`，`result.isEmpty()` 为 `true`；另含 `getAudioDurationMs()`、`getInferenceTimeMs()`）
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
  > **注意**：`phrase` 必须为空格分隔的音素序列（中文使用 `ppinyin` 声母+带调韵母，英文使用全大写带重音号 ARPAbet 音素，均需存在于 `kws/tokens.txt`）；`displayTag` 不可包含空格（多词建议用下划线连接）。详细的中文拼音与英文音素转换方法见 [Android项目集成指南.md](./Android项目集成指南.md#2-自定义唤醒词与命令词)。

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

### 场景 4：运行时独立热更新唤醒词与命令词（无需重启）

```java
// 1. 单独热更新唤醒词（中英混合）
String newWakeup = KeywordFormatter.toInlineFormat(Arrays.asList(
        KeywordFormatter.formatRule("n ǐ h ǎo ān q uán m ào", 1.5f, 0.25f, "你好安全帽"),
        KeywordFormatter.formatRule("HH EY1 K AE1 M ER0 AH0", 1.5f, 0.25f, "HEY_CAMERA")
));
boolean wakeupOk = SpeechEngine.getInstance().updateWakeupKeywords(newWakeup);

// 2. 单独热更新命令词（例如切换场景菜单）
String newCommands = KeywordFormatter.toInlineFormat(Arrays.asList(
        KeywordFormatter.formatRule("k āi sh ǐ l ù x iàng", 1.8f, 0.30f, "开始录像"),
        KeywordFormatter.formatRule("j ié sh ù l ù x iàng", 1.8f, 0.30f, "结束录像"),
        KeywordFormatter.formatRule("p āi zh ào", 1.5f, 0.35f, "拍照"),
        KeywordFormatter.formatRule("j ǐn j í b ào j ǐng", 2.0f, 0.35f, "紧急报警")
));
boolean cmdOk = SpeechEngine.getInstance().updateCommandKeywords(newCommands);
```
