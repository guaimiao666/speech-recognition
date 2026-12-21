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
    public void checkMissingFiles_checksWhisperAndVadEvenInWakeupOnly() {
        MultilingualSpeechConfig cfg = new MultilingualSpeechConfig.Builder()
                .setModelSource(ModelSource.FILE_PATH)
                .setWorkMode(SpeechWorkMode.WAKEUP_ONLY)
                .setLanguage(SpeechLanguage.ES)
                .setWhisperModelPaths("/no/enc.onnx", "/no/dec.onnx", "/no/tokens.txt")
                .setVadModelPath("/no/vad.onnx")
                .setInlineWakeupKeywords("hola asistente")
                .build();

        List<String> missing = MultilingualSpeechPipeline.checkMissingFiles(cfg);
        assertTrue(missing.contains("/no/enc.onnx"));
        assertTrue(missing.contains("/no/dec.onnx"));
        assertTrue(missing.contains("/no/tokens.txt"));
        assertTrue(missing.contains("/no/vad.onnx"));
    }
}
