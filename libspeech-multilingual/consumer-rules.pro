# Sherpa-ONNX JNI relies on GetFieldID / GetMethodID reflection
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# Public Multilingual Speech SDK API
-keep class com.smarteye.libspeech.multilingual.** { *; }
