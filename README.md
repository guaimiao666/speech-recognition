# SpeechRecognition

面向低算力 Android 设备（如执法记录仪、智能安全帽、嵌入式 ARM 终端）的纯离线语音唤醒与固定命令词识别项目，包含开箱即用的 `:libspeech` SDK 模块与 `:app` 测试 Demo。

## 工程结构

- `:libspeech`：基于 Sherpa-ONNX v2.0.4 的纯离线语音引擎模块（内置 `KWS zh-en-3M` ~5.2 MB + `TEN-VAD` ~324 KB，零 AndroidX/Support 依赖，Java 8）
- `:app`：离线语音唤醒、固定命令词识别与运行时热更新测试 Demo

## 内置模型与默认词表

- **唤醒词（`wakeup_keywords.txt`）**：`你好安全帽`
- **命令词（`command_keywords.txt`）**：`开始录像`、`结束录像`、`拍照`、`紧急报警`
- 支持通过 `SpeechEngine.updateWakeupKeywords(...)` 与 `SpeechEngine.updateCommandKeywords(...)` 在运行时各自独立热更新词表

## 构建与测试

```bash
# 运行 :libspeech 单元测试
./gradlew :libspeech:testDebugUnitTest

# 编译测试 Demo APK
./gradlew :app:assembleDebug

# 打包独立集成用的 libspeech.aar
./gradlew :libspeech:assembleRelease
```

> 本地编译需配置 `ANDROID_HOME`（或创建 `local.properties` 指定 `sdk.dir`）与 JDK 8。默认配置启用 `arm64-v8a`（`armeabi-v7a` `.so` 库已预置在 `libspeech/src/main/jniLibs/armeabi-v7a/`）。

## 文档

- [SDK 接口文档](libspeech/docs/语音唤醒与识别SDK接口文档.md)
- [Android 项目集成指南](libspeech/docs/Android项目集成指南.md)
