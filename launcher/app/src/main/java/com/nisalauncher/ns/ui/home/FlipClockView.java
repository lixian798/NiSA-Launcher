package com.nisalauncher.ns.ui.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.util.Calendar;

import com.nisalauncher.ns.ui.Palette;

/**
 * 卡片主页右上角的时钟（v1.0.9 起为纯文字样式）。
 *
 * <p>v1.0.6 初版是从轻澄桌面搬来的「翻牌」样式：深色牌底 + 中缝 + 上下叶片翻转动画 +
 * 日期/农历两行。v1.0.9 按要求全部去掉：
 * <ul>
 *   <li>不要牌底、投影、中缝 —— 只画数字和冒号；</li>
 *   <li>不要翻页动画 —— 每秒直接刷新数字；</li>
 *   <li>不要下方的公历/农历日期行。</li>
 * </ul>
 *
 * <p>格式仍是 HH:MM:SS 六位 + 两个冒号，字号/占位与原来翻牌一致（只是把牌底拿掉了）。
 * 尺寸按 View 实际宽高自适应：以 738×156 为基准等比缩放，整体在 View 内
 * <b>水平、垂直都居中</b>。
 *
 * <p>走时由自己驱动（不依赖 Activity 的 tick）：整秒对齐刷新；不可见（切到别的页/别的应用）
 * 时只空转计时不重绘，回到前台时 onVisibilityChanged 会立刻补一帧。
 */
public class FlipClockView extends View {

    /* ---------- 配色 ---------- */
    /** 默认色，仅作兜底；实际颜色 v1.0.15 起走 Palette.clockColor()（设置里可自定义）。 */
    private static final int TEXT = Palette.CLOCK_TXT;
    private static final int COLON = 0xFFCCCCCC;

    /* ---------- 基准尺寸（设计空间 px，1280×720 基准） ---------- */
    /** 数字占位高度，沿用原翻牌的高度，字号和位置都与原来对齐。 */
    private static final float DIGIT_H = 156f;
    private static final float DIGIT_W = DIGIT_H * 0.667f;
    private static final float GAP = 10f;          // 数字与数字 / 数字与冒号的间距（仅用于折算缩放系数）
    private static final float COLON_W = 22f;
    /** 整行宽度：6 位数字 + 2 个冒号 + 7 个间距。 */
    private static final float BASE_W = 6 * DIGIT_W + 2 * COLON_W + 7 * GAP;
    /** 整块高度：只有一行数字。 */
    private static final float BASE_H = DIGIT_H;
    /** 四周留白：缩放上限按「内容 + 留白」算，避免内容顶到 View 边缘。 */
    private static final float PAD_X = 14f;
    private static final float PAD_Y = 8f;

    /* ---------- 字距（v1.0.11：按实际字宽排布，收紧数字间距）----------
     * 原来每个数字占 DIGIT_W 宽的等宽格子（≈1.65 倍字宽），数字之间空得厉害；
     * 现在按字体实测字宽 aw 占位：数字格 = aw + DGAP，冒号两侧留 CGAP。 */
    private static final float DGAP = 0.16f;        // 相邻数字之间的额外间距（× 字宽）
    private static final float CGAP = 0.22f;        // 数字与冒号之间的间距（× 字宽）
    private static final float COLON_HALF = 0.14f;  // 冒号槽半宽（× 字宽）

    private final Paint digitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint colonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private static final String[] DIGIT_STR = {
            "0", "1", "2", "3", "4", "5", "6", "7", "8", "9"
    };

    /** 当前显示的六位数字（HHMMSS 的字符数组）。 */
    private final char[] digits = {'0', '0', '0', '0', '0', '0'};
    private boolean inited;
    private final Calendar cal = Calendar.getInstance();
    /* v1.0.42：字宽只跟字号有关，缓存实测结果，不必每秒 measureText 10 次。 */
    private float measuredFont = -1f;
    private float measuredAw;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean ticking;

    private final Runnable tickRunnable = new Runnable() {
        public void run() {
            if (!ticking) return;
            /* 不在前台就别浪费绘制：切回来时 onVisibilityChanged 会立刻补一帧 */
            if (isShown()) refreshTime();
            long now = System.currentTimeMillis();
            handler.postDelayed(this, 1000 - (now % 1000) + 8);
        }
    };

    public FlipClockView(Context c) {
        super(c);
        digitPaint.setColor(TEXT);
        digitPaint.setTypeface(Typeface.DEFAULT_BOLD);
        digitPaint.setTextAlign(Paint.Align.CENTER);
        colonPaint.setColor(COLON);
        setClickable(false);
        setFocusable(false);
    }

    /* ---------------- 走时 ---------------- */

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ticking = true;
        handler.removeCallbacks(tickRunnable);
        handler.post(tickRunnable);
    }

    @Override
    protected void onDetachedFromWindow() {
        ticking = false;
        handler.removeCallbacks(tickRunnable);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE && ticking) refreshTime();
    }

    private void refreshTime() {
        Calendar c = cal;
        c.setTimeInMillis(System.currentTimeMillis());
        int hour = c.get(Calendar.HOUR_OF_DAY);
        int minute = c.get(Calendar.MINUTE);
        int second = c.get(Calendar.SECOND);

        char[] d = digits;
        boolean changed = !inited;
        char c0 = (char) ('0' + hour / 10), c1 = (char) ('0' + hour % 10);
        char c2 = (char) ('0' + minute / 10), c3 = (char) ('0' + minute % 10);
        char c4 = (char) ('0' + second / 10), c5 = (char) ('0' + second % 10);
        if (d[0] != c0) { d[0] = c0; changed = true; }
        if (d[1] != c1) { d[1] = c1; changed = true; }
        if (d[2] != c2) { d[2] = c2; changed = true; }
        if (d[3] != c3) { d[3] = c3; changed = true; }
        if (d[4] != c4) { d[4] = c4; changed = true; }
        if (d[5] != c5) { d[5] = c5; changed = true; }
        inited = true;
        if (changed) invalidate();
    }

    /* ---------------- 绘制 ---------------- */

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        /* v1.0.15：每帧取当前配色（设置里改色后 invalidate 即生效，昼夜切换也跟着走）。 */
        int textColor = Palette.clockColor();
        digitPaint.setColor(textColor);
        colonPaint.setColor(textColor == Palette.CLOCK_TXT ? COLON : Palette.alpha(textColor, 0xC0));

        float k = Math.min(w / (BASE_W + 2 * PAD_X), h / (BASE_H + 2 * PAD_Y));
        float top = (h - BASE_H * k) / 2f;          // 整行垂直居中
        float rowH = DIGIT_H * k;
        float cy = top + rowH / 2f;

        float fontSize = rowH * 0.52f * 1.2f;
        digitPaint.setTextSize(fontSize);
        digitPaint.setShadowLayer(2f * k, 0, k, 0xCC000000);
        float baseline = cy + fontSize * 0.36f;

        /* v1.0.11：按实测字宽排布（等宽字体各位数字 advance 相同，取最大值防抖动）。
         * v1.0.42：结果按字号缓存，避免每次绘制/每秒刷新时 10 次 measureText + String 分配。 */
        if (measuredFont != fontSize) {
            measuredFont = fontSize;
            float awm = 0f;
            for (int i = 0; i < 10; i++) {
                float mw = digitPaint.measureText(DIGIT_STR[i]);
                if (mw > awm) awm = mw;
            }
            measuredAw = awm;
        }
        float aw = measuredAw;
        float dgap = aw * DGAP;
        float cgap = aw * CGAP;
        float colonW = aw * COLON_HALF * 2f;
        float rowW = 6 * aw + 2 * colonW + 3 * dgap + 4 * cgap;

        float x = (w - rowW) / 2f;
        float r = DIGIT_W * k * 0.11f;              // 冒号圆点大小与原版一致

        for (int i = 0; i < 6; i++) {
            canvas.drawText(DIGIT_STR[digits[i] - '0'], x + aw / 2f, baseline, digitPaint);
            x += aw;
            if (i == 1 || i == 3) {
                /* 冒号：双圆点，两侧留 cgap */
                x += cgap;
                float colonX = x + colonW / 2f;
                canvas.drawCircle(colonX, cy - rowH * 0.16f, r, colonPaint);
                canvas.drawCircle(colonX, cy + rowH * 0.16f, r, colonPaint);
                x += colonW + cgap;
            } else if (i < 5) {
                x += dgap;
            }
        }
    }
}