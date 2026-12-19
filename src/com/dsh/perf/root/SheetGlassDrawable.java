package com.dsh.perf.root;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * 底部抽屉的毛玻璃背景：只有顶部两个角是 28dp 圆角，底部与屏幕/导航栏贴合；
 * 半透明深色垂直渐变 + 顶部细高光描边 + 斜向柔光。Shader 只在尺寸变化时重建，
 * onDraw 不分配对象。
 *
 * <p>与 {@link GlassDrawable} 的差别：支持“只圆上边”和略深的底色，用于大面积的抽屉面板。</p>
 */
final class SheetGlassDrawable extends Drawable {
    private final float topRadius;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF borderRect = new RectF();
    private final Path fillPath = new Path();
    private final Path borderPath = new Path();
    private final float[] radii = new float[8];
    private Shader fillShader, borderShader, sheenShader;
    private int lastW = -1, lastH = -1;

    SheetGlassDrawable(Context c, float radiusDp) {
        topRadius = Ui.dp(c, radiusDp);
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
            // 上左、上右圆角；下左、下右为 0。
            radii[0] = topRadius; radii[1] = topRadius;
            radii[2] = topRadius; radii[3] = topRadius;
            radii[4] = 0f; radii[5] = 0f;
            radii[6] = 0f; radii[7] = 0f;
            fillShader = new LinearGradient(0, 0, 0, h,
                    new int[]{0xF01A2333, 0xF50E141E, 0xFA080C13},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            borderShader = new LinearGradient(0, 0, 0, h,
                    new int[]{0x55FFFFFF, 0x1FFFFFFF, 0x0AFFFFFF},
                    new float[]{0f, 0.4f, 1f}, Shader.TileMode.CLAMP);
            sheenShader = new LinearGradient(0, 0, w, h,
                    new int[]{0x16FFFFFF, 0x05FFFFFF, 0x00000000},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
        }
        float inset = border.getStrokeWidth() / 2f;
        borderRect.set(rect);
        borderRect.inset(inset, inset);
        fillPath.reset();
        fillPath.addRoundRect(rect, radii, Path.Direction.CW);
        borderPath.reset();
        borderPath.addRoundRect(borderRect, radii, Path.Direction.CW);
        fill.setShader(fillShader);
        border.setShader(borderShader);
        sheen.setShader(sheenShader);
    }

    @Override public void draw(Canvas canvas) {
        if (rect.width() <= 0 || rect.height() <= 0) return;
        canvas.drawPath(fillPath, fill);
        canvas.drawPath(fillPath, sheen);
        // borderPath 已向内收半个描边宽度，避免顶部高光被窗口边界裁掉。
        canvas.drawPath(borderPath, border);
    }

    @Override public void setAlpha(int alpha) {
        fill.setAlpha(alpha);
        sheen.setAlpha(alpha);
        border.setAlpha(alpha);
    }

    @Override public void setColorFilter(ColorFilter colorFilter) {
        fill.setColorFilter(colorFilter);
        sheen.setColorFilter(colorFilter);
        border.setColorFilter(colorFilter);
    }

    @Override public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
