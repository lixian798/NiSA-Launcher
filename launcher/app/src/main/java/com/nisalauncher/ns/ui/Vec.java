package com.nisalauncher.ns.ui;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;

/**
 * 矢量图标 -> 位图(供现有 ImageView 槽位零布局改动地替换位图资源)。
 *
 * 24x24 设计空间、1.7 描边(与 IconPaths 规范一致),支持指定色调
 * (null = 极简页由调用方再 setColorFilter)。
 */
public final class Vec {

    private Vec() {
    }

    /** path 渲染为 size x size 位图;strokeW 为 24 空间的线宽;fill=true 时填充。 */
    public static Bitmap bitmap(String d, int size, int color, float strokeW, boolean fill) {
        Path p = PathParser.parse(d);
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
        pt.setColor(color);
        if (fill) {
            pt.setStyle(Paint.Style.FILL);
        } else {
            pt.setStyle(Paint.Style.STROKE);
            pt.setStrokeWidth(strokeW * size / 24f);
            pt.setStrokeCap(Paint.Cap.ROUND);
            pt.setStrokeJoin(Paint.Join.ROUND);
        }
        cv.drawPath(p, pt);
        return bmp;
    }

    /**
     * v1.0.2 第 4 项：把任意坐标系（如 50×50）的 path 等比缩放铺满 size×size 再渲染，
     * 边缘留 <b>inset</b> px 的呼吸位。红绿灯圆原本用 50 空间 path 直接画在 40px
     * 位图上——坐标超界 25%，右侧/底部被硬裁掉一道（规范第 4 项"显示不完整"）。
     */
    public static Bitmap bitmapFit(String d, int size, int color, float viewBox,
                                   float inset, boolean fill) {
        Path p = PathParser.parse(d);
        float scale = (size - inset * 2f) / viewBox;
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setScale(scale, scale);
        m.postTranslate(inset, inset);
        p.transform(m);
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
        pt.setColor(color);
        pt.setStyle(fill ? Paint.Style.FILL : Paint.Style.STROKE);
        if (!fill) {
            pt.setStrokeCap(Paint.Cap.ROUND);
            pt.setStrokeJoin(Paint.Join.ROUND);
        }
        cv.drawPath(p, pt);
        return bmp;
    }

    /**
     * 按目标尺寸等比缩放路径后再渲染的描边图标（v1.0.56）：
     * 原 bitmap() 只放大线宽、没缩放 24 坐标空间路径，放大图标时会出现
     * 「底图圆圈变大、里面图案没变大」。这里先把 24 空间路径缩放到 size。
     */
    public static Bitmap scaledStroked(String d, int size, int color) {
        Path p = PathParser.parse(d);
        float k = size / 24f;
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setScale(k, k);
        p.transform(m);
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
        pt.setColor(color);
        pt.setStyle(Paint.Style.STROKE);
        pt.setStrokeWidth(1.7f * size / 24f);
        pt.setStrokeCap(Paint.Cap.ROUND);
        pt.setStrokeJoin(Paint.Join.ROUND);
        cv.drawPath(p, pt);
        return bmp;
    }

    /** 描边风格(与 IconPaths 网格一致)。 */
    public static Bitmap stroked(String d, int size, int color) {
        return bitmap(d, size, color, 1.7f, false);
    }

    /**
     * 渲染并按 day/night 语义返回。
     * 极简页昼夜切换由 MinimSkin.night() 决定色调,与位图 pick() 行为对齐。
     */
    public static Bitmap minim(String d, int size, int dayColor, int nightColor) {
        return stroked(d, size, com.nisalauncher.ns.ui.minim.MinimSkin.night() ? nightColor : dayColor);
    }

    /** v1.0.56：放大图标用——路径随 size 一起缩放，图案真正变大。 */
    public static Bitmap minimSized(String d, int size, int dayColor, int nightColor) {
        return scaledStroked(d, size, com.nisalauncher.ns.ui.minim.MinimSkin.night() ? nightColor : dayColor);
    }
}
