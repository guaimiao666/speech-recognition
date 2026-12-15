package com.smarteye.speechdemo;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.smarteye.libspeech.AsrResult;
import com.smarteye.libspeech.SpeechCallback;
import com.smarteye.libspeech.SpeechConfig;
import com.smarteye.libspeech.SpeechEngine;
import com.smarteye.libspeech.SpeechState;
import com.smarteye.libspeech.WakeupResult;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/**
 * 离线语音唤醒与固定命令词识别演示界面。
 */
public class MainActivity extends Activity {

    private static final int REQUEST_RECORD_AUDIO = 1001;
    private static final int MAX_LOG_LINES = 200;

    private static final int PENDING_NONE = 0;
    private static final int PENDING_START_WAKEUP = 1;
    private static final int PENDING_MANUAL_ASR = 2;

    private static final String DEFAULT_WAKEUP_RULES =
            "n ǐ h ǎo ān q uán m ào @你好安全帽";

    private static final String DEFAULT_COMMAND_RULES =
            "k āi sh ǐ l ù x iàng :1.8 #0.30 @开始录像\n"
                    + "j ié sh ù l ù x iàng :1.8 #0.30 @结束录像\n"
                    + "p āi zh ào :1.5 #0.35 @拍照\n"
                    + "j ǐn j í b ào j ǐng :2.0 #0.35 @紧急报警";

    private TextView tvState;
    private TextView tvWakeup;
    private TextView tvCommand;
    private TextView tvMetrics;
    private TextView tvLog;
    private ScrollView scrollLog;
    private EditText etWakeupKeywords;
    private EditText etCommandKeywords;

    private final ArrayDeque<String> logLines = new ArrayDeque<>();
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss.SSS", Locale.CHINA);

    private ToneGenerator toneGenerator;
    private volatile boolean initializing = false;
    private int pendingAction = PENDING_NONE;

    private final SpeechCallback speechCallback = new SpeechCallback() {
        @Override
        public void onStateChanged(SpeechState oldState, SpeechState newState) {
            updateStateView(newState);
            appendLog("状态变更: " + oldState + " -> " + newState);
        }

        @Override
        public void onWakeup(WakeupResult result) {
            tvWakeup.setText(result.getKeyword());
            tvCommand.setText("等待说话...");
            playBeep(ToneGenerator.TONE_PROP_BEEP);
            appendLog("唤醒命中: " + result.getKeyword());
        }

        @Override
        public void onSpeechStart() {
            appendLog("TEN-VAD: 检测到开始说话");
        }

        @Override
        public void onSpeechEnd() {
            appendLog("TEN-VAD: 检测到说话结束，开始匹配命令词...");
        }

        @Override
        public void onAsrResult(AsrResult result) {
            String metrics = "音频 " + result.getAudioDurationMs()
                    + " ms / 解码 " + result.getInferenceTimeMs() + " ms";
            tvMetrics.setText(metrics);
            if (result.isEmpty()) {
                tvCommand.setText("未命中预设命令词");
                appendLog("识别结束: 未命中任何预设命令词 (" + metrics + ")");
            } else {
                tvCommand.setText(result.getText());
                playBeep(ToneGenerator.TONE_PROP_ACK);
                appendLog("命中命令: [" + result.getText() + "] (" + metrics + ")");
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
        setContentView(R.layout.activity_main);

        bindViews();
        initToneGenerator();

        etWakeupKeywords.setText(DEFAULT_WAKEUP_RULES);
        etCommandKeywords.setText(DEFAULT_COMMAND_RULES);
        updateStateView(SpeechEngine.getInstance().getState());

        scrollLog.setOnTouchListener((v, event) -> {
            v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });

        appendLog("就绪：内置唤醒词 [你好安全帽]，命令词 [开始录像 / 结束录像 / 拍照 / 紧急报警]");
    }

    private void bindViews() {
        tvState = findViewById(R.id.tvState);
        tvWakeup = findViewById(R.id.tvWakeup);
        tvCommand = findViewById(R.id.tvCommand);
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
            SpeechEngine.getInstance().stopWakeup();
            appendLog("已停止唤醒监听");
        });
        btnPause.setOnClickListener(v -> {
            SpeechEngine.getInstance().pause();
            appendLog("已暂停监听");
        });
        btnResume.setOnClickListener(v -> {
            boolean ok = SpeechEngine.getInstance().resume();
            appendLog("恢复监听: " + ok);
        });
        btnManualTrigger.setOnClickListener(v -> startWithPermissionCheck(PENDING_MANUAL_ASR));
        btnManualStop.setOnClickListener(v -> {
            SpeechEngine.getInstance().stopListeningAndRecognize();
            appendLog("手动结束说话，立即解码");
        });
        btnUpdateWakeup.setOnClickListener(v -> applyWakeupKeywords());
        btnUpdateCommands.setOnClickListener(v -> applyCommandKeywords());
        btnResetKeywords.setOnClickListener(v -> resetDefaultKeywords());
        btnClearLog.setOnClickListener(v -> {
            logLines.clear();
            tvLog.setText("");
        });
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
        SpeechEngine engine = SpeechEngine.getInstance();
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
        appendLog("开始异步初始化 KWS + TEN-VAD 引擎...");
        engine.initAsync(getApplicationContext(), SpeechConfig.createDefault(), speechCallback, success -> {
            initializing = false;
            appendLog("引擎初始化结果: " + success);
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
        SpeechEngine engine = SpeechEngine.getInstance();
        if (!engine.isInitialized()) {
            showToast("请先初始化引擎");
            return;
        }
        String rules = etWakeupKeywords.getText().toString();
        boolean ok = engine.updateWakeupKeywords(rules);
        appendLog("热更新唤醒词" + (ok ? "成功" : "失败（已保留原词表，请检查音素格式）"));
        showToast(ok ? "唤醒词热更新成功" : "唤醒词格式有误，更新失败");
    }

    private void applyCommandKeywords() {
        SpeechEngine engine = SpeechEngine.getInstance();
        if (!engine.isInitialized()) {
            showToast("请先初始化引擎");
            return;
        }
        String rules = etCommandKeywords.getText().toString();
        boolean ok = engine.updateCommandKeywords(rules);
        appendLog("热更新命令词" + (ok ? "成功" : "失败（已保留原词表，请检查音素格式）"));
        showToast(ok ? "命令词热更新成功" : "命令词格式有误，更新失败");
    }

    private void resetDefaultKeywords() {
        etWakeupKeywords.setText(DEFAULT_WAKEUP_RULES);
        etCommandKeywords.setText(DEFAULT_COMMAND_RULES);
        SpeechEngine engine = SpeechEngine.getInstance();
        if (engine.isInitialized()) {
            boolean wOk = engine.updateWakeupKeywords(DEFAULT_WAKEUP_RULES);
            boolean cOk = engine.updateCommandKeywords(DEFAULT_COMMAND_RULES);
            appendLog("已恢复并应用默认词表: wakeup=" + wOk + ", command=" + cOk);
            showToast("已恢复默认词表");
        } else {
            appendLog("已恢复默认词表文本（初始化后生效）");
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
        SpeechEngine.getInstance().release();
        if (toneGenerator != null) {
            try {
                toneGenerator.release();
            } catch (Throwable ignored) {
            }
            toneGenerator = null;
        }
    }
}
