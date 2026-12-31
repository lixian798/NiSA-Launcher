package com.nisalauncher.ns.data;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/**
 * v1.0.5：常驻 HOME 悬浮按钮。
 *
 * <p>规则（与设置页「HOME 按钮」开关对应）：
 * <ul>
 *   <li>开关开启且有悬浮窗权限就挂出来 —— 不要求本应用已被系统设为默认桌面
 *       （原厂车机 ROM 会把 HOME 意图固定解析到原厂桌面，本应用拿不到默认桌面，
 *       但小圆点仍应可用；点一下直接拉起本应用自己的 HomeActivity）；</li>
 *   <li>桌面自己在前台时自动隐藏（在桌面上再点一个「回桌面」没有意义）；</li>
 *   <li>点一下 = 回到本桌面；按住可以拖动位置，拖完记住。</li>
 * </ul>
 *
 * <p>窗口类型按 SDK 选：4.4/5.x 用 {@code TYPE_PHONE}，8.0+ 必须用
 * {@code TYPE_APPLICATION_OVERLAY}；6.0+ 先查 {@code canDrawOverlays}，没授权就不挂，
 * 免得挂上又看不见。
 */
public class HomeButtonService extends Service {

    private static final String TAG = "HomeBtn";

    private static volatile HomeButtonService sInstance;
    /** 桌面是否在前台（由 HomeActivity 的生命周期写）。 */
    private static volatile boolean launcherVisible;

    private WindowManager wm;
    private Dot view;
    private WindowManager.LayoutParams lp;
    private boolean added;

    /* ---------------- 对外入口 ---------------- */

    /** 按当前开关 + 默认桌面状态，启动或停止悬浮按钮。任何地方都能调，重复调用安全。 */
    public static void sync(Context c) {
        if (c == null) return;
        Context app = c.getApplicationContext();
        boolean want;
        try {
            want = new Prefs(app).getHomeButton() && canDraw(app);
        } catch (Throwable t) {
            want = false;
        }
        android.util.Log.d(TAG, "sync want=" + want);
        try {
            if (want) {
                app.startService(new Intent(app, HomeButtonService.class));
            } else {
                app.stopService(new Intent(app, HomeButtonService.class));
            }
        } catch (Throwable t) {
            android.util.Log.w(TAG, "sync failed", t);
        }
    }

    /** 桌面前后台切换：前台隐藏，切走显示。 */
    public static void setLauncherVisible(boolean visible) {
        launcherVisible = visible;
        HomeButtonService s = sInstance;
        if (s != null) s.applyVisibility();
    }

    /** 当前是否把本应用当默认桌面（HOME 意图解析到自己）。 */
    public static boolean isDefaultHome(Context c) {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = c.getPackageManager()
                    .resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
            return ri != null && ri.activityInfo != null
                    && c.getPackageName().equals(ri.activityInfo.packageName);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 6.0+ 要悬浮窗授权；4.4 装包即给。 */
    public static boolean canDraw(Context c) {
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                return Settings.canDrawOverlays(c);
            } catch (Throwable t) {
                return false;
            }
        }
        return true;
    }

    /* ---------------- Service ---------------- */

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;
        try {
            wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            addDot();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        applyVisibility();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        removeDot();
        if (sInstance == this) sInstance = null;
        super.onDestroy();
    }

    /**
     * 显示/隐藏的策略：**挂上去就可见，要藏就整窗移除**。
     * 之前用 setVisibility(GONE) 添加，窗口从没拿到过 surface，后面改成 VISIBLE
     * 也不会补 layout —— 实机上就是「加了却看不见」。移除/新增最稳。
     */
    private void applyVisibility() {
        if (launcherVisible) {
            removeDot();
        } else {
            addDot();
        }
    }

    private void addDot() {
        if (added || wm == null) return;
        try {
            int w = wm.getDefaultDisplay().getWidth();
            int h = wm.getDefaultDisplay().getHeight();
            /* v1.0.7：按钮整体比原来缩 30%（1920 屏 80 → 56）。v1.0.47：再放大 1.2 倍（约 65）。 */
            int size = Math.max(48, Math.min(100, Math.round(w / 24f * 0.84f)));

            view = new Dot(this);
            lp = new WindowManager.LayoutParams();
            /* 本工程 targetSdk=19，系统会按「遗留应用」放行 TYPE_PHONE；
             * Android 11 上 TYPE_APPLICATION_OVERLAY 会被判成 non-system overlay 直接
             * 被策略隐藏（现象：mPolicyVisibility=false、Surface shown=false），所以
             * 老 SDK 目标优先用 TYPE_PHONE，真到 8.0+ 新目标再换回来。 */
            if (Build.VERSION.SDK_INT >= 26 && getApplicationInfo().targetSdkVersion >= 26) {
                lp.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
            } else if (Build.VERSION.SDK_INT >= 19) {
                lp.type = WindowManager.LayoutParams.TYPE_PHONE;
            } else {
                lp.type = WindowManager.LayoutParams.TYPE_SYSTEM_ALERT;
            }
            lp.format = PixelFormat.TRANSLUCENT;
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
            lp.gravity = Gravity.TOP | Gravity.LEFT;
            lp.width = size;
            lp.height = size;
            lp.x = w - size - size / 3;
            lp.y = (int) (h * 0.58f);

            /* 拖动后记住位置（按屏宽比例存，换个分辨率也不至于跑到屏幕外） */
            /* 车机右侧卡片区被原厂系统浮层（MultiFunc，TYPE_SYSTEM_ALERT）覆盖，
             * 落在那一块的触摸会被它截走（点小圆点会打开原厂卡片），
             * 所以默认/记忆位置统一限制在屏宽 75% 以内。 */
            int maxX = Math.max(0, (int) (w * 0.75f) - size);
            Prefs p = new Prefs(this);
            int sx = p.getHomeButtonX();
            int sy = p.getHomeButtonY();
            if (sx >= 0 && sy >= 0 && sx < w && sy < h) {
                lp.x = Math.min(sx, Math.min(w - size, maxX));
                lp.y = Math.min(sy, h - size);
            }

            /* 挂上去就是可见的（要藏的时候整窗移除，见 applyVisibility） */
            lp.x = Math.max(0, Math.min(lp.x, Math.min(w - size, maxX)));
            lp.y = Math.max(0, Math.min(lp.y, h - size));
            wm.addView(view, lp);
            added = true;
            android.util.Log.d(TAG, "dot " + lp.width + "x" + lp.height + " @" + lp.x + "," + lp.y
                    + " type=" + lp.type);
        } catch (Throwable t) {
            android.util.Log.w(TAG, "addDot failed", t);
        }
    }

    private void removeDot() {
        if (!added || wm == null || view == null) {
            added = false;
            view = null;
            return;
        }
        try {
            wm.removeView(view);
        } catch (Throwable ignored) {
        }
        added = false;
        view = null;
    }

    private void goHome() {
        try {
            /* 明确拉起本应用桌面，不依赖系统默认 HOME 解析（车机会落到原厂桌面）。 */
            Intent i = new Intent(this, com.nisalauncher.ns.HomeActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(i);
        } catch (Throwable ignored) {
        }
    }

    private void savePos(int x, int y) {
        try {
            new Prefs(this).setHomeButtonPos(x, y);
        } catch (Throwable ignored) {
        }
    }

    /* ---------------- 按钮本体：一颗自绘的「房子」 ---------------- */

    private final class Dot extends View {

        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fg = new Paint(Paint.ANTI_ALIAS_FLAG);
        /** v1.0.7：房子由「屋顶三角 + 屋身」拼成改成一条圆角轮廓（所有拐角都是圆弧过渡）。 */
        private final Path house = new Path();
        private final Path door = new Path();
        private final float[] pts = new float[14];

        private float downRawX, downRawY;
        private int startX, startY;
        private boolean dragging;

        Dot(Context c) {
            super(c);
            bg.setColor(0x8A10161F);
            fg.setColor(0xF2FFFFFF);
            fg.setStyle(Paint.Style.FILL);
            fg.setStrokeJoin(Paint.Join.ROUND);
        }

        /**
         * 把一串顶点连成闭合路径，每个拐角用二次曲线（以顶点为控制点）圆一下，
         * 圆角半径取 {@code rad}，并自动夹到相邻边长的 40% 以内以免短边被吃掉。
         * 凸角、凹角都适用。
         */
        private void roundedPolygon(Path out, float[] v, int n, float rad) {
            out.reset();
            for (int i = 0; i < n; i++) {
                int ip = (i - 1 + n) % n, in = (i + 1) % n;
                float x = v[i * 2], y = v[i * 2 + 1];
                float v1x = v[ip * 2] - x, v1y = v[ip * 2 + 1] - y;
                float v2x = v[in * 2] - x, v2y = v[in * 2 + 1] - y;
                float l1 = (float) Math.hypot(v1x, v1y);
                float l2 = (float) Math.hypot(v2x, v2y);
                if (l1 < 0.001f || l2 < 0.001f) continue;
                float r1 = Math.min(rad, l1 * 0.4f);
                float r2 = Math.min(rad, l2 * 0.4f);
                float ax = x + v1x / l1 * r1, ay = y + v1y / l1 * r1;
                float bx = x + v2x / l2 * r2, by = y + v2y / l2 * r2;
                if (i == 0) out.moveTo(ax, ay);
                else out.lineTo(ax, ay);
                out.quadTo(x, y, bx, by);
            }
            out.close();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f, r = Math.min(w, h) / 2f;

            /* v1.0.7：圆角小房子。轮廓一条闭合路径（顺时针）：
             *   屋脊尖 → 右屋檐 → 右墙顶（内凹）→ 右下角 → 左下角 → 左墙顶（内凹）→ 左屋檐
             * 每个拐角都用圆弧过渡，屋檐尖和屋脊不再是硬尖角。尺寸跟着按钮走。 */
            float u = r * 0.92f;
            float[] p = pts;
            p[0] = cx;              p[1] = cy - u * 0.46f;    // 屋脊尖
            p[2] = cx + u * 0.56f;  p[3] = cy + u * 0.03f;    // 右屋檐
            p[4] = cx + u * 0.34f;  p[5] = cy + u * 0.03f;    // 右墙顶（屋檐下内凹角）
            p[6] = cx + u * 0.34f;  p[7] = cy + u * 0.44f;    // 右下角
            p[8] = cx - u * 0.34f;  p[9] = cy + u * 0.44f;    // 左下角
            p[10] = cx - u * 0.34f; p[11] = cy + u * 0.03f;   // 左墙顶（内凹角）
            p[12] = cx - u * 0.56f; p[13] = cy + u * 0.03f;   // 左屋檐
            roundedPolygon(house, p, 7, u * 0.12f);

            /* v1.0.8：圆圈收紧到刚好包住图案。房子本身尺寸不动，
             * 圆圈半径 = 房子轮廓最远点到中心的距离（两侧屋檐尖）+ 一点留白（u 的 15%）。 */
            float houseR = 0f;
            for (int i = 0; i < 7; i++) {
                float d = (float) Math.hypot(p[i * 2] - cx, p[i * 2 + 1] - cy);
                if (d > houseR) houseR = d;
            }
            cv.drawCircle(cx, cy, houseR + u * 0.15f, bg);
            cv.drawPath(house, fg);

            /* 门：挖回底色，顶部两角也圆一下（拱形门洞），小屏上也认得出是房子 */
            float dw = u * 0.105f;
            float dtop = cy + u * 0.20f;
            float dbot = cy + u * 0.44f;
            float rr = dw * 0.9f;
            door.reset();
            door.moveTo(cx - dw, dbot);
            door.lineTo(cx - dw, dtop + rr);
            door.quadTo(cx - dw, dtop, cx - dw + rr, dtop);
            door.lineTo(cx + dw - rr, dtop);
            door.quadTo(cx + dw, dtop, cx + dw, dtop + rr);
            door.lineTo(cx + dw, dbot);
            door.close();
            cv.drawPath(door, bg);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (lp == null || wm == null) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = e.getRawX();
                    downRawY = e.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    dragging = false;
                    setAlpha(0.7f);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downRawX;
                    float dy = e.getRawY() - downRawY;
                    if (!dragging && Math.abs(dx) + Math.abs(dy) < 16) return true;
                    dragging = true;
                    lp.x = startX + (int) dx;
                    lp.y = startY + (int) dy;
                    try {
                        wm.updateViewLayout(this, lp);
                    } catch (Throwable ignored) {
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    setAlpha(1f);
                    if (dragging) {
                        savePos(lp.x, lp.y);
                    } else {
                        goHome();
                    }
                    return true;
            }
            return false;
        }
    }
}
