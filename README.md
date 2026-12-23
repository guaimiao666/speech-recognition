# speech-recognition

面向低算力 Android 设备（如执法记录仪、智能安全帽、嵌入式 ARM 终端）的**纯离线、开箱即用**语音唤醒与固定命令词识别项目，底层基于开源可商用的 **Sherpa-ONNX v2.0.4**（Apache 2.0 协议），提供两套**完全独立、按需二选一**的 SDK 模块：

| 模块 | Demo | 覆盖语种 | 核心引擎 | 内置模型体积 | 适用场景 |
| :--- | :--- | :--- | :--- | :---: | :--- |
| **`:libspeech`**（轻量版） | `:app` | 中文、英文、中英混合 | `zipformer-zh-en-3M` 双流式 KWS + `TEN-VAD` | ~5.5 MB | 极致轻量、低延迟流式唤醒与命令词 |
| **`:libspeech-multilingual`**（多语种版） | `:app-multilingual` | 中、英、日、韩、粤、自动检测 | `TEN-VAD` + `300ms Pre-roll` + `SenseVoice-Small (int8)` | ~228 MB | 高精度极速多语种离线唤醒与命令词，中文原生简体，含中文拼音/日语假名读音兜底 |

> `:libspeech` 与 `:libspeech-multilingual` 各自独立打包 Sherpa-ONNX 原生库与 API JAR，**同一个宿主 App 请二选一引入**。

---

## 核心特性

- **三种工作模式按需裁剪**：支持 `WAKEUP_AND_ASR`（唤醒 + 识别，默认）、`WAKEUP_ONLY`（仅语音唤醒，不加载命令词表与 TEN-VAD）以及 `ASR_ONLY`（仅语音识别，不加载唤醒词流，支持持续监听或单次识别）。
- **极致轻量化与低内存**：内置模型总体积约 **5.5 MB**（`KWS zh-en-3M` ~5.2 MB + `TEN-VAD` ~324 KB），运行时峰值内存约 **30 MB RAM**，单句命令解码耗时仅几十毫秒。
- **双词表隔离与独立热更新**：唤醒词流（`wakeupStream`）与命令词流（`commandStream`）共用同一 KWS 模型并由 `OnlineStream` 彻底隔离，均支持实时流式解码与 TEN-VAD 句末刷出/超时兜底，同时支持运行时分别调用 `updateWakeupKeywords(...)` / `updateCommandKeywords(...)` 毫秒级热更新，无需重启引擎。
- **中英直传免手写音素**：内置离线中文单字/多音词组表与 CMUdict 英文发音词典（含 OOV 规则回退），直接传入中文、英文、中英混合或数字拼音即可自动转写，同时 100% 兼容原始 `ppinyin` / ARPAbet 音素格式与 `@展示标签`。
- **防麦克风冲突 & 离线音频识别**：支持 SDK 内部录音（`INTERNAL_MIC`）与外部音频推流（`EXTERNAL_PCM`，通过 `feedPcm16` / `feedPcmShort` / `feedPcmFloat` 对接业务音频流），并支持 `recognizePcmAsync` / `recognizeWavFileAsync` 一次性离线识别。
- **零侵入易集成**：`:libspeech` 零 AndroidX / Support Library 依赖，纯 Java 8 实现，可直接源码引用或编译导出独立 `libspeech.aar`。
- **多语种调试与演示体验增强**：`:libspeech-multilingual` 支持通过 `setCallbackOnWakeupMiss(true)` 在未命中唤醒词时也通过 `onWakeup` 回传 `rawText`（`isMatched() == false` 且保持待机）；配套 `:app-multilingual` 提供 6 套多语种界面/弹窗/日志资源（`en` / `zh` / `zh-rHK` / `zh-rTW` / `ja` / `ko`）、无重建 Activity 的应用内手动语言切换，以及界面语言与识别语种的默认值配置和持久化。

---

## 工作模式对比（`SpeechWorkMode`）

| 工作模式 | 加载组件 | 行为说明 | 推荐配置与启动方式 |
| :--- | :--- | :--- | :--- |
| `WAKEUP_AND_ASR`（默认） | KWS 唤醒流 + 命令词流 + TEN-VAD | 待机监听唤醒词，命中后回调 `onWakeup` 并自动进入 `LISTENING` 流式听取命令词 | `SpeechConfig.createDefault()` + `engine.start()` / `startWakeup()` |
| `WAKEUP_ONLY` | 仅 KWS 唤醒流 | 跳过命令词表与 TEN-VAD 加载；唤醒命中后仅回调 `onWakeup`，不进入识别状态 | `SpeechConfig.createWakeupOnly()` + `engine.start()` / `startWakeup()` |
| `ASR_ONLY` | 仅 KWS 命令词流 + TEN-VAD | 跳过唤醒词流加载；支持持续流式监听识别或单次按键/离线音频识别 | `SpeechConfig.createAsrOnly()` + `engine.start()` / `startAsr()` / `triggerAsrOnce()` |

---

## 工程结构

```text
speech-recognition/
├── app/                                  # 轻量中英版语音唤醒与命令词测试 Demo
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/smarteye/speechdemo/
│       │   └── MainActivity.java         # Demo 主界面（状态机、热更新、日志演示）
│       └── res/                          # 布局与主题资源
├── app-multilingual/                     # 多语种版语音唤醒与命令词测试 Demo
│   └── src/main/
│       ├── AndroidManifest.xml           # 已开启 android:largeHeap="true"
│       ├── java/com/smarteye/speechdemo/multilingual/
│       │   ├── LocaleHelper.java             # 界面语言与识别语种默认值配置、持久化及无重启切换
│       │   └── MultilingualMainActivity.java # 多语种界面切换、6 语种识别切换与唤醒/识别 rawText 调试演示
│       └── res/                          # 布局、主题与 6 套多语种字符串资源（en / zh / zh-rHK / zh-rTW / ja / ko）
├── libspeech/                            # 轻量中英离线语音唤醒与识别 SDK 模块
│   ├── build.gradle                      # 自动拷贝 release 产物至 libspeech.aar
│   ├── consumer-rules.pro                # 混淆保留规则
│   ├── libs/sherpa-onnx-api-2.0.4.jar    # Sherpa-ONNX Java API
│   └── src/
│       ├── main/
│       │   ├── assets/speech_models/     # 内置模型与默认词表（kws/、vad/）
│       │   ├── java/com/smarteye/libspeech/
│       │   │   ├── SpeechEngine.java     # 核心入口（单例 / 多实例）
│       │   │   ├── SpeechConfig.java     # 配置与 Builder（含 createWakeupOnly / createAsrOnly）
│       │   │   ├── SpeechWorkMode.java   # 工作模式枚举（WAKEUP_AND_ASR / WAKEUP_ONLY / ASR_ONLY）
│       │   │   ├── SpeechCallback.java   # 回调接口（含 SimpleSpeechCallback）
│       │   │   ├── SpeechState.java      # 状态枚举
│       │   │   ├── SpeechErrorCode.java  # 错误码常量
│       │   │   ├── AudioInputMode.java   # 音频输入模式（INTERNAL_MIC / EXTERNAL_PCM）
│       │   │   ├── ModelSource.java      # 模型来源（ASSETS / FILE_PATH）
│       │   │   ├── WakeupResult.java     # 唤醒结果
│       │   │   ├── AsrResult.java        # 命令词识别结果
│       │   │   ├── internal/             # KwsEngine、VadEngine、SpeechPipeline、KeywordConverter 等
│       │   │   └── util/KeywordFormatter.java
│       │   └── jniLibs/                  # arm64-v8a & armeabi-v7a 原生 .so 库
│       └── test/                         # JUnit 4 单元测试
├── libspeech-multilingual/               # 多语种离线语音唤醒与识别 SDK 模块（独立 AAR）
│   ├── build.gradle                      # 自动拷贝 release 产物至 libspeech-multilingual.aar
│   ├── consumer-rules.pro                # 混淆保留规则
│   ├── libs/sherpa-onnx-api-2.0.4.jar    # Sherpa-ONNX Java API
│   └── src/
│       ├── main/
│       │   ├── assets/speech_models_multilingual/ # 内置模型（sense_voice/、vad/、keywords/）
│       │   ├── java/com/smarteye/libspeech/multilingual/
│       │   │   ├── MultilingualSpeechEngine.java  # 核心入口（含 switchLanguage / switchLanguageAsync）
│       │   │   ├── MultilingualSpeechConfig.java  # 配置与 Builder
│       │   │   ├── SpeechLanguage.java            # 6 个 SenseVoice 原生支持语种枚举
│       │   │   ├── WakeupResult.java              # 唤醒结果（含 rawText 与 isMatched()）
│       │   │   └── internal/                      # SenseVoiceEngine、VadEngine、AudioPreRollBuffer、MultilingualKeywordMatcher、ZhPinyinTable、JaKanaTable 等
│       │   └── jniLibs/                  # arm64-v8a & armeabi-v7a 原生 .so 库
│       └── test/                         # JUnit 4 单元测试
├── SDK使用与集成总览.md                  # 双模块完整接口、词表语法与集成汇总文档
├── build.gradle
├── config.gradle                         # compileSdk=30, minSdk=21, targetSdk=30
├── settings.gradle
└── LICENSE                               # Apache License 2.0
```

---

## 内置模型与默认词表

### `:libspeech`（轻量中英版）

模型已打包在 `libspeech/src/main/assets/speech_models/` 中，安装即可离线运行：

| 组件 | 内置模型 / 文件 | 位置（`assets/speech_models/`） | 体积 |
| :--- | :--- | :--- | :---: |
| **唤醒与命令词 (KWS)** | `sherpa-onnx-kws-zipformer-zh-en-3M` | `kws/encoder.int8.onnx`、`decoder.onnx`、`joiner.int8.onnx`、`tokens.txt`、`empty_keywords.txt` | ~5.2 MB |
| **端点检测 (VAD)** | `ten-vad.onnx` | `vad/ten-vad.onnx` | ~324 KB |

- **默认唤醒词（`kws/wakeup_keywords.txt`）**：`你好安全帽`
- **默认命令词（`kws/command_keywords.txt`）**：`开始录像`、`结束录像`、`拍照`、`紧急报警`

### `:libspeech-multilingual`（多语种版）

模型已打包在 `libspeech-multilingual/src/main/assets/speech_models_multilingual/` 中，安装即可离线运行：

| 组件 | 内置模型 / 文件 | 位置（`assets/speech_models_multilingual/`） | 体积 |
| :--- | :--- | :--- | :---: |
| **多语种解码 (SenseVoice)** | `sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8` | `sense_voice/model.int8.onnx`、`tokens.txt` | ~228 MB |
| **中文拼音字典** | `zh_char_ppinyin.bin` | `keywords/zh_char_ppinyin.bin` | ~193 KB |
| **日语假名读音表** | `ja_kanji_kana.bin` | `keywords/ja_kanji_kana.bin` | ~161 KB |
| **端点检测 (VAD)** | `ten-vad.onnx` | `vad/ten-vad.onnx` | ~324 KB |
| **默认英文词表** | `default_wakeup_keywords.txt` / `default_command_keywords.txt` | `keywords/` | <1 KB |

---

## 快速开始

### 1. 唤醒 + 命令词识别（默认 `WAKEUP_AND_ASR`）

```java
SpeechEngine.getInstance().initAsync(
        this,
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
        success -> {
            if (success) {
                SpeechEngine.getInstance().start();
            }
        });
```

### 2. 仅使用语音唤醒（`WAKEUP_ONLY`）

```java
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

### 3. 仅使用语音识别（`ASR_ONLY`）

```java
SpeechEngine.getInstance().initAsync(
        this,
        SpeechConfig.createAsrOnly(),
        new SpeechCallback.SimpleSpeechCallback() {
            @Override
            public void onAsrResult(AsrResult result) {
                if (!result.isEmpty()) {
                    Log.i("Speech", "识别命令: " + result.getText());
                }
            }
        },
        success -> {
            if (success) {
                // 持续监听识别（流式实时命中或句末刷出后继续监听）：
                SpeechEngine.getInstance().start();
                // 或按需在按键触发时调用单次识别：
                // SpeechEngine.getInstance().triggerAsrOnce();
            }
        });
```

### 4. 运行时独立热更新唤醒词 / 命令词（支持直接传中英文）

```java
// 仅更新唤醒词（直接传中文 / 英文，多条使用 \n 或 / 分隔）
SpeechEngine.getInstance().updateWakeupKeywords(
        "你好安全帽\nhey camera @HEY_CAMERA");

// 仅更新命令词（支持可选加权/阈值、同义词 @标签，或数字拼音指定冷门多音字）
SpeechEngine.getInstance().updateCommandKeywords(
        "开始录像 :1.8 #0.30\n"
      + "拍张照片 :1.5 #0.35 @拍照\n"
      + "chong2 qing4 @重庆");
```

---

## 环境要求与构建测试

- **运行环境**：Android 5.0（API 21）及以上
- **编译环境**：JDK 8、Android SDK（配置 `ANDROID_HOME` 或在根目录创建 `local.properties` 指定 `sdk.dir`）
- **CPU 架构**：两个 SDK 模块（`:libspeech` 与 `:libspeech-multilingual`）均已内置 **`arm64-v8a` 与 `armeabi-v7a`** 双架构 `.so` 库，宿主 App 可按目标设备通过 `abiFilters` 选用

```bash
# 运行单元测试
./gradlew :libspeech:testReleaseUnitTest :libspeech-multilingual:testReleaseUnitTest

# 编译测试 Demo APK
./gradlew :app:assembleDebug                  # 轻量中英 Demo
./gradlew :app-multilingual:assembleDebug     # 多语种 Demo

# 打包独立集成用的 AAR（二选一引入宿主项目）
./gradlew :libspeech:assembleRelease                  # -> libspeech/build/outputs/aar/libspeech.aar
./gradlew :libspeech-multilingual:assembleRelease     # -> libspeech-multilingual/build/outputs/aar/libspeech-multilingual.aar
```

---

## 详细文档

- [双模块 SDK 使用与集成总览](SDK使用与集成总览.md)（包含两套模块的完整 API、参数、词表规则、中英/多语种阈值与加权调优规则、集成清单与常见问题排查）

---

## 开源协议

本项目基于 [Apache License 2.0](LICENSE) 开源；底层语音推理引擎依赖 [Sherpa-ONNX](https://github.com/k2-fsa/sherpa-onnx)（Apache License 2.0）。
