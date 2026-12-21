package com.smarteye.libspeech.multilingual;

/** 多语种语音唤醒与离线命令识别回调接口。 */
public interface SpeechCallback {

    void onStateChanged(SpeechState oldState, SpeechState newState);

    void onWakeup(WakeupResult result);

    void onSpeechStart();

    void onSpeechEnd();

    void onAsrResult(AsrResult result);

    void onAsrTimeout();

    void onError(int errorCode, String message);

    abstract class SimpleSpeechCallback implements SpeechCallback {
        @Override
        public void onStateChanged(SpeechState oldState, SpeechState newState) {
        }

        @Override
        public void onWakeup(WakeupResult result) {
        }

        @Override
        public void onSpeechStart() {
        }

        @Override
        public void onSpeechEnd() {
        }

        @Override
        public void onAsrResult(AsrResult result) {
        }

        @Override
        public void onAsrTimeout() {
        }

        @Override
        public void onError(int errorCode, String message) {
        }
    }
}
