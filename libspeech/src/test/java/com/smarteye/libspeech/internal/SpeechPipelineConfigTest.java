package com.smarteye.libspeech.internal;

import com.smarteye.libspeech.ModelSource;
import com.smarteye.libspeech.SpeechConfig;
import com.smarteye.libspeech.SpeechWorkMode;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SpeechPipelineConfigTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void testCheckMissingFilesWakeupOnlyIgnoresVadAndCommandFiles() throws IOException {
        File enc = tempFolder.newFile("encoder.onnx");
        File dec = tempFolder.newFile("decoder.onnx");
        File join = tempFolder.newFile("joiner.onnx");
        File tok = tempFolder.newFile("tokens.txt");
        File wakeup = tempFolder.newFile("wakeup.txt");
        String missingVad = new File(tempFolder.getRoot(), "missing-vad.onnx").getAbsolutePath();
        String missingCmd = new File(tempFolder.getRoot(), "missing-cmd.txt").getAbsolutePath();

        SpeechConfig cfg = new SpeechConfig.Builder()
                .setModelSource(ModelSource.FILE_PATH)
                .setWorkMode(SpeechWorkMode.WAKEUP_ONLY)
                .setKwsModelPaths(enc.getAbsolutePath(), dec.getAbsolutePath(),
                        join.getAbsolutePath(), tok.getAbsolutePath())
                .setWakeupKeywordsFilePath(wakeup.getAbsolutePath())
                .setVadModelPath(missingVad)
                .setCommandKeywordsFilePath(missingCmd)
                .build();

        List<String> missing = SpeechPipeline.checkMissingFiles(cfg);
        assertTrue("WAKEUP_ONLY should ignore missing VAD/command files: " + missing, missing.isEmpty());

        String missingWakeup = new File(tempFolder.getRoot(), "missing-wakeup.txt").getAbsolutePath();
        SpeechConfig missingWakeupCfg = new SpeechConfig.Builder()
                .setModelSource(ModelSource.FILE_PATH)
                .setWorkMode(SpeechWorkMode.WAKEUP_ONLY)
                .setKwsModelPaths(enc.getAbsolutePath(), dec.getAbsolutePath(),
                        join.getAbsolutePath(), tok.getAbsolutePath())
                .setWakeupKeywordsFilePath(missingWakeup)
                .build();

        List<String> missingWakeupList = SpeechPipeline.checkMissingFiles(missingWakeupCfg);
        assertTrue(missingWakeupList.contains(missingWakeup));
    }

    @Test
    public void testCheckMissingFilesAsrOnlyIgnoresWakeupFileAndRequiresVadAndCommand() throws IOException {
        File enc = tempFolder.newFile("encoder.onnx");
        File dec = tempFolder.newFile("decoder.onnx");
        File join = tempFolder.newFile("joiner.onnx");
        File tok = tempFolder.newFile("tokens.txt");
        File vad = tempFolder.newFile("ten-vad.onnx");
        File cmd = tempFolder.newFile("command.txt");
        String missingWakeup = new File(tempFolder.getRoot(), "missing-wakeup.txt").getAbsolutePath();

        SpeechConfig cfg = new SpeechConfig.Builder()
                .setModelSource(ModelSource.FILE_PATH)
                .setWorkMode(SpeechWorkMode.ASR_ONLY)
                .setKwsModelPaths(enc.getAbsolutePath(), dec.getAbsolutePath(),
                        join.getAbsolutePath(), tok.getAbsolutePath())
                .setWakeupKeywordsFilePath(missingWakeup)
                .setVadModelPath(vad.getAbsolutePath())
                .setCommandKeywordsFilePath(cmd.getAbsolutePath())
                .build();

        List<String> missing = SpeechPipeline.checkMissingFiles(cfg);
        assertTrue("ASR_ONLY should ignore missing wakeup file: " + missing, missing.isEmpty());

        String missingVad = new File(tempFolder.getRoot(), "missing-vad.onnx").getAbsolutePath();
        String missingCmd = new File(tempFolder.getRoot(), "missing-cmd.txt").getAbsolutePath();
        SpeechConfig missingAsrFilesCfg = new SpeechConfig.Builder()
                .setModelSource(ModelSource.FILE_PATH)
                .setWorkMode(SpeechWorkMode.ASR_ONLY)
                .setKwsModelPaths(enc.getAbsolutePath(), dec.getAbsolutePath(),
                        join.getAbsolutePath(), tok.getAbsolutePath())
                .setVadModelPath(missingVad)
                .setCommandKeywordsFilePath(missingCmd)
                .build();

        List<String> missingAsrList = SpeechPipeline.checkMissingFiles(missingAsrFilesCfg);
        assertTrue(missingAsrList.contains(missingVad));
        assertTrue(missingAsrList.contains(missingCmd));
        assertFalse(missingAsrList.contains(missingWakeup));
    }

    @Test
    public void testCheckMissingFilesWakeupAndAsrChecksAllRequiredFiles() throws IOException {
        File enc = tempFolder.newFile("encoder.onnx");
        File dec = tempFolder.newFile("decoder.onnx");
        File join = tempFolder.newFile("joiner.onnx");
        File tok = tempFolder.newFile("tokens.txt");
        String missingVad = new File(tempFolder.getRoot(), "missing-vad.onnx").getAbsolutePath();
        String missingWakeup = new File(tempFolder.getRoot(), "missing-wakeup.txt").getAbsolutePath();
        String missingCmd = new File(tempFolder.getRoot(), "missing-cmd.txt").getAbsolutePath();

        SpeechConfig cfg = new SpeechConfig.Builder()
                .setModelSource(ModelSource.FILE_PATH)
                .setWorkMode(SpeechWorkMode.WAKEUP_AND_ASR)
                .setKwsModelPaths(enc.getAbsolutePath(), dec.getAbsolutePath(),
                        join.getAbsolutePath(), tok.getAbsolutePath())
                .setWakeupKeywordsFilePath(missingWakeup)
                .setVadModelPath(missingVad)
                .setCommandKeywordsFilePath(missingCmd)
                .build();

        List<String> missing = SpeechPipeline.checkMissingFiles(cfg);
        assertTrue(missing.contains(missingVad));
        assertTrue(missing.contains(missingWakeup));
        assertTrue(missing.contains(missingCmd));
    }
}
