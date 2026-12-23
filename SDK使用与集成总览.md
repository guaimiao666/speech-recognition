# 离线语音唤醒与识别 SDK 使用与集成总览

本文档汇总了本仓库两套**完全独立、按需二选一**的离线语音 SDK 模块（均基于开源可商用的 **Sherpa-ONNX v2.0.4**，Apache 2.0 协议）：

- **`:libspeech`**（轻量版）：中英双语、极速流式 KWS 唤醒与命令词识别；
- **`:libspeech-multilingual`**（多语种版）：基于 **SenseVoice-Small (int8)**，内置 **中 / 英 / 日 / 韩 / 粤 / 自动检测** 离线唤醒与固定命令词识别，附带中文拼音与日语假名读音兜底，支持运行时切换语种。

> [!WARNING]
> **互斥提示**：`:libspeech` 与 `:libspeech-multilingual` 各自独立打包 `sherpa-onnx-api-2.0.4.jar` 与 Sherpa-ONNX 原生 `.so` 库，**同一个宿主 App 请二选一引入，不要同时依赖两个 AAR**。

---

## 1. 模块选型对比

| 维度 | `:libspeech`（轻量中英版） | `:libspeech-multilingual`（多语种版） |
| :--- | :--- | :--- |
| **对应 Demo 模块** | `:app` | `:app-multilingual` |
| **包名入口** | `com.smarteye.libspeech.SpeechEngine` | `com.smarteye.libspeech.multilingual.MultilingualSpeechEngine` |
| **覆盖语种** | 中文、英文、中英混合 | 内置 **中/英/日/韩/粤/自动检测** |
| **核心引擎** | `zipformer-zh-en-3M` 双流式 KWS + `TEN-VAD` | `TEN-VAD` + `300ms Pre-roll` + `SenseVoice-Small (int8)` + 多语种模糊匹配 |
| **内置模型体积** | ~5.5 MB（KWS ~5.2 MB + VAD ~324 KB） | ~228 MB（SenseVoice-Small int8 ~228 MB + VAD ~324 KB + 拼音/假名读音表 ~354 KB） |
| **AAR 产物体积** | ~31 MB（含 32/64 位 `.so`） | 约 200+ MB（含 32/64 位 `.so` 与模型） |
| **运行时峰值内存** | 约 30 MB RAM | 约 350–450 MB PSS（推荐 64 位 `arm64-v8a` 设备并开启 `largeHeap="true"`） |
| **唤醒触发延迟** | 极低（实时流式，~0.1s–0.3s） | 低（VAD 停顿判停 + SenseVoice 解码 ~50–100 ms） |
| **词表输入方式** | 中文 / 英文 / 中英混合 / 数字拼音（自动转写）或原始音素 | 原语种自然文本 + `\|` 口语别名 + `@标签` + `#阈值` |
| **适用场景** | 国内低算力设备、对体积/功耗/延迟极致敏感 | 国际市场多语种设备、需要运行时切换语种 |

---

## 2. 通用概念与状态机

两个模块保持一致的生命周期模型、工作模式与音频输入抽象，降低切换成本。

### 2.1 工作模式（`SpeechWorkMode`）与输入/模型来源

- **`SpeechWorkMode`**：
  - `WAKEUP_AND_ASR`（默认）：待机监听唤醒词 → 命中后进入 `LISTENING` 听取命令词 → 返回待机或空闲；
  - `WAKEUP_ONLY`：仅唤醒，不进入命令识别（注：`:libspeech` 会跳过加载 TEN-VAD；`:libspeech-multilingual` 仍需要 TEN-VAD 切分待机人声）；
  - `ASR_ONLY`：跳过唤醒，通过 `start()` / `startAsr()` 持续识别或 `triggerAsrOnce()` 单次按键识别。
- **`AudioInputMode`**：`INTERNAL_MIC`（SDK 内置 16kHz 录音） / `EXTERNAL_PCM`（宿主通过 `feedPcm16` / `feedPcmShort` / `feedPcmFloat` 推流，避免与录像/对讲抢占麦克风）。
- **`ModelSource`**：`ASSETS`（内置模型，默认） / `FILE_PATH`（外部绝对路径）。

### 2.2 状态机（`SpeechState`）

```text
UNINITIALIZED
  └─ init() / initAsync() ──▶ IDLE
                                ├─ start() / startWakeup() ──▶ WAKEUP_STANDBY ──(onWakeup)──▶ LISTENING
                                └─ start() [ASR_ONLY] / startAsr() / triggerAsrOnce() ───────▶ LISTENING
                                                                                                  │
                                                                 (命中 / VAD 结束 / 手动停止) ─────▼
                                                                                             RECOGNIZING
                                                                                                  │
                                                                         (onAsrResult) ───────────▼
                                                          autoResume=true: 回 WAKEUP_STANDBY 或 LISTENING
                                                          autoResume=false: 回 IDLE
任意状态 ─ release() ──▶ RELEASED
```

### 2.3 回调接口（`SpeechCallback`）

两套模块均提供 `SpeechCallback` 与空实现基类 `SpeechCallback.SimpleSpeechCallback`，默认切回 Android 主线程回调（可通过 `setCallbackOnMainThread(false)` 关闭）：

- `onStateChanged(SpeechState oldState, SpeechState newState)`
- `onWakeup(WakeupResult result)`（多语种版额外提供 `result.getRawText()` 与 `result.isMatched()`；默认仅命中时回调，开启 `setCallbackOnWakeupMiss(true)` 后待机态未命中或空文本也会回调，`isMatched()` 为 `false`、`getKeyword()` 为 `""`、`getRawText()` 为本次解码文本，且引擎保持在 `WAKEUP_STANDBY`）
- `onSpeechStart()` / `onSpeechEnd()`
- `onAsrResult(AsrResult result)`（未命中时 `result.isEmpty()` 为 `true`、`getText()` 为 `""`；多语种版 `getRawText()` 始终保留 SenseVoice 原始转写）
- `onAsrTimeout()`
- `onError(int errorCode, String message)`

### 2.4 错误码总表（`SpeechErrorCode`）

| 常量 | 数值 | 所属模块 | 含义 |
| :--- | :---: | :---: | :--- |
| `ERR_INVALID_CONFIG` | `1001` | 共用 | 配置参数不合法 |
| `ERR_MODEL_NOT_FOUND` | `1002` | 共用 | `FILE_PATH` 模式下模型文件缺失 |
| `ERR_INIT_KWS_FAILED` | `1003` | `:libspeech` | KWS 引擎初始化或词表校验失败（常见于 `.so` 缺失） |
| `ERR_INIT_VAD_FAILED` | `1004` | 共用 | TEN-VAD 引擎初始化失败 |
| `ERR_INIT_ASR_FAILED` | `1005` | `:libspeech-multilingual` | SenseVoice 模型初始化失败 |
| `ERR_AUDIO_RECORD_FAILED` | `1006` | 共用 | `AudioRecord` 启动/读取失败（麦克风可能被占用） |
| `ERR_PERMISSION_DENIED` | `1007` | 共用 | 缺少 `RECORD_AUDIO` 权限 |
| `ERR_RECOGNIZE_FAILED` | `1008` | 共用 | 解码异常或 WAV 文件格式不支持 |
| `ERR_INVALID_STATE` | `1009` | 共用 | 当前状态不允许此操作 |
| `ERR_AUDIO_TIMEOUT` | `1010` | 共用 | 音频超时 |
| `ERR_SWITCH_LANGUAGE_FAILED` | `1011` | `:libspeech-multilingual` | 运行时切换语种或新词表无效 |

---

## 3. 模块一：`:libspeech`（轻量中英流式 KWS）

- **包名**：`com.smarteye.libspeech`
- **内置资产**：`libspeech/src/main/assets/speech_models/`（`kws/encoder.int8.onnx`、`decoder.onnx`、`joiner.int8.onnx`、`tokens.txt`、`empty_keywords.txt`、默认唤醒词 `你好安全帽`、默认命令词 `开始录像 / 结束录像 / 拍照 / 紧急报警`，以及 `vad/ten-vad.onnx`）。
- **流式机制**：唤醒词流（`wakeupStream`）与命令词流（`commandStream`）共用一份 KWS 模型但彼此隔离，`LISTENING` 阶段实时流式匹配命令词，句末由 TEN-VAD 判停并自动补 660ms 尾静音刷出兜底；离线音频接口自动补 200ms 前导静音 + 660ms 尾静音。

### 3.1 `SpeechConfig` 关键参数与默认值

| 方法 | 默认值 | 说明 |
| :--- | :--- | :--- |
| `setWorkMode(SpeechWorkMode)` | `WAKEUP_AND_ASR` | `WAKEUP_AND_ASR` / `WAKEUP_ONLY` / `ASR_ONLY` |
| `setModelSource(ModelSource)` | `ASSETS` | `ASSETS` / `FILE_PATH` |
| `setAudioInputMode(AudioInputMode)` | `INTERNAL_MIC` | `INTERNAL_MIC` / `EXTERNAL_PCM` |
| `setInlineWakeupKeywords(String)` | `""` | 内联唤醒词（非空时优先于文件） |
| `setInlineCommandKeywords(String)` | `""` | 内联命令词（非空时优先于文件） |
| `setKwsNumThreads(int)` | `1` | KWS 推理线程数 |
| `setKeywordsScore(float)` | `1.5f` | 默认加权得分 |
| `setKeywordsThreshold(float)` | `0.25f` | 默认触发阈值（越大越防误触发） |
| `setKwsMaxActivePaths(int)` | `8` | KWS 解码活跃路径数（适配多条同前缀命令词） |
| `setVadThreshold(float)` | `0.5f` | TEN-VAD 人声判定阈值 `(0, 1)` |
| `setVadMinSilenceDuration(float)` | `0.6f` | 句末停顿判定时长（秒） |
| `setWakeupListenTimeoutMs(long)` | `8000L` | 唤醒后等待开口超时（毫秒，`>= 1000`） |
| `setAutoResumeWakeupAfterAsr(boolean)` | `true` | 唤醒/识别后是否自动回到待机或继续监听 |
| `setCallbackOnMainThread(boolean)` | `true` | 是否切回主线程回调 |

快捷工厂：`SpeechConfig.createDefault()`、`SpeechConfig.createWakeupOnly()`、`SpeechConfig.createAsrOnly()`。

### 3.2 `SpeechEngine` 常用方法

- 生命周期与控制：`getInstance()`、`init(...)`、`initAsync(...)`、`start()`、`stop()`、`startWakeup()`、`stopWakeup()`、`startAsr()`、`stopAsr()`、`pause()`、`resume()`、`triggerAsrOnce()`、`stopListeningAndRecognize()`、`getState()`、`getWorkMode()`、`isInitialized()`、`release()`。
- 词表热更新与调试：`updateWakeupKeywords(String)`、`updateCommandKeywords(String)`、`convertKeywords(String)`。
- 外部音频与离线文件：`feedPcm16(...)`、`feedPcmShort(...)`、`feedPcmFloat(...)`、`recognizePcmAsync(...)`、`recognizeWavFileAsync(String)`。

### 3.3 词表规则语法（自动转写 + 兼容原始音素）

多条规则用 `\n` 或 `/` 分隔，支持直接传中文、英文、中英混合或数字声调拼音（`1~4` 声，`5` 轻声，`v`/`u:` 表示 `ü`），也向后兼容手写 `ppinyin` / ARPAbet 音素：

```text
<词组或音素序列> [:加权分] [#触发阈值] [@展示标签]
```

```text
你好安全帽
hey camera @HEY_CAMERA
开始录像 :1.8 #0.30
拍张照片 :1.5 #0.35 @拍照
chong2 qing4 @重庆
```

#### 阈值（`#`）与加权（`:`）规则说明

`:libspeech` 的唤醒流与命令词流共用同一份 `KeywordSpotter` 实例，因此全局默认参数共用；如需区分唤醒/命令词或单独微调某条词，在词表行尾通过 `:加权` 和 `#阈值` 单条覆写：

| 参数 | 全局配置 / 行尾语法 | 默认值 | 常用范围 | 灵敏度方向与作用 |
| :--- | :--- | :---: | :---: | :--- |
| **加权（Boosting Score）** | `setKeywordsScore(float)` / `:数值` | `1.5f` | `1.0 ~ 2.5` | **越大越灵敏**：在流式 Beam Search 中为命中路径的每个 token 增加对数概率偏置；太大会把相近普通话强行拉成关键词导致误触，太小则轻声/快语速易漏报 |
| **阈值（Trigger Threshold）** | `setKeywordsThreshold(float)` / `#数值` | `0.25f` | `0.20 ~ 0.45` | **越小越灵敏**：触发关键词所需的声学概率下限 `(0, 1]`；调小更容易触发但误触增加，调大更防误触但要求发音更清晰 |

- **内置示例**：
  - 唤醒词（4–5 字长词）：`你好安全帽`（使用全局默认 `:1.5 #0.25`）
  - 命令词：`开始录像 :1.8 #0.30`、`结束录像 :1.8 #0.30`、`拍照 :1.5 #0.35`（2 字短词音节少，阈值比 4 字词高）、`紧急报警 :2.0 #0.35`
- **调优建议**：**优先调 `#阈值`**；如果短词或同前缀词漏报，再把 `:加权` 提到 `1.8 ~ 2.0`（同前缀词较多时可将 `kwsMaxActivePaths` 从 `8` 调高至 `10 ~ 12`）。
- **VAD 阈值说明**：`:libspeech` 的 `vadThreshold` 默认 `0.50f`，**仅用于命令词阶段判停，不影响待机唤醒**。

### 3.4 快速开始示例

```java
SpeechEngine.getInstance().initAsync(
        getApplicationContext(),
        SpeechConfig.createDefault(),
        new SpeechCallback.SimpleSpeechCallback() {
            @Override
            public void onWakeup(WakeupResult result) {
                Log.i("Speech", "唤醒命中: " + result.getKeyword());
            }

            @Override
            public void onAsrResult(AsrResult result) {
                if (!result.isEmpty()) {
                    Log.i("Speech", "命中命令: " + result.getText());
                }
            }
        },
        ok -> {
            if (ok) {
                SpeechEngine.getInstance().start();
            }
        });

// 运行时热更新词表（无需重启引擎）
SpeechEngine.getInstance().updateCommandKeywords(
        "开始录像 :1.8 #0.30\n结束录像 :1.8 #0.30\n拍照 :1.5 #0.35");

// 按键单次识别（跳过唤醒词）与外部 PCM 推流
SpeechEngine.getInstance().triggerAsrOnce();
// 松手立即结束说话并触发解码：
SpeechEngine.getInstance().stopListeningAndRecognize();
// EXTERNAL_PCM 模式下由业务音频回调送入：
// SpeechEngine.getInstance().feedPcm16(pcmBytes, len, sampleRate);
```

- **工具类 `KeywordFormatter`**（`com.smarteye.libspeech.util.KeywordFormatter`）：提供 `joinKeywords(List<String>)`、`toInlineFormat(List<String>)` 以及 `formatRule(String tokenizedPhrase, float boostingScore, float threshold, String displayTag)`，便于程序化拼接规则。
- **手工音素兼容格式**：除自动转写外，也支持直接传入 `kws/tokens.txt` 中的原始音素序列（中文 `ppinyin` 拆分为“声母 + 带声调韵母”，如 `k āi sh ǐ l ù x iàng :1.8 #0.30 @开始录像`；英文使用全大写带重音数字 `0/1/2` 的 CMUdict ARPAbet，如 `HH EY1 K AE1 M ER0 AH0 @HEY_CAMERA`）。`@标签` 不可包含空格。

---

## 4. 模块二：`:libspeech-multilingual`（多语种离线唤醒与识别）

- **包名**：`com.smarteye.libspeech.multilingual`
- **内置资产**：`libspeech-multilingual/src/main/assets/speech_models_multilingual/`（`sense_voice/model.int8.onnx`、`sense_voice/tokens.txt`、`vad/ten-vad.onnx`、`keywords/default_{wakeup,command}_keywords.txt`、`keywords/zh_char_ppinyin.bin`、`keywords/ja_kanji_kana.bin`）。
- **核心设计**：
  - 待机时仅常驻低功耗 `TEN-VAD`，人声起点前保留 **300ms 环形预录音缓冲（Pre-roll）** 防止短促清辅音（如 `Photo`、`Stop`、`拍照`）被截头；
  - 解码引擎为 **`SenseVoice-Small (int8)`**（内置轻声自动增益 AGC 与短静音填充，原生支持 `zh`、`en`、`ja`、`ko`、`yue`、`auto`，解码速度极快且中文原生输出简体）；
  - 文本归一化器自动处理拉丁重音折叠、德语 `ß → ss`、俄语 `ё → е`、阿拉伯语变音符/字母变体、日语片假名转平假名、中文高频繁转简、泰语元音/声调符保留（保留韩语 Hangul 音节与日语浊音），中文/自动检测模式下额外启用离线无调拼音与模糊音兜底匹配（`zh_char_ppinyin.bin`），日语/自动检测模式下额外启用离线汉字→平假名与浊音/长音模糊兜底匹配（`ja_kanji_kana.bin`），并通过**精确匹配 → 边界/连续脚本子串 → 滑动窗口 Levenshtein 模糊匹配 → 中文拼音/日语假名兜底匹配**多级评分判定命中；
  - 运行时切换语种：同语种仅热换词表免重载；语种变化时安全释放并重建 SenseVoice 实例（失败时尝试回滚原语种）。

### 4.1 内置语种枚举（`SpeechLanguage`）

| 枚举 | 代码 | 显示名 | 枚举 | 代码 | 显示名 |
| :--- | :---: | :--- | :--- | :---: | :--- |
| `ZH` | `zh` | 中文 | `KO` | `ko` | 한국어 |
| `EN` | `en` | English（默认） | `YUE` | `yue` | 粤语 |
| `JA` | `ja` | 日本語 | `AUTO` | `auto` | 自动检测 (Auto) |

### 4.2 `MultilingualSpeechConfig` 关键参数与默认值

| 方法 | 默认值 | 说明 |
| :--- | :--- | :--- |
| `setLanguage(SpeechLanguage)` | `SpeechLanguage.EN` | 目标识别语种 |
| `setCustomLanguageCode(String)` | `""` | 自定义 SenseVoice 语种代码（须为 `zh`/`en`/`ja`/`ko`/`yue`/`auto`，非空优先） |
| `setSenseVoiceModelPaths(model, tokens)` | `speech_models_multilingual/sense_voice/*` | SenseVoice 模型与 tokens 路径 |
| `setSenseVoiceUseItn(boolean)` | `true` | 是否开启逆文本归一化（ITN） |
| `setAsrNumThreads(int)` | `2` | SenseVoice 推理线程数 |
| `setPreRollMs(int)` | `300` | VAD 人声起点前保留的预录音毫秒数（`0..1500`） |
| `setWakeupMatchThreshold(float)` | `0.74f` | 唤醒词默认模糊匹配阈值 `(0, 1]` |
| `setCommandMatchThreshold(float)` | `0.66f` | 命令词默认模糊匹配阈值 `(0, 1]` |
| `setMaxWakeupSpeechDurationSec(float)` | `4.5f` | 待机态最大单段语音时长（超长直接跳过防误触发） |
| `setVadThreshold(float)` | `0.40f` | TEN-VAD 人声判定阈值 `(0, 1)` |
| `setVadMinSpeechDuration(float)` | `0.18f` | 最短有效人声时长（秒） |
| `setVadMinSilenceDuration(float)` | `0.40f` | 停顿判定时长（秒） |
| `setInlineWakeupKeywords(String)` | `""` | 内联唤醒词（非空时优先于文件） |
| `setInlineCommandKeywords(String)` | `""` | 内联命令词（非空时优先于文件） |
| `setCallbackOnWakeupMiss(boolean)` | `false` | 唤醒待机态未命中时是否仍回调 `onWakeup`（`isMatched()=false`、`keyword=""`、保留 `rawText`，保持 `WAKEUP_STANDBY`） |

快捷工厂：`createDefault()`、`createForLanguage(lang, wakeupRules, commandRules)`、`createWakeupOnly(lang, wakeupRules)`、`createAsrOnly(lang, commandRules)`。

### 4.3 `MultilingualSpeechEngine` 专属语种切换方法

除与 `:libspeech` 一致的生命周期、热更新（`updateWakeupKeywords` / `updateCommandKeywords`）、推流及离线识别方法外，新增：

- `SpeechLanguage getCurrentLanguage()` / `String getCurrentLanguageCode()`
- `boolean switchLanguage(SpeechLanguage lang, String wakeupKeywords, String commandKeywords)`
- `void switchLanguageAsync(SpeechLanguage lang, String wakeupKeywords, String commandKeywords, InitListener listener)`
- `boolean switchLanguageByCode(String isoCode, String wakeupKeywords, String commandKeywords)`
- `void switchLanguageByCodeAsync(String isoCode, String wakeupKeywords, String commandKeywords, InitListener listener)`

> 切换接口中 `wakeupKeywords` / `commandKeywords` 传 `null` 时保留原有词表。

### 4.4 词表规则语法（自然文本 + 别名）

多条规则用 `\n` 或 `/` 分隔，忽略空行与 `#` 注释行；兼容旧 `:score` 修饰符（离线 ASR 模式下自动忽略）：

```text
口语表达1|口语表达2|口语表达3 [@显示标签] [#单条阈值]
```

```text
# 中文 / 日语 / 英文示例
你好助手|你好小安 @你好助手 #0.74
開始录像|开始录像 @StartRecording #0.66
録画開始|ろくがかいし @StartRecording
start recording|begin recording @StartRecording
```

#### 阈值（`#`）与加权（`:`）规则说明

`:libspeech-multilingual` 底层先由 `SenseVoice-Small` 将语音整段转写为文本，再做多级相似度与拼音/假名兜底匹配，因此**不支持解码期按词加权**：

| 参数 | 全局配置 / 行尾语法 | 默认值 | 推荐范围 | 灵敏度方向与作用 |
| :--- | :--- | :---: | :---: | :--- |
| **加权（`:score`）** | 仅兼容语法 `:数值` | — | — | **不生效 / 静默忽略**：词表写了 `:1.8` 不会报错，但不参与打分；提命中率请通过 `\|` 添加口语/近音别名，或调低行尾 `#阈值` |
| **唤醒阈值** | `setWakeupMatchThreshold(float)` / `#数值` | `0.74f` | `0.70 ~ 0.80` | **越小越灵敏**：全天候待机相似度门槛 `(0, 1]`，需兼顾易唤醒与控制日常对话误触 |
| **命令词阈值** | `setCommandMatchThreshold(float)` / `#数值` | `0.66f` | `0.62 ~ 0.75` | **越小越灵敏**：仅在唤醒后短监听窗（默认 8 秒）内生效的相似度门槛 `(0, 1]`，可相对宽松以容忍口音 |

- **多级匹配得分档位（便于确定阈值）**：
  - 精确相等：`1.00`
  - 子串 / 完整词边界命中：`0.95`
  - 中文拼音 / 日语假名完全同音（如 `你好住手 → 你好助手`、`六画開始 → 録画開始`）：`0.96`
  - 中文模糊音 / 日语清浊音与长音同音（如 `こんにちわ → こんにちは`、`六か開始 → 録画開始`）：`0.92`
  - 滑窗 / 全串 Levenshtein 模糊匹配：`1 - 编辑距离 / 最大长度`（拼音与假名路径分别乘 `0.94` / `0.90`）。例如：4 字中文错 1 字字面 `0.75`（过 `0.74`）；日语 `六ろ開始 → 録画開始` 约 `0.78`、`六六開始 → 録画開始` 约 `0.67`（过 `0.66`）。
- **短词防误触硬保护**：单字符词仅允许精确命中；2 字中文词拼音兜底需 `>= 0.82`；3 假名日语短词仅允许模糊同音（`0.86`）或全串相似 `>= 0.80`。
- **VAD 阈值说明**：多语种版**唤醒和命令词都要先经过 TEN-VAD 切段**（默认 `vadThreshold = 0.40f`、`vadMinSpeechDuration = 0.18f`）。若远场或轻声完全没反应，可小幅调低 `vadThreshold`，但不建议低于 `0.35f`（否则底噪易频繁触发解码）。

### 4.5 快速开始与热切换示例

```java
MultilingualSpeechConfig config = new MultilingualSpeechConfig.Builder()
        .setLanguage(SpeechLanguage.ZH)
        .setInlineWakeupKeywords("你好助手|你好小安 @你好助手")
        .setInlineCommandKeywords("开始录像 @开始录像\n结束录像|停止录像 @结束录像")
        .setCallbackOnWakeupMiss(true) // 可选：未命中唤醒词时也回调 rawText 便于调试（默认 false）
        .build();

MultilingualSpeechEngine.getInstance().initAsync(
        getApplicationContext(),
        config,
        new SpeechCallback.SimpleSpeechCallback() {
            @Override
            public void onWakeup(WakeupResult result) {
                if (result.isMatched()) {
                    Log.i("MultiSpeech", "唤醒命中=" + result.getKeyword() + ", raw=" + result.getRawText());
                } else {
                    Log.i("MultiSpeech", "唤醒未命中, raw=" + result.getRawText());
                }
            }

            @Override
            public void onAsrResult(AsrResult result) {
                Log.i("MultiSpeech", "命令=" + result.getText() + ", raw=" + result.getRawText());
            }
        },
        ok -> {
            if (ok) {
                MultilingualSpeechEngine.getInstance().startWakeup();
            }
        });

// 运行时切换至日语
MultilingualSpeechEngine.getInstance().switchLanguageAsync(
        SpeechLanguage.JA,
        "こんにちはアシスタント|こんにちは|今日は @Wakeup",
        "録画開始|録画を始めて @StartRecording\n写真を撮って|写真撮影 @TakePhoto",
        ok -> Log.i("MultiSpeech", "switch JA ok=" + ok));
```

### 4.6 `:app-multilingual` 演示应用说明

- **6 套多语种资源**：`res/values/`（默认英语 `en`）、`values-zh/`、`values-zh-rHK/`、`values-zh-rTW/`、`values-ja/`、`values-ko/`，覆盖界面标题/按钮、引擎状态、语种下拉项、Toast 弹窗及运行日志（当前共 90 个 key）。
- **无重启手动切换界面语言**：顶部“界面语言”下拉框支持应用内实时切换（`跟随系统` 与上述 6 种语言，选项使用各语种自称便于切回），通过 `createConfigurationContext` 原地刷新界面文案与状态，**不调用 `recreate()`**，避免中断已初始化的 SenseVoice 引擎。
- **默认值配置与持久化（[LocaleHelper.java](app-multilingual/src/main/java/com/smarteye/speechdemo/multilingual/LocaleHelper.java)）**：
  - 使用 `SharedPreferences`（`multilingual_demo_prefs`）持久化界面语言（`ui_language_tag`）和识别语种（`speech_language_code`）；
  - 可通过编译期常量 `DEFAULT_UI_LANGUAGE_TAG` / `DEFAULT_SPEECH_LANGUAGE` 或运行时 `setDefaultUiLanguageTag(...)` / `setDefaultSpeechLanguage(...)` 预设默认值，并支持 `clearSavedLanguages(...)` 清除已保存偏好；
  - 界面语言读取优先级：`已保存值 → 配置默认值`；识别语种读取优先级：`已保存值 → 配置默认值 → 按生效界面/系统语言映射`。
- **唤醒调试展示**：Demo 默认开启 `.setCallbackOnWakeupMiss(true)`，未命中唤醒词时也会在“原始转写”与运行日志中展示本次解码出的 `rawText`（不播放提示音、不切换待机状态）。

---

## 5. 构建产物与 Android 集成检查清单

### 5.1 Gradle 构建与测试命令

```powershell
# 单元测试
.\gradlew.bat :libspeech:testReleaseUnitTest :libspeech-multilingual:testReleaseUnitTest

# 打包 AAR（二选一）
.\gradlew.bat :libspeech:assembleRelease                 # -> libspeech/build/outputs/aar/libspeech.aar
.\gradlew.bat :libspeech-multilingual:assembleRelease    # -> libspeech-multilingual/build/outputs/aar/libspeech-multilingual.aar

# 编译配套 Demo APK
.\gradlew.bat :app:assembleDebug                         # 轻量中英 Demo
.\gradlew.bat :app-multilingual:assembleDebug            # 多语种 Demo
```

### 5.2 宿主项目 `app/build.gradle` 必配项

```groovy
android {
    defaultConfig {
        ndk {
            abiFilters 'arm64-v8a' // 如需兼容 32 位旧设备可追加 'armeabi-v7a'
        }
    }
    compileOptions {
        sourceCompatibility JavaVersion.VERSION_1_8
        targetCompatibility JavaVersion.VERSION_1_8
    }
    aaptOptions {
        noCompress 'onnx'
    }
}

dependencies {
    // 二选一引入，切勿同时依赖两个 AAR：
    implementation files('libs/libspeech.aar')
    // implementation files('libs/libspeech-multilingual.aar')

    // 纯 Java 宿主项目若未引入 Kotlin 运行时，需补充：
    implementation 'org.jetbrains.kotlin:kotlin-stdlib:1.8.22'
}
```

### 5.3 清单与混淆配置

- **权限**：`AndroidManifest.xml` 声明 `android.permission.RECORD_AUDIO`，Android 6.0+ 运行时动态申请；后台保活需使用 `ForegroundService`（Android 14+ 需 `FOREGROUND_SERVICE_MICROPHONE`）。
- **大内存（多语种版推荐）**：在 `<application>` 上添加 `android:largeHeap="true"`，降低设备运行 SenseVoice 时的内存压力。
- **混淆规则**：AAR 已内置 `consumer-rules.pro` 自动合并；若手动维护请保留：
  ```proguard
  -keep class com.k2fsa.sherpa.onnx.** { *; }
  -dontwarn com.k2fsa.sherpa.onnx.**
  -keep class com.smarteye.libspeech.** { *; }
  ```
  （`com.smarteye.libspeech.**` 同时覆盖 `com.smarteye.libspeech.multilingual.**`。）

### 5.4 常见问题与调优要点

1. **AGP 3.5.4 替换本地 AAR 后报 `1003` / 找不到 `libsherpa-onnx-jni.so`**：属于 AGP 3.5.4 `mergeDebugNativeLibs` 增量构建 bug，覆盖 `app/libs/*.aar` 后执行一次 **Clean 再重新编译**即可解决。
2. **录像/对讲时录音冲突（`1006`）**：改用 `AudioInputMode.EXTERNAL_PCM`，由业务音频采集模块统一回调 PCM 给 `feedPcm16` / `feedPcmShort` / `feedPcmFloat`。
3. **`:libspeech` 同前缀多命令词漏报**：默认 `kwsMaxActivePaths = 8`，必要时调高至 `10–12`，并对短词提高 `:加权分`（如 `:1.8`–`:2.0`）、微调 `#触发阈值`。
4. **`:libspeech-multilingual` 短词识别偏差**：优先使用 **2–4 个词/字的短语**；中文（`zh`/`auto`）已自动启用无调拼音表（`zh_char_ppinyin.bin`）兜底，日语（`ja`/`auto`）已自动启用汉字→平假名读音表（`ja_kanji_kana.bin`）兜底。调优唤醒词时可开启 `.setCallbackOnWakeupMiss(true)`，结合未命中回调中的 `result.getRawText()` 将常见近似表达用 `|` 加入别名或微调行尾 `#阈值`。

---

## 6. 核心源码与 Demo 入口索引

- **轻量版 `:libspeech`**
  - [SpeechEngine.java](libspeech/src/main/java/com/smarteye/libspeech/SpeechEngine.java)
  - [SpeechConfig.java](libspeech/src/main/java/com/smarteye/libspeech/SpeechConfig.java)
  - [KeywordFormatter.java](libspeech/src/main/java/com/smarteye/libspeech/util/KeywordFormatter.java)
  - [MainActivity.java（Demo）](app/src/main/java/com/smarteye/speechdemo/MainActivity.java)
- **多语种版 `:libspeech-multilingual`**
  - [MultilingualSpeechEngine.java](libspeech-multilingual/src/main/java/com/smarteye/libspeech/multilingual/MultilingualSpeechEngine.java)
  - [MultilingualSpeechConfig.java](libspeech-multilingual/src/main/java/com/smarteye/libspeech/multilingual/MultilingualSpeechConfig.java)
  - [WakeupResult.java](libspeech-multilingual/src/main/java/com/smarteye/libspeech/multilingual/WakeupResult.java)
  - [SpeechLanguage.java](libspeech-multilingual/src/main/java/com/smarteye/libspeech/multilingual/SpeechLanguage.java)
  - [SenseVoiceEngine.java](libspeech-multilingual/src/main/java/com/smarteye/libspeech/multilingual/internal/SenseVoiceEngine.java)
  - [ZhPinyinTable.java](libspeech-multilingual/src/main/java/com/smarteye/libspeech/multilingual/internal/ZhPinyinTable.java)
  - [JaKanaTable.java](libspeech-multilingual/src/main/java/com/smarteye/libspeech/multilingual/internal/JaKanaTable.java)
  - [LocaleHelper.java（Demo）](app-multilingual/src/main/java/com/smarteye/speechdemo/multilingual/LocaleHelper.java)
  - [MultilingualMainActivity.java（Demo）](app-multilingual/src/main/java/com/smarteye/speechdemo/multilingual/MultilingualMainActivity.java)
