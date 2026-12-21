package com.smarteye.libspeech.multilingual.internal;

import com.smarteye.libspeech.multilingual.ModelSource;
import com.smarteye.libspeech.multilingual.MultilingualSpeechConfig;
import com.smarteye.libspeech.multilingual.SpeechLanguage;
import com.smarteye.libspeech.multilingual.SpeechWorkMode;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertTrue;

public class MultilingualPipelineConfigTest {

    @Test
    public void checkMissingFiles_checksSenseVoiceAndVad() {
        MultilingualSpeechConfig cfg = new MultilingualSpeechConfig.Builder()
                .setModelSource(ModelSource.FILE_PATH)
                .setWorkMode(SpeechWorkMode.WAKEUP_ONLY)
                .setLanguage(SpeechLanguage.ZH)
                .setSenseVoiceModelPaths("/no/sv/model.int8.onnx", "/no/sv/tokens.txt")
                .setVadModelPath("/no/vad.onnx")
                .setInlineWakeupKeywords("你好助手")
                .build();

        List<String> missing = MultilingualSpeechPipeline.checkMissingFiles(cfg);
        assertTrue(missing.contains("/no/sv/model.int8.onnx"));
        assertTrue(missing.contains("/no/sv/tokens.txt"));
        assertTrue(missing.contains("/no/vad.onnx"));
    }
}
