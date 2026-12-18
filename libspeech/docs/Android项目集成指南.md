# Android 项目离线语音唤醒与固定命令词集成指南

本文档说明 `:libspeech`（**KWS + TEN-VAD 双词表、纯离线开箱即用、中英双语、独立热更新**）在当前 `Speech` 工程以及任意其他 Android 工程中的集成方式、唤醒词与命令词定制、防麦克风冲突调优方法。

---

## 1. 内置模型与设备要求

本模块已将以下极轻量化模型直接内置在 `libspeech/src/main/assets/speech_models/`，安装即用，**无需额外下载或推送模型文件**：

| 组件 | 内置模型 | 文件位置（`assets/speech_models/`） | 大小 | 说明 |
| :--- | :--- | :--- | :---: | :--- |
| **唤醒与命令词 (KWS)** | `kws-zipformer-zh-en-3M` | `kws/encoder.int8.onnx`、`decoder.onnx`、`joiner.int8.onnx`、`tokens.txt`、`empty_keywords.txt`、`wakeup_keywords.txt`、`command_keywords.txt` | ~5.2 MB | 单模型双流（`wakeupStream` + `commandStream`）隔离唤醒词与固定命令词，实时流式检测且支持各自热更新 |
| **端点检测 (VAD)** | `ten-vad.onnx` | `vad/ten-vad.onnx` | ~324 KB | 极低功耗实时检测说话起止、句末尾帧刷出兜底及无语音超时判断 |

### 运行环境要求
- **系统版本**：Android 5.0 (API 21) 及以上
- **CPU 架构**：默认配置仅启用 `arm64-v8a`（64 位 ARM；模块内已预置 `armeabi-v7a` `.so` 库但配置文件默认未开启）
- **内存占用**：峰值约 **30 MB RAM**，非常适合 1~2 GB 低算力执法记录仪 / 智能安全帽

---

## 2. 自定义唤醒词与命令词

模型共用同一个底层 KWS 引擎，通过 `empty_keywords.txt`（0 字节底座）隔离出两套词表：
- **唤醒词表**：[wakeup_keywords.txt](../src/main/assets/speech_models/kws/wakeup_keywords.txt)，当前预置：
  ```text
  n ǐ h ǎo ān q uán m ào @你好安全帽
  ```
- **命令词表**：[command_keywords.txt](../src/main/assets/speech_models/kws/command_keywords.txt)，当前预置：
  ```text
  k āi sh ǐ l ù x iàng :1.8 #0.30 @开始录像
  j ié sh ù l ù x iàng :1.8 #0.30 @结束录像
  p āi zh ào :1.5 #0.35 @拍照
  j ǐn j í b ào j ǐng :2.0 #0.35 @紧急报警
  ```
- **音素词表**：[tokens.txt](../src/main/assets/speech_models/kws/tokens.txt)（263 行中文拼音声母/韵母与英文音素）。

> 若需要支持多种同义说法（如“开始拍照”和“拍张照片”），在 `command_keywords.txt` 里写两行，末尾都使用相同的 `@拍照` 标签即可。

### 2.1 推荐方式：直接传入中文 / 英文 / 数字拼音（SDK 自动转写）

`:libspeech` 已内置离线中文单字/多音词组表（`zh_char_ppinyin.bin`、`zh_phrase_ppinyin.txt`）和 CMUdict 英文发音词典（`en_cmudict.txt` + 规则回退），在配置 `setInlineWakeupKeywords` / `setInlineCommandKeywords`、关键词文件或调用 `updateWakeupKeywords` / `updateCommandKeywords` 时，**直接传入中文或英文词组即可**：

```java
// 1. 纯中文（自动转写为 ppinyin 并补全 @原词）
SpeechEngine.getInstance().updateWakeupKeywords("你好安全帽");

// 2. 带加权分/阈值及同义词 @标签
SpeechEngine.getInstance().updateCommandKeywords(
        "开始录像 :1.8 #0.30\n"
      + "拍张照片 :1.5 #0.35 @拍照\n"
      + "打开WiFi :1.6 #0.30 @打开WiFi");

// 3. 英文或中英混合
SpeechEngine.getInstance().updateWakeupKeywords("hey camera @HEY_CAMERA");

// 4. 遇到冷门多音字时，可用数字声调拼音（1~4 声，5 轻声，v/u: 表示 ü）精确指定：
SpeechEngine.getInstance().updateCommandKeywords("chong2 qing4 @重庆");
```

### 2.2 进阶：原始音素规则语法（向后兼容）

若需要针对个别词微调底层音素，也支持直接编写原始 `ppinyin` / ARPAbet 音素规则（SDK 检测到已是合法音素序列会原样透传）：
```text
<发音音素序列> [:加权分] [#触发阈值] [@展示标签]
```

以 `n ǐ h ǎo ān q uán m ào @你好安全帽` 为例：
- **前面的发音音素序列（必须遵循）**：`kws/tokens.txt` 中仅包含 **263 个中文拼音音素（声母 / 带声调韵母）和英文音素，没有汉字**，因此不能直接写汉字，必须将汉字/英文按规则拆分为空格分隔的音素序列。
- **后面的 `@展示标签`（可选，且不限汉字）**：只作为该规则的自定义别名，不参与声学识别，仅决定命中后 `WakeupResult.getKeyword()` 或 `AsrResult.getText()` 返回给业务层的字符串：
  - 写 `@你好安全帽` / `@开始录像` → 回调拿到 `"你好安全帽"` / `"开始录像"`
  - 写 `@START_RECORD` → 回调拿到 `"START_RECORD"`
  - 省略不写 → 回调拿到原始音素序列

### 2.3 中文唤醒词与命令词配置（`ppinyin` 格式）

中文采用 Sherpa-ONNX 规定的 **`ppinyin` 格式**，即每个汉字拆分为“声母 + 带声调韵母”，空格隔开，且拆分后的每一项都必须存在于 `kws/tokens.txt` 的第 1 列中。获取拼音序列有 3 种方式：

#### 方式 A：使用 Sherpa-ONNX 官方工具自动转换（最准确，推荐）
```bash
pip install sherpa-onnx pypinyin
```
新建纯文本 `raw.txt`（可顺便带上可选参数和 `@展示标签`）：
```text
你好安全帽 @你好安全帽
开始录像 :1.8 #0.30 @开始录像
结束录像 :1.8 #0.30 @结束录像
```
执行转换命令（指向 `libspeech/src/main/assets/speech_models/kws/tokens.txt`）：
```bash
sherpa-onnx-cli text2token --tokens ../src/main/assets/speech_models/kws/tokens.txt --tokens-type ppinyin raw.txt command_keywords.txt
```
工具会自动生成 `k āi sh ǐ l ù x iàng :1.8 #0.30 @开始录像`，并自动检查是否存在词表外非法符号。

#### 方式 B：Python `pypinyin` 脚本批量转换（不装 `sherpa-onnx` 也能用）
```bash
pip install pypinyin
```
```python
from pypinyin import pinyin, Style

def zh_to_ppinyin(text: str) -> str:
    # strict=False 不可省，它会将 y、w 也当作声母拆开（如 眼 -> y ǎn），与 tokens.txt 保持一致
    initials = pinyin(text, style=Style.INITIALS, strict=False)
    finals = pinyin(text, style=Style.FINALS_TONE, strict=False)
    out = []
    for ini, fin in zip(initials, finals):
        if ini[0]:
            out.append(ini[0])
        if fin[0]:
            out.append(fin[0])
    return " ".join(out)

for word in ["你好安全帽", "开始录像", "结束录像", "拍照", "紧急报警"]:
    print(f"{zh_to_ppinyin(word)} @{word}")
```

#### 方式 C：少量词手动拼写 4 条规则
1. **常规汉字**：`声母` + 空格 + `带声调韵母`（如 `开` → `k āi`，`始` → `sh ǐ`，`录` → `l ù`，`像` → `x iàng`）。
2. **`y` / `w` 开头字**：把 `y`、`w` 当作声母拆开（如 `眼` → `y ǎn`，`我` → `w ǒ`，`音` → `y īn`）。
3. **零声母字**：直接写带调韵母（如 `安` → `ān`，`二` → `èr`）。
4. **轻声字**：不标声调（如 `的` → `d e`）。

### 2.4 英文与中英混合配置（CMUdict ARPAbet 格式）

英文词和中文词写在同一个词表文件中，前缀音素使用 `kws/tokens.txt` 第 4–72 行的 **全大写 CMUdict ARPAbet 音素**（元音末尾必须带有重音数字 `0 / 1 / 2`）。

#### 配置示例（英文与中英混合）
```text
HH EY1 K AE1 M ER0 AH0 @HEY_CAMERA
S T AA1 R T R IH0 K AO1 R D IH0 NG :1.8 #0.30 @START_RECORDING
S T AA1 P R IH0 K AO1 R D IH0 NG :1.8 #0.30 @STOP_RECORDING
T EY1 K AH0 F OW1 T OW0 :1.8 #0.30 @TAKE_PHOTO
IH0 M ER1 JH AH0 N S IY0 :2.0 #0.35 @EMERGENCY
n ǐ h ǎo K AE1 M ER0 AH0 @你好Camera
```

#### 获取英文音素的 2 种方式
- **方式 A：在线查词（适合少量固定词）**
  打开 CMU 发音词典：<http://www.speech.cs.cmu.edu/cgi-bin/cmudict>
  输入英文单词（如 `camera`），页面会直接输出 `K AE1 M ER0 AH0`，多个单词用空格拼接即可。
- **方式 B：Python `g2p_en` 自动批量转换（支持词典外新词/品牌名）**
  ```bash
  pip install g2p_en
  ```
  ```python
  from g2p_en import G2p

  g2p = G2p()
  for phrase in ["hey camera", "start recording", "take a photo"]:
      phones = [p for p in g2p(phrase) if p.strip() and p.isalnum()]
      tag = phrase.upper().replace(" ", "_")
      print(f"{' '.join(phones)} @{tag}")
  ```

### 2.5 注意事项与动态热更新

1. **音素必须匹配词表**：按空格拆分后的每一个音素，都必须出现在 `kws/tokens.txt` 第 1 列中（直接传中文或英文时由 SDK 自动保证）。
2. **英文音素大小写与重音**：手写英文原始音素时必须全大写，且元音必须带重音数字 `0 / 1 / 2`（例如 `AE1`、`ER0`）。
3. **`@展示标签` 不可含空格**：英文多词标签请用下划线连接（如 `@START_RECORDING`），省略 `@标签` 时 SDK 会自动将空格替换为 `_` 生成标签。
4. **控制词长防误唤醒**：建议中文使用 **3~5 字**、英文至少 **2~3 个音节**，尽量避免极短词在户外风噪下误触发。
5. **参数微调**：误唤醒多时提高 `#触发阈值`（如 `0.30` ~ `0.40`）；不灵敏时降低 `#触发阈值`（如 `0.20`）或提高 `:加权分`（如 `1.8` ~ `2.2`）。`SpeechConfig` 默认 `kwsMaxActivePaths` 为 `8`（适配多条同前缀命令词并发解码）；若命令词数量很多且前缀高度重叠，可继续适当调高 `setKwsMaxActivePaths(...)`。
6. **独立动态热更新**：无需重新打包或重启引擎，运行时可随时分别替换唤醒词与命令词（若规则无法解析或格式有误会返回 `false` 并保留原有词表）：
   ```java
   SpeechEngine.getInstance().updateWakeupKeywords("你好安全帽\nhey camera @HEY_CAMERA");
   SpeechEngine.getInstance().updateCommandKeywords(
           "开始录像 :1.8 #0.30\n"
         + "结束录像 :1.8 #0.30");
   ```

---

## 3. 集成方式

### 方式一：在本项目（`Speech`）中使用（已集成就绪）

项目已完成所有配置：
- `settings.gradle` 已引入 `':libspeech'`
- `app/build.gradle` 已依赖 `implementation project(path: ':libspeech')`
- `AudioHelper.java` 已扩展零开销 PCM 回调 `OnPcmDataListener`
- `SpeechAssistantManager.java` 已封装开箱即用业务入口

在 `MainService` 或业务 Activity 中直接调用（默认 `WAKEUP_AND_ASR` 唤醒+识别，也可通过 `SpeechWorkMode` 切换为 `WAKEUP_ONLY` 仅唤醒或 `ASR_ONLY` 仅识别）：
```java
SpeechAssistantManager.getInstance().initAndStart(
        getApplicationContext(),
        true,  // true=复用 AudioHelper 防麦克风冲突；false=独立录音
        SpeechWorkMode.WAKEUP_AND_ASR, // 可选：WAKEUP_ONLY / ASR_ONLY
        new SpeechCallback.SimpleSpeechCallback() {
            @Override
            public void onWakeup(WakeupResult result) {
                // 唤醒提示音
            }

            @Override
            public void onAsrResult(AsrResult result) {
                if (!result.isEmpty()) {
                    // result.getText() 为命令标签："开始录像" / "结束录像" / "拍照" / "紧急报警"
                }
            }
        },
        success -> Log.i("Speech", "语音初始化=" + success)
);
```

若外部项目直接集成 `libspeech.aar` 并使用 `SpeechEngine`，可通过 `SpeechConfig.createWakeupOnly()`（仅唤醒）或 `SpeechConfig.createAsrOnly()`（仅识别，配合 `engine.start()` / `engine.startAsr()` 持续识别或 `engine.triggerAsrOnce()` 单次识别）按需启用对应能力。

---

### 方式二：导出 `libspeech.aar` 集成到任意其他 Android 项目

`:libspeech` 零依赖 Android Support / AndroidX，可直接打包成包含全部引擎与内置模型的独立 AAR：

1. **生成 AAR**：
   ```bash
   ./gradlew :libspeech:assembleRelease
   ```
   产物路径：`libspeech/build/outputs/aar/libspeech.aar`（约 29.9 MB，内置 KWS + TEN-VAD 模型及 `arm64-v8a` / `armeabi-v7a` 原生库；宿主 App 打包 APK 时仅保留 `arm64-v8a`）。

2. **引入目标工程**：
   将 `libspeech.aar` 放入目标模块 `app/libs/`，在 `app/build.gradle` 中配置：
   ```groovy
   android {
       defaultConfig {
           ndk {
               abiFilters 'arm64-v8a'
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
       implementation files('libs/libspeech.aar')
       // 纯 Java 项目若尚未引入 Kotlin 运行时，需补充：
       implementation 'org.jetbrains.kotlin:kotlin-stdlib:1.8.22'
   }
   ```
   > **关于 32 位 `armeabi-v7a`**：`libspeech/src/main/jniLibs/armeabi-v7a/` 已预置 32 位 `.so` 库，但配置文件中默认未开启（仅 `arm64-v8a`）。若目标项目需要支持 32 位旧设备，在宿主 `app/build.gradle`（及需要的 `libspeech/build.gradle`）的 `abiFilters` 中加上 `'armeabi-v7a'` 即可。

3. **混淆规则**：`libspeech.aar` 已内置 `consumer-rules.pro` 会自动合并；若手动维护规则，请保留：
   ```proguard
   -keep class com.k2fsa.sherpa.onnx.** { *; }
   -dontwarn com.k2fsa.sherpa.onnx.**
   -keep class com.smarteye.libspeech.** { *; }
   ```

4. **权限与后台保活**：
   - `AndroidManifest.xml` 声明 `RECORD_AUDIO`，Android 6.0+ 动态申请录音权限；
   - 如需熄屏/后台持续唤醒，将 `SpeechEngine` 托管在 `ForegroundService` 中（Android 14+ 需声明 `FOREGROUND_SERVICE_MICROPHONE` 与 `android:foregroundServiceType="microphone"`）。

---

## 4. 常见问题排查

- **Q1：录像/对讲时开启唤醒报 `ERR_AUDIO_RECORD_FAILED (1006)`**
  请改用 `AudioInputMode.EXTERNAL_PCM`（或 `SpeechAssistantManager` 的 `useExternalAudioHelper = true`），通过 `AudioHelper.OnPcmDataListener` 复用同一路麦克风数据，避免两个 `AudioRecord` 冲突。
- **Q2：说了预设之外的句子如何表现？**
  `onAsrResult(result)` 仍会在说完后回调，但 `result.isEmpty()` 为 `true`（`result.getText()` 为空字符串 `""`），随后引擎自动回到待机唤醒状态，不会误触发任何命令。
- **Q3：在 Windows 下编译本工程 `:app` 遇到 `build-tools 28.0.3` AIDL 中文注释截断**
  `:libspeech` 无任何 AIDL 文件不受影响；若旧模块 `:app` 的 AIDL 触发 `MalformedInputException`，将 `app/build.gradle` 的 `buildToolsVersion` 升级至 `29.0.3` 或 `30.0.3` 即可解决。
- **Q4：多条相近前缀命令词（如“打开手电筒 / 关闭手电筒 / 开灯 / 关灯”）漏识别怎么调优？**
  SDK 已在 `LISTENING` 状态使用流式 `commandStream` 实时解码（并默认开启 `kwsMaxActivePaths = 8`，句末自动补 660ms 尾静音刷出）。若仍有漏识别，可在 `SpeechConfig.Builder` 中适当增大 `setKwsMaxActivePaths(...)`（如 `10`~`12`），并在命令词规则中为短词/易混淆词提高 `:加权分`（如 `:1.8`~`:2.0`）、微调 `#触发阈值`（如 `#0.20`~`#0.25`），同时开启 `.setDebug(true)` 观察 `LibSpeech` 日志验证命中情况。
