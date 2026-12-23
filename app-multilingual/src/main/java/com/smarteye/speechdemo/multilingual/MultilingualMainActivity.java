package com.smarteye.speechdemo.multilingual;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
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
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 独立多语种离线语音唤醒与固定命令词识别演示界面（默认 SenseVoice-Small：中/英/日/韩/粤/自动）。
 */
public class MultilingualMainActivity extends Activity {

    private static final int REQUEST_RECORD_AUDIO = 1001;
    private static final int MAX_LOG_LINES = 200;

    private static final int PENDING_NONE = 0;
    private static final int PENDING_START_WAKEUP = 1;
    private static final int PENDING_MANUAL_ASR = 2;

    private static final class UiLanguageOption {
        final String tag;
        final String nativeLabel; // null 表示跟随系统

        UiLanguageOption(String tag, String nativeLabel) {
            this.tag = tag;
            this.nativeLabel = nativeLabel;
        }
    }

    private static final UiLanguageOption[] UI_LANGUAGE_OPTIONS = new UiLanguageOption[]{
            new UiLanguageOption(LocaleHelper.TAG_SYSTEM, null),
            new UiLanguageOption(LocaleHelper.TAG_ZH, "简体中文"),
            new UiLanguageOption(LocaleHelper.TAG_ZH_HK, "繁體中文（香港）"),
            new UiLanguageOption(LocaleHelper.TAG_ZH_TW, "繁體中文（台灣）"),
            new UiLanguageOption(LocaleHelper.TAG_EN, "English"),
            new UiLanguageOption(LocaleHelper.TAG_JA, "日本語"),
            new UiLanguageOption(LocaleHelper.TAG_KO, "한국어")
    };

    private static final class LanguagePreset {
        final SpeechLanguage language;
        final int labelResId;
        final String wakeupRules;
        final String commandRules;

        LanguagePreset(SpeechLanguage language, int labelResId, String wakeupRules, String commandRules) {
            this.language = language;
            this.labelResId = labelResId;
            this.wakeupRules = wakeupRules;
            this.commandRules = commandRules;
        }
    }

    private static final LanguagePreset[] PRESETS = new LanguagePreset[]{
            new LanguagePreset(
                    SpeechLanguage.ZH,
                    R.string.lang_zh,
                    "你好助手|你好小安 @你好助手",
                    "开始录像 @开始录像\n结束录像|停止录像 @结束录像\n拍照|拍张照片 @拍照\n紧急报警|报警 @紧急报警"),
            new LanguagePreset(
                    SpeechLanguage.EN,
                    R.string.lang_en,
                    "hello assistant|hey assistant @HelloAssistant",
                    "start recording|begin recording @StartRecording\nstop recording|end recording @StopRecording\ntake a photo|take photo @TakePhoto\nemergency alarm|alarm @EmergencyAlarm"),
            new LanguagePreset(
                    SpeechLanguage.JA,
                    R.string.lang_ja,
                    "音声認識|スタート",
                    "ライト\n明るくして\n暗くして\nライトオフ\nポインター\nポインターオフ\n写真\n録画スタート\n録画ストップ\nバッテリーチェック\nボリュームアップ\nボリュームダウン"),
            new LanguagePreset(
                    SpeechLanguage.KO,
                    R.string.lang_ko,
                    "안녕하세요 비서|안녕 어시스턴트|안녕하세요 @안녕하세요",
                    "녹화 시작|촬영 시작 @StartRecording\n녹화 중지|녹화 종료 @StopRecording\n사진 찍어|사진 촬영 @TakePhoto\n긴급 경보|비상 알람 @EmergencyAlarm"),
            new LanguagePreset(
                    SpeechLanguage.YUE,
                    R.string.lang_yue,
                    "你好助手|你好小安 @你好助手",
                    "开始录影|开始录像 @开始录像\n停止录影|结束录像 @结束录像\n影相|拍照 @拍照\n紧急报警|报警 @紧急报警"),
            new LanguagePreset(
                    SpeechLanguage.AUTO,
                    R.string.lang_auto,
                    "你好助手|hello assistant|こんにちは|今日は|안녕하세요 @Wakeup",
                    "开始录像|start recording|録画開始|ろくがかいし|녹화 시작 @StartRecording\n结束录像|stop recording|録画停止|ろくがていし|녹화 중지 @StopRecording\n拍照|take photo|写真を撮って|しゃしん|사진 찍어 @TakePhoto\n紧急报警|emergency alarm|緊急アラーム|긴급 경보 @EmergencyAlarm")
    };

    private Spinner spinnerUiLanguage;
    private Spinner spinnerLanguage;
    private TextView tvCardLanguageTitle;
    private TextView tvLabelUiLanguage;
    private TextView tvLabelCurrentLanguage;
    private TextView tvCardStatusTitle;
    private TextView tvLabelCurrentState;
    private TextView tvLabelLastWakeup;
    private TextView tvLabelMatchedCommand;
    private TextView tvLabelRawText;
    private TextView tvLabelMetrics;
    private TextView tvCardControlTitle;
    private TextView tvCardKeywordsTitle;
    private TextView tvLabelWakeupRules;
    private TextView tvLabelCommandRules;
    private TextView tvCardLogTitle;
    private TextView tvState;
    private TextView tvWakeup;
    private TextView tvCommand;
    private TextView tvRawText;
    private TextView tvMetrics;
    private TextView tvLog;
    private ScrollView scrollLog;
    private EditText etWakeupKeywords;
    private EditText etCommandKeywords;
    private Button btnStart;
    private Button btnStop;
    private Button btnPause;
    private Button btnResume;
    private Button btnManualTrigger;
    private Button btnManualStop;
    private Button btnUpdateWakeup;
    private Button btnUpdateCommands;
    private Button btnResetKeywords;
    private Button btnClearLog;

    private final List<String> uiLanguageLabels = new ArrayList<>();
    private ArrayAdapter<String> uiLanguageAdapter;
    private final List<String> languageLabels = new ArrayList<>();
    private ArrayAdapter<String> languageAdapter;

    private final ArrayDeque<String> logLines = new ArrayDeque<>();
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT);

    private Resources uiResources;
    private ToneGenerator toneGenerator;
    private volatile boolean initializing = false;
    private volatile boolean switchingLanguage = false;
    private int pendingAction = PENDING_NONE;
    private int currentUiLanguageIndex = 0;
    private boolean uiSpinnerReady = false;
    private int currentPresetIndex = 0;
    private boolean spinnerReady = false;

    private boolean lastWakeupMissed = false;
    private int lastCommandStatusResId = 0;
    private boolean lastRawWasEmpty = false;
    private long lastAudioDurationMs = -1;
    private long lastInferenceTimeMs = -1;

    private final SpeechCallback speechCallback = new SpeechCallback() {
        @Override
        public void onStateChanged(SpeechState oldState, SpeechState newState) {
            updateStateView(newState);
            appendLog(uiString(R.string.log_state_changed, getStateLabel(oldState), getStateLabel(newState)));
        }

        @Override
        public void onWakeup(WakeupResult result) {
            lastRawWasEmpty = result.getRawText().isEmpty();
            tvRawText.setText(lastRawWasEmpty ? uiString(R.string.text_empty) : result.getRawText());
            if (result.isMatched()) {
                lastWakeupMissed = false;
                tvWakeup.setText(result.getKeyword());
                lastCommandStatusResId = R.string.status_waiting_speech;
                tvCommand.setText(uiString(R.string.status_waiting_speech));
                playBeep(ToneGenerator.TONE_PROP_BEEP);
                appendLog(uiString(R.string.log_wakeup_hit, result.getKeyword(), result.getRawText()));
            } else {
                lastWakeupMissed = true;
                tvWakeup.setText(uiString(R.string.status_wakeup_not_matched));
                appendLog(uiString(R.string.log_wakeup_miss, result.getRawText()));
            }
        }

        @Override
        public void onSpeechStart() {
            appendLog(uiString(R.string.log_vad_speech_start));
        }

        @Override
        public void onSpeechEnd() {
            appendLog(uiString(R.string.log_vad_speech_end));
        }

        @Override
        public void onAsrResult(AsrResult result) {
            lastAudioDurationMs = result.getAudioDurationMs();
            lastInferenceTimeMs = result.getInferenceTimeMs();
            String metrics = uiString(R.string.metrics_format, lastAudioDurationMs, lastInferenceTimeMs);
            tvMetrics.setText(metrics);
            lastRawWasEmpty = result.getRawText().isEmpty();
            tvRawText.setText(lastRawWasEmpty ? uiString(R.string.text_empty) : result.getRawText());
            if (result.isEmpty()) {
                lastCommandStatusResId = R.string.status_no_command_matched;
                tvCommand.setText(uiString(R.string.status_no_command_matched));
                appendLog(uiString(R.string.log_asr_no_match, result.getRawText(), metrics));
            } else {
                lastCommandStatusResId = 0;
                tvCommand.setText(result.getText());
                playBeep(ToneGenerator.TONE_PROP_ACK);
                appendLog(uiString(R.string.log_asr_matched, result.getText(), result.getRawText(), metrics));
            }
        }

        @Override
        public void onAsrTimeout() {
            lastCommandStatusResId = R.string.status_asr_timeout;
            tvCommand.setText(uiString(R.string.status_asr_timeout));
            appendLog(uiString(R.string.log_asr_timeout));
        }

        @Override
        public void onError(int errorCode, String message) {
            appendLog(uiString(R.string.log_error, errorCode, message));
            showToast(uiString(R.string.toast_error, errorCode, message));
        }
    };

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase));
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String savedUiLangTag = LocaleHelper.getSavedLanguageTag(this);
        uiResources = LocaleHelper.getLocalizedResources(this, savedUiLangTag);
        setContentView(R.layout.activity_multilingual_main);
        setTitle(uiString(R.string.app_name));

        currentPresetIndex = resolveDefaultPresetIndex();
        bindViews();
        setupUiLanguageSpinner();
        setupLanguageSpinner();
        initToneGenerator();

        applyPresetToInputs(PRESETS[currentPresetIndex]);
        updateStateView(MultilingualSpeechEngine.getInstance().getState());

        scrollLog.setOnTouchListener((v, event) -> {
            v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });

        appendLog(uiString(R.string.log_ready));
    }

    private void bindViews() {
        spinnerUiLanguage = findViewById(R.id.spinnerUiLanguage);
        spinnerLanguage = findViewById(R.id.spinnerLanguage);
        tvCardLanguageTitle = findViewById(R.id.tvCardLanguageTitle);
        tvLabelUiLanguage = findViewById(R.id.tvLabelUiLanguage);
        tvLabelCurrentLanguage = findViewById(R.id.tvLabelCurrentLanguage);
        tvCardStatusTitle = findViewById(R.id.tvCardStatusTitle);
        tvLabelCurrentState = findViewById(R.id.tvLabelCurrentState);
        tvLabelLastWakeup = findViewById(R.id.tvLabelLastWakeup);
        tvLabelMatchedCommand = findViewById(R.id.tvLabelMatchedCommand);
        tvLabelRawText = findViewById(R.id.tvLabelRawText);
        tvLabelMetrics = findViewById(R.id.tvLabelMetrics);
        tvCardControlTitle = findViewById(R.id.tvCardControlTitle);
        tvCardKeywordsTitle = findViewById(R.id.tvCardKeywordsTitle);
        tvLabelWakeupRules = findViewById(R.id.tvLabelWakeupRules);
        tvLabelCommandRules = findViewById(R.id.tvLabelCommandRules);
        tvCardLogTitle = findViewById(R.id.tvCardLogTitle);
        tvState = findViewById(R.id.tvState);
        tvWakeup = findViewById(R.id.tvWakeup);
        tvCommand = findViewById(R.id.tvCommand);
        tvRawText = findViewById(R.id.tvRawText);
        tvMetrics = findViewById(R.id.tvMetrics);
        tvLog = findViewById(R.id.tvLog);
        scrollLog = findViewById(R.id.scrollLog);
        etWakeupKeywords = findViewById(R.id.etWakeupKeywords);
        etCommandKeywords = findViewById(R.id.etCommandKeywords);

        btnStart = findViewById(R.id.btnStart);
        btnStop = findViewById(R.id.btnStop);
        btnPause = findViewById(R.id.btnPause);
        btnResume = findViewById(R.id.btnResume);
        btnManualTrigger = findViewById(R.id.btnManualTrigger);
        btnManualStop = findViewById(R.id.btnManualStop);
        btnUpdateWakeup = findViewById(R.id.btnUpdateWakeup);
        btnUpdateCommands = findViewById(R.id.btnUpdateCommands);
        btnResetKeywords = findViewById(R.id.btnResetKeywords);
        btnClearLog = findViewById(R.id.btnClearLog);

        btnStart.setOnClickListener(v -> startWithPermissionCheck(PENDING_START_WAKEUP));
        btnStop.setOnClickListener(v -> {
            MultilingualSpeechEngine.getInstance().stopWakeup();
            appendLog(uiString(R.string.log_wakeup_stopped));
        });
        btnPause.setOnClickListener(v -> {
            MultilingualSpeechEngine.getInstance().pause();
            appendLog(uiString(R.string.log_listening_paused));
        });
        btnResume.setOnClickListener(v -> {
            boolean ok = MultilingualSpeechEngine.getInstance().resume();
            appendLog(uiString(R.string.log_listening_resumed, getResultLabel(ok)));
        });
        btnManualTrigger.setOnClickListener(v -> startWithPermissionCheck(PENDING_MANUAL_ASR));
        btnManualStop.setOnClickListener(v -> {
            MultilingualSpeechEngine.getInstance().stopListeningAndRecognize();
            appendLog(uiString(R.string.log_manual_stop_decode));
        });
        btnUpdateWakeup.setOnClickListener(v -> applyWakeupKeywords());
        btnUpdateCommands.setOnClickListener(v -> applyCommandKeywords());
        btnResetKeywords.setOnClickListener(v -> resetCurrentLanguageKeywords());
        btnClearLog.setOnClickListener(v -> {
            logLines.clear();
            tvLog.setText("");
        });
    }

    private void setupUiLanguageSpinner() {
        String savedTag = LocaleHelper.getSavedLanguageTag(this);
        currentUiLanguageIndex = 0;
        for (int i = 0; i < UI_LANGUAGE_OPTIONS.length; i++) {
            if (UI_LANGUAGE_OPTIONS[i].tag.equals(savedTag)) {
                currentUiLanguageIndex = i;
                break;
            }
        }
        rebuildUiLanguageLabels();
        uiLanguageAdapter = new ArrayAdapter<>(
                this,
                android.R.layout.simple_spinner_item,
                uiLanguageLabels);
        uiLanguageAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerUiLanguage.setAdapter(uiLanguageAdapter);
        spinnerUiLanguage.setSelection(currentUiLanguageIndex);
        spinnerUiLanguage.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (!uiSpinnerReady) {
                    uiSpinnerReady = true;
                    return;
                }
                if (position == currentUiLanguageIndex) {
                    return;
                }
                currentUiLanguageIndex = position;
                UiLanguageOption option = UI_LANGUAGE_OPTIONS[position];
                LocaleHelper.saveLanguageTag(MultilingualMainActivity.this, option.tag);
                uiResources = LocaleHelper.getLocalizedResources(MultilingualMainActivity.this, option.tag);
                refreshAllUiTexts();
                String displayLabel = getUiLanguageOptionLabel(option);
                appendLog(uiString(R.string.log_ui_language_changed, displayLabel));
                showToast(uiString(R.string.toast_ui_language_changed, displayLabel));
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void setupLanguageSpinner() {
        rebuildLanguageLabels();
        languageAdapter = new ArrayAdapter<>(
                this,
                android.R.layout.simple_spinner_item,
                languageLabels);
        languageAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerLanguage.setAdapter(languageAdapter);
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
                LocaleHelper.saveSpeechLanguage(MultilingualMainActivity.this, preset.language);
                String label = getPresetLabel(preset);
                applyPresetToInputs(preset);

                MultilingualSpeechEngine engine = MultilingualSpeechEngine.getInstance();
                if (engine.isInitialized()) {
                    long startMs = SystemClock.elapsedRealtime();
                    switchingLanguage = true;
                    updateLanguageSpinnerEnabled();
                    appendLog(uiString(R.string.log_switching_language, label));
                    engine.switchLanguageAsync(
                            preset.language,
                            preset.wakeupRules,
                            preset.commandRules,
                            ok -> {
                                switchingLanguage = false;
                                updateLanguageSpinnerEnabled();
                                long cost = SystemClock.elapsedRealtime() - startMs;
                                appendLog(uiString(
                                        ok ? R.string.log_switch_language_success : R.string.log_switch_language_failed,
                                        label,
                                        cost));
                                showToast(ok
                                        ? uiString(R.string.toast_switch_language_success, label)
                                        : uiString(R.string.toast_switch_language_failed));
                            });
                } else {
                    appendLog(uiString(R.string.log_language_selected_pending, label));
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private String uiString(int resId) {
        return (uiResources != null ? uiResources : getResources()).getString(resId);
    }

    private String uiString(int resId, Object... args) {
        return (uiResources != null ? uiResources : getResources()).getString(resId, args);
    }

    private String getUiLanguageOptionLabel(UiLanguageOption option) {
        return option.nativeLabel != null ? option.nativeLabel : uiString(R.string.ui_lang_follow_system);
    }

    private void rebuildUiLanguageLabels() {
        uiLanguageLabels.clear();
        for (UiLanguageOption option : UI_LANGUAGE_OPTIONS) {
            uiLanguageLabels.add(getUiLanguageOptionLabel(option));
        }
    }

    private void rebuildLanguageLabels() {
        languageLabels.clear();
        for (LanguagePreset preset : PRESETS) {
            languageLabels.add(getPresetLabel(preset));
        }
    }

    private void refreshAllUiTexts() {
        setTitle(uiString(R.string.app_name));

        tvCardLanguageTitle.setText(uiString(R.string.card_language_title));
        tvLabelUiLanguage.setText(uiString(R.string.label_ui_language));
        tvLabelCurrentLanguage.setText(uiString(R.string.label_current_language));
        tvCardStatusTitle.setText(uiString(R.string.card_status_title));
        tvLabelCurrentState.setText(uiString(R.string.label_current_state));
        tvLabelLastWakeup.setText(uiString(R.string.label_last_wakeup));
        tvLabelMatchedCommand.setText(uiString(R.string.label_matched_command));
        tvLabelRawText.setText(uiString(R.string.label_raw_text));
        tvLabelMetrics.setText(uiString(R.string.label_metrics));
        tvCardControlTitle.setText(uiString(R.string.card_control_title));
        tvCardKeywordsTitle.setText(uiString(R.string.card_keywords_title));
        tvLabelWakeupRules.setText(uiString(R.string.label_wakeup_rules));
        tvLabelCommandRules.setText(uiString(R.string.label_command_rules));
        tvCardLogTitle.setText(uiString(R.string.card_log_title));

        btnStart.setText(uiString(R.string.btn_init_start_wakeup));
        btnStop.setText(uiString(R.string.btn_stop_wakeup));
        btnPause.setText(uiString(R.string.btn_pause));
        btnResume.setText(uiString(R.string.btn_resume));
        btnManualTrigger.setText(uiString(R.string.btn_manual_trigger));
        btnManualStop.setText(uiString(R.string.btn_manual_stop));
        btnUpdateWakeup.setText(uiString(R.string.btn_update_wakeup));
        btnUpdateCommands.setText(uiString(R.string.btn_update_commands));
        btnResetKeywords.setText(uiString(R.string.btn_reset_keywords));
        btnClearLog.setText(uiString(R.string.btn_clear_log));

        rebuildUiLanguageLabels();
        if (uiLanguageAdapter != null) {
            uiLanguageAdapter.notifyDataSetChanged();
        }
        rebuildLanguageLabels();
        if (languageAdapter != null) {
            languageAdapter.notifyDataSetChanged();
        }

        updateStateView(MultilingualSpeechEngine.getInstance().getState());
        if (lastWakeupMissed) {
            tvWakeup.setText(uiString(R.string.status_wakeup_not_matched));
        }
        if (lastCommandStatusResId != 0) {
            tvCommand.setText(uiString(lastCommandStatusResId));
        }
        if (lastRawWasEmpty) {
            tvRawText.setText(uiString(R.string.text_empty));
        }
        if (lastAudioDurationMs >= 0) {
            tvMetrics.setText(uiString(R.string.metrics_format, lastAudioDurationMs, lastInferenceTimeMs));
        }
    }

    private String getPresetLabel(LanguagePreset preset) {
        return uiString(preset.labelResId);
    }

    private int resolveDefaultPresetIndex() {
        SpeechLanguage target = LocaleHelper.resolveSpeechLanguage(this);
        for (int i = 0; i < PRESETS.length; i++) {
            if (PRESETS[i].language == target) {
                return i;
            }
        }
        return 0;
    }

    private String getResultLabel(boolean success) {
        return uiString(success ? R.string.result_success : R.string.result_failed);
    }

    private String getStateLabel(SpeechState state) {
        if (state == null) {
            return uiString(R.string.state_uninitialized);
        }
        switch (state) {
            case UNINITIALIZED:
                return uiString(R.string.state_uninitialized);
            case IDLE:
                return uiString(R.string.state_idle);
            case WAKEUP_STANDBY:
                return uiString(R.string.state_wakeup_standby);
            case LISTENING:
                return uiString(R.string.state_listening);
            case RECOGNIZING:
                return uiString(R.string.state_recognizing);
            case RELEASED:
                return uiString(R.string.state_released);
            default:
                return state.name();
        }
    }

    private void updateLanguageSpinnerEnabled() {
        if (spinnerLanguage != null) {
            spinnerLanguage.setEnabled(!initializing && !switchingLanguage);
        }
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
                appendLog(uiString(R.string.log_start_wakeup_result, getResultLabel(started)));
            } else if (action == PENDING_MANUAL_ASR) {
                boolean triggered = engine.triggerAsrOnce();
                appendLog(uiString(R.string.log_trigger_asr_result, getResultLabel(triggered)));
            }
            return;
        }

        if (initializing) {
            showToast(uiString(R.string.toast_engine_initializing));
            return;
        }
        initializing = true;
        updateLanguageSpinnerEnabled();
        LanguagePreset preset = PRESETS[currentPresetIndex];
        MultilingualSpeechConfig cfg = new MultilingualSpeechConfig.Builder()
                .setLanguage(preset.language)
                .setInlineWakeupKeywords(etWakeupKeywords.getText().toString())
                .setInlineCommandKeywords(etCommandKeywords.getText().toString())
                .setCallbackOnWakeupMiss(true)
                .setDebug(true)
                .build();

        long startMs = SystemClock.elapsedRealtime();
        appendLog(uiString(R.string.log_init_start, getPresetLabel(preset)));
        engine.initAsync(getApplicationContext(), cfg, speechCallback, success -> {
            initializing = false;
            updateLanguageSpinnerEnabled();
            long cost = SystemClock.elapsedRealtime() - startMs;
            appendLog(uiString(R.string.log_init_result, getResultLabel(success), cost));
            if (!success) {
                showToast(uiString(R.string.toast_init_failed));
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
            showToast(uiString(R.string.toast_init_required));
            return;
        }
        boolean ok = engine.updateWakeupKeywords(etWakeupKeywords.getText().toString());
        appendLog(uiString(ok ? R.string.log_update_wakeup_success : R.string.log_update_wakeup_failed));
        showToast(uiString(ok ? R.string.toast_update_wakeup_success : R.string.toast_update_wakeup_failed));
    }

    private void applyCommandKeywords() {
        MultilingualSpeechEngine engine = MultilingualSpeechEngine.getInstance();
        if (!engine.isInitialized()) {
            showToast(uiString(R.string.toast_init_required));
            return;
        }
        boolean ok = engine.updateCommandKeywords(etCommandKeywords.getText().toString());
        appendLog(uiString(ok ? R.string.log_update_commands_success : R.string.log_update_commands_failed));
        showToast(uiString(ok ? R.string.toast_update_commands_success : R.string.toast_update_commands_failed));
    }

    private void resetCurrentLanguageKeywords() {
        LanguagePreset preset = PRESETS[currentPresetIndex];
        String label = getPresetLabel(preset);
        applyPresetToInputs(preset);
        MultilingualSpeechEngine engine = MultilingualSpeechEngine.getInstance();
        if (engine.isInitialized()) {
            boolean wOk = engine.updateWakeupKeywords(preset.wakeupRules);
            boolean cOk = engine.updateCommandKeywords(preset.commandRules);
            appendLog(uiString(R.string.log_reset_keywords_done, label, getResultLabel(wOk), getResultLabel(cOk)));
            showToast(uiString(R.string.toast_reset_keywords_done));
        } else {
            appendLog(uiString(R.string.log_reset_keywords_pending, label));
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
                appendLog(uiString(R.string.log_permission_granted));
                if (action != PENDING_NONE) {
                    executeAction(action);
                }
            } else {
                appendLog(uiString(R.string.log_permission_denied));
                showToast(uiString(R.string.toast_permission_required));
            }
        }
    }

    private void updateStateView(SpeechState state) {
        tvState.setText(getStateLabel(state));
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
