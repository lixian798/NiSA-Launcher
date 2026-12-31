package com.nisalauncher.ns.data;

import java.util.Calendar;

/**
 * 极简农历换算（1900–2099），只输出「月份 + 日期」中文，如 冬月十九、闰二月初三。
 * 数据为农历闰年/大小月位掩码，纯代码实现，不依赖系统 API。
 *
 * <p>从轻澄桌面（CarLauncher）的 LunarUtil 原样移植，给主页翻页时钟的农历行用。
 */
public final class LunarUtil {

    private static final int[] LUNAR_INFO = {
            0x04bd8, 0x04ae0, 0x0a570, 0x054d5, 0x0d260, 0x0d950, 0x16554, 0x056a0, 0x09ad0, 0x055d2,
            0x04ae0, 0x0a5b6, 0x0a4d0, 0x0d250, 0x1d255, 0x0b540, 0x0d6a0, 0x0ada2, 0x095b0, 0x14977,
            0x04970, 0x0a4b0, 0x0b4b5, 0x06a50, 0x06d40, 0x1ab54, 0x02b60, 0x09570, 0x052f2, 0x04970,
            0x06566, 0x0d4a0, 0x0ea50, 0x06e95, 0x05ad0, 0x02b60, 0x186e3, 0x092e0, 0x1c8d7, 0x0c950,
            0x0d4a0, 0x1d8a6, 0x0b550, 0x056a0, 0x1a5b4, 0x025d0, 0x092d0, 0x0d2b2, 0x0a950, 0x0b557,
            0x06ca0, 0x0b550, 0x15355, 0x04da0, 0x0a5b0, 0x14573, 0x052b0, 0x0a9a8, 0x0e950, 0x06aa0,
            0x0aea6, 0x0ab50, 0x04b60, 0x0aae4, 0x0a570, 0x05260, 0x0f263, 0x0d950, 0x05b57, 0x056a0,
            0x096d0, 0x04dd5, 0x04ad0, 0x0a4d0, 0x0d4d4, 0x0d250, 0x0d558, 0x0b540, 0x0b6a0, 0x195a6,
            0x095b0, 0x049b0, 0x0a974, 0x0a4b0, 0x0b27a, 0x06a50, 0x06d40, 0x0af46, 0x0ab60, 0x09570,
            0x04af5, 0x04970, 0x064b0, 0x074a3, 0x0ea50, 0x06b58, 0x055c0, 0x0ab60, 0x096d5, 0x092e0,
            0x0c960, 0x0d954, 0x0d4a0, 0x0da50, 0x07552, 0x056a0, 0x0abb7, 0x025d0, 0x092d0, 0x0cab5,
            0x0a950, 0x0b4a0, 0x0baa4, 0x0ad50, 0x055d9, 0x04ba0, 0x0a5b0, 0x15176, 0x052b0, 0x0a930,
            0x07954, 0x06aa0, 0x0ad50, 0x05b52, 0x04b60, 0x0a6e6, 0x0a4e0, 0x0d260, 0x0ea65, 0x0d530,
            0x05aa0, 0x076a3, 0x056d0, 0x04afb, 0x04ad0, 0x0a4d0, 0x0d0b4, 0x0d250, 0x0d558, 0x0b540,
            0x0b6a0, 0x195a6, 0x095b0, 0x049b0, 0x0a974, 0x0a4b0, 0x0b27a, 0x06a50, 0x06d40, 0x0af46,
            0x0ab60, 0x09570, 0x04af5, 0x04970, 0x064b0, 0x074a3, 0x0ea50, 0x06b58, 0x055c0, 0x0ab60,
            0x096d5, 0x092e0, 0x0c960, 0x0d954, 0x0d4a0, 0x0da50, 0x07552, 0x056a0, 0x0abb7, 0x025d0,
            0x092d0, 0x0cab5, 0x0a950, 0x0b4a0, 0x0baa4, 0x0ad50, 0x055d9, 0x04ba0, 0x0a5b0, 0x15176,
            0x052b0, 0x0a930, 0x07954, 0x06aa0, 0x0ad50, 0x05b52, 0x04b60, 0x0a6e6, 0x0a4e0, 0x0d260,
            0x0ea65, 0x0d530, 0x05aa0, 0x076a3, 0x056d0, 0x04afb, 0x04ad0, 0x0a4d0, 0x0d0b4, 0x0d250
    };

    private static final String[] MONTH_NAMES = {
            "正月", "二月", "三月", "四月", "五月", "六月",
            "七月", "八月", "九月", "十月", "冬月", "腊月"
    };
    private static final String[] DAY_PREFIX = {"初", "十", "廿", "卅"};
    private static final String[] DAY_ONES = {
            "一", "二", "三", "四", "五", "六", "七", "八", "九"
    };

    private LunarUtil() {
    }

    private static int leapMonth(int year) {
        return LUNAR_INFO[year - 1900] & 0xf;
    }

    private static int leapDays(int year) {
        if (leapMonth(year) == 0) {
            return 0;
        }
        return (LUNAR_INFO[year - 1900] & 0x10000) == 0 ? 29 : 30;
    }

    private static int monthDays(int year, int month) {
        return (LUNAR_INFO[year - 1900] & (0x10000 >> month)) == 0 ? 29 : 30;
    }

    private static int yearDays(int year) {
        int sum = 348;
        for (int bit = 0x8000; bit > 0x8; bit >>= 1) {
            sum += (LUNAR_INFO[year - 1900] & bit) == 0 ? 0 : 1;
        }
        return sum + leapDays(year);
    }

    /** 返回农历中文，超出 1900–2099 范围时返回空串。 */
    public static String getLunarText(Calendar cal) {
        int year = cal.get(Calendar.YEAR);
        if (year < 1900 || year > 2099) {
            return "";
        }

        // 距 1900-01-31（农历 1900 年正月初一）的天数
        Calendar base = Calendar.getInstance();
        base.set(1900, Calendar.JANUARY, 31, 0, 0, 0);
        long offset = (cal.getTimeInMillis() - base.getTimeInMillis()) / 86400000L;
        if (offset < 0) {
            return "";
        }

        int y = 1900;
        while (y <= 2099 && offset >= yearDays(y)) {
            offset -= yearDays(y);
            y++;
        }

        int leap = leapMonth(y);
        boolean inLeap = false;
        int month = 1;
        int day = 1;
        boolean found = false;

        for (int m = 1; m <= 12 && !found; m++) {
            // 闰月排在对应正常月之后
            if (leap > 0 && m == leap + 1 && !inLeap) {
                int ld = leapDays(y);
                if (offset < ld) {
                    month = leap;
                    day = (int) offset + 1;
                    inLeap = true;
                    found = true;
                    break;
                }
                offset -= ld;
                inLeap = true;
            }
            int md = monthDays(y, m);
            if (offset < md) {
                month = m;
                day = (int) offset + 1;
                found = true;
                break;
            }
            offset -= md;
        }
        if (!found) {
            return "";
        }

        String monthName = MONTH_NAMES[month - 1];
        String dayName;
        if (day == 10) {
            dayName = "初十";
        } else if (day == 20) {
            dayName = "二十";
        } else if (day == 30) {
            dayName = "三十";
        } else {
            int tens = (day - 1) / 10;
            int ones = (day - 1) % 10;
            dayName = DAY_PREFIX[tens] + DAY_ONES[ones];
        }
        return (inLeap ? "闰" : "") + monthName + dayName;
    }
}