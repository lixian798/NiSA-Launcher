package com.nisalauncher.ns.ui.mirror;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * Draws the last received frame scaled to the screen (letterbox or crop) and turns touches into
 * normalised coordinates for the phone side. No WebView, so no address bar to fight with.
 */
public class MirrorView extends View {

    public interface Listener {
        void onTap(float nx, float ny);

        void onSwipe(float x1, float y1, float x2, float y2, int ms);

        /** Finger tapped the very top strip: caller shows its control bar. */
        void onHotArea();

        /** Quick tap on the picture/blank area: caller brings the control bar back. */
        void onBlankTap();
    }

    private final Object lock = new Object();
    private Bitmap frame;

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF dst = new RectF();
    private final RectF drawn = new RectF();
    /** 硬件解码直显时，由外层 MirrorStageView 告知实际画面矩形，用于触摸坐标换算。 */
    private RectF touchRect;

    public void setTouchRect(RectF r) {
        touchRect = r == null ? null : new RectF(r);
    }

    /** 0=完整(contain, 不裁留黑边) 1=裁剪(cover, 裁边铺满) 2=拉伸(stretch, 不裁拉满, 会变形) */
    private int fitMode;
    /** 圆角半径（px），>0 时按圆角裁剪画面，与桌面卡片保持一致 */
    private float corner;
    private final Path clipPath = new Path();
    private final RectF clipRect = new RectF();
    private float clipW = -1f, clipH = -1f, clipCorner = -1f;
    private Listener listener;
    private final float hotHeight;

    private float downX, downY;
    private long downAt;
    private boolean moved, tracking, inHot;

    public MirrorView(Context c, AttributeSet a) {
        super(c, a);
        paint.setFilterBitmap(true);
        paint.setAntiAlias(false);
        hotHeight = 64f * getResources().getDisplayMetrics().density;
        // 背景透明：圆角外的区域露出卡片自己的背景，四角才是圆的
        setBackgroundColor(Color.TRANSPARENT);
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void setFitMode(int m) {
        fitMode = m;
        invalidate();
    }

    public void setCornerRadius(float px) {
        corner = px;
        invalidate();
    }

    public int getFitMode() {
        return fitMode;
    }

    public void setFrame(Bitmap b) {
        synchronized (lock) {
            frame = b;
        }
        invalidate();
    }

    public void clearFrame() {
        synchronized (lock) {
            frame = null;
        }
        invalidate();
    }

    public boolean hasFrame() {
        synchronized (lock) {
            return frame != null && !frame.isRecycled();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float cw = getWidth();
        float ch = getHeight();
        // 圆角裁剪：和桌面其它卡片一致的圆角，画面不能是方的
        boolean rounded = corner > 0f;
        if (rounded) {
            /* v1.0.42：圆角 Path 只在尺寸/圆角变化时重建，视频帧绘制不再每帧 new RectF。 */
            if (cw != clipW || ch != clipH || corner != clipCorner) {
                clipW = cw;
                clipH = ch;
                clipCorner = corner;
                clipRect.set(0, 0, cw, ch);
                clipPath.reset();
                clipPath.addRoundRect(clipRect, corner, corner, Path.Direction.CW);
            }
            canvas.save();
            canvas.clipPath(clipPath);
        }
        Bitmap b;
        synchronized (lock) {
            b = frame;
        }
        if (b == null || b.isRecycled()) {
            // 没画面时不铺黑底：透明露出卡片自己的背景，和音乐卡统一
            if (touchRect == null) {
                drawn.setEmpty();
            }
            if (rounded) {
                canvas.restore();
            }
            return;
        }
        // 有画面时才铺黑底（完整显示时给上下/左右黑边用），画面本身会盖满整张卡
        canvas.drawColor(Color.BLACK);
        int fw = b.getWidth();
        int fh = b.getHeight();
        if (fw <= 0 || fh <= 0) {
            if (rounded) {
                canvas.restore();
            }
            return;
        }
        if (fitMode == 2) {
            // 拉伸铺满：x/y 方向各自缩放到满屏，不裁剪，但比例会被拉变形
            dst.set(0, 0, cw, ch);
        } else {
            float s = fitMode == 1 ? Math.max(cw / fw, ch / fh) : Math.min(cw / fw, ch / fh);
            float w = fw * s;
            float h = fh * s;
            dst.set((cw - w) / 2f, (ch - h) / 2f, (cw + w) / 2f, (ch + h) / 2f);
        }
        canvas.drawBitmap(b, null, dst, paint);
        if (rounded) {
            canvas.restore();
        }
        drawn.set(dst);
        if (fitMode == 1) {
            drawn.intersect(0, 0, cw, ch);
        }
    }

    /** Absolute view point -> normalised phone coordinates, or null when outside the picture. */
    private float[] normalise(float x, float y) {
        RectF r = touchRect != null ? touchRect : drawn;
        if (r.isEmpty() || r.width() <= 0 || r.height() <= 0) {
            return null;
        }
        float nx = (x - r.left) / r.width();
        float ny = (y - r.top) / r.height();
        if (nx < -0.02f || nx > 1.02f || ny < -0.02f || ny > 1.02f) {
            return null;
        }
        if (nx < 0f) {
            nx = 0f;
        }
        if (nx > 1f) {
            nx = 1f;
        }
        if (ny < 0f) {
            ny = 0f;
        }
        if (ny > 1f) {
            ny = 1f;
        }
        return new float[]{nx, ny};
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX();
        float y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = y;
                downAt = System.currentTimeMillis();
                moved = false;
                inHot = y <= hotHeight;
                tracking = true;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!tracking) {
                    return true;
                }
                if (Math.abs(x - downX) > 14f || Math.abs(y - downY) > 14f) {
                    moved = true;
                }
                return true;
            case MotionEvent.ACTION_UP:
                tracking = false;
                if (inHot && !moved) {
                    if (listener != null) {
                        listener.onHotArea();
                    }
                    return true;
                }
                if (inHot) {
                    return true;
                }
                if (moved) {
                    float[] a = normalise(downX, downY);
                    float[] b = normalise(x, y);
                    if (a != null && b != null && listener != null) {
                        int ms = (int) (System.currentTimeMillis() - downAt);
                        if (ms < 120) {
                            ms = 120;
                        }
                        if (ms > 900) {
                            ms = 900;
                        }
                        listener.onSwipe(a[0], a[1], b[0], b[1], ms);
                    }
                } else {
                    float[] p = normalise(x, y);
                    if (p != null && listener != null) {
                        listener.onTap(p[0], p[1]);
                    }
                    // 点按画面/空白区也把功能区唤出来（不影响滑动回控）
                    if (listener != null) {
                        listener.onBlankTap();
                    }
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                tracking = false;
                return true;
            default:
                return true;
        }
    }
}
