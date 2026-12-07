package com.ahojtoon;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

import java.util.Locale;

public final class LocaleHelper {
    public static final String PREFS = "ahojtoon";
    public static final String KEY = "lang";
    public static final String[] LANGS = { "ru", "uk", "sk", "de", "en" };

    private LocaleHelper() {}

    public static String get(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String saved = prefs.getString(KEY, null);
        if (saved != null && isSupported(saved)) {
            return saved;
        }
        String sys = Locale.getDefault().getLanguage();
        if (isSupported(sys)) {
            return sys;
        }
        return "ru";
    }

    public static void set(Context context, String lang) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, lang).commit();
    }

    public static void apply(Context context) {
        apply(context, get(context));
    }

    public static void apply(Context context, String lang) {
        Locale locale = new Locale(lang);
        Locale.setDefault(locale);
        Configuration config = new Configuration(context.getResources().getConfiguration());
        config.locale = locale;
        context.getResources().updateConfiguration(config, context.getResources().getDisplayMetrics());
    }

    public static boolean isSupported(String lang) {
        for (int i = 0; i < LANGS.length; i++) {
            if (LANGS[i].equals(lang)) {
                return true;
            }
        }
        return false;
    }
}
