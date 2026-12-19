package com.dsh.perf.root;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;

/**
 * 深空黑 + 三团缓慢漂移的蓝/青/紫弥散光晕。为避免低端机每帧计算大面积 RadialGradient，
 * 光晕在启动时预渲染为低分辨率透明位图（每张 256×256），之后只做位图平移/缩放；
 * 刷新约 15fps，仅在附着且窗口可见时运行，onDraw 不分配对象。
 */
final class LiquidBackgroundView extends View {
    private static final long TICK_MS = 83L; // ~12fps，缓慢光晕足够平滑且更省电
    private static final int BASE = 0xFF06070A;
    private static final int BLOB_SIZE = 256;
    private final Paint basePaint = new Paint();
    private final Paint blobPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final boolean animate;
    private static Bitmap blueBmp, cyanBmp, purpleBmp;
    private boolean running;
    private float w, h, blueR, cyanR, purpleR;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            if (!isShown() || getWindowVisibility() != VISIBLE) { running = false; return; }
            boolean animate = Ui.animationsAllowed();
            if (animate) invalidate();
            handler.postDelayed(this, animate ? TICK_MS : 250L);
        }
    };

    LiquidBackgroundView(Context c) {
        this(c, true);
    }

    LiquidBackgroundView(Context c, boolean animate) {
        super(c);
        this.animate = animate;
        basePaint.setColor(BASE);
        setBackgroundColor(BASE);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ensureBlobs();
    }

    private static synchronized void ensureBlobs() {
        if (blueBmp != null && cyanBmp != null && purpleBmp != null) return;
        blueBmp = makeBlob(Color.argb(104, 43, 78, 190), Color.argb(44, 35, 60, 150));
        cyanBmp = makeBlob(Color.argb(88, 34, 211, 238), Color.argb(34, 26, 126, 160));
        purpleBmp = makeBlob(Color.argb(92, 103, 58, 190), Color.argb(36, 64, 34, 130));
    }

    private static Bitmap makeBlob(int center, int mid) {
        Bitmap bmp = Bitmap.createBitmap(BLOB_SIZE, BLOB_SIZE, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        p.setShader(new RadialGradient(BLOB_SIZE / 2f, BLOB_SIZE / 2f, BLOB_SIZE / 2f,
                new int[]{center, mid, Color.argb(0, 0, 0, 0)},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        cv.drawCircle(BLOB_SIZE / 2f, BLOB_SIZE / 2f, BLOB_SIZE / 2f, p);
        return bmp;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startIfVisible();
    }

    @Override protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) startIfVisible(); else stop();
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) startIfVisible(); else stop();
    }

    private void startIfVisible() {
        if (!animate || running || !isShown() || getWindowVisibility() != VISIBLE) return;
        running = true;
        handler.postDelayed(tick, TICK_MS);
    }

    private void stop() {
        running = false;
        handler.removeCallbacks(tick);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        this.w = Math.max(1, w);
        this.h = Math.max(1, h);
        blueR = this.w * 0.78f;
        cyanR = this.w * 0.62f;
        purpleR = this.w * 0.82f;
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawRect(0, 0, getWidth(), getHeight(), basePaint);
        if (w <= 0 || h <= 0) return;
        float t = SystemClock.uptimeMillis() / 1000f;
        drawBlob(canvas, blueBmp, blueR,
                w * (0.16f + 0.07f * (float) Math.sin(t * 0.055f)),
                h * (0.10f + 0.05f * (float) Math.cos(t * 0.047f)));
        drawBlob(canvas, cyanBmp, cyanR,
                w * (0.92f + 0.06f * (float) Math.cos(t * 0.043f)),
                h * (0.34f + 0.07f * (float) Math.sin(t * 0.052f)));
        drawBlob(canvas, purpleBmp, purpleR,
                w * (0.22f + 0.08f * (float) Math.cos(t * 0.039f)),
                h * (0.92f + 0.05f * (float) Math.sin(t * 0.046f)));
    }

    private void drawBlob(Canvas canvas, Bitmap bmp, float radius, float cx, float cy) {
        float scale = (radius * 2f) / BLOB_SIZE;
        canvas.save();
        canvas.translate(cx - radius, cy - radius);
        canvas.scale(scale, scale);
        canvas.drawBitmap(bmp, 0, 0, blobPaint);
        canvas.restore();
    }
}
