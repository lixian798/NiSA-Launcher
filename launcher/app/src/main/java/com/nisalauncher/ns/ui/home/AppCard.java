package com.nisalauncher.ns.ui.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.nisalauncher.ns.data.AppRepo;
import com.nisalauncher.ns.data.Prefs;
import com.nisalauncher.ns.ui.IconPaths;
import com.nisalauncher.ns.ui.IconView;
import com.nisalauncher.ns.ui.Palette;
import com.nisalauncher.ns.ui.Ui;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 应用卡（规范 §7）：横向滑动浏览应用，点"全部 ›"进抽屉。
 *
 * 排序规则：用户自己安装的应用排最前，其次是带图标的系统应用，
 * 不带图标（只有系统默认机器人图标）的系统应用往后排。
 * 应用页里手动「设为常用」的应用仍按固定顺序排在前面。
 */
public class AppCard extends FrameLayout implements AppRepo.Listener {

    public interface Listener {
        void onAll();
        void onApp(AppRepo.Entry e);
    }

    /** 没固定过时的默认打头应用（规范 §12 里的核心四个）。 */
    private static final String[] DEFAULT_FAV = {
            "com.autonavi.amapauto", "cn.kuwo.kwmusiccar",
            "com.iflytek.cutefly.speechclient", "com.hsae.d531mc.airconditioner"};
    private static final int MAX_ITEM_WIDTH = 108;

    private final LinearLayout strip;
    /** 应用条的横向滚动容器——v2.9.2 翻页手势让路要用它判定"能不能继续滑"。 */
    private final HorizontalScrollView hs;
    private final AppRepo repo;
    private final Prefs prefs;
    private int itemWidth = MAX_ITEM_WIDTH;
    private int pendingFirstItem = -1;

    private Listener listener;

    public AppCard(Context c, AppRepo repo, Prefs prefs) {
        super(c);
        this.repo = repo;
        this.prefs = prefs;
        setBackground(Ui.cardTagged(this));
        setPadding(20, 16, 20, 16);

        LinearLayout col = Ui.col(c);
        addView(col, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        /* v2.0.0：按用户要求去掉“应用”标题行（含“常用 · 全部 ›”文字区），
         * 应用抽屉入口仍在底部 Dock 的“应用”按钮。 */

        hs = new HorizontalScrollView(c) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
                    resizeItems(MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight());
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }

            @Override
            protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                super.onLayout(changed, left, top, right, bottom);
                if (pendingFirstItem >= 0) {
                    scrollTo(pendingFirstItem * itemWidth, 0);
                    pendingFirstItem = -1;
                }
            }
        };
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(OVER_SCROLL_NEVER);
        strip = Ui.row(c);
        strip.setPadding(0, 2, 0, 2);
        hs.addView(strip, new FrameLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        strip.setGravity(Gravity.CENTER_VERTICAL);
        col.addView(hs, Ui.lpm(LayoutParams.MATCH_PARENT, 0, 1f, 0, 10, 0, 0));

        repo.addListener(this);
        build();
    }

    public void setListener(Listener l) {
        listener = l;
    }

    /** v1.0.61：卡片主页点击延伸——点应用条空白区域（非应用图标）也回调卡片点击。 */
    public void setCardTapListener(OnClickListener l) {
        setOnClickListener(l);
        hs.setOnClickListener(l);
    }

    /**
     * v2.9.2：触点是否落在应用条上、且**还有继续横滑的余地**。
     *
     * <p>HomeActivity 的翻页手势在 dispatchTouchEvent 全屏监听，应用条里滑 app
     * 的同一份手势横位移一超 10% 屏宽就被它吃掉翻页——用户实测"明明在选 app
     * 却翻页了"。这里给手势让路：</p>
     * <ul>
     *   <li>落点在应用条内 + 往左滑（看右边的 app）且右侧还有内容 → 让路；</li>
     *   <li>落点在应用条内 + 往右滑且左侧还有内容 → 让路；</li>
     *   <li>已经滑到尽头再继续往同方向滑 → 不让路，翻页手势照常接管
     *       （贴边再滑就是想翻页，两个动作不打架）。</li>
     * </ul>
     *
     * @param rawX 触点绝对坐标（dispatchTouchEvent 里的 ev.getRawX()）
     * @param dir  滑动方向：-1 = 往左滑（内容右移），+1 = 往右滑
     */
    public boolean canSwipeAppsAt(float rawX, int dir) {
        android.graphics.Rect r = new android.graphics.Rect();
        if (!hs.getGlobalVisibleRect(r)) return false;
        /* 只判横坐标：应用条是全宽条带，触点在哪一行都算（y 不能传 0——
         * Rect.contains 要求 y 也在界内，条带 top≈765，传 0 永远 false，
         * 让路就废了，首装实测踩到）。 */
        if (rawX < r.left || rawX > r.right) return false;
        if (dir < 0) return hs.canScrollHorizontally(1);   // 还有右边内容可看
        if (dir > 0) return hs.canScrollHorizontally(-1);  // 还有左边内容可看
        return false;
    }

    @Override
    public void onAppsChanged() {
        build();
    }

    /** 常用列表变了（应用页改了图钉）时刷新。 */
    public void refresh() {
        build();
    }

    private void resizeItems(int width) {
        if (width < 2) return;
        /* v1.0.16：三卡等宽后应用卡变宽，改成按整列均分铺满（向上取整），
         * 右边缘不再露出半个图标；最多 124px 一列防止图标间距过大。 */
        int cols = Math.max(1, width / MAX_ITEM_WIDTH);
        int nextWidth = Math.min(124, (width + cols - 1) / cols);
        if (nextWidth <= 0) return;
        if (nextWidth == itemWidth) return;
        pendingFirstItem = hs.getScrollX() / itemWidth;
        itemWidth = nextWidth;
        for (int index = 0; index < strip.getChildCount(); index++) {
            View item = strip.getChildAt(index);
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) item.getLayoutParams();
            params.width = itemWidth;
            item.setLayoutParams(params);
        }
    }

    private void build() {
        strip.removeAllViews();
        Context c = getContext();

        List<AppRepo.Entry> all = repo.apps();
        ArrayList<String> fav = prefs != null ? prefs.getFavApps() : new ArrayList<String>();
        boolean userPinned = !fav.isEmpty();
        // 与「全部应用」里的隐藏状态保持一致：在应用页隐藏的应用，首页卡片也不显示。
        List<String> hidden = prefs != null ? prefs.getHiddenApps() : new ArrayList<String>();
        Set<String> used = new HashSet<String>();

        // 用户手动固定的常用应用排最前，按固定顺序
        if (userPinned) {
            for (String pkg : fav) {
                for (AppRepo.Entry e : all) {
                    if (e.pkg.equals(pkg) && !hidden.contains(e.pkg) && used.add(pkg)) {
                        strip.addView(item(c, e, true));
                        break;
                    }
                }
            }
        }
        // 其余按档位：0 自己安装的应用 → 1 带图标的系统应用 → 2 无图标的系统应用；
        // 同档位内保持 AppRepo 的原有顺序（规范顺序 / 名称）。
        for (int rank = 0; rank <= 2; rank++) {
            for (AppRepo.Entry e : all) {
                if (AppRepo.cardRank(e) != rank) continue;
                if (hidden.contains(e.pkg)) continue;
                if (!used.add(e.pkg)) continue;
                boolean favStyle = !userPinned && isDefaultFav(e.pkg);
                strip.addView(item(c, e, favStyle));
            }
        }

    }

    private static boolean isDefaultFav(String pkg) {
        for (String p : DEFAULT_FAV) if (p.equals(pkg)) return true;
        return false;
    }

    private View item(Context c, final AppRepo.Entry e, boolean fav) {
        LinearLayout box = Ui.col(c);
        box.setGravity(Gravity.CENTER);
        box.setPadding(4, 10, 4, 10);
        box.setLayoutParams(Ui.lp(itemWidth, LayoutParams.WRAP_CONTENT));
        box.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (listener != null) listener.onApp(e);
            }
        });

        /* 统一图标外框：尺寸对齐「轻澄音乐」图标外框（62×62），
         * 描边用中性白、无蓝色填充；叠在图标上层绘制，保证所有应用框大小一致。 */
        final float density = c.getResources().getDisplayMetrics().density;
        FrameLayout iconWrap = new FrameLayout(c) {
            private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF frameRect = new RectF();

            {
                framePaint.setStyle(Paint.Style.STROKE);
                framePaint.setColor(0xB3FFFFFF);   // 中性白描边，不用蓝色
                framePaint.setStrokeWidth(1.5f * density);
            }

            @Override
            protected void dispatchDraw(Canvas canvas) {
                super.dispatchDraw(canvas);
                float half = framePaint.getStrokeWidth() / 2f;
                float radius = 14f * density;
                frameRect.set(half, half, getWidth() - half, getHeight() - half);
                canvas.drawRoundRect(frameRect, radius, radius, framePaint);
            }
        };
        Drawable sysIcon = repo.iconOf(e);
        if (sysIcon != null) {
            ImageView iv = new ImageView(c);
            iv.setImageDrawable(sysIcon);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iconWrap.addView(iv, Ui.flpm(62, 62, Gravity.CENTER, 0, 0, 0, 0));
        } else {
            IconView iv = Ui.icon(c, e.iconPath != null ? e.iconPath : IconPaths.GRID, 40, Palette.TX);
            iconWrap.addView(iv, Ui.flGravity(62, 62, Gravity.CENTER));
        }
        box.addView(iconWrap, Ui.lp(62, 62));

        TextView t = Ui.text(c, e.label, 12, Palette.TX, fav);
        t.setAlpha(fav ? 0.9f : 0.65f);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);
        box.addView(t, Ui.lpm(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 0, 9, 0, 0));
        return box;
    }
}
