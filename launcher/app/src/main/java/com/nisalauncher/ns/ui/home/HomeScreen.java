package com.nisalauncher.ns.ui.home;

import android.content.Context;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.util.Calendar;

import com.nisalauncher.ns.data.AppRepo;
import com.nisalauncher.ns.data.CarBtMusicBridge;
import com.nisalauncher.ns.data.Prefs;
import com.nisalauncher.ns.data.DataHub;
import com.nisalauncher.ns.ui.Ui;
import com.nisalauncher.ns.ui.minim.MinimHome;
import com.nisalauncher.ns.ui.minim.MinimPaperView;

/**
 * 主页三页容器（v1.7.0 双页，v1.9.0 加第三页极简模式）。
 *
 * 三套主页布局**左右滑动切换**：
 * <ul>
 *   <li>页 0 = 卡片式（v5 规范：出行/导航/应用三张卡 + 天气 + Dock 常驻）</li>
 *   <li>页 1 = 信息页（左上大时钟 +
 *       顶部大导航条 + 红绿灯大卡 + 车道卡 + 路况条，全部压在壁纸上）</li>
 *   <li>页 2 = 极简模式（三张全高竖卡 + 把手展开互斥 +
 *       拖卡换槽 + 长按换槽位，见 {@link MinimHome} 与根目录对齐报告）</li>
 * </ul>
 *
 * 为什么多套并存：v5 卡片式是本项目的设计规范成果，信息页式是用户熟悉的
 * 另一套信息密度更高的布局，极简式采用"少即是多"的呈现方式。
 * 滑动切换让用户自己选，不用二选一。
 *
 * 顶栏、壁纸、Dock 都在更上层，三套主页共用。
 */
public class HomeScreen extends FrameLayout {

    public interface Listener {
        /** v2.2.0：顶栏昼夜图标（原品牌文字点击）。 */
        void onToggleDayNight();
        void onHomeLockChanged(boolean locked);
        /** 状态栏开关：WiFi / 热点 / 蓝牙。 */
        void onToggle(int which, boolean on);
        /** v2.2.0：顶栏 4 个页面入口（原底部 Dock 的回调）。 */
        void onOpenHome();
        void onSwitchHomeLayout();
        void onOpenNav();
        void onOpenApps();
        void onOpenWallpaper();
        void onOpenSettings();
        void onOpenApp(String pkg, String label);
        void onSearch();
        void onGoHome();
        void onGoCompany();
        void onMusicToggle();
        void onMusicPrev();
        void onMusicNext();
        /** v1.0.12：点音乐卡 → 打开「设置 → 音乐应用」里指定的应用。 */
        void onMusicOpen();
        void onSeek(float ratio);
        void onWeatherRefresh();
        /** 极简导航卡的 X：结束高德导航（发 10010）。 */
        void onExitNav();
        /** 双页切换完成（0 卡片式 / 1 信息页式），供 Activity 记 prefs。 */
        void onPageChanged(int index);
    }

    private static final int MARGIN = 26;
    /* v2.3.0：卡片主页不再挂底部 Dock，三卡直接贴底（底距与左右 MARGIN 一致）。
     * 原来 104 = Dock 底距 16 + Dock 高 72 + 间距 16，现在那 78px 还给三卡。 */
    private static final int CARDS_BOTTOM = 26;
    /* v2.0.0：三张卡的标题行已删除，卡片高度相应缩掉 24px，不保留标题占位。 */
    private static final int CARDS_HEIGHT = 188;
    /* v1.0.6：卡片主页翻页时钟的落位（1920×720 实测坐标：x1108..1906，y165..410）。 */
    private static final int FLIP_CLOCK_W = 798;
    private static final int FLIP_CLOCK_H = 245;
    private static final int FLIP_CLOCK_TOP = 165;
    private static final int FLIP_CLOCK_RIGHT = 14;

    /**
     * v2.2.0：顶栏不再挂在 HomeScreen 里（进内页时整个 HomeScreen 会被 GONE，
     * 顶栏跟着消失）。改由 Activity 挂到 stage 层，这里只持引用做数据刷新。
     */
    private final StatusBar statusBar;
    /** v2.4.4：读「导航信息显示」两个开关。 */
    private final Prefs prefs;
    /** v1.0.12：把「指定的音乐应用」包名翻成应用名给音乐卡显示。 */
    private final AppRepo repo;
    /* 卡片宽度：导航卡有内容（导航中/巡航中）时占 1.25，完全空闲时收窄到 0.85，
     * 让出的宽度给应用卡。三张卡总权重恒为 3.25，所以出行卡宽度不受影响。
     * 目标是让有内容的卡片获得更多宽度，同时保持总权重稳定。 */
    /* v1.8.0（用户要求）：开车时导航卡要一眼看清 —— 给它最宽、应用卡缩到只露 2 个。
     * 空闲时导航卡没什么内容，把宽度让给应用卡（v1.5.0 的原有思路保留）。 */
    /* v1.0.16（用户要求）：三张卡片宽度统一，与左侧卡片 1:1:1 等宽，
     * 不再按「播放中/空闲」把音乐卡撑宽、应用卡缩窄。 */
    private static final float W_TRAVEL = 1.00f;
    private static final float W_MUSIC_ACTIVE = 1.00f;
    private static final float W_APP_ACTIVE = 1.00f;
    private static final float W_MUSIC_IDLE = 1.00f;
    private static final float W_APP_IDLE = 1.00f;

    /** 当前是不是宽音乐卡；用来避免每秒重排一次。 */
    private boolean musicWide = true;

    private final TravelCard travelCard;
    private final MusicCard musicCard;
    private final AppCard appCard;
    /** v1.0.61：卡片主页底部三卡容器（点击延伸时需要重排可见卡片与权重）。 */
    private final LinearLayout homeCards;
    /** 卡片主页展开状态：-1 全收起，0 出行 / 1 音乐 / 2 应用。 */
    private int cardExpanded = -1;
    /** 卡片主页展开方向：-1 向左吃左卡，1 向右吃右卡（中间音乐卡可由点击左右半决定）。 */
    private int cardExpandedDir;
    private float cardTapX = -1f;
    private int cardTapW;
    /** v1.0.63：卡片主页三卡位置（槽位→卡型）。0=出行 1=音乐 2=应用。 */
    private static final int CARD_TRAVEL = 0, CARD_MUSIC = 1, CARD_APP = 2;
    private final int[] cardSlots = {CARD_TRAVEL, CARD_MUSIC, CARD_APP};
    private boolean homePressing, homePickedUp, homeSwapping;
    private int homeDownSlot = -1, homeSwapTo = -1;
    private float homeDownRawX, homeDownRawY;
    private final Runnable homePickupRun = new Runnable() {
        public void run() {
            if (homePressing && isShown() && hasWindowFocus()) {
                homePickedUp = true;
            }
        }
    };
    /** v2.3.0：卡片主页的导航/巡航区（与信息页共用 NavZone）。 */
    private final NavZone navZone;
    /** v1.0.6：卡片主页右上角的翻页时钟（自带走时，不需要外部驱动）。 */
    private final FlipClockView flipClock;

    private final AppCard appCardRef;

    /* ---- 三页 ---- */
    private final View pageHome;        // 页 0：信息页式导航区 + 三张卡
    private final NavPanels pageNav;    // 页 1：信息页式
    private final MinimHome pageMinim;  // 页 2：极简模式
    /** 极简页专用浅色壁纸（只在页 2 可见，见 {@link MinimPaperView}）。 */
    private final MinimPaperView minimPaper;
    private boolean dynamicWallpaper;

    public void setDynamicWallpaper(boolean dynamic) {
        dynamicWallpaper = dynamic;
        minimPaper.setVisibility(pageIndex == 2 && !dynamic ? VISIBLE : GONE);
        minimPaper.setAlpha(0.14f);
    }

    public void refreshHomeLock() { pageMinim.refreshHomeLock(); }

    /** v1.0.15：设置里改了时钟文字颜色 → 大时钟立刻重画一帧。 */
    public void refreshClockColor() {
        if (flipClock != null) flipClock.invalidate();
        if (pageNav != null) pageNav.refreshClockColor();
    }

    public boolean isMinimBrandLongPressed() {
        return pageIndex == 2 && pageMinim.isBrandLongPressed();
    }
    /** 0 = 卡片式，1 = 信息页式，2 = 极简模式。 */
    private int pageIndex;

    public HomeScreen(Context c, AppRepo repo, Prefs prefs) {
        this(c, repo, prefs, new StatusBar(c));
    }

    /** v2.2.0：由 Activity 传入挂在 stage 层的顶栏实例。 */
    public HomeScreen(Context c, AppRepo repo, Prefs prefs, StatusBar bar) {
        super(c);
        statusBar = bar;
        this.prefs = prefs;
        this.repo = repo;

        /* ---- 极简页专用浅色壁纸：垫在最底层（顶栏之下）----
         * 全局壁纸昼间默认是暗调「日落」，白卡压上去对比生硬；极简页按原型
         * 单独画一张"晴空 + 远山"（夜间是深蓝夜空），只在本页显示。 */
        minimPaper = new MinimPaperView(c);
        minimPaper.setVisibility(GONE);
        addView(minimPaper, Ui.flpm(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT,
                Gravity.TOP, 0, 0, 0, 0));

        /* v2.2.0：顶栏由 Activity 挂到 stage 层（全页面常驻），这里不再 addView。 */

        /* ---- 页 0：信息页式导航区 + 三张卡（v2.3.0）---- */
        homeCards = Ui.row(c);
        travelCard = new TravelCard(c);
        musicCard = new MusicCard(c);
        appCard = new AppCard(c, repo, prefs);
        appCardRef = appCard;

        // 权重：音乐卡播放时最宽（原导航卡那套宽度动画原样移植过来）；
        // 应用卡是横滑列表，窄一点也能滑。
        homeCards.addView(travelCard, Ui.lp(0, LayoutParams.MATCH_PARENT, W_TRAVEL));
        homeCards.addView(musicCard, Ui.lpm(0, LayoutParams.MATCH_PARENT, W_MUSIC_ACTIVE, 18, 0, 0, 0));
        homeCards.addView(appCard, Ui.lpm(0, LayoutParams.MATCH_PARENT, W_APP_ACTIVE, 18, 0, 0, 0));

        /* v2.3.0：主页 = 导航/巡航区（与信息页共用 NavZone，绝对坐标照搬）+ 底部三卡。
         * 导航区先加（在下层），三卡后加（在上层），两者区域不重叠。 */
        FrameLayout homeBox = new FrameLayout(c);
        navZone = new NavZone(c);
        /* v1.0.13：卡片主页的大导航条（图标 + 路名三行）从顶部中央挪到左下空区 ——
         * 红绿灯灯条(底 ~151)下方、底部三卡(顶 507)上方那块空面积。
         * 用户截图实测绿框 x20..585 / y277..483：取 27,318,556×136，内容居中落在框内。
         * 信息页不受影响（不调用 setNavPlacement）。 */
        navZone.setNavPlacement(27, 318, 556, 136);
        homeBox.addView(navZone, Ui.flpm(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT,
                Gravity.TOP, 0, 0, 0, 0));
        homeBox.addView(homeCards, Ui.flpm(LayoutParams.MATCH_PARENT, CARDS_HEIGHT, Gravity.BOTTOM,
                MARGIN, 0, MARGIN, CARDS_BOTTOM));
        /* v1.0.6：翻页时钟（移植自轻澄桌面）。放在卡片主页右上角那块空白区：
         * 1920×720 车机上对应 x1108..1906 / y165..410（右距 14、上距 165、798×245），
         * 内容在盒内水平、垂直居中；右锚定，宽屏时跟着右边缘走。 */
        flipClock = new FlipClockView(c);
        homeBox.addView(flipClock, Ui.flpm(FLIP_CLOCK_W, FLIP_CLOCK_H, Gravity.TOP | Gravity.END,
                0, FLIP_CLOCK_TOP, FLIP_CLOCK_RIGHT, 0));
        pageHome = homeBox;

        /* ---- 页 1：信息页 ---- */
        pageNav = new NavPanels(c);

        /* ---- 页 2：极简模式（v1.9.0，三卡横排） ---- */
        pageMinim = new MinimHome(c, repo, prefs);

        addView(pageHome, Ui.flpm(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT,
                Gravity.TOP, 0, 0, 0, 0));
        addView(pageNav, Ui.flpm(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT,
                Gravity.TOP, 0, 0, 0, 0));
        /* v2.2.1：极简页回退到 v2.1.9 的满屏布局（四周 16px）。
         * 这一页不挂顶栏（见 HomeActivity.updateTopbarTheme），三张竖卡不再为顶栏让位。 */
        addView(pageMinim, Ui.flpm(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT,
                Gravity.TOP, 16, 16, 16, 16));
        pageNav.setVisibility(INVISIBLE);
        pageMinim.setVisibility(INVISIBLE);
        pageIndex = 0;
        statusBar.setClockVisible(true);

        /* v2.4.4：按设置里的开关初始化两个主页的导航信息显示。 */
        applyNavInfoSwitches();

        /* v1.0.61：卡片主页底部三卡点击左右延伸（恢复上次展开状态），并绑定点击。 */
        loadCardSlots();
        cardExpanded = prefs.getCardExpand();
        if (cardExpanded < -1 || cardExpanded > 2) cardExpanded = -1;
        cardExpandedDir = prefs.getCardExpandDir();
        normalizeHomeExpandDir();
        bindHomeCardTaps();
        layoutHomeCards();
    }

    /** v1.0.61：卡片主页点击延伸——边缘卡只能朝内延伸，中间音乐卡按点击左/右半决定方向。 */
    private void normalizeHomeExpandDir() {
        if (cardExpanded < 0) {
            cardExpandedDir = 0;
        } else if (cardExpanded == 0) {
            cardExpandedDir = 1;
        } else if (cardExpanded == 2) {
            cardExpandedDir = -1;
        } else if (cardExpandedDir != -1 && cardExpandedDir != 1) {
            cardExpandedDir = 1;
        }
    }

    /** v1.0.63：从 Prefs 读卡片主页三卡顺序（兼容旧数据/去重，异常回默认）。 */
    private void loadCardSlots() {
        String s = prefs.getCardSlots();
        int[] def = {CARD_TRAVEL, CARD_MUSIC, CARD_APP};
        int[] parsed = new int[3];
        boolean ok = false;
        if (s != null && s.length() > 0) {
            String[] parts = s.split(",");
            boolean[] used = new boolean[3];
            ok = parts.length == 3;
            for (int i = 0; i < 3 && ok; i++) {
                try {
                    int v = Integer.parseInt(parts[i].trim());
                    if (v < 0 || v > 2 || used[v]) ok = false;
                    else {
                        parsed[i] = v;
                        used[v] = true;
                    }
                } catch (Exception e) {
                    ok = false;
                }
            }
        }
        for (int i = 0; i < 3; i++) cardSlots[i] = ok ? parsed[i] : def[i];
    }

    private void saveCardSlots() {
        if (prefs != null) {
            prefs.setCardSlots(cardSlots[0] + "," + cardSlots[1] + "," + cardSlots[2]);
        }
    }

    private View homeCardByType(int type) {
        return type == CARD_TRAVEL ? travelCard : (type == CARD_MUSIC ? musicCard : appCard);
    }

    private int homeIndexOfCard(View card) {
        for (int i = 0; i < 3; i++) {
            if (homeCardByType(cardSlots[i]) == card) return i;
        }
        return -1;
    }

    private View homeCardAt(int slot) {
        return homeCardByType(cardSlots[slot]);
    }

    /** 与极简页同一套规则：展开卡吃掉一侧相邻槽并隐藏那张卡，全收起显示三张。 */
    private int[] homeVisibleSlots() {
        if (cardExpanded == 0) return new int[]{0, 2};
        if (cardExpanded == 1) return cardExpandedDir < 0 ? new int[]{1, 2} : new int[]{0, 1};
        if (cardExpanded == 2) return new int[]{0, 2};
        return new int[]{0, 1, 2};
    }

    private void layoutHomeCards() {
        int[] vis = homeVisibleSlots();
        boolean expMode = cardExpanded >= 0;
        homeCards.removeAllViews();
        for (int i = 0; i < vis.length; i++) {
            int slot = vis[i];
            View v = homeCardAt(slot);
            float w;
            if (expMode) {
                w = slot == cardExpanded ? 2f : 1f;
            } else {
                int type = cardSlots[slot];
                if (type == CARD_TRAVEL) {
                    w = W_TRAVEL;
                } else if (type == CARD_MUSIC) {
                    w = musicWide ? W_MUSIC_ACTIVE : W_MUSIC_IDLE;
                } else {
                    w = musicWide ? W_APP_ACTIVE : W_APP_IDLE;
                }
            }
            LinearLayout.LayoutParams lp =
                    new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, w);
            if (i > 0) lp.leftMargin = 18;
            homeCards.addView(v, lp);
        }
    }

    private void setCardExpanded(int idx, int dir) {
        cardExpanded = idx;
        cardExpandedDir = dir;
        normalizeHomeExpandDir();
        if (prefs != null) {
            prefs.setCardExpand(cardExpanded);
            prefs.setCardExpandDir(cardExpandedDir);
        }
        layoutHomeCards();
    }

    private void onHomeCardTap(int slot, float localX, int width) {
        if (slot < 0) return;
        if (cardExpanded == slot) {
            setCardExpanded(-1, 0);
            return;
        }
        int dir = 1;
        if (slot == 1) {
            dir = (width > 0 && localX >= 0f && localX < width / 2f) ? -1 : 1;
        }
        setCardExpanded(slot, dir);
    }

    /** 点击位置换算成卡片内坐标（用 DOWN 时的屏幕 x 与卡片屏幕 left）。 */
    private float homeTapLocalX(View card) {
        if (card == null) return -1f;
        int[] loc = new int[2];
        card.getLocationOnScreen(loc);
        return homeDownRawX - loc[0];
    }

    private void bindHomeCardTaps() {
        travelCard.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (homePickedUp || homeSwapping) return;
                int slot = homeIndexOfCard(travelCard);
                onHomeCardTap(slot, homeTapLocalX(travelCard), travelCard.getWidth());
            }
        });
        musicCard.setClickable(true);
        musicCard.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (homePickedUp || homeSwapping) return;
                int slot = homeIndexOfCard(musicCard);
                onHomeCardTap(slot, homeTapLocalX(musicCard), musicCard.getWidth());
            }
        });
        OnClickListener appTap = new OnClickListener() {
            public void onClick(View v) {
                if (homePickedUp || homeSwapping) return;
                int slot = homeIndexOfCard(appCard);
                onHomeCardTap(slot, homeTapLocalX(appCard), appCard.getWidth());
            }
        };
        appCard.setCardTapListener(appTap);
    }

    /* ---------- v1.0.63：卡片主页三卡长按拾起、横向拖动换位 ---------- */

    private int homeSlopSq() {
        int slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
        return slop * slop;
    }

    /** 屏幕坐标命中的卡片槽位；不在三卡区域返回 -1。 */
    private int homeCardAtRaw(float rawX, float rawY) {
        if (homeCards == null || homeCards.getVisibility() != VISIBLE) return -1;
        int[] loc = new int[2];
        homeCards.getLocationOnScreen(loc);
        float x = rawX - loc[0];
        float y = rawY - loc[1];
        if (x < 0 || y < 0 || x > homeCards.getWidth() || y > homeCards.getHeight()) return -1;
        for (int i = 0; i < 3; i++) {
            View v = homeCardAt(i);
            if (v.getParent() != homeCards) continue;   // 展开时被隐藏/移除的卡不参与
            if (x >= v.getLeft() && x <= v.getRight()
                    && y >= v.getTop() && y <= v.getBottom()) {
                return i;
            }
        }
        return -1;
    }

    private void resetHomePickup() {
        homePressing = false;
        removeCallbacks(homePickupRun);
        homePickedUp = false;
        homeSwapping = false;
        homeDownSlot = -1;
        homeSwapTo = -1;
        for (int i = 0; i < 3; i++) {
            View v = homeCardByType(i);
            if (v != null) v.setAlpha(1f);
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (pageIndex != 0) {
            return super.onInterceptTouchEvent(ev);
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                resetHomePickup();
                homeDownRawX = ev.getRawX();
                homeDownRawY = ev.getRawY();
                if (cardExpanded >= 0) return false;   // 展开态不参与换位
                homeDownSlot = homeCardAtRaw(homeDownRawX, homeDownRawY);
                homePressing = homeDownSlot >= 0;
                if (homePressing) {
                    removeCallbacks(homePickupRun);
                    postDelayed(homePickupRun,
                            android.view.ViewConfiguration.getLongPressTimeout());
                }
                return false;      // 轻点仍交给卡片/子控件
            case MotionEvent.ACTION_MOVE:
                if (homePickedUp) return true;
                if (homePressing) {
                    float dx = ev.getRawX() - homeDownRawX;
                    float dy = ev.getRawY() - homeDownRawY;
                    if (dx * dx + dy * dy > homeSlopSq()) {
                        homePressing = false;
                        removeCallbacks(homePickupRun);
                    }
                }
                return false;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (homePickedUp) return true;
                resetHomePickup();
                return false;
            default:
                return false;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                if (homePickedUp && !homeSwapping && homeDownSlot >= 0) {
                    float dx = ev.getRawX() - homeDownRawX;
                    float dy = ev.getRawY() - homeDownRawY;
                    if (Math.abs(dx) > 24 && Math.abs(dx) > Math.abs(dy) * 1.2f) {
                        startHomeSwap();
                    }
                }
                if (homeSwapping) homeSwapMove(ev.getRawX());
                return homeSwapping || homePickedUp;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (homeSwapping) homeSwapEnd();
                resetHomePickup();
                return true;
            default:
                return homePickedUp;
        }
    }

    private void startHomeSwap() {
        homeSwapping = true;
        homeSwapTo = homeDownSlot;
        View v = homeCardAt(homeDownSlot);
        if (v != null) v.setAlpha(0.55f);
    }

    private void homeSwapMove(float rawX) {
        int[] loc = new int[2];
        homeCards.getLocationOnScreen(loc);
        float x = rawX - loc[0];
        int best = homeDownSlot;
        float bd = Float.MAX_VALUE;
        for (int i = 0; i < 3; i++) {
            View v = homeCardAt(i);
            if (v.getParent() != homeCards) continue;
            float cx = (v.getLeft() + v.getRight()) / 2f;
            float d = Math.abs(x - cx);
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        homeSwapTo = best;
    }

    private void homeSwapEnd() {
        if (homeDownSlot >= 0) {
            View v = homeCardAt(homeDownSlot);
            if (v != null) v.setAlpha(1f);
        }
        if (homeSwapTo >= 0 && homeDownSlot >= 0 && homeSwapTo != homeDownSlot) {
            int a = cardSlots[homeDownSlot];
            cardSlots[homeDownSlot] = cardSlots[homeSwapTo];
            cardSlots[homeSwapTo] = a;
            if (cardExpanded == homeDownSlot) cardExpanded = homeSwapTo;
            else if (cardExpanded == homeSwapTo) cardExpanded = homeDownSlot;
            normalizeHomeExpandDir();
            saveCardSlots();
            if (prefs != null) {
                prefs.setCardExpand(cardExpanded);
                prefs.setCardExpandDir(cardExpandedDir);
            }
            layoutHomeCards();
        }
        homeSwapTo = -1;
    }

    public void setListener(final Listener l) {
        listener = l;
        pageNav.setListener(new NavPanels.Listener() {
            public void onOpenNav() {
                l.onOpenNav();
            }
        });
        pageMinim.setListener(new MinimHome.Listener() {
            public void onOpenNav() {
                l.onOpenNav();
            }
            public void onGoHome() {
                l.onGoHome();
            }
            public void onGoCompany() {
                l.onGoCompany();
            }
            public void onOpenApp(AppRepo.Entry e) {
                l.onOpenApp(e.pkg, e.label);
            }
            public void onMusicToggle() {
                l.onMusicToggle();
            }
            public void onMusicPrev() {
                l.onMusicPrev();
            }
            public void onMusicNext() {
                l.onMusicNext();
            }
            public void onWeatherRefresh() {
                l.onWeatherRefresh();
            }
            public void onExitNav() {
                l.onExitNav();
            }
            /** 极简卡里的品牌点击：同样走昼夜切换。 */
            public void onBrandClick() {
                l.onToggleDayNight();
            }
            public void onHomeLockChanged(boolean locked) {
                l.onHomeLockChanged(locked);
            }
        });
        statusBar.setListener(new StatusBar.Listener() {
            public void onHome() { l.onOpenHome(); }
            public void onApps() { l.onOpenApps(); }
            public void onWallpaper() { l.onOpenWallpaper(); }
            public void onSettings() { l.onOpenSettings(); }
            public void onSwitchHomeLayout() { l.onSwitchHomeLayout(); }
            public void onToggleDayNight() { l.onToggleDayNight(); }
            public void onToggle(int which, boolean on) { l.onToggle(which, on); }
        });
        travelCard.setListener(new TravelCard.Listener() {
            public void onSearch() {
                l.onSearch();
            }

            public void onHome() {
                l.onGoHome();
            }

            public void onCompany() {
                l.onGoCompany();
            }

            public void onWeatherRefresh() {
                l.onWeatherRefresh();
            }
        });
        navZone.setListener(new NavZone.Listener() {
            public void onOpenNav() {
                l.onOpenNav();
            }
        });
        musicCard.setListener(new MusicCard.Listener() {
            public void onMusicPrev() {
                l.onMusicPrev();
            }

            public void onMusicToggle() {
                l.onMusicToggle();
            }

            public void onMusicNext() {
                l.onMusicNext();
            }

            public void onMusicOpen() {
                l.onMusicOpen();
            }
        });
        appCard.setListener(new AppCard.Listener() {
            public void onAll() {
                l.onOpenApps();
            }

            public void onApp(AppRepo.Entry e) {
                l.onOpenApp(e.pkg, e.label);
            }
        });
    }

    /* ---------- 数据驱动 ---------- */

    public StatusBar status() {
        return statusBar;
    }

    /** v2.5.0：壁纸上半屏偏亮 → 两个主页的导航区大字切深色。 */
    public void setNavTextLight(boolean light) {
        navZone.setTextLight(light);
        pageNav.setNavTextLight(light);
    }

    /**
     * v2.4.4：设置页两个开关分别控制两个主页的导航/巡航信息区。
     * @see com.nisalauncher.ns.data.Prefs#getNavInfoOn(int)
     */
    public void applyNavInfoSwitches() {
        if (prefs == null) return;
        navZone.setUserEnabled(prefs.getNavInfoOn(0));       // 卡片主页
        pageNav.setNavInfoEnabled(prefs.getNavInfoOn(1));    // 信息页
    }

    /** 常用应用改了之后重排首页应用卡（卡片主页 + 极简主页都要）。 */
    public void refreshApps() {
        if (appCardRef != null) appCardRef.refresh();
        pageMinim.refreshApps();
        cachedMusicPkg = null;   // 应用列表变化后，音乐应用名缓存失效
    }

    /** 昼夜切换后重刷极简页（MinimSkin 色值在构造期读取，需要重建）。 */
    public void refreshMinimTheme() {
        pageMinim.rebuild();
        if (pageIndex == 2) pageMinim.onShown();
        minimPaper.invalidate();
    }

    /** v1.0.23：设置里改了极简卡片透明度后即时刷三张卡。 */
    public void applyMinimCardAlpha() {
        if (pageMinim != null) pageMinim.applyCardAlpha();
    }

    /** v1.0.62：设置里改了极简歌词大小/颜色后即时刷新。 */
    public void applyMinimLyricStyle() {
        if (pageMinim != null) pageMinim.applyLyricStyle();
    }

    /** v2.3.0：宽度动画的判据从"导航中有内容"改成"有没有音乐在放"。
     *  用户要求保持原来那套逻辑一致：有内容 → 1.85，没内容 → 0.85。 */
    private boolean musicActive(DataHub hub) {
        /* v2.8.0：改读 hub.now（当前音源槽），并排除音源为空的情况。
         * 只看 hasData() 的话，接线 USB 槽之后即使正在听 FM 也会误判"有音乐在放"，
         * 导致音乐卡的宽度动画被白白触发。 */
        DataHub.Music m = hub.now;
        return m != null && m.hasData() && hub.currentSource() != 0;
    }

    /**
     * 切换音乐卡/应用卡的宽度分配（原 applyNavWidth，逻辑一字未改）。
     *
     * 只在状态真的变了才动——updateNav 是每秒调一次的，
     * 不加这道判断会变成每秒重排一次布局。
     */
    private void applyMusicWidth(boolean wide) {
        if (wide == musicWide) return;
        musicWide = wide;
        musicCard.setCompact(!wide);
        if (cardExpanded >= 0) return;   // 展开态宽度由点击延伸决定，收起时再按最新 musicWide 恢复
        setWeight(musicCard, wide ? W_MUSIC_ACTIVE : W_MUSIC_IDLE);
        setWeight(appCard, wide ? W_APP_ACTIVE : W_APP_IDLE);
    }

    private static void setWeight(View v, float w) {
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
        lp.weight = w;
        v.setLayoutParams(lp);
    }

    /**
     * 顶栏时间 + 完整日期星期；信息页式主页的时钟用 date/week 分开传，
     * 免得"周四"在日期串里再出现一次。
     *
     * <p>v1.0.10：顶栏不再显示时间（卡片主页的大时钟已经精确到秒），
     * 日期前补年份、星期后补农历，形如「2026年12月24日 周四 农历冬月十六」。
     */
    public void updateClock(String hhmm, String dateOnly, String week) {
        Calendar now = clockCal;
        now.setTimeInMillis(System.currentTimeMillis());
        int dayKey = now.get(Calendar.YEAR) * 1000 + now.get(Calendar.DAY_OF_YEAR);
        if (dayKey != clockDayKey) {
            /* v1.0.42：日期/星期/农历一天只变一次，原来每秒重算一遍农历换算。 */
            clockDayKey = dayKey;
            String lunar = com.nisalauncher.ns.data.LunarUtil.getLunarText(now);
            clockDateLine = now.get(Calendar.YEAR) + "年" + dateOnly + " " + week
                    + (lunar.length() > 0 ? " 农历" + lunar : "");
        }
        statusBar.setClock(hhmm, clockDateLine);
        /* v1.9.29：只更新当前可见页，隐藏页在切页时由 onPageChanged 的 refresh 补齐。 */
        if (pageIndex == 1) {
            /* 信息页时间卡片精确到秒（HH:mm:ss），每秒 tick 刷新一次。 */
            int sec = now.get(Calendar.SECOND);
            pageNav.setClock(hhmm + ":" + (sec < 10 ? "0" : "") + sec, week, dateOnly);
        } else if (pageIndex == 2) pageMinim.updateClock(hhmm, dateOnly, week);
    }

    private final Calendar clockCal = Calendar.getInstance();
    private int clockDayKey = -1;
    private String clockDateLine = "";

    /** 连接状态每秒刷新；档位/车速已从顶栏移除，不再做无用的规则推导。 */
    public void updateCar(DataHub hub) {
        bindConn(hub);
    }

    /**
     * 连接状态：三个开关按真实状态点亮。
     * 蓝牙额外看"有没有音乐数据在流"——本车 isEnabled() 在蓝牙音乐播放时会报 false。
     * v2.1.2：手机连接胶囊已删（本车蓝牙连接状态上报不可信，恒显"未连接"）。
     */
    private void bindConn(DataHub hub) {
        DataHub.Conn c = hub.conn;
        boolean btConnected = c.phoneConnected || hub.isBtMusicConnected();
        statusBar.setToggle(StatusBar.TOGGLE_WIFI, c.wifi);
        statusBar.setToggle(StatusBar.TOGGLE_HOTSPOT, c.hotspot);
        statusBar.setToggle(StatusBar.TOGGLE_BLUETOOTH, c.bluetooth || btConnected);
    }

    /** 出行卡 + 极简天气应用卡的天气（Dock 的音乐在 Activity 里，不在这里）。 */
    public void updateWeather(DataHub hub) {
        /* v2.1.0：信息主页左上角的大时钟块换成天气（顶栏时间/日期保持原样）。 */
        pageNav.setWeather(hub.weather);
        if (pageIndex == 0) travelCard.update(hub);
        else if (pageIndex == 2) pageMinim.updateWeather(hub);
    }

    /** 极简音乐卡（Activity 的 refresh 每秒驱动，与 Dock 同源数据）。 */
    public void updateMusic(DataHub hub) {
        /* v2.3.0：卡片主页的音乐卡也在这里刷新（Dock 在主页已隐藏）。 */
        if (pageIndex == 0) {
            musicCard.setMusicAppLabel(musicAppLabel());
            musicCard.update(hub);
            applyMusicWidth(musicActive(hub));
        } else if (pageIndex == 2) {
            pageMinim.updateMusic(hub);
        }
    }

    /** 设置里指定的音乐应用名；未指定/已卸载返回 ""。v1.0.42：按包名缓存，避免每秒查包名。 */
    private String musicAppLabel() {
        String pkg = prefs != null ? prefs.getMusicApp() : "";
        if (pkg == null) pkg = "";
        if (pkg.equals(cachedMusicPkg)) return cachedMusicLabel;
        String label = "";
        if (pkg.length() > 0) {
            if (CarBtMusicBridge.PKG_BT.equals(pkg)) {
                cachedMusicPkg = pkg;
                cachedMusicLabel = CarBtMusicBridge.LABEL_BT;
                return cachedMusicLabel;
            }
            boolean found = false;
            if (repo != null) {
                for (AppRepo.Entry e : repo.apps()) {
                    if (pkg.equals(e.pkg)) {
                        label = e.label;
                        found = true;
                        break;
                    }
                }
            }
            if (!found) {
                try {
                    android.content.pm.PackageManager pm = getContext().getPackageManager();
                    label = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
                } catch (Throwable t) {
                    label = "";
                }
            }
        }
        cachedMusicPkg = pkg;
        cachedMusicLabel = label;
        return label;
    }

    private String cachedMusicPkg;
    private String cachedMusicLabel = "";

    /** v2.0.0：顶栏 km/h 后面的定位城市（跟随天气城市）。 */
    public void updateLocation(DataHub hub) {
        DataHub.Weather w = hub.weather;
        statusBar.setLocation(w.usable() ? w.city : "");
    }

    /** 状态胶囊（规范 §11）：导航中绿 / 巡航中蓝 / 无状态隐藏。
     *  v2.1.6：判据收到 DataHub，不再自己写一份。 */
    public void updateCapsule(DataHub hub) {
        statusBar.setCapsule(hub.navigating() ? 1 : hub.cruising() ? 2 : 0);
    }

    public void updateNav(DataHub hub) {
        /* v1.9.29：只刷新当前可见主页。原来三套主页的导航卡每秒全部更新，
         * 两张 NavCard/MinimNavCard 每次还重建车道/路况 View，是导航卡顿的主因。
         * v2.3.0：卡片主页改用与信息页同一个 NavZone。 */
        if (pageIndex == 0) {
            navZone.updateNav(hub);
        } else if (pageIndex == 1) {
            pageNav.updateNav(hub);
        } else {
            pageMinim.updateNav(hub);
        }
    }

    /* ================= 三页切换 ================= */
    /* 手势在 HomeActivity.dispatchTouchEvent 里做（那里一定收得到事件）。
     * 原来放在本类的 onInterceptTouchEvent 里，会被子 View 挡住——
     * 信息页那片铺满的 NavPanels 尤其明显，实测"左滑进得去、右滑回不来"。 */

    public int pageIndex() {
        return pageIndex;
    }

    /**
     * 极简页是否正在"长按拾起某张卡"。
     *
     * 拾起之后横向拖动 = 换槽位，这时 Activity 的翻页手势必须让路：翻页阈值
     * （10% 屏宽）比换卡阈值（56px）大，不让路的话一次横滑会"既翻页又换卡"
     * （2026-10-16 在测试机上实测到，测试时误把音乐卡和天气卡换了位置）。
     */
    public boolean isPickingUpCard() {
        if (pageIndex == 2) return pageMinim.isPickingUp();
        if (pageIndex == 0) return homePickedUp || homeSwapping;
        return false;
    }

    /**
     * v2.9.2：触点是否落在卡片页的应用条里、且该方向还能继续滑 app。
     * 翻页手势在 Activity 的 dispatchTouchEvent 里全屏监听，应用条横滑选 app
     * 会被它抢走翻页（用户实测"选 app 变翻页"）——让路判断见 {@link AppCard#canSwipeAppsAt}。
     */
    public boolean canSwipeAppsAt(float rawX, int dir) {
        return pageIndex == 0 && appCard.canSwipeAppsAt(rawX, dir);
    }

    /** 页序：0 卡片式（导航区+三卡）/ 1 信息页式 / 2 极简模式。 */
    private View pageAt(int i) {
        return i == 2 ? pageMinim : i == 1 ? pageNav : pageHome;
    }

    /** 切到指定页（0..2）。v1.9.29 起为**即时切换**，不再做交叉淡入淡出。 */
    public void setPage(int index, boolean animate) {
        if (index < 0 || index > 2) index = 0;
        boolean changed = index != pageIndex
                || pageAt(index).getVisibility() != VISIBLE;

        /* v1.9.29：确定性状态切换。
         * 原实现给每个被隐藏的页面挂 withEndAction(lambda 捕获 keep)，连续滑动时
         * 旧动画的 endAction 会把新的目标页设成 GONE，或留下 alpha=0 的页面盖在上面，
         * 表现就是"有概率显示不全 / 点了没反应"。这里先 cancel 所有动画、alpha 归一化，
         * 再一次性定最终可见性；不做双页叠画，i.MX6 上切页也轻得多。
         *
         * 隐藏页用 INVISIBLE 而不是 GONE：保持已测量/已布局，切回来第一帧就是完整的，
         * 不会再在动画开始的那一帧才做全量 measure/layout。 */
        for (int i = 0; i < 3; i++) {
            View v = pageAt(i);
            v.animate().cancel();
            v.setAlpha(1f);
            v.setVisibility(i == index ? VISIBLE : INVISIBLE);
        }
        pageIndex = index;

        /* v2.2.0：顶栏常驻所有页面。极简页浅色纸底的深浅切换由 Activity 在
         * showPage/onPageChanged 里调 statusBar.setLightMode()。 */
        minimPaper.setVisibility(index == 2 && !dynamicWallpaper ? VISIBLE : GONE);
        minimPaper.setAlpha(0.14f);

        /* v2.0.0：用户要求信息主页的顶栏也和卡片主页一致，时间不再隐藏。 */
        statusBar.setClockVisible(true);

        /* 极简页的应用网格在页面不可见时不会重建，显示时补一次。 */
        if (index == 2) pageMinim.onShown();

        /* v1.0.25：投屏卡只在信息页（页 1）可见时拉流，切走即断开。 */
        if (pageNav != null) pageNav.setMirrorActive(index == 1);

        if (listener != null && changed) listener.onPageChanged(pageIndex);
    }

    /** v1.0.25：Activity 前后台切换时同步投屏卡拉流。 */
    public void onMirrorResume() {
        if (pageNav != null) pageNav.onMirrorResume();
    }

    public void onMirrorPause() {
        if (pageNav != null) pageNav.onMirrorPause();
    }

    /** 供外部（Dock/手势）调用：三页循环。 */
    public void togglePage() {
        setPage((pageIndex + 1) % 3, true);
    }

    private Listener listener;

}
