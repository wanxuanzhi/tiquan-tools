package com.dsh.perf.root;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

/** 轻量折线图（无第三方库）：60 个采样点、半透明填充、当前值。 */
final class SparkView extends View {
    private static final int MAX = 60;
    private final float[] data = new float[MAX];
    private int count = 0;

    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint notePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final float scaledDensity;
    private final String title;
    private String value = "—";
    private String note = "";
    private boolean available = true;
    private float maxValue = 100f;

    SparkView(Context c, String title, int color) {
        super(c);
        this.title = title == null ? "" : title;
        density = c.getResources().getDisplayMetrics().density;
        scaledDensity = c.getResources().getDisplayMetrics().scaledDensity;

        titlePaint.setColor(Ui.C_TEXT);
        titlePaint.setTextSize(14f * scaledDensity);
        titlePaint.setTypeface(Typeface.DEFAULT_BOLD);
        valuePaint.setColor(Ui.C_TEXT);
        valuePaint.setTextSize(19f * scaledDensity);
        valuePaint.setTypeface(Typeface.DEFAULT_BOLD);
        notePaint.setColor(Ui.C_DIM);
        notePaint.setTextSize(11f * scaledDensity);
        gridPaint.setColor(0xFF2A3440);
        gridPaint.setStrokeWidth(dp(1f));
        linePaint.setColor(color);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(dp(2f));
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        fillPaint.setColor(Color.argb(26, Color.red(color), Color.green(color), Color.blue(color)));
        fillPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(color);
        dotPaint.setStyle(Paint.Style.FILL);
    }

    private float dp(float v) { return v * density; }

    void setValue(String v) { value = v == null ? "" : v; invalidate(); }
    void setNote(String n) { note = n == null ? "" : n; invalidate(); }
    void setAvailable(boolean a) { available = a; invalidate(); }
    void setMax(float m) { if (m > 0) maxValue = m; invalidate(); }

    void reset() {
        count = 0;
        value = "—";
        note = "";
        available = true;
        invalidate();
    }

    void add(float v) {
        if (Float.isNaN(v) || Float.isInfinite(v)) return;
        if (v < 0) v = 0;
        if (v > maxValue) v = maxValue;
        if (count < MAX) {
            data[count++] = v;
        } else {
            System.arraycopy(data, 1, data, 0, MAX - 1);
            data[MAX - 1] = v;
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        canvas.drawText(title, 0, dp(17), titlePaint);
        float vw = valuePaint.measureText(value);
        canvas.drawText(value, Math.max(0, w - vw), dp(17), valuePaint);

        float top = dp(30);
        float bottom = Math.max(top + dp(12), h - dp(20));
        canvas.drawLine(0, top, w, top, gridPaint);
        canvas.drawLine(0, (top + bottom) / 2f, w, (top + bottom) / 2f, gridPaint);
        canvas.drawLine(0, bottom, w, bottom, gridPaint);

        if (!available || count == 0) {
            String hint = available ? "采样中…" : "不可用";
            float hw = notePaint.measureText(hint);
            canvas.drawText(hint, Math.max(0, (w - hw) / 2f), (top + bottom) / 2f + dp(4), notePaint);
            if (note.length() > 0) canvas.drawText(note, 0, h - dp(4), notePaint);
            return;
        }

        float step = w / (MAX - 1);
        float startX = (MAX - count) * step;
        Path line = new Path();
        Path area = new Path();
        area.moveTo(startX, bottom);
        for (int i = 0; i < count; i++) {
            float x = startX + i * step;
            float y = bottom - (data[i] / maxValue) * (bottom - top);
            if (i == 0) line.moveTo(x, y); else line.lineTo(x, y);
            area.lineTo(x, y);
        }
        float endX = startX + (count - 1) * step;
        area.lineTo(endX, bottom);
        area.close();
        canvas.drawPath(area, fillPaint);
        canvas.drawPath(line, linePaint);
        float lastY = bottom - (data[count - 1] / maxValue) * (bottom - top);
        canvas.drawCircle(endX, lastY, dp(2.5f), dotPaint);
        if (note.length() > 0) {
            float nw = notePaint.measureText(note);
            canvas.drawText(note, Math.max(0, w - nw), h - dp(4), notePaint);
        }
    }
}
