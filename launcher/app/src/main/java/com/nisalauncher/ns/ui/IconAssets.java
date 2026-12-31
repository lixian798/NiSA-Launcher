package com.nisalauncher.ns.ui;

/**
 * 位图资源表：转向箭头与车道箭头。
 *
 * <p><b>转向箭头</b>：使用项目内置的 `hud_sou1..hud_sou28` 位图，
 * 按兼容协议中的 ICON 值一一对应（ICON K → hud_souK）。
 *
 * <p><b>车道箭头</b>：使用 `land_0..land_83`，与 `drive_way_lane_Back_icon` 一一对应。
 * 图标自带颜色在复杂壁纸上不易辨认，因此运行时按用途重着色；形状与抗锯齿保持不变。
 * 普通和推荐车道通过颜色区分，不再额外叠加 alpha。
 */
public final class IconAssets {

    private IconAssets() {
    }

    /* ---------- 转向箭头（高德 ICON → hud_souK，恒等映射） ---------- */

    private static final int[] HERO = new int[29];

    static {
        /* -1 = 尚未解析；按需反射查找，避免启动时一次性查 112 个资源字段。 */
        java.util.Arrays.fill(HERO, -1);
    }

    private static int hudId(int k) {
        try {
            return com.nisalauncher.ns.R.drawable.class.getField("hud_sou" + k).getInt(null);
        } catch (Throwable t) {
            try {
                return com.nisalauncher.ns.R.drawable.hud_sou9;
            } catch (Throwable t2) {
                return 0;
            }
        }
    }

    private static int heroRes(int k) {
        int res = HERO[k];
        if (res == -1) {
            res = hudId(k);
            HERO[k] = res;
        }
        return res;
    }

    /** 高德 ICON → 转向箭头位图（越界回落直行）。 */
    public static int hero(int icon) {
        /* v1.9.15：实车日志证明 ICON=8 = 直行，而 hud_sou8 是掉头 → 用 hud_sou9。
         * 证据见 IconPaths.turnText 的同名注释。 */
        if (icon == 8) icon = 9;
        if (icon >= 1 && icon < HERO.length) return heroRes(icon);
        return heroRes(9);
    }

    /* ---------- 车道箭头（drive_way_lane_Back_icon → land_N，恒等） ---------- */

    private static final int[] LANE = new int[84];

    static {
        java.util.Arrays.fill(LANE, -1);
    }

    private static int landId(int i) {
        try {
            return com.nisalauncher.ns.R.drawable.class.getField("land_" + i).getInt(null);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** backIcon 无效或资源缺失时返回 0，交给车道组件显示未知占位。 */
    public static int lane(int backIcon) {
        if (backIcon < 0 || backIcon >= LANE.length) return 0;
        int res = LANE[backIcon];
        if (res == -1) {
            res = landId(backIcon);
            LANE[backIcon] = res;
        }
        return res;
    }
}