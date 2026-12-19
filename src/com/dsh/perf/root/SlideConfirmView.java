package com.dsh.perf.root;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/**
 * 需要长距离拖动的危险操作确认控件。没有“点一下即可”的路径：
 * 触摸按下后必须向右移动至少约 92% 的轨道才触发；否则松手会回到起点。
 *
 * <p>它只负责交互，不执行任何系统操作；调用方在 onConfirmed 里才真正执行。
 * 对话仍提供“取消”；本控件不替代文字说明和二次判断。</p>
 */
final class SlideConfirmView extends View {
    interface Listener {
        void onConfirmed();
    }

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final float scaledDensity;
    private final String label;
    private float progress = 0f;
    private float startX = 0f;
    private boolean dragging = false;
    private Listener listener;

    SlideConfirmView(Context c, String label) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        scaledDensity = c.getResources().getDisplayMetrics().scaledDensity;
        this.label = label == null || label.length() == 0 ? "向右滑动确认" : label;
        track.setColor(0xFF1A0B0B);
        trackStroke.setColor(Ui.C_DANGER);
        trackStroke.setStyle(Paint.Style.STROKE);
        trackStroke.setStrokeWidth(dp(2f));
        fill.setColor(0x553A0B0B);
        thumb.setColor(Ui.C_DANGER);
        labelPaint.setColor(Ui.C_TEXT);
        labelPaint.setTextSize(13f * scaledDensity);
        labelPaint.setTypeface(Typeface.DEFAULT_BOLD);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        setClickable(true);
        setFocusable(true);
        setContentDescription("危险操作：" + this.label + "。需要向右滑动到底，或点取消。");
        setMinimumHeight((int) dp(66f));
    }

    void setListener(Listener l) {
        listener = l;
    }

    private float dp(float v) {
        return v * density;
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        if (w <= 0) w = (int) dp(300f);
        int h = (int) dp(66f);
        setMeasuredDimension(w, resolveSize(h, heightMeasureSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float pad = dp(5f);
        float radius = (h - 2f * pad) / 2f;
        float trackLeft = pad;
        float trackRight = w - pad;
        float thumbRadius = Math.max(dp(12f), radius - dp(4f));
        float range = Math.max(1f, trackRight - trackLeft - 2f * thumbRadius);
        float cx = trackLeft + thumbRadius + progress * range;
        canvas.drawRoundRect(trackLeft, pad, trackRight, h - pad, radius, radius, track);
        canvas.drawRoundRect(trackLeft, pad, trackRight, h - pad, radius, radius, trackStroke);
        if (progress > 0.01f) {
            canvas.drawRoundRect(trackLeft, pad, cx, h - pad, radius, radius, fill);
        }
        canvas.drawCircle(cx, h / 2f, thumbRadius, thumb);
        String text = progress <= 0.01f ? label
                : (progress >= 0.80f ? "松开确认" : "继续向右滑动…");
        Paint.FontMetrics fm = labelPaint.getFontMetrics();
        float baseline = h / 2f - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(text, trackLeft + (trackRight - trackLeft) / 2f, baseline, labelPaint);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startX = event.getX();
                progress = 0f;
                dragging = true;
                invalidate();
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) return true;
                float w = getWidth();
                float pad = dp(5f);
                float h = getHeight();
                float thumbRadius = Math.max(dp(12f), Math.max(0f, (h - 2f * pad) / 2f - dp(4f)));
                float range = Math.max(1f, w - 2f * pad - 2f * thumbRadius);
                progress = SlidePolicy.progress(event.getX() - startX, range);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                dragging = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (SlidePolicy.confirmed(progress)) {
                    progress = 1f;
                    invalidate();
                    Listener l = listener;
                    if (l != null) l.onConfirmed();
                } else {
                    progress = 0f;
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                progress = 0f;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                invalidate();
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }
}
