package com.nisalauncher.ns.ui.home;

import com.nisalauncher.ns.data.DataHub;

/**
 * 导航卡旧的独立实现已废弃（卡片页和信息页现统一使用 {@link NavZone}），
 * 这里只保留仍在复用的两段纯文本格式化逻辑。
 */
public final class NavCard {

    private NavCard() {
    }

    /** 距离格式：<1km 用米，≥1km 用公里。 */
    public static String fmtDist(int m) {
        if (m < 0) return "—";
        if (m >= 1000) {
            /* 手动格式化，避免每秒刷新时走 String.format（车机上分配开销大）。 */
            int tenths = (m + 50) / 100;
            return (tenths / 10) + "." + (tenths % 10) + " 公里";
        }
        return m + " 米";
    }

    /** 全程剩余：「剩余 59.8 公里 · 预计 58 分钟」；没有数据返回空串。 */
    public static String routeRemainText(DataHub.Guide g) {
        if (g == null || g.routeRemainDis <= 0) return "";
        StringBuilder sb = new StringBuilder("剩余 ").append(fmtDist(g.routeRemainDis));
        if (g.routeRemainTime > 0) {
            sb.append(" · 预计 ").append(Math.max(1, g.routeRemainTime / 60)).append(" 分钟");
        }
        return sb.toString();
    }
}