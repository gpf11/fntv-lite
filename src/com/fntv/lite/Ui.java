package com.fntv.lite;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 视觉规范：色值与层级取自官方飞牛TV（#101114 / #15171a / #1c1d21 / #23242b / 白焦点） */
public class Ui {
    public static final int BG = 0xFF101114;
    public static final int CARD = 0xFF15171A;
    public static final int CARD2 = 0xFF1C1D21;
    public static final int PLACE = 0xFF23242B;
    public static final int TEXT = 0xFFFFFFFF;
    public static final int TEXT2 = 0xA6FFFFFF;
    public static final int TEXT3 = 0x59FFFFFF;
    public static final int LINE = 0x26FFFFFF;

    /** 标题压在海报底部的渐变遮罩，底部带圆角，免得把海报圆角盖成直角。 */
    public static android.graphics.drawable.GradientDrawable scrim(Context c, int radiusDp) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xE6000000, 0x00000000});
        float r = (float) dp(c, radiusDp);
        g.setCornerRadii(new float[]{0, 0, 0, 0, r, r, r, r});
        return g;
    }

    public static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    public static GradientDrawable round(int color, int radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    public static GradientDrawable round(int color, int radiusPx, int strokePx, int strokeColor) {
        GradientDrawable g = round(color, radiusPx);
        if (strokePx > 0) g.setStroke(strokePx, strokeColor);
        return g;
    }

    public static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s == null ? "" : s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return t;
    }

    public static String mmss(int s) {
        if (s < 0) s = 0;
        int h = s / 3600;
        int m = (s % 3600) / 60;
        int sec = s % 60;
        return (h > 0 ? h + ":" : "") + (m < 10 ? "0" : "") + m + ":" + (sec < 10 ? "0" : "") + sec;
    }
}
