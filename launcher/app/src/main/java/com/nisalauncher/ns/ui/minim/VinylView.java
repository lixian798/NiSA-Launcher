package com.nisalauncher.ns.ui.minim;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * v1.0.57：极简音乐卡封面占位——黑胶唱片。
 * 车机蓝牙/收音等音源不提供专辑封面时显示；播放中缓慢旋转，暂停即停。
 * 用 View.postOnAnimation 自驱动，不依赖 API19+ 的 ObjectAnimator.pause。
 */
public class VinylView extends View {

    private final Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int labelColor;
    private float angle;
    private boolean playing;
    private boolean attached;
    private boolean visible = true;
    private long lastNs;

    private final Runnable tick = new Runnable() {
        public void run() {
            if (!playing || !attached || !visible) return;
            long now = System.nanoTime();
            if (lastNs != 0L) {
                float dt = (now - lastNs) / 1e9f;
                // 约 6 秒一圈，慢速转盘质感
                angle = (angle + dt * 60f) % 360f;
                setRotation(angle);
            }
            lastNs = now;
            postOnAnimation(this);
        }
    };

    public VinylView(Context c) {
        super(c);
        labelColor = MinimSkin.acc();
    }

    public void setPlaying(boolean p) {
        if (playing == p) return;
        playing = p;
        lastNs = 0L;
        removeCallbacks(tick);
        if (p && attached && visible) postOnAnimation(tick);
    }

    public void resetAngle() {
        angle = 0f;
        setRotation(0f);
    }

    private void restart() {
        removeCallbacks(tick);
        lastNs = 0L;
        if (playing && attached && visible) postOnAnimation(tick);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        restart();
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        visible = visibility == VISIBLE;
        if (visible) restart();
        else removeCallbacks(tick);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float r = Math.min(cx, cy);
        if (r <= 0f) return;

        // 唱片外圈
        pt.setStyle(Paint.Style.FILL);
        pt.setColor(0xFF141518);
        canvas.drawCircle(cx, cy, r, pt);
        pt.setColor(0xFF23252A);
        canvas.drawCircle(cx, cy, r * 0.975f, pt);
        pt.setColor(0xFF0B0C0E);
        canvas.drawCircle(cx, cy, r * 0.94f, pt);

        // 唱纹
        pt.setStyle(Paint.Style.STROKE);
        pt.setStrokeCap(Paint.Cap.ROUND);
        pt.setStrokeWidth(Math.max(1f, r * 0.018f));
        for (int i = 0; i < 7; i++) {
            float rr = r * (0.88f - i * 0.062f);
            pt.setColor((i & 1) == 0 ? 0x38444850 : 0x2AAAACB2);
            canvas.drawCircle(cx, cy, rr, pt);
        }

        // 反光弧（随唱片一起转动，转起来能看出来）
        pt.setStrokeWidth(r * 0.055f);
        pt.setColor(0x38FFFFFF);
        RectF oval = new RectF(cx - r * 0.84f, cy - r * 0.84f,
                cx + r * 0.84f, cy + r * 0.84f);
        canvas.drawArc(oval, -72f, 46f, false, pt);
        pt.setColor(0x18FFFFFF);
        canvas.drawArc(oval, 108f, 40f, false, pt);

        // 中心盘面（用主题强调色）
        pt.setStyle(Paint.Style.FILL);
        pt.setColor(0x66FFFFFF);
        canvas.drawCircle(cx, cy, r * 0.315f, pt);
        pt.setColor(labelColor);
        canvas.drawCircle(cx, cy, r * 0.29f, pt);
        // 盘面装饰短线，强化旋转感
        pt.setStyle(Paint.Style.STROKE);
        pt.setStrokeWidth(r * 0.045f);
        pt.setColor(0x55000000);
        canvas.drawLine(cx, cy - r * 0.11f, cx, cy - r * 0.24f, pt);
        pt.setColor(0x66FFFFFF);
        canvas.drawLine(cx - r * 0.11f, cy + r * 0.05f, cx + r * 0.11f, cy + r * 0.05f, pt);

        // 中心轴孔
        pt.setStyle(Paint.Style.FILL);
        pt.setColor(0xFFE9E9EC);
        canvas.drawCircle(cx, cy, r * 0.075f, pt);
        pt.setColor(0xFF101114);
        canvas.drawCircle(cx, cy, r * 0.032f, pt);
    }
}
