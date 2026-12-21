package com.smarteye.speechdemo.multilingual;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.smarteye.libspeech.multilingual.AsrResult;
import com.smarteye.libspeech.multilingual.MultilingualSpeechConfig;
import com.smarteye.libspeech.multilingual.MultilingualSpeechEngine;
import com.smarteye.libspeech.multilingual.SpeechCallback;
import com.smarteye.libspeech.multilingual.SpeechLanguage;
import com.smarteye.libspeech.multilingual.SpeechState;
import com.smarteye.libspeech.multilingual.WakeupResult;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/**
 * 独立多语种离线语音唤醒与固定命令词识别演示界面（支持 9 种主流国际语种运行时热切换）。
 */
public class MultilingualMainActivity extends Activity {

    private static final int REQUEST_RECORD_AUDIO = 1001;
    private static final int MAX_LOG_LINES = 200;

    private static final int PENDING_NONE = 0;
    private static final int PENDING_START_WAKEUP = 1;
    private static final int PENDING_MANUAL_ASR = 2;

    private static final class LanguagePreset {
        final SpeechLanguage language;
        final String label;
        final String wakeupRules;
        final String commandRules;

        LanguagePreset(SpeechLanguage language, String label, String wakeupRules, String commandRules) {
            this.language = language;
            this.label = label;
            this.wakeupRules = wakeupRules;
            this.commandRules = commandRules;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private static final LanguagePreset[] PRESETS = new LanguagePreset[]{
            new LanguagePreset(
                    SpeechLanguage.ZH,
                    "中文 (zh)",
                    "你好助手|你好小安 @你好助手",
                    "开始录像 @开始录像\n结束录像|停止录像 @结束录像\n拍照|拍张照片 @拍照\n紧急报警|报警 @紧急报警"),
            new LanguagePreset(
                    SpeechLanguage.EN,
                    "English (en)",
                    "hello assistant|hey assistant @HelloAssistant",
                    "start recording|begin recording @StartRecording\nstop recording|end recording @StopRecording\ntake a photo|take photo @TakePhoto\nemergency alarm|alarm @EmergencyAlarm"),
            new LanguagePreset(
                    SpeechLanguage.ES,
                    "Español (es)",
                    "hola asistente|oye asistente @HolaAsistente",
                    "empezar a grabar|iniciar grabacion|grabar video @StartRecording\ndetener grabacion|parar grabacion @StopRecording\ntomar foto|sacar foto|foto @TakePhoto\nalarma de emergencia|alarma @EmergencyAlarm"),
            new LanguagePreset(
                    SpeechLanguage.FR,
                    "Français (fr)",
                    "bonjour assistant|salut assistant @BonjourAssistant",
                    "demarrer enregistrement|commencer enregistrement @StartRecording\narreter enregistrement|stop enregistrement @StopRecording\nprendre une photo|prendre photo|photo @TakePhoto\nalarme urgence|alarme @EmergencyAlarm"),
            new LanguagePreset(
                    SpeechLanguage.DE,
                    "Deutsch (de)",
                    "hallo assistent|hey assistent @HalloAssistent",
                    "aufnahme starten|video starten @StartRecording\naufnahme stoppen|aufnahme beenden @StopRecording\nfoto machen|foto aufnehmen @TakePhoto\nnotfall alarm|alarm @EmergencyAlarm"),
            new LanguagePreset(
                    SpeechLanguage.RU,
                    "Русский (ru)",
                    "привет ассистент|привет помощник @ПриветАссистент",
                    "начать запись|включить запись @StartRecording\nостановить запись|выключить запись @StopRecording\nсделать фото|сфотографировать @TakePhoto\nтревога|аварийный сигнал @EmergencyAlarm"),
            new LanguagePreset(
                    SpeechLanguage.JA,
                    "日本語 (ja)",
                    "こんにちはアシスタント|こんにちは @こんにちは",
                    "録画開始|録画を始めて @StartRecording\n録画停止|録画終了|録画を止めて @StopRecording\n写真を撮って|写真撮影|しゃしん @TakePhoto\n緊急アラーム|アラーム @EmergencyAlarm"),
            new LanguagePreset(
                    SpeechLanguage.KO,
                    "한국어 (ko)",
                    "안녕하세요 비서|안녕 어시스턴트 @안녕하세요",
                    "녹화 시작|촬영 시작 @StartRecording\n녹화 중지|녹화 종료 @StopRecording\n사진 찍어|사진 촬영 @TakePhoto\n긴급 경보|비상 알람 @EmergencyAlarm"),
            new LanguagePreset(
                    SpeechLanguage.AR,
                    "العربية (ar)",
                    "مرحبا مساعد|مرحبا @مرحبا",
                    "بدء التسجيل|ابدا التسجيل @StartRecording\nايقاف التسجيل|توقف التسجيل @StopRecording\nالتقاط صورة|خذ صورة @TakePhoto\nانذار طوارئ|انذار @EmergencyAlarm")
    };

    private Spinner spinnerLanguage;
    private TextView tvState;
    private TextView tvWakeup;
    private TextView tvCommand;
    private TextView tvRawText;
    private TextView tvMetrics;
    private TextView tvLog;
    private ScrollView scrollLog;
    private EditText etWakeupKeywords;
    private EditText etCommandKeywords;

    private final ArrayDeque<String> logLines = new ArrayDeque<>();
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT);

    private ToneGenerator toneGenerator;
    private volatile boolean initializing = false;
    private int pendingAction = PENDING_NONE;
    private int currentPresetIndex = 1; // 默认 English，方便国际多语种测试
    private boolean spinnerReady = false;

    private final SpeechCallback speechCallback = new SpeechCallback() {
        @Override
        public void onStateChanged(SpeechState oldState, SpeechState newState) {
            updateStateView(newState);
            appendLog("状态变更: " + oldState + " -> " + newState);
        }

        @Override
        public void onWakeup(WakeupResult result) {
            tvWakeup.setText(result.getKeyword());
            tvRawText.setText(result.getRawText());
            tvCommand.setText("等待说话...");
            playBeep(ToneGenerator.TONE_PROP_BEEP);
            appendLog("唤醒命中: [" + result.getKeyword() + "] (raw=\"" + result.getRawText() + "\")");
        }

        @Override
        public void onSpeechStart() {
            appendLog("TEN-VAD: 检测到开始说话");
        }

        @Override
        public void onSpeechEnd() {
            appendLog("TEN-VAD: 说话结束，正在执行 Whisper 解码...");
        }

        @Override
        public void onAsrResult(AsrResult result) {
            String metrics = "音频 " + result.getAudioDurationMs()
                    + " ms / 解码 " + result.getInferenceTimeMs() + " ms";
            tvMetrics.setText(metrics);
            tvRawText.setText(result.getRawText().isEmpty() ? "(空)" : result.getRawText());
            if (result.isEmpty()) {
                tvCommand.setText("未命中预设命令词");
                appendLog("识别结束: 未命中 (raw=\"" + result.getRawText() + "\", " + metrics + ")");
            } else {
                tvCommand.setText(result.getText());
                playBeep(ToneGenerator.TONE_PROP_ACK);
                appendLog("命中命令: [" + result.getText() + "] (raw=\"" + result.getRawText() + "\", " + metrics + ")");
            }
        }

        @Override
        public void onAsrTimeout() {
            tvCommand.setText("等待说话超时");
            appendLog("超时未检测到有效语音，已返回待机");
        }

        @Override
        public void onError(int errorCode, String message) {
            appendLog("错误 [" + errorCode + "]: " + message);
            showToast("异常 [" + errorCode + "]: " + message);
        }
    };

    @SuppressLint("ClickableViewAccessibility")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_multilingual_main);

        bindViews();
        setupLanguageSpinner();
        initToneGenerator();

        applyPresetToInputs(PRESETS[currentPresetIndex]);
        updateStateView(MultilingualSpeechEngine.getInstance().getState());

        scrollLog.setOnTouchListener((v, event) -> {
            v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });

        appendLog("就绪：内置 TEN-VAD + 300ms Pre-roll + Whisper-tiny (int8)，切换上方下拉框可热切换语种");
    }

    private void bindViews() {
        spinnerLanguage = findViewById(R.id.spinnerLanguage);
        tvState = findViewById(R.id.tvState);
        tvWakeup = findViewById(R.id.tvWakeup);
        tvCommand = findViewById(R.id.tvCommand);
        tvRawText = findViewById(R.id.tvRawText);
        tvMetrics = findViewById(R.id.tvMetrics);
        tvLog = findViewById(R.id.tvLog);
        scrollLog = findViewById(R.id.scrollLog);
        etWakeupKeywords = findViewById(R.id.etWakeupKeywords);
        etCommandKeywords = findViewById(R.id.etCommandKeywords);

        Button btnStart = findViewById(R.id.btnStart);
        Button btnStop = findViewById(R.id.btnStop);
        Button btnPause = findViewById(R.id.btnPause);
        Button btnResume = findViewById(R.id.btnResume);
        Button btnManualTrigger = findViewById(R.id.btnManualTrigger);
        Button btnManualStop = findViewById(R.id.btnManualStop);
        Button btnUpdateWakeup = findViewById(R.id.btnUpdateWakeup);
        Button btnUpdateCommands = findViewById(R.id.btnUpdateCommands);
        Button btnResetKeywords = findViewById(R.id.btnResetKeywords);
        Button btnClearLog = findViewById(R.id.btnClearLog);

        btnStart.setOnClickListener(v -> startWithPermissionCheck(PENDING_START_WAKEUP));
        btnStop.setOnClickListener(v -> {
            MultilingualSpeechEngine.getInstance().stopWakeup();
            appendLog("已停止唤醒监听");
        });
        btnPause.setOnClickListener(v -> {
            MultilingualSpeechEngine.getInstance().pause();
            appendLog("已暂停监听");
        });
        btnResume.setOnClickListener(v -> {
            boolean ok = MultilingualSpeechEngine.getInstance().resume();
            appendLog("恢复监听: " + ok);
        });
        btnManualTrigger.setOnClickListener(v -> startWithPermissionCheck(PENDING_MANUAL_ASR));
        btnManualStop.setOnClickListener(v -> {
            MultilingualSpeechEngine.getInstance().stopListeningAndRecognize();
            appendLog("手动结束说话，立即解码");
        });
        btnUpdateWakeup.setOnClickListener(v -> applyWakeupKeywords());
        btnUpdateCommands.setOnClickListener(v -> applyCommandKeywords());
        btnResetKeywords.setOnClickListener(v -> resetCurrentLanguageKeywords());
        btnClearLog.setOnClickListener(v -> {
            logLines.clear();
            tvLog.setText("");
        });
    }

    private void setupLanguageSpinner() {
        ArrayAdapter<LanguagePreset> adapter = new ArrayAdapter<>(
                this,
                android.R.layout.simple_spinner_item,
                PRESETS);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerLanguage.setAdapter(adapter);
        spinnerLanguage.setSelection(currentPresetIndex);
        spinnerLanguage.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (!spinnerReady) {
                    spinnerReady = true;
                    return;
                }
                if (position == currentPresetIndex) {
                    return;
                }
                currentPresetIndex = position;
                LanguagePreset preset = PRESETS[position];
                applyPresetToInputs(preset);

                MultilingualSpeechEngine engine = MultilingualSpeechEngine.getInstance();
                if (engine.isInitialized()) {
                    long startMs = SystemClock.elapsedRealtime();
                    appendLog("正在切换语种到 " + preset.label + " ...");
                    engine.switchLanguageAsync(
                            preset.language,
                            preset.wakeupRules,
                            preset.commandRules,
                            ok -> {
                                long cost = SystemClock.elapsedRealtime() - startMs;
                                appendLog("切换语种 " + preset.label + (ok ? " 成功" : " 失败") + " (耗时 " + cost + " ms)");
                                showToast(ok ? ("已切换至 " + preset.label) : "语种切换失败");
                            });
                } else {
                    appendLog("已选择语种 " + preset.label + "（初始化后生效）");
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void applyPresetToInputs(LanguagePreset preset) {
        etWakeupKeywords.setText(preset.wakeupRules);
        etCommandKeywords.setText(preset.commandRules);
    }

    private void startWithPermissionCheck(int action) {
        if (!hasRecordPermission()) {
            pendingAction = action;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_RECORD_AUDIO);
            }
            return;
        }
        executeAction(action);
    }

    private void executeAction(int action) {
        MultilingualSpeechEngine engine = MultilingualSpeechEngine.getInstance();
        if (engine.isInitialized()) {
            if (action == PENDING_START_WAKEUP) {
                boolean started = engine.startWakeup();
                appendLog("启动待机唤醒: " + started);
            } else if (action == PENDING_MANUAL_ASR) {
                boolean triggered = engine.triggerAsrOnce();
                appendLog("触发单次命令识别: " + triggered);
            }
            return;
        }

        if (initializing) {
            showToast("引擎正在初始化，请稍候");
            return;
        }
        initializing = true;
        LanguagePreset preset = PRESETS[currentPresetIndex];
        MultilingualSpeechConfig cfg = new MultilingualSpeechConfig.Builder()
                .setLanguage(preset.language)
                .setInlineWakeupKeywords(etWakeupKeywords.getText().toString())
                .setInlineCommandKeywords(etCommandKeywords.getText().toString())
                .setDebug(true)
                .build();

        long startMs = SystemClock.elapsedRealtime();
        appendLog("开始异步初始化 Whisper-tiny + TEN-VAD，语种=" + preset.label + " ...");
        engine.initAsync(getApplicationContext(), cfg, speechCallback, success -> {
            initializing = false;
            long cost = SystemClock.elapsedRealtime() - startMs;
            appendLog("引擎初始化结果: " + success + " (耗时 " + cost + " ms)");
            if (!success) {
                showToast("初始化失败，请查看日志");
                return;
            }
            if (action == PENDING_START_WAKEUP) {
                engine.startWakeup();
            } else if (action == PENDING_MANUAL_ASR) {
                engine.triggerAsrOnce();
            }
        });
    }

    private void applyWakeupKeywords() {
        MultilingualSpeechEngine engine = MultilingualSpeechEngine.getInstance();
        if (!engine.isInitialized()) {
            showToast("请先初始化引擎");
            return;
        }
        boolean ok = engine.updateWakeupKeywords(etWakeupKeywords.getText().toString());
        appendLog("热更新唤醒词" + (ok ? "成功" : "失败（已保留原词表）"));
        showToast(ok ? "唤醒词热更新成功" : "唤醒词格式有误");
    }

    private void applyCommandKeywords() {
        MultilingualSpeechEngine engine = MultilingualSpeechEngine.getInstance();
        if (!engine.isInitialized()) {
            showToast("请先初始化引擎");
            return;
        }
        boolean ok = engine.updateCommandKeywords(etCommandKeywords.getText().toString());
        appendLog("热更新命令词" + (ok ? "成功" : "失败（已保留原词表）"));
        showToast(ok ? "命令词热更新成功" : "命令词格式有误");
    }

    private void resetCurrentLanguageKeywords() {
        LanguagePreset preset = PRESETS[currentPresetIndex];
        applyPresetToInputs(preset);
        MultilingualSpeechEngine engine = MultilingualSpeechEngine.getInstance();
        if (engine.isInitialized()) {
            boolean wOk = engine.updateWakeupKeywords(preset.wakeupRules);
            boolean cOk = engine.updateCommandKeywords(preset.commandRules);
            appendLog("已恢复 " + preset.label + " 默认词表: wakeup=" + wOk + ", command=" + cOk);
            showToast("已恢复默认词表");
        } else {
            appendLog("已恢复 " + preset.label + " 默认词表文本（初始化后生效）");
        }
    }

    private boolean hasRecordPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true;
        }
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_RECORD_AUDIO) {
            int action = pendingAction;
            pendingAction = PENDING_NONE;
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                appendLog("已授予 RECORD_AUDIO 权限");
                if (action != PENDING_NONE) {
                    executeAction(action);
                }
            } else {
                appendLog("用户拒绝了 RECORD_AUDIO 权限");
                showToast("需要麦克风权限才能运行语音唤醒与识别");
            }
        }
    }

    private void updateStateView(SpeechState state) {
        tvState.setText(state.name());
        int color;
        switch (state) {
            case WAKEUP_STANDBY:
                color = Color.parseColor("#1565C0");
                break;
            case LISTENING:
                color = Color.parseColor("#00897B");
                break;
            case RECOGNIZING:
                color = Color.parseColor("#EF6C00");
                break;
            case IDLE:
                color = Color.parseColor("#334E68");
                break;
            default:
                color = Color.parseColor("#616E7C");
                break;
        }
        tvState.setTextColor(color);
    }

    private void initToneGenerator() {
        try {
            toneGenerator = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75);
        } catch (Throwable ignored) {
            toneGenerator = null;
        }
    }

    private void playBeep(int toneType) {
        if (toneGenerator == null) {
            return;
        }
        try {
            toneGenerator.startTone(toneType, 120);
        } catch (Throwable ignored) {
        }
    }

    private void appendLog(String msg) {
        String line = timeFormat.format(new Date()) + "  " + msg;
        if (logLines.size() >= MAX_LOG_LINES) {
            logLines.removeFirst();
        }
        logLines.addLast(line);

        StringBuilder sb = new StringBuilder();
        for (String item : logLines) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(item);
        }
        tvLog.setText(sb.toString());
        scrollLog.post(() -> scrollLog.fullScroll(View.FOCUS_DOWN));
    }

    private void showToast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        MultilingualSpeechEngine.getInstance().release();
        if (toneGenerator != null) {
            try {
                toneGenerator.release();
            } catch (Throwable ignored) {
            }
            toneGenerator = null;
        }
    }
}
