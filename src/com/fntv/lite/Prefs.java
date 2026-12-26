package com.fntv.lite;

import android.content.Context;
import android.content.SharedPreferences;

/* loaded from: classes.dex */
public class Prefs {
    private static SharedPreferences sp(Context context) {
        return context.getSharedPreferences("fn_tv", 0);
    }

    public static String server(Context context) {
        return sp(context).getString("server", "");
    }

    public static void setServer(Context context, String str) {
        sp(context).edit().putString("server", str).apply();
    }

    public static String token(Context context) {
        return sp(context).getString("token", "");
    }

    public static void setToken(Context context, String str) {
        sp(context).edit().putString("token", str).apply();
    }

    public static String user(Context context) {
        return sp(context).getString("user", "");
    }

    public static void setUser(Context context, String str) {
        sp(context).edit().putString("user", str).apply();
    }

    /** 密码不落盘：清掉旧版本遗留的明文密码。 */
    public static void clearPass(Context context) {
        sp(context).edit().remove("pass").apply();
    }

    public static void clearToken(Context context) {
        sp(context).edit().remove("token").apply();
    }

    /** 电视直播的 M3U 直播源（本地路径或 URL）；空串 = 用服务器 LiveChannel / 默认 /sdcard/fntv-live.m3u。 */
    public static String liveSource(Context context) {
        return sp(context).getString("live_source", "");
    }

    public static void setLiveSource(Context context, String str) {
        sp(context).edit().putString("live_source", str == null ? "" : str).apply();
    }
}
