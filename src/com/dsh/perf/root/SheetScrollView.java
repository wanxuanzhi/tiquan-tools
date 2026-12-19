package com.dsh.perf.root;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.widget.ScrollView;

/**
 * 抽屉正文用的 ScrollView：高度最多约为屏高的 58%（可调 55%–65%），
 * 内容少时自适应高度，内容多时才滚动，避免抽屉一路顶到状态栏甚至铺满全屏。
 *
 * <p>额外的能力：当列表已经滚到顶部、用户继续向下拖时，把这一手势交给
 * {@link PullListener}，由抽屉负责整体下移/回弹/关闭；正常的向上滚动不受影响。</p>
 */
public final class SheetScrollView extends ScrollView {
    /** 向下拉到顶部时由抽屉接管；distancePx 为从开始接管起手指向下的距离。 */
    public interface PullListener {
        void onPullStart();
        void onPull(float distancePx);
        /** velocityY &gt; 0 表示快速下滑；取消时为 0。 */
        void onPullRelease(float velocityY);
    }

    private static final float DEFAULT_MAX_FRACTION = 0.58f;

    private int maxHeightPx = -1;
    private float maxHeightFraction = DEFAULT_MAX_FRACTION;
    private PullListener pullListener;
    private final int touchSlop;

    private float downRawY;
    private float pullStartRawY;
    private boolean pullCandidate;
    private boolean pulling;
    private VelocityTracker vt;

    public SheetScrollView(Context context) {
        this(context, null);
    }

    public SheetScrollView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SheetScrollView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setFillViewport(false);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setClipToPadding(false);
    }

    /** 直接指定像素上限；&lt;=0 表示恢复按比例计算。 */
    public void setMaxHeightPx(int px) {
        maxHeightPx = px;
        requestLayout();
    }

    /** 按屏高比例限制（内部夹到 55%–65%）；默认 58%。 */
    public void setMaxHeightFraction(float fraction) {
        maxHeightFraction = Math.max(0.55f, Math.min(0.65f, fraction));
        maxHeightPx = -1;
        requestLayout();
    }

    public int getMaxHeightPx() {
        return maxHeightPx > 0 ? maxHeightPx : (int) (getResources().getDisplayMetrics().heightPixels * maxHeightFraction);
    }

    public void setPullListener(PullListener l) {
        pullListener = l;
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int max = getMaxHeightPx();
        int mode = MeasureSpec.getMode(heightMeasureSpec);
        int size = MeasureSpec.getSize(heightMeasureSpec);
        int target;
        int newMode;
        if (mode == MeasureSpec.UNSPECIFIED) {
            target = max;
            newMode = MeasureSpec.AT_MOST;
        } else if (mode == MeasureSpec.EXACTLY) {
            target = Math.min(size, max);
            newMode = size <= max ? MeasureSpec.EXACTLY : MeasureSpec.AT_MOST;
        } else {
            target = Math.min(size, max);
            newMode = MeasureSpec.AT_MOST;
        }
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(Math.max(0, target), newMode));
    }

    private void recycleTracker() {
        if (vt != null) {
            try { vt.recycle(); } catch (Throwable ignored) {}
            vt = null;
        }
    }

    private void track(MotionEvent ev) {
        if (vt == null) vt = VelocityTracker.obtain();
        vt.addMovement(ev);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (pullListener == null) return super.onInterceptTouchEvent(ev);
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downRawY = ev.getRawY();
            pullCandidate = getScrollY() == 0;
            pulling = false;
            recycleTracker();
            track(ev);
        } else if (action == MotionEvent.ACTION_MOVE) {
            track(ev);
            if (pullCandidate && !pulling && getScrollY() == 0
                    && ev.getRawY() - downRawY > touchSlop) {
                pulling = true;
                pullStartRawY = ev.getRawY();
                PullListener l = pullListener;
                if (l != null) l.onPullStart();
                return true;
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (!pulling) recycleTracker();
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        if (pullListener == null) return super.onTouchEvent(ev);
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downRawY = ev.getRawY();
            pullCandidate = getScrollY() == 0;
            pulling = false;
            if (vt == null) {
                downRawY = ev.getRawY();
                recycleTracker();
                track(ev);
            } else {
                track(ev);
            }
        } else if (vt != null) {
            track(ev);
        }

        if (!pulling && pullCandidate && action == MotionEvent.ACTION_MOVE && getScrollY() == 0) {
            if (ev.getRawY() - downRawY > touchSlop) {
                pulling = true;
                pullStartRawY = ev.getRawY();
                PullListener l = pullListener;
                if (l != null) l.onPullStart();
                // 把当前这次滑动从 ScrollView 自己的状态里干净地取消掉。
                MotionEvent cancel = MotionEvent.obtain(ev);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                try { super.onTouchEvent(cancel); } catch (Throwable ignored) {}
                cancel.recycle();
            }
        }

        if (pulling) {
            PullListener l = pullListener;
            if (action == MotionEvent.ACTION_MOVE) {
                float dist = ev.getRawY() - pullStartRawY;
                if (dist < 0f) dist = 0f;
                if (l != null) l.onPull(dist);
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                pulling = false;
                pullCandidate = false;
                float velocity = 0f;
                if (action == MotionEvent.ACTION_UP && vt != null) {
                    try {
                        vt.computeCurrentVelocity(1000);
                        velocity = vt.getYVelocity();
                    } catch (Throwable ignored) {}
                }
                recycleTracker();
                if (l != null) l.onPullRelease(velocity);
                return true;
            }
            return true;
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            recycleTracker();
        }
        return super.onTouchEvent(ev);
    }

    @Override protected void onDetachedFromWindow() {
        recycleTracker();
        pulling = false;
        super.onDetachedFromWindow();
    }
}
