package com.nisalauncher.ns.ui.minim;

import android.content.Context;
import android.graphics.PorterDuff;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.nisalauncher.ns.R;
import com.nisalauncher.ns.data.DataHub;
import com.nisalauncher.ns.ui.LaneStripView;
import com.nisalauncher.ns.ui.Palette;
import com.nisalauncher.ns.ui.Ui;
import com.nisalauncher.ns.ui.home.NavCard;
import com.nisalauncher.ns.ui.home.NavZone;
import com.nisalauncher.ns.ui.home.TrafficSignalStrip;

/**
 * 极简模式·导航卡 —— 尺寸与位置按原型 v2（minimalism-mode-prototype.html）实现，
 * 位图资源见 {@link MinimAssets}：
 *
 * <pre>
 * 卡面      theme_minim_item_nav_bg（浅色天光）/ _drak（深色）
 * 车模      MinimCarView（v2.9.0 起路面移除，车模住弹性空档，昼夜双图）
 * 顶部卡    theme_minim_item_nav_top_bg 圆角 18（白天 80% 白 / 夜间 8% 白）
 *   转向箭头 hud_sou1..28（与卡片页/信息页共用映射）
 *   车道      land_N（mm_land_N，40×55，昼夜取图相反）+ 1dp 分隔线
 *   大数字车速 80px（空闲/巡航）
 * 红绿灯    theme_tl_r / theme_tl_g（50×50）
 * 电子眼    theme_widget_nav_camera_speed 限速圆牌 + 车速/剩余距离
 * cj 信息条 theme_minim_item_nav_bottom_bg 胶囊 + nav_jy 路况 + nav_exit 退出
 * 快捷行    nav_amap / nav_jia / nav_gongsi（45×45）
 * 路况条    6dp 色段
 * </pre>
 *
 * 展开时按原型 1.22 倍整体放大（数值近似，非变换）。判据与 {@link NavCard#update} 一致。
 */
public class MinimNavCard extends RoundedCard {

    public interface Listener {
        void onOpenNav();
        void onGoHome();
        void onGoCompany();
        /** 导航卡右侧的 X：向高德发 10010，真正结束导航（不是拉起高德）。 */
        void onExitNav();
        /** 极简页左上角的 NiSA：切昼夜（顶栏隐藏后保留这个入口）。 */
        void onBrandClick();
    }

    private final MinimCarView car;
    private final LinearLayout topCard;
    private final LinearLayout nvMain;
    private final ImageView arrow;
    private final LinearLayout textsCol;
    private final TextView dist;
    private final TextView roadName;
    private final LinearLayout spdWrap;
    private final TextView speed;
    private final TextView speedUnit;
    private final LaneStripView laneRow;
    /** v1.9.30：推荐车道提示（“请走第 N 车道”）。 */
    private final TextView laneTip;
    private final TrafficSignalStrip hldRow;
    private final LinearLayout cjBar;
    private final ImageView cjJy;
    private final TextView cjRemain;
    private final TextView cjEst;
    private final LinearLayout quickRow;
    private final LinearLayout tmcBar;

    private Listener listener;
    private boolean expanded;
    private float sc = 1f;   // 展开缩放（对齐原型 .cbody scale 1.22）

    /* v1.9.29：增量更新缓存——导航中每秒多次刷新，不能每次都重建车道/路况 View。 */
    private int lastTmcHash = Integer.MIN_VALUE;
    private int navTextHash = Integer.MIN_VALUE;
    private String navDistCache = "", navRoadCache = "";

    private int lastArrowRes = Integer.MIN_VALUE;

    public MinimNavCard(Context c) {
        super(c);
        /* 卡底：垂直渐变（昼 210,221,239→244,246,248 / 夜 42,60,89→40,50,69） */
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                        MinimSkin.night()
                                ? new int[]{0xFF2A3C59, 0xFF283245}
                                : new int[]{0xFFD2DDEF, 0xFFF4F6F8});
        bg.setCornerRadius(0f);
        setBackground(bg);

        /* ---- 车模（v2.9.0：路面移除；车模住竖向布局流的弹性空档，见 MinimCarView。
         * 放在 col 末尾 spacer 的位置——顶部卡/红绿灯/电子眼/车道行占多少它就让多少，
         * 车底贴向 cj 条/快捷行一侧，结构上永远压不到其它内容。 ---- */

        LinearLayout col = Ui.col(c);
        addView(col, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        car = new MinimCarView(c);

        /* ---- 顶部卡（theme_minim_item_nav_top_bg，圆角 18） ---- */
        topCard = Ui.col(c);
        topCard.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                MinimSkin.night()
                        ? new int[]{0x2624303F, 0x2624303F}
                        : new int[]{0xCCD8DFE6, 0xCCD8DFE6}));
        java.lang.reflect.Method m2 = null;
        try {
            android.graphics.drawable.GradientDrawable gd = (android.graphics.drawable.GradientDrawable) topCard.getBackground();
            gd.setCornerRadius(s(18));
        } catch (Throwable ignored) {
        }

        nvMain = Ui.row(c);
        nvMain.setGravity(Gravity.CENTER_VERTICAL);

        arrow = new ImageView(c);
        arrow.setScaleType(ImageView.ScaleType.FIT_CENTER);
        arrow.setVisibility(GONE);
        nvMain.addView(arrow, Ui.lp(96, 96));

        textsCol = Ui.col(c);
        textsCol.setVisibility(GONE);
        dist = Ui.text(c, "", 34, MinimSkin.tx(), true);
        dist.setSingleLine(true);
        dist.setEllipsize(android.text.TextUtils.TruncateAt.END);
        roadName = Ui.text(c, "", 15, MinimSkin.tx2(), false);
        roadName.setSingleLine(true);
        roadName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        textsCol.addView(dist);
        textsCol.addView(roadName, Ui.lpm(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 0, 0, 4, 0, 0));
        nvMain.addView(textsCol, Ui.lpm(0, LayoutParams.WRAP_CONTENT, 1f, 14, 0, 0, 0));

        spdWrap = Ui.row(c);
        spdWrap.setGravity(Gravity.CENTER);
        speed = Ui.text(c, "0", 80, MinimSkin.tx(), true);
        speed.setSingleLine(true);
        spdWrap.addView(speed);
        speedUnit = Ui.text(c, "km/h", 16, MinimSkin.tx2(), false);
        spdWrap.addView(speedUnit, Ui.lpm(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 0, 6, 0, 0, 0));
        nvMain.addView(spdWrap, Ui.lp(0, LayoutParams.WRAP_CONTENT, 1f));

        topCard.addView(nvMain, Ui.lp(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        /* ---- 车道行（v1.9.30：推荐车道蓝色高亮 + 下方“请走第 N 车道”） ---- */
        laneRow = new LaneStripView(c);
        laneRow.setIconSize(50f, 1f);
        laneRow.setVisibility(GONE);
        topCard.addView(laneRow, Ui.lp(LayoutParams.MATCH_PARENT, 58));
        laneTip = Ui.text(c, "", 16, MinimSkin.acc(), true);
        laneTip.setGravity(Gravity.CENTER);
        laneTip.setSingleLine(true);
        laneTip.setEllipsize(android.text.TextUtils.TruncateAt.END);
        laneTip.setVisibility(GONE);
        topCard.addView(laneTip, Ui.lpm(LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT, 0, 0, 4, 0, 0));
        col.addView(topCard, Ui.lpm(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 24, 50, 24, 0));

        /* ---- 红绿灯（theme_tl_r / theme_tl_g） ---- */
        /* 红绿灯卡片宽度与卡片页天气卡/红绿灯卡统一（NavZone.LEFT_CARD_W）。 */
        hldRow = new TrafficSignalStrip(c);
        hldRow.setVisibility(GONE);
        col.addView(hldRow, Ui.lpm(NavZone.LEFT_CARD_W, 58, 0, 24, 14, 24, 0));

        /* 车模住弹性空档（weight=1）：信息面板多占一分它就矮一分，空闲时吃满。 */
        col.addView(car, Ui.lp(LayoutParams.MATCH_PARENT, 0, 1f));

        /* ---- cj 信息条（导航中；与快捷行互斥，t() 实证） ---- */
        cjBar = Ui.row(c);
        cjBar.setGravity(Gravity.CENTER_VERTICAL);
        cjBar.setVisibility(GONE);
        cjBar.setBackground(new android.graphics.drawable.GradientDrawable());
        {
            android.graphics.drawable.GradientDrawable gd = (android.graphics.drawable.GradientDrawable) cjBar.getBackground();
            gd.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
            gd.setColor(MinimSkin.night() ? 0x3324303F : 0xFFE2E8F0);
            gd.setCornerRadius(s(50));
        }
        cjJy = new ImageView(c);
        cjJy.setImageBitmap(com.nisalauncher.ns.ui.Vec.stroked(
                    com.nisalauncher.ns.ui.IconPaths.PREV, 40,
                    0xFF323232));
        cjJy.setScaleType(ImageView.ScaleType.FIT_CENTER);
        cjBar.addView(cjJy, Ui.lpm(22, 22, 0, 0, 0, 0, 0));
        cjRemain = Ui.text(c, "", 17, MinimSkin.tx(), true);
        cjBar.addView(cjRemain, Ui.lpm(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 0, 10, 0, 0, 0));
        cjBar.addView(Ui.spacer(c));
        cjEst = Ui.text(c, "", 17, MinimSkin.tx(), true);
        cjBar.addView(cjEst);
        ImageView exitIco = new ImageView(c);
        exitIco.setImageBitmap(com.nisalauncher.ns.ui.Vec.minim(
                    com.nisalauncher.ns.ui.IconPaths.CLOSE, 40,
                    0xFF3A4A63, 0xFFD7DFEA));
        exitIco.setScaleType(ImageView.ScaleType.FIT_CENTER);
        exitIco.setPadding(s(8), s(8), s(8), s(8));
        exitIco.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (listener != null) listener.onExitNav();   // 发 10010 结束高德导航
            }
        });
        cjBar.addView(exitIco, Ui.lpm(34, 34, 0, 12, 0, 0, 0));
        col.addView(cjBar, Ui.lpm(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 24, 14, 24, 0));

        /* ---- 快捷行（nav_amap / nav_jia / nav_gongsi） ---- */
        quickRow = Ui.row(c);
        quickRow.addView(quickBtn(c, com.nisalauncher.ns.ui.IconPaths.NAVI, "高德", 0), Ui.lp(0, 52, 1f));
        quickRow.addView(quickBtn(c, com.nisalauncher.ns.ui.IconPaths.HOUSE, "回家", 1), Ui.lpm(0, 52, 1f, 12, 0, 0, 0));
        quickRow.addView(quickBtn(c, com.nisalauncher.ns.ui.IconPaths.OFFICE, "公司", 2), Ui.lpm(0, 52, 1f, 12, 0, 0, 0));
        col.addView(quickRow, Ui.lpm(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 20, 14, 20, 22));

        /* ---- 路况条（6dp 色段，贴底） ---- */
        tmcBar = Ui.row(c);
        tmcBar.setVisibility(GONE);
        tmcBar.setBackground(Ui.glass(3f, MinimSkin.chipFill(false), 0));
        col.addView(tmcBar, Ui.lpm(LayoutParams.MATCH_PARENT, 6, 0, 35, 8, 35, 10));

        applySizes();
    }

    private View quickBtn(Context c, String path, String label, final int which) {
        LinearLayout b = Ui.row(c);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.glass(14f, MinimSkin.panelFill(), MinimSkin.panelBrd()));
        ImageView ico = new ImageView(c);
        ico.setImageBitmap(com.nisalauncher.ns.ui.Vec.minim(path, 22,
                0xFF3A4A63, 0xFFD7DFEA));
        ico.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.addView(ico, Ui.lp(22, 22));
        TextView t = Ui.text(c, label, 13, MinimSkin.tx(), false);
        b.addView(t, Ui.lpm(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 0, 7, 0, 0, 0));
        b.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (listener == null) return;
                if (which == 0) listener.onOpenNav();
                else if (which == 1) listener.onGoHome();
                else listener.onGoCompany();
            }
        });
        return b;
    }

    public void setListener(Listener l) {
        listener = l;
    }

    private int s(float base) {
        return (int) (base * sc + 0.5f);
    }

    /** 展开时整体放大 1.22（对齐原型 .cbody scale；数值近似）。 */
    public void setExpanded(boolean exp) {
        if (expanded == exp) return;
        expanded = exp;
        sc = exp ? 1.22f : 1f;
        applySizes();
        requestLayout();
    }

    private void applySizes() {
        /* v1.9.20：极简页铺满整屏后卡片变高，整体放大并减少顶部留白 */
        arrow.setLayoutParams(Ui.lp(s(108), s(108)));
        nvMain.setMinimumHeight(s(140));
        speed.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, s(96));
        speedUnit.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, s(18));
        dist.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, s(40));
        roadName.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, s(17));
        uiSize(hldRow, s(NavZone.LEFT_CARD_W), s(58));
        Ui.margin(hldRow, s(24), s(14), s(24), 0);
        laneTip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, s(16));
        cjRemain.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, s(19));
        cjEst.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, s(19));
        uiSize(cjJy, s(24), s(24));
        /* 顶部卡从 50 上移到 20：去掉原来顶栏 66 + 卡内 50 的双重留白 */
        Ui.margin(topCard, s(24), s(20), s(24), 0);
        Ui.margin(cjBar, s(24), s(14), s(24), 0);
        Ui.margin(quickRow, s(20), s(14), s(20), s(22));
        Ui.margin(tmcBar, s(35), s(8), s(35), s(10));
        for (int i = 0; i < quickRow.getChildCount(); i++) {
            View b = quickRow.getChildAt(i);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) b.getLayoutParams();
            if (lp != null) {
                lp.height = s(52);
                b.setLayoutParams(lp);
            }
        }
        updateLaneSizes();
    }

    private void updateLaneSizes() {
        boolean compact = laneRow.getLaneCount() > 5;
        int rowHeight = s(compact ? 48 : 58);
        android.view.ViewGroup.LayoutParams params = laneRow.getLayoutParams();
        if (params.height != rowHeight) {
            params.height = rowHeight;
            laneRow.setLayoutParams(params);
        }
        laneRow.setIconSize(s(compact ? 40 : 50), sc);
    }

    private static void uiSize(View v, int w, int h) {
        android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp != null) {
            lp.width = w;
            lp.height = h;
            v.setLayoutParams(lp);
        }
    }

    /** 每秒由 HomeScreen.updateNav 驱动。 */
    public void update(DataHub hub) {
        DataHub.Guide g = hub.guide;
        /* v2.1.6：导航/巡航状态改由 DataHub 统一判定（原先与卡片页各写一份）。 */
        boolean nav = hub.navigating();
        boolean cruise = hub.cruising();
        int sp = hub.car.speed >= 0 ? hub.car.speed : (g.fresh() ? g.curSpeed : -1);

        if (nav) {
            arrow.setVisibility(VISIBLE);
            textsCol.setVisibility(VISIBLE);
            spdWrap.setVisibility(GONE);
            int icon = g.newIcon >= 0 ? g.newIcon : g.icon;
            int res = MinimAssets.turn(icon);
            if (res != lastArrowRes) {
                lastArrowRes = res;
                arrow.setImageResource(res);
                /* v1.0.2 补：hud_sou* 是给深色底设计的**白色**位图，
                 * 白天压在雾灰卡上等于白底白图（用户：'箭头还是白色看不清'）。
                 * 按昼夜正文色 SRC_IN 重着色——白天深色、夜间白色。
                 * 只设一次会漏掉昼夜切换，所以每次换图后都套。 */
                tintArrow();
            }
            /* v1.0.42：导航文案按输入字段缓存，避免 80ms 刷新反复拼字符串。 */
            String nextRoad = g.nextRoad == null ? "" : g.nextRoad;
            String rbTxt = com.nisalauncher.ns.ui.IconPaths.roundaboutText(icon, g.roundaboutNum);
            int h = 17;
            h = h * 31 + icon;
            h = h * 31 + g.roundaboutNum;
            h = h * 31 + g.segRemainDis;
            h = h * 31 + nextRoad.hashCode();
            if (h != navTextHash) {
                navTextHash = h;
                navDistCache = NavCard.fmtDist(g.segRemainDis) + " 后";
                StringBuilder sb = new StringBuilder();
                if (rbTxt.length() > 0) sb.append(rbTxt).append(" · ");
                if (nextRoad.length() > 0) sb.append(nextRoad);
                if (sb.length() == 0) sb.append(com.nisalauncher.ns.ui.IconPaths.turnText(icon));
                navRoadCache = sb.toString();
            }
            Ui.setText(dist, navDistCache);
            Ui.setText(roadName, navRoadCache);
        } else if (cruise) {
            /* v1.9.29：巡航态与卡片页/信息页对齐——
             * 通用直行箭头 + 大字巡航路名 + 小字「巡航中 · 车速」。 */
            arrow.setVisibility(VISIBLE);
            textsCol.setVisibility(VISIBLE);
            spdWrap.setVisibility(GONE);
            int res = MinimAssets.turn(9);
            if (res != lastArrowRes) {
                lastArrowRes = res;
                arrow.setImageResource(res);
                tintArrow();
            }
            String road = g.cruiseRoad != null && g.cruiseRoad.length() > 0 ? g.cruiseRoad : "";
            Ui.setText(dist, road.length() > 0 ? road : "巡航中");
            Ui.setText(roadName, sp >= 0 ? "巡航中 · " + sp + " km/h" : "巡航中");
        } else {
            arrow.setVisibility(GONE);
            textsCol.setVisibility(GONE);
            spdWrap.setVisibility(VISIBLE);
            Ui.setText(speed, sp >= 0 ? String.valueOf(sp) : "0");
        }

        updateLanes(hub);
        updateHld(hub);
        updateTmc(hub, nav);

        /* ch ⇄ cj 互斥（t() 实证）：导航中快捷行整排换成信息条 */
        cjBar.setVisibility(nav ? VISIBLE : GONE);
        quickRow.setVisibility(nav ? GONE : VISIBLE);
        if (nav) {
            Ui.setText(cjRemain, "剩余 " + NavCard.fmtDist(g.routeRemainDis));
            int min = g.routeRemainTime > 0 ? Math.max(1, g.routeRemainTime / 60) : -1;
            Ui.setText(cjEst, min > 0 ? "预计 " + min + " 分钟" : "");
        }
    }

    /**
     * 导航箭头按昼夜正文色重着色（v1.0.2 补）。
     *
     * <p>hud_sou1..28 是白色的 140×140 线性图标，按深色底设计。
     * 极简页昼间卡面是雾灰/浅色，白箭头直接贴上去等于看不见——用户实机反馈
     * "极简页白天导航箭头还是白色的，不好看清"。用 SRC_IN 把整枚位图
     * 统一染成昼夜正文色：白天深灰、夜间近白，观感与其它文字/图标一致。
     */
    private void tintArrow() {
        arrow.setColorFilter(MinimSkin.tx(), android.graphics.PorterDuff.Mode.SRC_IN);
    }

    private void updateLanes(DataHub hub) {
        int recommendedColor = Palette.laneAdvColor(MinimSkin.night(), MinimSkin.acc());
        laneRow.setColors(Palette.laneColor(MinimSkin.night(), MinimSkin.tx2()),
                recommendedColor, Palette.alpha(MinimSkin.tx(), 0x24));
        laneRow.setLanes(hub.laneVisible() ? hub.lanes : null);
        updateLaneSizes();
        laneRow.setVisibility(laneRow.getLaneCount() > 0 ? VISIBLE : GONE);
        String recommendation = laneRow.getRecommendation();
        Ui.setText(laneTip, recommendation);
        laneTip.setTextColor(recommendedColor);
        laneTip.setVisibility(recommendation.length() > 0 ? VISIBLE : GONE);
    }

    private void updateHld(DataHub hub) {
        hldRow.setColors(MinimSkin.panelFill(), MinimSkin.panelBrd(),
                MinimSkin.tx(), MinimSkin.tx2(), MinimSkin.acc());
        hldRow.update(hub);
    }

    private void updateTmc(DataHub hub, boolean nav) {
        DataHub.Tmc t = hub.tmc;
        if (!nav || !t.fresh() || !t.enabled || t.segs == null || t.segs.length == 0) {
            if (tmcBar.getVisibility() != GONE) {
                tmcBar.setVisibility(GONE);
                tmcBar.removeAllViews();
            }
            lastTmcHash = Integer.MIN_VALUE;
            return;
        }
        int h = 17;
        for (DataHub.TmcSeg seg : t.segs) {
            h = h * 31 + seg.status * 7 + seg.percent * 13 + seg.number;
        }
        if (h == lastTmcHash) {
            tmcBar.setVisibility(VISIBLE);
            return;
        }
        lastTmcHash = h;
        tmcBar.setVisibility(VISIBLE);
        tmcBar.removeAllViews();
        for (int i = 0; i < t.segs.length; i++) {
            DataHub.TmcSeg seg = t.segs[i];
            View v = new View(getContext());
            // v1.9.11：高德语义 0未知/1畅通/2缓行/3拥堵/4严重（依据见 TmcBarView 注释）
            // v1.9.15：s10 哨兵段（实车每帧都有）落灰，不能按 ">=4" 画成深红
            v.setBackgroundColor(seg.status == 1 ? Palette.GRN : seg.status == 2 ? Palette.AMB
                    : seg.status == 3 ? Palette.RED : seg.status == 4 ? 0xFF8B1A1A : 0xFF9AA4B2);
            tmcBar.addView(v, Ui.lp(0, 6, Math.max(1f, seg.percent)));
        }
    }
}
