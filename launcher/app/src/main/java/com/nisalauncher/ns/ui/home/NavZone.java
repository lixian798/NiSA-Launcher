package com.nisalauncher.ns.ui.home;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.nisalauncher.ns.data.DataHub;
import com.nisalauncher.ns.ui.IconAssets;
import com.nisalauncher.ns.ui.IconPaths;
import com.nisalauncher.ns.ui.LaneStripView;
import com.nisalauncher.ns.ui.Palette;
import com.nisalauncher.ns.ui.StrokeTextView;
import com.nisalauncher.ns.ui.Ui;

/**
 * v2.3.0：信息页的「导航 / 巡航」区，抽成独立组件。
 *
 * <p>原来这一整块写死在 {@link NavPanels} 里（信息主页专用）。v2.3.0 之后
 * <b>卡片主页也要同一套导航区</b>，所以把它独立出来，两处共用同一个类 ——
 * 版式、坐标、门控逻辑只有一份，改动不会出现"主页和信息页不一样"。
 *
 * <p>坐标与尺寸全部由界面基准值 ×2/3（本项目 1280×720 设计空间）得到，
 * 导航文字与电子眼保留原坐标，左侧内容使用竖列自动收拢：
 * <pre>
 *   左侧竖列    x26 y76  宽320；横排灯条高75
 *   大导航条    x347 y68  907×136（图标框 85，动作 38 号，距离/剩余 21 号）
 *   电子眼卡    y204 水平居中，21 号，红边
 *   车道卡      在灯条下留12间距；信息页天气在可见内容下留14间距
 * </pre>
 *
 * <p>不含时钟/天气 —— 那两块留在 {@link NavPanels}（信息页专用）。
 */
public class NavZone extends FrameLayout {

    public interface Listener {
        void onOpenNav();
    }

    /* ---------- 界面基准坐标（1920×1080 空间）→ 本项目（×2/3） ---------- */
    private static final float S = 2f / 3f;

    /** 本项目状态栏高度；信息页内容从状态栏（72）下方开始。 */
    private static final int TOP = 60;

    private static final int LEFT_X = (int) (40 * S);              // 27
    private static final int LAMP_H = 75;
    public static final int TOP_ROW_Y = TOP + (int) (24 * S);     // 76
    private static final int NAV_Y = TOP + (int) (12 * S);         // 68
    private static final int ROW2_Y = TOP + (int) (216 * S);       // 204
    private static final int NAV_X = (int) (520 * S);              // 347
    private static final int NAV_W = (int) (1360 * S);             // 907
    private static final int NAV_H = (int) (204 * S);              // 136
    private static final int LANE_W = (int) (480 * S);             // 320
    /** 左侧卡片统一宽度：原 320 放大 32% ≈ 422，天气卡与红绿灯卡共用。 */
    public static final int LEFT_CARD_W = Math.round(LANE_W * 1.32f);

    private static final int TS_NAV_ACT = (int) (58 * S);          // 38
    private static final int TS_NAV_DIST = (int) (32 * S);         // 21
    private static final int TS_INFO = (int) (32 * S);             // 21
    private static final int TS_LANE_TIP = (int) (32 * S);         // 21

    private final ImageView navIcon;
    /** v2.4.0：导航条整块（空闲时隐藏）。 */
    private final LinearLayout navStrip;
    /** 导航文字列（v1.0.2 方案 B：白字+深描边，不再挂衬底框）。 */
    private LinearLayout navTxt;
    /** 方案 B：三行导航文字是描边控件，仍是普通 TextView。 */
    private final StrokeTextView navAct, navDist, navRemain;
    private final TrafficSignalStrip lamp;
    private final LinearLayout leftStack;
    private View leftFooter;
    private final LinearLayout laneBox;
    private final LaneStripView laneRow;
    private final TextView laneTip;
    private final TmcBarView tmcBar;

    private Listener listener;
    private int lastNavIconRes = Integer.MIN_VALUE;
    private int lastTmcHash = Integer.MIN_VALUE;
    /* v1.0.42：导航条刷新最高 12.5 次/秒，按输入字段缓存拼好的文案。 */
    private int navTextHash = Integer.MIN_VALUE;
    private String navActCache = "", navDistCache = "";

    public NavZone(Context c) {
        super(c);

        leftStack = Ui.col(c);
        leftStack.setClipChildren(false);
        leftStack.setClipToPadding(false);
        /* v1.0.39：竖列容器放宽到 422，给放大后的天气卡留出完整宽度；
         * 红绿灯卡片与天气卡统一为 LEFT_CARD_W，车道卡保持原 LANE_W。 */
        addView(leftStack, Ui.flpm(LEFT_CARD_W, LinearLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START, LEFT_X, TOP_ROW_Y, 0, 0));
        lamp = new TrafficSignalStrip(c);
        lamp.setVisibility(GONE);
        leftStack.addView(lamp, Ui.lp(LEFT_CARD_W, LAMP_H));

        /* ---- 顶部右：大导航条（x520 y12 1360x204，图标框 128）---- */
        LinearLayout nav = Ui.row(c);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout navIconBox = Ui.frame(c);
        navIconBox.setBackground(Ui.glass((int) (34 * S), Palette.card(), Palette.CARD_BD));
        navIcon = new ImageView(c);
        navIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        navIcon.setImageResource(IconAssets.hero(9));
        navIconBox.addView(navIcon, Ui.flGravity((int) (84 * S), (int) (84 * S), Gravity.CENTER));
        nav.addView(navIconBox, Ui.lpm((int) (128 * S), (int) (128 * S), 0, 0, 0,
                (int) (26 * S), 0));

        navTxt = Ui.col(c);
        navTxt.setGravity(Gravity.CENTER_VERTICAL);
        /* v1.0.2 方案 B：白字 + 深色实心描边（用户拍板，Google Maps 标注风格）。
         * 三个导航 TextView 全部换成 StrokeTextView：白色正文永远不变，
         * 深色锐边轮廓提供任何壁纸上的对比，没有阴影光晕。
         * 副文字不再用 View alpha（会连描边一起淡化），改用 85% 白填充色。 */
        navAct = strokeText(c, "未在导航", TS_NAV_ACT, true, 0xFFFFFFFF);
        navAct.setSingleLine(true);
        navAct.setEllipsize(android.text.TextUtils.TruncateAt.END);
        navTxt.addView(navAct);
        navDist = strokeText(c, "点击进入导航", TS_NAV_DIST, false, 0xD9F2F5F9);
        navDist.setSingleLine(true);
        navDist.setEllipsize(android.text.TextUtils.TruncateAt.END);
        navTxt.addView(navDist, Ui.lpm(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, (int) (8 * S), 0, 0, 0));
        navRemain = strokeText(c, "", TS_NAV_DIST, false, 0xD9F2F5F9);
        navRemain.setSingleLine(true);
        navRemain.setEllipsize(android.text.TextUtils.TruncateAt.END);
        navRemain.setVisibility(GONE);
        navTxt.addView(navRemain, Ui.lpm(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, (int) (4 * S), 0, 0, 0));
        nav.addView(navTxt, Ui.lpm(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f, 0, 0,
                (int) (30 * S), 0));

        nav.setClickable(true);
        nav.setFocusable(true);
        nav.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (listener != null) listener.onOpenNav();
            }
        });
        addView(nav, Ui.flpm(NAV_W, NAV_H, Gravity.TOP | Gravity.START, NAV_X, NAV_Y, 0, 0));
        navStrip = nav;

        laneBox = Ui.col(c);
        laneBox.setGravity(Gravity.CENTER_HORIZONTAL);
        laneBox.setBackground(Ui.glass((int) (20 * S), Palette.card(), Palette.CARD_BD));
        laneBox.setPadding((int) (24 * S), (int) (14 * S), (int) (24 * S), (int) (16 * S));
        laneBox.setVisibility(GONE);

        laneRow = new LaneStripView(c);
        laneBox.addView(laneRow, Ui.lpm(LinearLayout.LayoutParams.MATCH_PARENT,
                (int) (120 * S), 0, (int) (10 * S), 0, 0, 0));

        tmcBar = new TmcBarView(c);
        laneBox.addView(tmcBar, Ui.lpm(LinearLayout.LayoutParams.MATCH_PARENT,
                (int) (44 * S), 0, (int) (10 * S), 0, 0, 0));

        laneTip = Ui.text(c, "", TS_LANE_TIP, Palette.TX, true);
        laneTip.setAlpha(0.75f);
        laneBox.addView(laneTip, Ui.lpm(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, (int) (6 * S), 0, 0, 0));

        leftStack.addView(laneBox, Ui.lp(LANE_W, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    /** v1.0.33：上移左侧竖列（天气卡/灯条）的顶点 y。 */
    public void setLeftStackTop(int y) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) leftStack.getLayoutParams();
        if (lp == null) return;
        lp.topMargin = y;
        leftStack.setLayoutParams(lp);
    }

    public void setLeftFooter(View footer) {
        setLeftFooter(footer, LinearLayout.LayoutParams.MATCH_PARENT);
    }

    /** v1.0.36：可指定宽度（天气卡放大 10% 时用固定宽度，左边缘仍贴 leftStack 左边不动）。 */
    public void setLeftFooter(View footer, int width) {
        if (leftFooter != null) leftStack.removeView(leftFooter);
        leftFooter = footer;
        if (footer != null) leftStack.addView(footer, Ui.lp(width,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        syncLeftStack();
    }

    private void syncLeftStack() {
        boolean hasLamp = lamp.getVisibility() == VISIBLE;
        boolean hasLanes = laneBox.getVisibility() == VISIBLE;
        setTopMargin(laneBox, hasLamp ? 12 : 0);
        if (leftFooter != null) setTopMargin(leftFooter, hasLamp || hasLanes ? 14 : 0);
    }

    private void setTopMargin(View view, int margin) {
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) view.getLayoutParams();
        if (params.topMargin == margin) return;
        params.topMargin = margin;
        view.setLayoutParams(params);
    }

    public void setListener(Listener l) {
        listener = l;
    }

    /**
     * v1.0.13：覆写大导航条（图标 + 三行文字）的位置/尺寸。
     *
     * <p>卡片主页把这块从顶部中央挪到左下空区（红绿灯灯条下方、底部三卡上方），
     * 信息页不调用，继续用默认的顶部排布。
     */
    public void setNavPlacement(int x, int y, int w, int h) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) navStrip.getLayoutParams();
        if (lp == null) return;
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.leftMargin = x;
        lp.topMargin = y;
        lp.width = w;
        lp.height = h;
        navStrip.setLayoutParams(lp);
    }

    /**
     * 导航 / 巡航 / 空闲三态 + 车道 + 红绿灯 + 路况 + 电子眼。
     *
     * <p><b>v2.4.0</b>：导航条（大图标 + 路名那块）改由状态机控制可见性 ——
     * 「进入看内容、退出看车动」：
     * <ul>
     *   <li>没开高德 → 从未激活 → 整块隐藏（不再出现「未导航 / 巡航中」占位）</li>
     *   <li>行驶中广播断流 → <b>不消失</b>（车还在动就保持最后一帧）</li>
     *   <li>车停满 10 秒 / 熄火 / 断流 3 分钟且高德明确非巡航 → 隐藏</li>
     * </ul>
     * 车道卡、红绿灯卡、路况条、电子眼卡的判据<b>一个都没动</b>，
     * 且都在本方法末尾照常每帧执行（不能因为导航条隐藏就跳过）。
     */
    public void updateNav(DataHub hub) {
        if (!userEnabled) return;          // 用户关掉了这一页的导航信息
        DataHub.Guide g = hub.guide;
        boolean navigating = hub.navigating();

        /* ---- 导航条：可见性 / 陈旧淡化，由状态机决定 ---- */
        int vis = navVisibility(hub, g);
        int wantVis = vis < 0 ? GONE : VISIBLE;
        if (navStrip.getVisibility() != wantVis) navStrip.setVisibility(wantVis);
        if (vis >= 0) {
            float wantAlpha = vis == 0 ? 0.7f : 1f;
            if (navStrip.getAlpha() != wantAlpha) navStrip.setAlpha(wantAlpha);
        }

        if (vis > 0 && navigating) {
            boolean arriving = g.icon == 15;
            String nextRoad = n(g.nextRoad);
            String curRoad = n(g.curRoad);
            String nextNextRoad = n(g.nextNextRoad);
            int icon = g.newIcon >= 0 ? g.newIcon : g.icon;
            int h = 17;
            h = h * 31 + (arriving ? 1 : 0);
            h = h * 31 + g.icon;
            h = h * 31 + icon;
            h = h * 31 + g.roundaboutNum;
            h = h * 31 + g.segRemainDis;
            h = h * 31 + nextRoad.hashCode();
            h = h * 31 + curRoad.hashCode();
            h = h * 31 + nextNextRoad.hashCode();
            if (h != navTextHash) {
                navTextHash = h;
                if (arriving) {
                    setNavIcon(IconAssets.hero(9));
                    navActCache = "即将到达 " + nextRoad;
                    String dis = fmtDis(g.segRemainDis);
                    navDistCache = dis.length() > 0 ? "前方 " + dis : "";
                } else {
                    setNavIcon(IconAssets.hero(icon));
                    String rbTxt = IconPaths.roundaboutText(icon, g.roundaboutNum);
                    navActCache = "进入 " + nextRoad + (rbTxt.length() > 0 ? " · " + rbTxt : "");
                    String dis = fmtDis(g.segRemainDis);
                    StringBuilder sb = new StringBuilder();
                    if (dis.length() > 0) sb.append("前方 ").append(dis);
                    if (curRoad.length() > 0) {
                        if (sb.length() > 0) sb.append(" · ");
                        sb.append(curRoad);
                    }
                    if (nextNextRoad.length() > 0) {
                        if (sb.length() > 0) sb.append(" · ");
                        sb.append("随后 · ").append(nextNextRoad);
                    }
                    navDistCache = sb.toString();
                }
            }
            Ui.setText(navAct, navActCache);
            Ui.setText(navDist, navDistCache);
        } else if (vis > 0) {
            /* 巡航态：有路名才更新；没有就保留上一帧，绝不写「未导航」占位。 */
            String road = g.cruiseRoadFresh() && n(g.cruiseRoad).length() > 0
                    ? g.cruiseRoad : n(g.curRoad);
            if (road.length() > 0) {
                setNavIcon(IconAssets.hero(9));
                Ui.setText(navAct, road);
                Ui.setText(navDist, "巡航中");
            }
        }

        if (vis > 0) {
            String rt = NavCard.routeRemainText(g);
            Ui.setText(navRemain, rt);
            navRemain.setVisibility(navigating && rt.length() > 0 ? VISIBLE : GONE);
        }

        /* ---- 以下三项与导航条无关：无论导航条显不显示，每帧都要跑 ---- */
        updateLanes(hub);
        updateLamp(hub);
        updateTmc(hub, navigating);
        syncLeftStack();
    }

    /* ================= v2.4.0：导航条可见性状态机 ================= */

    private static final int ST_IDLE = 0, ST_ACTIVE = 1;
    /** 内容陈旧阈值（与 Guide.fresh 的 30 秒对齐）：超过就淡化。 */
    private static final long STALE_AFTER_MS = 30000L;
    /** 车停多久才判退出（避免红灯 60 秒就把导航条收掉）。 */
    private static final long STOP_EXIT_MS = 10000L;
    /** 强退兜底：断流 3 分钟 + 高德明确说不在导航/巡航。 */
    private static final long HARD_EXIT_MS = 180000L;
    /** 低于这个车速算「没在动」。 */
    private static final int MOVE_KMH = 3;

    /* v2.4.4：用户在设置里关掉「显示导航/巡航信息」时整块不显示也不刷新。 */
    private boolean userEnabled = true;

    /** 设置页开关：整块导航区（导航条 + 红绿灯 + 车道 + 路况 + 电子眼）是否显示。 */
    public void setUserEnabled(boolean on) {
        userEnabled = on;
        if (!on) hideAll();
    }

    /** 关闭时把所有子块收掉（否则会停在最后一次可见的状态）。 */
    private void hideAll() {
        navStrip.setVisibility(GONE);
        lamp.setVisibility(GONE);
        lamp.hide();
        laneBox.setVisibility(GONE);
        tmcBar.hide();
        tmcBar.setVisibility(GONE);
        laneRow.setLanes(null);
        lastTmcHash = Integer.MIN_VALUE;
        navState = ST_IDLE;
        stoppedSince = 0;
        syncLeftStack();
    }

    /** v2.5.0：壁纸上半屏偏亮时，导航条大字切成深色（否则白字糊在浅色壁纸上）。 */
    public void setTextLight(boolean light) {
        /* v1.0.2 方案 B：白字+深描边在任何壁纸上都成立，不再按壁纸亮度切字色。
         * 方法保留（HomeActivity/信息页仍在调用），行为为空操作。 */
    }

    /**
     * 导航文字 = 白字 + 深色实心描边（v1.0.2 方案 B，用户拍板）。
     *
     * <p>演进史：v1.0.1 阴影 → v1.0.2 首版"去阴影+白框"被否 → C 方案"阴影+条带判色"
     * 仍被反馈"糊、不直观" → 用户从网页对比里选定 B（Google Maps 标注风格）。
     *
     * <p>为什么 B 能根治：描边是**实心锐边**，没有阴影的光晕扩散；
     * 深色轮廓提供与任何壁纸的对比，白色正文在任何背景上都亮；
     * 不再需要按壁纸亮度切换字色（判色错误导致的"深字压暗底"问题一并消失）。
     * 描边功率：主行 3px、副行 2px（设计空间），描边色 0xFF080C12。
     */
    private StrokeTextView strokeText(Context c, String s, float px, boolean bold, int fill) {
        StrokeTextView t = new StrokeTextView(c);
        t.setText(s);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px);
        t.setTextColor(fill);
        if (bold) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setIncludeFontPadding(false);
        /* 主行 38 号字墨高 47px（×1.5 物理），3px 描边视觉权重正好；
         * 副行 21 号字较小，2px 描边不糊成团。 */
        t.setStroke(0xFF080C12, bold ? 3f : 2f);
        return t;
    }

    private int navState = ST_IDLE;
    private long lastContentAt;
    private long stoppedSince;

    /**
     * 导航条可见性：「进入看内容，退出看车动」。
     *
     * <p>为什么不能只看广播新鲜度：高德切后台/息屏/隧道丢帧时，60021 与 10001 会断流，
     * 单一「超时即消失」的判据会让导航条在行驶中突然闪没（用户 2026-11-07 明确不接受）。
     * 这里用**双通道**：高德广播决定「进不进入」，车辆诊断通道（2 秒轮询的车速）决定
     * 「退不退出」—— 车还在跑就保持最后一帧，只是内容陈旧时轻微淡化（业界共识：
     * 可以保留最后值，但不能无声冻结）。
     *
     * @return -1 = 隐藏；0 = 保持但陈旧（文字不动、alpha 0.7）；1 = 新鲜，照常更新文字
     */
    private int navVisibility(DataHub hub, DataHub.Guide g) {
        long now = android.os.SystemClock.elapsedRealtime();

        boolean hasNav = g.fresh() && (g.icon > 0 || g.routeRemainDis > 0);
        boolean hasCruise = g.cruiseRoadFresh() && g.cruiseRoad != null && g.cruiseRoad.length() > 0;
        /* 10019 的显式状态作为第三路进入条件。
         * v2.8.0 修正：只认 15(导航中)，不再认 40(巡航)。
         * 根因：高德停车时也一直报 40，但启动头两分钟不推路名（实测 60021 每分钟仅 1 次），
         * 于是导航条整条被显示、文案却停在构造时的初始值「未在导航 / 点击进入导航」。
         * 巡航只要真有路名，会由下面的 hasCruise 触发，不受这条影响。 */
        boolean amapActive = g.amapState == 15
                && now - g.amapStateAt < 60000L;
        boolean hasContent = hasNav || hasCruise || amapActive;

        /* 车在不在动：诊断通道的实时车速（2 秒轮询）优先；
         * v2.4.3 修正：guide.curSpeed 是**最后一帧**的高德车速，断流后会一直停在旧值，
         * 不判新鲜就会把「已停车」误判成「还在跑」（实测停车 23 秒导航条仍不消失）。 */
        boolean moving = hub.car.speed >= MOVE_KMH
                || (g.fresh() && g.curSpeed >= MOVE_KMH);
        boolean accOff = hub.car.updatedMs > 0 && !hub.car.acc;

        if (hasContent) {
            navState = ST_ACTIVE;
            lastContentAt = now;
            stoppedSince = 0;
            return 1;
        }
        if (navState == ST_IDLE) return -1;

        /* ---- 已激活但没有新内容：先看车还动不动 ---- */
        if (accOff) {
            navState = ST_IDLE;
            stoppedSince = 0;
            return -1;
        }
        if (moving) {
            stoppedSince = 0;               // 车在动 → 保持，不因广播断流消失
        } else {
            if (stoppedSince == 0) stoppedSince = now;
            if (now - stoppedSince >= STOP_EXIT_MS) {
                navState = ST_IDLE;
                stoppedSince = 0;
                return -1;
            }
        }

        /* 强退兜底：断流够久，且高德明确报了「不在导航也不在巡航」。 */
        boolean amapSaysOff = g.amapState >= 0 && g.amapState != 15 && g.amapState != 40
                && now - g.amapStateAt < 60000L;
        if (now - lastContentAt >= HARD_EXIT_MS && amapSaysOff) {
            navState = ST_IDLE;
            stoppedSince = 0;
            return -1;
        }

        return now - lastContentAt >= STALE_AFTER_MS ? 0 : 1;
    }

    private void setNavIcon(int res) {
        if (res != lastNavIconRes) {
            lastNavIconRes = res;
            navIcon.setImageResource(res);
        }
    }

    private static String fmtDis(int m) {
        if (m <= 0) return "";
        if (m >= 1000) {
            /* v1.0.42：手动格式化，替代每秒几十次的 String.format（Formatter 分配重）。 */
            int tenths = (m + 50) / 100;
            return (tenths / 10) + "." + (tenths % 10) + "km";
        }
        return m + "m";
    }

    private static String n(String s) {
        return s == null ? "" : s;
    }

    private void updateLanes(DataHub hub) {
        laneRow.setColors(Palette.laneColor(), Palette.laneAdvColor(), 0x2EFFFFFF);
        laneRow.setLanes(hub.laneVisible() ? hub.lanes : null);
        laneBox.setVisibility(laneRow.getLaneCount() > 0 ? VISIBLE : GONE);
        String recommendation = laneRow.getRecommendation();
        Ui.setText(laneTip, recommendation);
        laneTip.setVisibility(recommendation.length() > 0 ? VISIBLE : GONE);
    }

    private void updateLamp(DataHub hub) {
        lamp.update(hub);
    }

    private void updateTmc(DataHub hub, boolean navigating) {
        DataHub.Tmc t = hub.tmc;
        if (!navigating || !t.fresh() || !t.enabled || t.segs == null || t.segs.length == 0) {
            tmcBar.hide();
            tmcBar.setVisibility(GONE);
            lastTmcHash = Integer.MIN_VALUE;
            return;
        }
        int n = t.segs.length;
        int h = t.residualDis;
        for (int i = 0; i < n; i++) {
            DataHub.TmcSeg seg = t.segs[i];
            h = h * 31 + seg.status * 7 + seg.percent * 13 + seg.number;
        }
        if (h == lastTmcHash) {
            tmcBar.setVisibility(VISIBLE);
            return;
        }
        lastTmcHash = h;
        int[] st = new int[n];
        float[] ra = new float[n];
        float sum = 0f;
        int worst = 0;
        for (int i = 0; i < n; i++) {
            DataHub.TmcSeg seg = t.segs[i];
            st[i] = seg.status;
            ra[i] = seg.percent > 0 ? seg.percent : Math.max(1, seg.distance);
            sum += ra[i];
            if (seg.status >= 1 && seg.status <= 4 && seg.status > worst) worst = seg.status;
        }
        if (sum <= 0f) {
            tmcBar.hide();
            tmcBar.setVisibility(GONE);
            lastTmcHash = Integer.MIN_VALUE;
            return;
        }
        tmcBar.setVisibility(VISIBLE);
        tmcBar.setSegments(st, ra, tmcTip(worst, t.residualDis));
    }

    private static String tmcTip(int worst, int residualDis) {
        String kind = worst >= 3 ? "前方拥堵" : worst == 2 ? "前方缓行" : "一路畅通";
        String d = fmtDis(residualDis);
        return d.length() > 0 ? d + " · " + kind : kind;
    }
}
