package com.smarteye.speechdemo.multilingual;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import android.os.LocaleList;

import com.smarteye.libspeech.multilingual.SpeechLanguage;

import java.util.Locale;

/**
 * Helper for persisting and applying UI language and speech recognition language defaults/overrides
 * without recreating the Activity.
 */
final class LocaleHelper {

    private static final String PREFS_NAME = "multilingual_demo_prefs";
    private static final String KEY_UI_LANGUAGE_TAG = "ui_language_tag";
    private static final String KEY_SPEECH_LANGUAGE_CODE = "speech_language_code";

    static final String TAG_SYSTEM = "";
    static final String TAG_ZH = "zh";
    static final String TAG_ZH_HK = "zh-HK";
    static final String TAG_ZH_TW = "zh-TW";
    static final String TAG_EN = "en";
    static final String TAG_JA = "ja";
    static final String TAG_KO = "ko";

    /**
     * Compile-time default UI language.
     * Valid values: TAG_SYSTEM, TAG_ZH, TAG_ZH_HK, TAG_ZH_TW, TAG_EN, TAG_JA, TAG_KO.
     */
    static final String DEFAULT_UI_LANGUAGE_TAG = TAG_JA;

    /**
     * Compile-time default speech recognition language.
     * Set to null to derive from the effective UI/system locale, or any SpeechLanguage enum value
     * (ZH, EN, JA, KO, YUE, AUTO).
     */
    static final SpeechLanguage DEFAULT_SPEECH_LANGUAGE = SpeechLanguage.JA;

    private static volatile String defaultUiLanguageTag = DEFAULT_UI_LANGUAGE_TAG;
    private static volatile SpeechLanguage defaultSpeechLanguage = DEFAULT_SPEECH_LANGUAGE;

    private LocaleHelper() {
    }

    static void setDefaultUiLanguageTag(String tag) {
        defaultUiLanguageTag = normalizeUiTag(tag);
    }

    static String getDefaultUiLanguageTag() {
        return defaultUiLanguageTag;
    }

    static void setDefaultSpeechLanguage(SpeechLanguage language) {
        defaultSpeechLanguage = language;
    }

    static SpeechLanguage getDefaultSpeechLanguage() {
        return defaultSpeechLanguage;
    }

    private static String normalizeUiTag(String tag) {
        if (tag == null) {
            return TAG_SYSTEM;
        }
        switch (tag) {
            case TAG_SYSTEM:
            case TAG_ZH:
            case TAG_ZH_HK:
            case TAG_ZH_TW:
            case TAG_EN:
            case TAG_JA:
            case TAG_KO:
                return tag;
            default:
                return TAG_SYSTEM;
        }
    }

    static String getSavedLanguageTag(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (prefs.contains(KEY_UI_LANGUAGE_TAG)) {
            return normalizeUiTag(prefs.getString(KEY_UI_LANGUAGE_TAG, defaultUiLanguageTag));
        }
        return defaultUiLanguageTag;
    }

    static void saveLanguageTag(Context context, String tag) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_UI_LANGUAGE_TAG, normalizeUiTag(tag)).apply();
    }

    static SpeechLanguage getSavedSpeechLanguage(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (!prefs.contains(KEY_SPEECH_LANGUAGE_CODE)) {
            return null;
        }
        return SpeechLanguage.fromCode(prefs.getString(KEY_SPEECH_LANGUAGE_CODE, null));
    }

    static void saveSpeechLanguage(Context context, SpeechLanguage language) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        if (language != null) {
            editor.putString(KEY_SPEECH_LANGUAGE_CODE, language.getCode());
        } else {
            editor.remove(KEY_SPEECH_LANGUAGE_CODE);
        }
        editor.apply();
    }

    /**
     * Resolves the startup speech recognition language:
     * saved preference -> configured default -> effective UI/system locale fallback.
     */
    static SpeechLanguage resolveSpeechLanguage(Context context) {
        SpeechLanguage saved = getSavedSpeechLanguage(context);
        if (saved != null) {
            return saved;
        }
        SpeechLanguage configured = defaultSpeechLanguage;
        if (configured != null) {
            return configured;
        }
        return localeToSpeechLanguage(resolveEffectiveLocale(context));
    }

    static SpeechLanguage localeToSpeechLanguage(Locale locale) {
        if (locale == null) {
            return SpeechLanguage.AUTO;
        }
        String lang = locale.getLanguage().toLowerCase(Locale.ROOT);
        String country = locale.getCountry().toUpperCase(Locale.ROOT);
        if ("yue".equals(lang) || ("zh".equals(lang) && ("HK".equals(country) || "MO".equals(country)))) {
            return SpeechLanguage.YUE;
        } else if ("zh".equals(lang)) {
            return SpeechLanguage.ZH;
        } else if ("en".equals(lang)) {
            return SpeechLanguage.EN;
        } else if ("ja".equals(lang)) {
            return SpeechLanguage.JA;
        } else if ("ko".equals(lang)) {
            return SpeechLanguage.KO;
        }
        return SpeechLanguage.AUTO;
    }

    static void clearSavedLanguages(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .remove(KEY_UI_LANGUAGE_TAG)
                .remove(KEY_SPEECH_LANGUAGE_CODE)
                .apply();
    }

    @SuppressWarnings("deprecation")
    static Locale getSystemLocale() {
        Configuration systemConfig = Resources.getSystem().getConfiguration();
        Locale locale;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            locale = systemConfig.getLocales().isEmpty() ? null : systemConfig.getLocales().get(0);
        } else {
            locale = systemConfig.locale;
        }
        return locale != null ? locale : Locale.getDefault();
    }

    static Locale tagToLocale(String tag) {
        if (tag == null || tag.isEmpty()) {
            return getSystemLocale();
        }
        switch (tag) {
            case TAG_ZH:
                return new Locale("zh", "CN");
            case TAG_ZH_HK:
                return new Locale("zh", "HK");
            case TAG_ZH_TW:
                return new Locale("zh", "TW");
            case TAG_EN:
                return Locale.ENGLISH;
            case TAG_JA:
                return Locale.JAPANESE;
            case TAG_KO:
                return Locale.KOREAN;
            default:
                return getSystemLocale();
        }
    }

    static Locale resolveEffectiveLocale(Context context) {
        return tagToLocale(getSavedLanguageTag(context));
    }

    static Context wrapContext(Context base) {
        return createLocalizedContext(base, getSavedLanguageTag(base));
    }

    static Resources getLocalizedResources(Context context, String tag) {
        Context appContext = context.getApplicationContext();
        return createLocalizedContext(appContext != null ? appContext : context, tag).getResources();
    }

    private static Context createLocalizedContext(Context base, String tag) {
        Locale locale = tagToLocale(tag);
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.setLocale(locale);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            config.setLocales(new LocaleList(locale));
        }
        return base.createConfigurationContext(config);
    }
}
