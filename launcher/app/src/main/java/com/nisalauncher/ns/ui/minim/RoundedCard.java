package com.nisalauncher.ns.ui.minim;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.RectF;
import android.widget.FrameLayout;

/**
 * 极简页三张卡的统一圆角底座（v1.9.28）。
 *
 * <p>问题：三张卡面位图的圆角并不一致——`theme_minim_item_nav_bg` 四角是
 * **不透明方角**，而 `theme_minim_item_music_bg` 带一点透明圆角；直接铺图会出现
 * "导航卡是直角、另外两张是圆角"。这里在卡片这一层统一裁一个 20px 圆角，
 * 背景和所有子视图一起裁，保证三张卡外角完全一致。
 *
 * <p>API 19 没有 {@code clipToOutline}（21+），所以用 {@link Canvas#clipPath}；
 * 圆角矩形是凸路径，API 19 的硬件加速也支持。
 */
public class RoundedCard extends FrameLayout {

    /** 设计空间（1280×720）圆角半径。 */
    private static final float RADIUS = 20f;

    private final Path clip = new Path();
    private final RectF bounds = new RectF();
    private int clipW = -1, clipH = -1;

    public RoundedCard(Context c) {
        super(c);
    }

    public void applyWallpaperTransparency() {
        android.graphics.drawable.Drawable background = getBackground();
        if (background == null) return;
        /* v1.0.21（用户要求）：极简页三张白卡太白，透明度再加 30%：
         * 原 alpha 220（约 86% 不透明）→ 154（约 60% 不透明），多透出 30% 壁纸。
         * v1.0.23：改成读设置里的「卡片透明度」（MinimSkin.cardAlpha），可自定义。 */
        background.mutate().setAlpha(MinimSkin.cardAlpha());
        invalidate();
    }

    @Override
    public void draw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) {
            super.draw(canvas);
            return;
        }
        /* v1.9.29：尺寸没变就复用 Path，避免每帧 reset/addRoundRect。 */
        if (w != clipW || h != clipH) {
            clipW = w;
            clipH = h;
            clip.reset();
            bounds.set(0, 0, w, h);
            clip.addRoundRect(bounds, RADIUS, RADIUS, Path.Direction.CW);
        }
        canvas.save();
        canvas.clipPath(clip);
        super.draw(canvas);
        canvas.restore();
    }
}
