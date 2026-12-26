package com.fntv.lite;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.widget.ImageView;

/* loaded from: classes.dex */
public class RoundImageDrawable extends Drawable {
    private final Bitmap bitmap;
    private int bottom;
    private int left;
    private final Paint paint;
    private float radius;
    private final boolean fitCenter;
    private int right;
    private int top;
    private final RectF rect = new RectF();
    private final RectF dst = new RectF();
    private final Path path = new Path();
    private float pathRadius = -1f;

    public RoundImageDrawable(Bitmap bitmap, ImageView imageView, float radiusDp) {
        float f;
        this.bitmap = bitmap;
        Paint paint = new Paint(1);
        this.paint = paint;
        paint.setFilterBitmap(true);
        paint.setAntiAlias(true);
        try {
            f = imageView.getContext().getResources().getDisplayMetrics().density;
        } catch (Throwable th) {
            f = 1.0f;
        }
        this.radius = radiusDp * f;
        this.fitCenter = imageView.getScaleType() == ImageView.ScaleType.FIT_CENTER;
    }

    public static Drawable wrap(Bitmap bitmap, ImageView imageView, float radiusDp) {
        try {
            return new RoundImageDrawable(bitmap, imageView, radiusDp);
        } catch (Throwable th) {
            Log.d("RoundImage", "wrap err=" + th);
            return null;
        }
    }

    @Override // android.graphics.drawable.Drawable
    public void draw(Canvas canvas) {
        RectF rectF = this.rect;
        rectF.set(this.left, this.top, this.right, this.bottom);
        if (pathRadius != this.radius) {
            path.reset();
            float f = this.radius;
            path.addRoundRect(rectF, f, f, Path.Direction.CW);
            pathRadius = f;
        }
        canvas.save();
        canvas.clipPath(this.path);
        Bitmap bitmap = this.bitmap;
        if (bitmap != null && !bitmap.isRecycled()) {
            float width = this.bitmap.getWidth();
            float height = this.bitmap.getHeight();
            if (width > 0.0f && height > 0.0f) {
                // FIT_CENTER 的 ImageView（台标等）按完整显示缩放，不能被裁边；CENTER_CROP（海报）照旧铺满
                float max = fitCenter
                        ? Math.min(rectF.width() / width, rectF.height() / height)
                        : Math.max(rectF.width() / width, rectF.height() / height);
                float f2 = width * max;
                float f3 = height * max;
                float width2 = rectF.left + ((rectF.width() - f2) / 2.0f);
                float height2 = rectF.top + ((rectF.height() - f3) / 2.0f);
                RectF rectF2 = this.dst;
                rectF2.set(width2, height2, f2 + width2, f3 + height2);
                canvas.drawBitmap(this.bitmap, (Rect) null, rectF2, this.paint);
            }
        }
        canvas.restore();
    }

    @Override // android.graphics.drawable.Drawable
    public void setBounds(int i, int i2, int i3, int i4) {
        this.left = i;
        this.top = i2;
        this.right = i3;
        this.bottom = i4;
        rebuildPath();
    }

    @Override // android.graphics.drawable.Drawable
    public void setBounds(Rect rect) {
        this.left = rect.left;
        this.top = rect.top;
        this.right = rect.right;
        this.bottom = rect.bottom;
        rebuildPath();
    }

    private void rebuildPath() {
        this.path.reset();
        RectF rectF = this.rect;
        rectF.set(this.left, this.top, this.right, this.bottom);
        float f = this.radius;
        this.path.addRoundRect(rectF, f, f, Path.Direction.CW);
        this.pathRadius = f;
    }

    @Override // android.graphics.drawable.Drawable
    public void setAlpha(int i) {
        this.paint.setAlpha(i);
    }

    @Override // android.graphics.drawable.Drawable
    public void setColorFilter(ColorFilter colorFilter) {
        this.paint.setColorFilter(colorFilter);
    }

    @Override // android.graphics.drawable.Drawable
    public int getOpacity() {
        return -3;
    }
}
