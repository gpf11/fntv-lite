package com.fntv.lite;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** 侧栏图标：用 Path 现画（官方包里那套 SVG 是矢量，Android 4.3 用不了 VectorDrawable）。 */
public class Icons {
    public static final int SEARCH = 1, USER = 2, HEART = 5, EYE_CHECK = 6, TV = 7;

    public static Drawable icon(Context c, int type, int size, int color) {
        return new Glyph(type, size, color, c.getResources().getDisplayMetrics().density);
    }

    static class Glyph extends Drawable {
        private final int type, color;
        private final float density;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF oval = new RectF();

        Glyph(int type, int size, int color, float density) {
            this.type = type;
            this.color = color;
            this.density = density;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.6f * density);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(color);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float w = b.width(), h = b.height();
            float cx = b.exactCenterX(), cy = b.exactCenterY();
            float s = Math.min(w, h) / 2f;
            float r = s * 0.72f;
            path.reset();
            switch (type) {
                case SEARCH:
                    canvas.drawCircle(cx - s * 0.12f, cy - s * 0.12f, r * 0.62f, p);
                    canvas.drawLine(cx + r * 0.28f, cy + r * 0.28f, cx + r * 0.85f, cy + r * 0.85f, p);
                    break;
                case USER:
                    canvas.drawCircle(cx, cy - r * 0.35f, r * 0.34f, p);
                    oval.set(cx - r * 0.62f, cy + r * 0.18f, cx + r * 0.62f, cy + r * 1.1f);
                    canvas.drawArc(oval, 180, 180, false, p);
                    break;
                case EYE_CHECK:
                    // 眼睛轮廓（右下留口给勾）+ 瞳孔 + 勾，对齐飞牛原版的「标记已看」
                    oval.set(cx - r * 0.88f, cy - r * 0.55f, cx + r * 0.88f, cy + r * 0.55f);
                    canvas.drawArc(oval, 55, 300, false, p);
                    canvas.drawCircle(cx, cy, r * 0.26f, p);
                    path.moveTo(cx + r * 0.48f, cy + r * 0.48f);
                    path.lineTo(cx + r * 0.72f, cy + r * 0.72f);
                    path.lineTo(cx + r * 1.02f, cy + r * 0.3f);
                    canvas.drawPath(path, p);
                    break;
                case HEART:
                    path.moveTo(cx, cy + r * 0.72f);
                    path.cubicTo(cx - r * 1.35f, cy - r * 0.1f, cx - r * 0.5f, cy - r * 1.0f, cx, cy - r * 0.34f);
                    path.cubicTo(cx + r * 0.5f, cy - r * 1.0f, cx + r * 1.35f, cy - r * 0.1f, cx, cy + r * 0.72f);
                    canvas.drawPath(path, p);
                    break;
                case TV:
                    // 电视：屏幕圆角框 + 两根天线 + 底座
                    oval.set(cx - r * 0.88f, cy - r * 0.62f, cx + r * 0.88f, cy + r * 0.42f);
                    canvas.drawRoundRect(oval, r * 0.14f, r * 0.14f, p);
                    canvas.drawLine(cx, cy + r * 0.42f, cx, cy + r * 0.72f, p);
                    canvas.drawLine(cx - r * 0.45f, cy + r * 0.78f, cx + r * 0.45f, cy + r * 0.78f, p);
                    path.moveTo(cx - r * 0.32f, cy - r * 0.62f);
                    path.lineTo(cx - r * 0.62f, cy - r * 0.98f);
                    path.moveTo(cx + r * 0.32f, cy - r * 0.62f);
                    path.lineTo(cx + r * 0.62f, cy - r * 0.98f);
                    canvas.drawPath(path, p);
                    break;
            }
        }

        @Override
        public void setAlpha(int alpha) {
            p.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter cf) {
            p.setColorFilter(cf);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
