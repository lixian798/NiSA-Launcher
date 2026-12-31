package com.nisalauncher.ns.ui.home;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.nisalauncher.ns.data.DataHub;
import com.nisalauncher.ns.ui.IconPaths;
import com.nisalauncher.ns.ui.Palette;
import com.nisalauncher.ns.ui.Ui;

/**
 * 信息主页的天气 / 时钟与导航区共用左侧竖列。
 *
 * <p>v2.3.0 起导航区（红绿灯 / 大导航条 / 电子眼卡 / 车道卡）抽到 {@link NavZone}，
 * 卡片主页复用同一个类 —— 两页的导航区永远是同一份版式与同一套门控逻辑。
 * 天气跟随可见灯条、车道卡片排列，无导航内容时回到顶部栏下方。
 */
public class NavPanels extends FrameLayout {

    public interface Listener {
        void onOpenNav();
    }

    /* ---------- 界面基准坐标（1920×1080 空间）→ 本项目（×2/3） ---------- */
    private static final float S = 2f / 3f;
    private static final int TS_TIME = (int) (84 * S);             // 56
    private static final int TS_CLOCK_SUB = (int) (34 * S);        // 23

    private final TextView timeText;
    private final LinearLayout clockBox;
    private LinearLayout leftFooter;
    private boolean footerWeatherStyle;
    private final LinearLayout weatherBox;
    private final com.nisalauncher.ns.ui.IconView weatherIcon;
    private final TextView weatherTemp, weatherText, weatherWind;
    private int lastWeatherCode = -2;

    /** v2.3.0：导航区（与卡片主页共用同一个组件）。 */
    private final NavZone zone;
    /** v1.0.25：右侧空区的投屏大卡（同轻澄桌面投屏功能）。 */
    private final MirrorCard mirrorCard;

    /** 投屏卡对齐基准（1920×720）：右边贴屏幕右侧 26 边距（与底部音乐条 Dock 右边/应用卡右边一条线，
     * 动态计算 right = 屏宽-26），上边贴信息页天气卡上边（NavZone.TOP_ROW_Y = 76）。W/H 仅作最大可用区域。 */
    public static final int MIRROR_X = 654;
    /** v1.0.33：投屏卡与天气卡一起上移 20dp（76 → 56）。 */
    public static final int MIRROR_Y = NavZone.TOP_ROW_Y - 20;
    public static final int MIRROR_W = 1240;
    /** v1.0.26：宽度不变，高度在原基础上加高 20dp（504 → 524）。 */
    public static final int MIRROR_H = 524;

    public NavPanels(Context c) {
        super(c);

        /* ---- 导航区：整屏叠一层，坐标由 NavZone 按界面基准值摆放 ---- */
        zone = new NavZone(c);
        /* v1.0.20：信息页的大导航条也挪到左下空区，与卡片主页同一位置
         * （原先在顶部中央与天气块打架）。 */
        zone.setNavPlacement(27, 318, 556, 136);
        /* v1.0.33：天气卡上移 20dp（76 → 56），与投屏卡一起上移。 */
        zone.setLeftStackTop(NavZone.TOP_ROW_Y - 20);
        addView(zone, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        /* ---- 左上：大时钟（x40 y24 w250，时间 84 + 星期/日期 34）----
         * v2.1.0：这块在信息主页改成天气；天气不可用时回落到时间/日期。
         * 位置、宽度、字号全部沿用原来的时钟槽位。 */
        clockBox = Ui.col(c);
        clockBox.setGravity(Gravity.CENTER);
        /* 仅时间（天气不可用回落态）整体下移 100dp：用顶部内边距撑开自身高度，
         * 由布局真实下移，避免 translationY 超出父容器被裁切。 */
        clockBox.setPadding(0, Math.round(100f * c.getResources().getDisplayMetrics().density), 0, 0);
        timeText = Ui.shadowText(c, "--:--", TS_TIME, Palette.TX, true);
        /* 时间字号再放大 1.5 倍（56px → 84px）。 */
        timeText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, TS_TIME * 1.5f);
        timeText.setTypeface(timeText.getTypeface(), Typeface.BOLD);
        timeText.setTextColor(Palette.clockColor());
        timeText.setGravity(Gravity.CENTER);
        clockBox.addView(timeText, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        /* ---- 同一槽位的天气块（与时钟同宽同位置）---- */
        weatherBox = Ui.row(c);
        weatherBox.setGravity(Gravity.CENTER_VERTICAL);
        weatherBox.setVisibility(GONE);
        LinearLayout weatherTop = Ui.row(c);
        weatherTop.setGravity(Gravity.CENTER_VERTICAL);
        /* v1.0.39：天气卡片在 1.10 基础上再放大 20%（累计 1.32 倍，上边、左边位置锁定不变），
         * 图标/字号/内边距/宽度同比放大 */
        weatherIcon = Ui.icon(c, IconPaths.SUN, 48, Palette.AMB);
        weatherTop.addView(weatherIcon, Ui.lp(48, 48));
        weatherTemp = Ui.text(c, "--°", 64, Palette.TX, false);
        weatherTop.addView(weatherTemp, Ui.lpm(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, 8, 0, 0, 0));
        weatherBox.addView(weatherTop, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout weatherSub = Ui.col(c);
        weatherSub.setGravity(Gravity.END);
        weatherText = Ui.text(c, "", 24, Palette.TX, false);
        weatherText.setSingleLine(true);
        weatherText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        weatherSub.addView(weatherText, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        weatherWind = Ui.text(c, "", 20, Palette.TX2, false);
        weatherWind.setSingleLine(true);
        weatherWind.setEllipsize(android.text.TextUtils.TruncateAt.END);
        weatherSub.addView(weatherWind, Ui.lpm(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, 0, 8, 0, 0));
        weatherBox.addView(weatherSub, Ui.lpm(169,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, 16, 0, 0, 0));
        leftFooter = Ui.col(c);
        leftFooter.setGravity(Gravity.CENTER_VERTICAL);
        leftFooter.setMinimumHeight(110);
        leftFooter.setClipChildren(false);
        leftFooter.setClipToPadding(false);
        /* 默认显示时间（天气不可用/未加载时）：不画卡片背景，时间直接浮在壁纸上；
         * 天气可用时再由 applyFooterStyle(true) 切回带玻璃底的天气卡片。 */
        applyFooterStyle(false);
        leftFooter.addView(clockBox, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        leftFooter.addView(weatherBox, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        /* 天气卡与红绿灯卡共用 NavZone.LEFT_CARD_W（320 → 422），左上角锚点固定 */
        zone.setLeftFooter(leftFooter, NavZone.LEFT_CARD_W);

        /* ---- v1.0.25：右侧空区新增投屏大卡（最后 addView，压在最上层） ---- */
        mirrorCard = new MirrorCard(c);
        FrameLayout.LayoutParams mirrorLp = new FrameLayout.LayoutParams(MIRROR_W, MIRROR_H);
        /* v1.0.49：改为右上锚定（rightMargin=26，与底部音乐条/应用卡右边同一基准），
         * 由 FrameLayout 按父容器实际宽度自动贴右，避免隐藏系统栏后 DisplayMetrics 宽度滞后导致偏左 72px。 */
        mirrorLp.gravity = Gravity.TOP | Gravity.RIGHT;
        mirrorLp.rightMargin = 26;
        mirrorLp.topMargin = MIRROR_Y;
        addView(mirrorCard, mirrorLp);
    }

    /** v1.0.25：信息页可见性 → 投屏卡拉流/断开。 */
    public void setMirrorActive(boolean on) {
        if (mirrorCard != null) mirrorCard.setActive(on);
    }

    public void onMirrorResume() {
        if (mirrorCard != null) mirrorCard.onActivityResume();
    }

    public void onMirrorPause() {
        if (mirrorCard != null) mirrorCard.onActivityPause();
    }

    public void setListener(final Listener l) {
        zone.setListener(new NavZone.Listener() {
            public void onOpenNav() {
                if (l != null) l.onOpenNav();
            }
        });
    }

    public void setClock(String time, String weekday, String date) {
        /* 时间卡片只保留并居中显示时间，下方星期/日期全部取消。 */
        if (time != null && !time.contentEquals(timeText.getText())) timeText.setText(time);
    }

    /** 设置里修改时钟颜色后，信息页的大时间同步换色。 */
    public void refreshClockColor() {
        int color = Palette.clockColor();
        if (timeText.getCurrentTextColor() != color) timeText.setTextColor(color);
    }

    /* v1.0.42：天气内容没变就不重建字符串 / 不重设图标（refresh 每秒一次）。 */
    private boolean lastWeatherOk;
    private int lastWeatherTemp = Integer.MIN_VALUE;
    private String lastWeatherText, lastWeatherWindDir, lastWeatherWindPower;

    /**
     * 信息页天气显示在灯条与车道下方的同宽卡片中。
     * 天气不可用时回落到时间/日期（和原来一样），不会留空。
     */
    public void setWeather(DataHub.Weather w) {
        boolean ok = w != null && w.usable();
        if (ok) {
            String wText = w.text == null ? "" : w.text;
            String wDir = w.windDir == null ? "" : w.windDir;
            String wPow = w.windPower == null ? "" : w.windPower;
            boolean same = lastWeatherOk
                    && lastWeatherCode == w.code
                    && lastWeatherTemp == w.temp
                    && wText.equals(lastWeatherText)
                    && wDir.equals(lastWeatherWindDir)
                    && wPow.equals(lastWeatherWindPower);
            if (!same) {
                lastWeatherOk = true;
                lastWeatherTemp = w.temp;
                lastWeatherText = wText;
                lastWeatherWindDir = wDir;
                lastWeatherWindPower = wPow;
                if (lastWeatherCode != w.code) {
                    lastWeatherCode = w.code;
                    weatherIcon.setPath(IconPaths.weather(w.code),
                            IconPaths.VB, IconPaths.VB, IconPaths.STROKE);
                }
                weatherIcon.setColor(Palette.AMB);
                Ui.setText(weatherTemp, w.temp + "°");
                Ui.setText(weatherText, wText);
                StringBuilder wind = new StringBuilder();
                if (wDir.length() > 0) {
                    wind.append(wDir);
                    if (!wDir.endsWith("风")) wind.append("风");
                }
                if (wPow.length() > 0) {
                    if (wind.length() > 0) wind.append(" ");
                    wind.append(wPow).append("级");
                }
                Ui.setText(weatherWind, wind.toString());
            }
        } else {
            lastWeatherOk = false;
            lastWeatherCode = -2;
        }
        weatherBox.setVisibility(ok ? VISIBLE : GONE);
        clockBox.setVisibility(ok ? GONE : VISIBLE);
        if (footerWeatherStyle != ok) applyFooterStyle(ok);
    }

    /** 天气可用时显示玻璃卡片；只有时间时去掉背景卡片与内边距，保持时间居中悬浮。 */
    private void applyFooterStyle(boolean weatherCard) {
        if (leftFooter == null) return;
        footerWeatherStyle = weatherCard;
        if (weatherCard) {
            leftFooter.setBackground(Ui.glass(15f, Palette.card(), Palette.CARD_BD));
            leftFooter.setPadding(22, 16, 22, 16);
        } else {
            leftFooter.setBackground(null);
            leftFooter.setPadding(0, 0, 0, 0);
        }
    }

    /** v2.3.0：导航区整体委托给 {@link NavZone}。 */
    public void updateNav(DataHub hub) {
        zone.updateNav(hub);
    }

    /** v2.5.0：导航区大字跟随壁纸亮暗切深浅。 */
    public void setNavTextLight(boolean light) {
        zone.setTextLight(light);
    }

    /** v2.4.4：设置页「信息页显示导航信息」开关。 */
    public void setNavInfoEnabled(boolean on) {
        zone.setUserEnabled(on);
    }
}
