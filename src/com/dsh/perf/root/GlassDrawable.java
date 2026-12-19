package com.dsh.perf.root;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * 原生“液态玻璃”质感：半透明垂直渐变 + 顶部亮边的细描边 + 斜向柔光。
 * Android 无法对普通卡片直接做 20-30dp 的真实背景模糊，这里用预先模糊的
 * Ambient 背景 + 高透明玻璃叠层近似；所有 Shader 在 bounds 变化时创建，onDraw 不分配对象。
 */
final class GlassDrawable extends Drawable {
    static final int STYLE_CARD = 0;
    static final int STYLE_PRIMARY = 1;
    static final int STYLE_DANGER = 2;
    static final int STYLE_CHIP = 3;
    static final int STYLE_OK = 4;

    private final float radius;
    private final int style;
    private final float alphaScale;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private Shader fillShader, borderShader, sheenShader;
    private int lastW = -1, lastH = -1;

    GlassDrawable(Context c, float radiusDp, int style, float alphaScale) {
        this.radius = Ui.dp(c, radiusDp);
        this.style = style;
        this.alphaScale = Math.max(0f, Math.min(1f, alphaScale));
        fill.setStyle(Paint.Style.FILL);
        sheen.setStyle(Paint.Style.FILL);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(Math.max(1f, Ui.dp(c, 1)));
    }

    @Override protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        int w = bounds.width(), h = bounds.height();
        if (w <= 0 || h <= 0) return;
        rect.set(bounds);
        if (w != lastW || h != lastH) {
            lastW = w;
            lastH = h;
            int top, bottom, bTop, bBottom;
            if (style == STYLE_PRIMARY) {
                top = 0xF25B8CFF; bottom = 0xE038BDF8;
                bTop = 0x99FFFFFF; bBottom = 0x2200D4FF;
            } else if (style == STYLE_DANGER) {
                top = 0xD24A1F2A; bottom = 0xB31A1016;
                bTop = 0x40FFFFFF; bBottom = 0x14FFB4B4;
            } else if (style == STYLE_CHIP) {
                top = 0x99202A3A; bottom = 0x66101620;
                bTop = 0x33FFFFFF; bBottom = 0x0DFFFFFF;
            } else if (style == STYLE_OK) {
                top = 0xCC102A22; bottom = 0xB3071511;
                bTop = 0x66A7F3D0; bBottom = 0x2234D399;
            } else {
                top = 0xCC1B2433; bottom = 0xB30C1119;
                bTop = 0x44FFFFFF; bBottom = 0x0DFFFFFF;
            }
            top = scaleAlpha(top, alphaScale);
            bottom = scaleAlpha(bottom, alphaScale);
            bTop = scaleAlpha(bTop, alphaScale);
            bBottom = scaleAlpha(bBottom, alphaScale);
            fillShader = new LinearGradient(0, 0, 0, h, new int[]{top, bottom}, null, Shader.TileMode.CLAMP);
            borderShader = new LinearGradient(0, 0, 0, h, new int[]{bTop, bBottom}, null, Shader.TileMode.CLAMP);
            sheenShader = new LinearGradient(0, 0, w, h,
                    new int[]{0x18FFFFFF, 0x05FFFFFF, 0x00000000}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
        }
        fill.setShader(fillShader);
        border.setShader(borderShader);
        sheen.setShader(sheenShader);
    }

    @Override public void draw(Canvas canvas) {
        if (rect.width() <= 0 || rect.height() <= 0) return;
        float r = Math.min(radius, Math.min(rect.width(), rect.height()) / 2f);
        canvas.drawRoundRect(rect, r, r, fill);
        canvas.drawRoundRect(rect, r, r, sheen);
        canvas.drawRoundRect(rect, r, r, border);
    }

    @Override public void getOutline(Outline outline) {
        float r = Math.min(radius, Math.min(rect.width(), rect.height()) / 2f);
        outline.setRoundRect((int) rect.left, (int) rect.top, (int) rect.right, (int) rect.bottom, (int) r);
    }

    @Override public void setAlpha(int alpha) {
        // 视图级 alpha 已覆盖按压/禁用态；这里保持背景自身透明度由构造参数控制。
    }

    @Override public void setColorFilter(ColorFilter colorFilter) {}

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

    private static int scaleAlpha(int color, float scale) {
        int a = (color >>> 24) & 0xff;
        int na = Math.max(0, Math.min(255, (int) (a * scale + 0.5f)));
        return (color & 0x00FFFFFF) | (na << 24);
    }
}
