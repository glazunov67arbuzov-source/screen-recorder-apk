package com.screen.recorder;

import android.content.Context;
import android.content.SharedPreferences;

public final class RecorderPrefs {
    private static final String PREF_NAME = "screen_recorder_prefs";

    public static final String QUALITY_NATIVE = "native";
    public static final String QUALITY_1080 = "1080";
    public static final String QUALITY_720 = "720";

    public static final String FORMAT_H264 = "h264";
    public static final String FORMAT_HEVC = "hevc";

    public static final String AUDIO_INTERNAL = "internal";
    public static final String AUDIO_BOTH = "both";
    public static final String AUDIO_NONE = "none";

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public static String getQuality(Context ctx) {
        return prefs(ctx).getString("quality", QUALITY_1080);
    }
    public static void setQuality(Context ctx, String value) {
        prefs(ctx).edit().putString("quality", value).apply();
    }

    public static int getFps(Context ctx) {
        return prefs(ctx).getInt("fps", 60);
    }
    public static void setFps(Context ctx, int value) {
        prefs(ctx).edit().putInt("fps", value).apply();
    }

    public static String getFormat(Context ctx) {
        return prefs(ctx).getString("format", FORMAT_H264);
    }
    public static void setFormat(Context ctx, String value) {
        prefs(ctx).edit().putString("format", value).apply();
    }

    public static String getAudio(Context ctx) {
        return prefs(ctx).getString("audio", AUDIO_INTERNAL);
    }
    public static void setAudio(Context ctx, String value) {
        prefs(ctx).edit().putString("audio", value).apply();
    }

    public static boolean isHideInVideo(Context ctx) {
        return prefs(ctx).getBoolean("hide_in_video", true);
    }
    public static void setHideInVideo(Context ctx, boolean value) {
        prefs(ctx).edit().putBoolean("hide_in_video", value).apply();
    }
}
