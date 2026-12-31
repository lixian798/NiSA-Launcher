package com.nisalauncher.ns.ui.mirror;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;

/**
 * 投屏画面容器：
 *   - 主路径：TextureView 直接接收 MediaCodec 硬解输出（GPU 直显，零拷贝、不经过 Bitmap）。
 *   - 兜底：老车机 / 硬解不可用时，继续用 MirrorView 自绘 MJPEG 位图。
 * 两种路径共用同一套触摸回控、完整/裁剪/拉伸三种适配和圆角遮罩。
 */
public class MirrorStageView extends FrameLayout implements TextureView.SurfaceTextureListener {

    private final MirrorView legacy;
    private final TextureView texture;
    private final MaskView mask;

    private int fitMode;
    private float corner;
    private int videoW;
    private int videoH;
    private boolean hwShowing;
    private boolean surfaceReady = true;

    private final Object surfaceLock = new Object();
    private SurfaceTexture surfaceTexture;

    private final RectF tmpRect = new RectF();
    private final Path stageClip = new Path();

    public MirrorStageView(Context c) {
        super(c);
        setWillNotDraw(false);
        setClipChildren(true);

        legacy = new MirrorView(c, null);
        addView(legacy, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        texture = new TextureView(c);
        texture.setAlpha(0f);
        texture.setSurfaceTextureListener(this);
        addView(texture, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        mask = new MaskView(c);
        mask.setVisibility(INVISIBLE);
        addView(mask, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    public void setListener(MirrorView.Listener l) {
        legacy.setListener(l);
    }

    public void setFitMode(int m) {
        fitMode = m;
        legacy.setFitMode(m);
        requestLayout();
        invalidate();
    }

    public int getFitMode() {
        return fitMode;
    }

    public void setCornerRadius(float px) {
        corner = px;
        legacy.setCornerRadius(px);
        mask.setRadius(px);
        invalidate();
    }

    public void setMaskDrawable(Drawable d) {
        mask.setBg(d);
    }

    /** MJPEG 兜底帧。收到它就说明当前走的是老协议。 */
    public void setFrame(Bitmap b) {
        if (hwShowing) {
            hwShowing = false;
            texture.setAlpha(0f);
            mask.setVisibility(INVISIBLE);
            legacy.setTouchRect(null);
        }
        legacy.setFrame(b);
    }

    public void clearFrame() {
        hwShowing = false;
        texture.setAlpha(0f);
        mask.setVisibility(INVISIBLE);
        legacy.setTouchRect(null);
        legacy.clearFrame();
    }

    public boolean hasFrame() {
        return hwShowing || legacy.hasFrame();
    }

    /** 硬解器报告视频尺寸，用来按适配模式摆放 TextureView。 */
    public void setVideoSize(int w, int h) {
        if (w <= 0 || h <= 0) {
            return;
        }
        videoW = w;
        videoH = h;
        if (surfaceTexture != null) {
            try {
                surfaceTexture.setDefaultBufferSize(w, h);
            } catch (Exception ignored) {
            }
        }
        requestLayout();
        invalidate();
    }

    /** 硬解器吐出第一帧后调用：显示 TextureView，隐藏旧位图。 */
    public void showHardwareFrame() {
        if (!hwShowing) {
            hwShowing = true;
            legacy.clearFrame();
            texture.setAlpha(1f);
            mask.setVisibility(corner > 0f ? VISIBLE : INVISIBLE);
            updateTouchRect();
        }
        invalidate();
    }

    /** 供硬解线程拿到显示用的 SurfaceTexture。 */
    public SurfaceTexture getSurfaceTextureWait(long timeoutMs) {
        synchronized (surfaceLock) {
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (surfaceTexture == null && surfaceReady) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    break;
                }
                try {
                    surfaceLock.wait(left);
                } catch (InterruptedException e) {
                    break;
                }
            }
            return surfaceTexture;
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        int h = MeasureSpec.getSize(heightSpec);
        setMeasuredDimension(w, h);
        legacy.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        mask.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        calcVideoRect(w, h, tmpRect);
        int tw = Math.max(1, Math.round(tmpRect.width()));
        int th = Math.max(1, Math.round(tmpRect.height()));
        texture.measure(MeasureSpec.makeMeasureSpec(tw, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(th, MeasureSpec.EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l;
        int h = b - t;
        legacy.layout(0, 0, w, h);
        mask.layout(0, 0, w, h);
        calcVideoRect(w, h, tmpRect);
        int tw = Math.round(tmpRect.width());
        int th = Math.round(tmpRect.height());
        int left = Math.round(tmpRect.left);
        int top = Math.round(tmpRect.top);
        texture.layout(left, top, left + tw, top + th);
        updateTouchRect();
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        // 整层（包含 TextureView 硬解直显）都在圆角内裁剪；配合上面的 MaskView 在 API19 也能得到圆角
        int w = getWidth(), h = getHeight();
        if (corner > 0f && w > 0 && h > 0) {
            /* v1.0.42：裁剪 Path 只在尺寸/圆角变化时重建，避免每帧 new RectF + 重建 Path。 */
            if (w != stageClipW || h != stageClipH || corner != stageClipCorner) {
                stageClipW = w;
                stageClipH = h;
                stageClipCorner = corner;
                stageClipRect.set(0, 0, w, h);
                stageClip.reset();
                stageClip.addRoundRect(stageClipRect, corner, corner, Path.Direction.CW);
            }
            int save = canvas.save();
            canvas.clipPath(stageClip);
            super.dispatchDraw(canvas);
            canvas.restoreToCount(save);
        } else {
            super.dispatchDraw(canvas);
        }
    }

    private final RectF stageClipRect = new RectF();
    private float stageClipW = -1f, stageClipH = -1f, stageClipCorner = -1f;

    private void calcVideoRect(int cw, int ch, RectF out) {
        if (cw <= 0 || ch <= 0 || videoW <= 0 || videoH <= 0) {
            out.set(0, 0, cw, ch);
            return;
        }
        if (fitMode == 2) {
            out.set(0, 0, cw, ch);
            return;
        }
        float s = fitMode == 1
                ? Math.max(cw / (float) videoW, ch / (float) videoH)
                : Math.min(cw / (float) videoW, ch / (float) videoH);
        float w = videoW * s;
        float h = videoH * s;
        out.set((cw - w) / 2f, (ch - h) / 2f, (cw + w) / 2f, (ch + h) / 2f);
    }

    private void updateTouchRect() {
        if (hwShowing && videoW > 0 && videoH > 0) {
            RectF r = new RectF();
            calcVideoRect(getWidth(), getHeight(), r);
            legacy.setTouchRect(r);
        } else {
            legacy.setTouchRect(null);
        }
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
        synchronized (surfaceLock) {
            surfaceTexture = st;
            surfaceReady = true;
            if (videoW > 0 && videoH > 0) {
                try {
                    st.setDefaultBufferSize(videoW, videoH);
                } catch (Exception ignored) {
                }
            }
            surfaceLock.notifyAll();
        }
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        synchronized (surfaceLock) {
            if (surfaceTexture == st) {
                surfaceTexture = null;
                surfaceReady = false;
            }
            surfaceLock.notifyAll();
        }
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {
    }

    /** 圆角遮罩：只把四个圆角外的部分用卡片背景补回来（软件层，API19 也能用）。 */
    private static final class MaskView extends View {
        private Drawable bg;
        private final Path path = new Path();
        private final RectF rect = new RectF();
        private float radius;

        MaskView(Context c) {
            super(c);
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }

        void setBg(Drawable d) {
            bg = d;
            invalidate();
        }

        void setRadius(float r) {
            radius = r;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (bg == null || radius <= 0f) {
                return;
            }
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            rect.set(0, 0, w, h);
            path.reset();
            path.addRoundRect(rect, radius, radius, Path.Direction.CW);
            canvas.save();
            if (Build.VERSION.SDK_INT >= 26) {
                canvas.clipOutPath(path);
            } else {
                canvas.clipPath(path, android.graphics.Region.Op.DIFFERENCE);
            }
            bg.setBounds(0, 0, w, h);
            bg.draw(canvas);
            canvas.restore();
        }
    }
}