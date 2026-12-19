package com.dsh.perf.root;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

/**
 * 圆环进度 + 中心大数字/标签。用于电池、CPU、内存等“一个关键百分比”的展示。
 *
 * <p>细线圆环、暗色底环、主色进度；所有 Paint/ RectF 在构造时创建，onDraw 不分配对象，
 * 文本字符串只在 setPercent / setLabel / setSuffix 时生成。默认总是正方形并自适应大小。</p>
 */
public final class RingGaugeView extends View {
    private static final float STROKE_DP = 4.5f;
    private static final float RING_PADDING_DP = 4f;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint suffixPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF ringRect = new RectF();

    private final float density;
    private int percent = 0;
    private String valueText = "0";
    private String suffixText = "";
    private String labelText = "";
    private int accentColor;

    public RingGaugeView(Context context) {
        this(context, null);
    }

    public RingGaugeView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public RingGaugeView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = context.getResources().getDisplayMetrics().density;
        accentColor = Ui.C_ACCENT;

        float stroke = dp(STROKE_DP);
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(stroke);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setColor(0xFF1B2230);

        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(stroke);
        ringPaint.setStrokeCap(Paint.Cap.ROUND);
        ringPaint.setColor(accentColor);

        valuePaint.setColor(Ui.C_TEXT);
        valuePaint.setTypeface(Typeface.DEFAULT_BOLD);
        valuePaint.setTextAlign(Paint.Align.LEFT);
        valuePaint.setTextSize(sp(34f));

        suffixPaint.setColor(Ui.C_DIM);
        suffixPaint.setTypeface(Typeface.DEFAULT_BOLD);
        suffixPaint.setTextAlign(Paint.Align.LEFT);
        suffixPaint.setTextSize(sp(14f));

        labelPaint.setColor(Ui.C_DIM);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setTextSize(sp(11.5f));

        setBackgroundColor(0x00000000);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        updateContentDescription();
    }

    private float dp(float v) {
        return v * density;
    }

    private static float sp(Context c, float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, c.getResources().getDisplayMetrics());
    }

    private float sp(float v) {
        return v * getResources().getDisplayMetrics().scaledDensity;
    }

    /** 0–100，超出会被夹紧。 */
    public void setPercent(int percent) {
        int p = Math.max(0, Math.min(100, percent));
        if (this.percent == p) return;
        this.percent = p;
        valueText = String.valueOf(p);
        updateContentDescription();
        invalidate();
    }

    public int getPercent() {
        return percent;
    }

    public void setLabel(CharSequence label) {
        String s = label == null ? "" : label.toString();
        if (s.equals(labelText)) return;
        labelText = s;
        updateContentDescription();
        invalidate();
    }

    public void setSuffix(CharSequence suffix) {
        String s = suffix == null ? "" : suffix.toString();
        if (s.equals(suffixText)) return;
        suffixText = s;
        invalidate();
    }

    /** 进度环颜色，默认 Ui.C_ACCENT；传 0 恢复默认。 */
    public void setAccentColor(int color) {
        int c = color == 0 ? Ui.C_ACCENT : color;
        if (accentColor == c) return;
        accentColor = c;
        ringPaint.setColor(c);
        invalidate();
    }

    private void updateContentDescription() {
        setContentDescription(labelText.length() == 0
                ? valueText + suffixText
                : labelText + " " + valueText + suffixText);
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int def = (int) dp(160f);
        // 圆环本身总是取 min(w,h) 画成正方形；View 尺寸尊重父布局给的规格，
        // 这样在 wrap_content 下默认 160dp，在 MATCH_PARENT/固定高度下也能居中显示。
        int w = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                ? def : MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED
                ? def : MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f;
        float cy = h / 2f;
        float stroke = dp(STROKE_DP);
        float inset = stroke / 2f + dp(RING_PADDING_DP);
        float radius = Math.min(w, h) / 2f - inset;
        if (radius <= 0f) return;

        ringRect.set(cx - radius, cy - radius, cx + radius, cy + radius);
        canvas.drawArc(ringRect, 0f, 360f, false, trackPaint);
        if (percent > 0) {
            // 从 12 点方向顺时针，进度为 0 时不画避免圆头点。
            float sweep = 360f * (percent / 100f);
            if (sweep >= 359.5f) sweep = 359.5f;
            canvas.drawArc(ringRect, -90f, sweep, false, ringPaint);
        }

        // 中心数字 + 后缀：两个自绘文本水平合在一起居中。
        float valueSize = valuePaint.getTextSize();
        float suffixSize = suffixPaint.getTextSize();
        float valueW = valuePaint.measureText(valueText);
        float suffixW = suffixText.length() == 0 ? 0f : suffixPaint.measureText(suffixText);
        float gap = suffixW > 0f ? dp(2f) : 0f;
        float totalW = valueW + gap + suffixW;
        float left = cx - totalW / 2f;

        float labelH = labelText.length() == 0 ? 0f : labelPaint.getTextSize() + dp(2f);
        // 数字基线：让“数字+后缀”的视觉块在圆心略上方，下面留给 label。
        float valueBaseline = cy + valueSize * 0.34f - labelH / 2f;
        canvas.drawText(valueText, left, valueBaseline, valuePaint);
        if (suffixW > 0f) {
            // 后缀紧贴数字右侧，基线略抬，视觉上像上标。
            float suffixBaseline = valueBaseline - valueSize * 0.30f;
            canvas.drawText(suffixText, left + valueW + gap, suffixBaseline, suffixPaint);
        }
        if (labelText.length() > 0) {
            float labelBaseline = valueBaseline + valueSize * 0.26f + dp(2f) + labelPaint.getTextSize();
            canvas.drawText(labelText, cx, labelBaseline, labelPaint);
        }
    }
}
