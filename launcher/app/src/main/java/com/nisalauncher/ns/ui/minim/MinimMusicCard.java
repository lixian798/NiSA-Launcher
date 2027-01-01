package com.nisalauncher.ns.ui.minim;

import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.nisalauncher.ns.R;
import com.nisalauncher.ns.data.DataHub;
import com.nisalauncher.ns.ui.Palette;
import com.nisalauncher.ns.ui.Ui;
import com.nisalauncher.ns.ui.Vec;

/**
 * 极简模式·音乐卡 —— 结构按原型 v2（.muWrap / .muHead / .muProg / .muTime /
 * .muLrcNow / .muCtl）实现：
 *
 * <pre>
 * 卡面      theme_minim_item_music_bg / _drak
 * 默认封面  theme_minim_item_music_default_music（347×347，白天白 / 夜间深）
 * 控件      theme_minim_item_music_prev / play / pause / next（白天深色 #333 / 夜间白）
 * 布局      内边距 26/18/18/18；封面 88 圆角 + 曲名 19 / 歌手 14 / 音源芯片 10
 *           进度 5px → 时间 10px → 歌词 15px（常驻，蓝牙歌词可到即显示）
 *           控制行贴底：上一曲 44 / 播放 54 / 下一曲 44
 * </pre>
 */
public class MinimMusicCard extends RoundedCard {

    public interface Listener {
        void onToggle();
        void onPrev();
        void onNext();
    }

    private final FrameLayout coverBox;
    private final ImageView coverArt;
    private final VinylView vinyl;
    private android.graphics.Bitmap lastArt;
    private String lastTitle;
    private final TextView title;
    private final TextView artist;
    private final View progFill;
    private final TextView cur;
    private final TextView dur;
    private final TextView lyric;
    private final ScrollView lyricScroll;
    /** 歌词基准字号；长内容会自动缩小到 16px，再长则由 ScrollView 滚动完整查看。 */
    private static final float LYRIC_PX = 34f;
    private float lyricBase = LYRIC_PX;
    private float lyricScale = 1f;
    private String lastLyricKey;
    /* v1.9.29：增量更新缓存。原来每秒重建音源芯片背景、重设进度 LayoutParams、
     * 重设播放图标，是极简页每秒无谓布局的主要来源。 */
    private boolean lastPlaying;
    private float lastProg = -2f;
    private final ImageView playIco;
    private final FrameLayout prevIco;
    private final FrameLayout nextIco;

    private Listener listener;
    private boolean expanded;
    private float sc = 1f;

    public MinimMusicCard(Context c) {
        super(c);
        setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                com.nisalauncher.ns.ui.minim.MinimSkin.night()
                        ? new int[]{0xFF202A38, 0xFF263140}
                        : new int[]{0xFFFFFFFF, 0xFFFBFAFA}));
        MinimSkin.tintCardBg(this);   // v2.8.2 昼间雾灰

        LinearLayout col = Ui.col(c);
        col.setPadding(18, 26, 18, 18);
        addView(col, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        /* ---- 头行：封面(88) + 文字列 ---- */
        LinearLayout head = Ui.row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);

        coverBox = Ui.frame(c);
        coverBox.setBackground(null);
        /* v1.0.57：有专辑封面就显示封面，没有（车机蓝牙/收音等）则显示旋转黑胶唱片。 */
        vinyl = new VinylView(c);
        coverBox.addView(vinyl, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        coverArt = new ImageView(c);
        coverArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        coverArt.setVisibility(View.GONE);
        coverBox.addView(coverArt, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        head.addView(coverBox, Ui.lp(88, 88));

        LinearLayout texts = Ui.col(c);
        title = Ui.text(c, "未在播放", 19, MinimSkin.tx(), true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(title);
        artist = Ui.text(c, "—", 14, MinimSkin.tx2(), false);
        artist.setSingleLine(true);
        artist.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(artist, Ui.lpm(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 0, 4, 0, 0));
        head.addView(texts, Ui.lpm(0, LayoutParams.WRAP_CONTENT, 1f, 12, 0, 0, 0));
        col.addView(head, Ui.lp(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        /* ---- 进度 + 时间 ---- */
        FrameLayout prog = Ui.frame(c);
        prog.setBackground(Ui.glass(3f, MinimSkin.chipFill(false), 0));
        progFill = new View(c);
        progFill.setBackground(Ui.glass(3f, MinimSkin.acc(), 0));
        progFill.setPivotX(0f);
        prog.addView(progFill, Ui.flpm(LayoutParams.MATCH_PARENT, 5, Gravity.LEFT, 0, 0, 0, 0));
        col.addView(prog, Ui.lpm(LayoutParams.MATCH_PARENT, 5, 0, 0, 14, 0, 4));

        LinearLayout time = Ui.row(c);
        time.addView(cur = Ui.text(c, "0:00", 10, MinimSkin.tx3(), false));
        time.addView(Ui.spacer(c));
        time.addView(dur = Ui.text(c, "0:00", 10, MinimSkin.tx3(), false));
        col.addView(time, Ui.lp(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        /* ---- 歌词（v1.9.23：大字号 + 多行 + 自适应/滚动，保证完整显示） ---- */
        lyric = Ui.text(c, "", (int) LYRIC_PX, MinimSkin.lyric(), false);
        lyric.setGravity(Gravity.CENTER);
        lyric.setLineSpacing(0, 1.25f);
        lyric.setPadding(0, 4, 0, 4);
        lyricScale = MinimSkin.lyricScale();
        lyricScroll = new ScrollView(c);
        lyricScroll.setVerticalScrollBarEnabled(false);
        lyricScroll.setFillViewport(true);
        /* v1.0.61：歌词区占满卡片中部，点击歌词区也转交给卡片本身，触发极简页卡片的左右延伸。 */
        lyricScroll.setClickable(true);
        lyricScroll.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                performClick();
            }
        });
        lyricScroll.addView(lyric, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        col.addView(lyricScroll, Ui.lpm(LayoutParams.MATCH_PARENT, 0, 1f, 0, 12, 0, 8));

        /* ---- 控制行（贴底，按钮放大 2 倍方便车机操作） ---- */
        LinearLayout ctl = Ui.row(c);
        ctl.setGravity(Gravity.CENTER);
        prevIco = ctlBtn(c, com.nisalauncher.ns.ui.IconPaths.PREV, 0);
        ctl.addView(prevIco, Ui.lp(88, 88));
        FrameLayout play = Ui.frame(c);
        playIco = new ImageView(c);
        playIco.setImageBitmap(Vec.minimSized(com.nisalauncher.ns.ui.IconPaths.PLAY,
                52, 0xFF323232, 0xFFFFFFFF));
        playIco.setScaleType(ImageView.ScaleType.FIT_CENTER);
        play.addView(playIco, Ui.flGravity(52, 52, Gravity.CENTER));
        play.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (listener != null) listener.onToggle();
            }
        });
        ctl.addView(play, Ui.lpm(108, 108, 0, 36, 0, 36, 0));
        nextIco = ctlBtn(c, com.nisalauncher.ns.ui.IconPaths.NEXT, 1);
        ctl.addView(nextIco, Ui.lp(88, 88));
        col.addView(ctl, Ui.lpm(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 0, 0, 0, 4));
    }

    /** 圆底按钮 + 内置图标。 */
    private FrameLayout ctlBtn(Context c, String path, final int which) {
        FrameLayout b = Ui.frame(c);
        b.setBackground(Ui.oval(MinimSkin.chipFill(false), MinimSkin.chipBrd(false)));
        ImageView ico = new ImageView(c);
        ico.setImageBitmap(Vec.minimSized(path, 44, 0xFF323232, 0xFFFFFFFF));
        ico.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.addView(ico, Ui.flGravity(44, 44, Gravity.CENTER));
        b.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (listener == null) return;
                if (which == 0) listener.onPrev();
                else listener.onNext();
            }
        });
        return b;
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void setExpanded(boolean exp) {
        if (expanded == exp) return;
        expanded = exp;
        sc = exp ? 1.22f : 1f;
        coverBox.setLayoutParams(Ui.lp((int) (88 * sc), (int) (88 * sc)));
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 19 * sc);
        artist.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 14 * sc);
        lyricBase = LYRIC_PX * sc;
        lyric.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, lyricBase);
        fitLyric();
        requestLayout();
    }

    /** 每秒由 HomeScreen.updateMusic 驱动。 */
    public void update(DataHub hub) {
        DataHub.Music m = hub.now;
        int src = hub.currentSource();
        boolean bt = hub.isBtMusicConnected();
        boolean live = m.hasData() || (src == 4 && bt);

        /* v1.0.57：封面同步——有专辑封面显示封面；没有则显示旋转黑胶（播放转、暂停停）。 */
        android.graphics.Bitmap art = live ? m.artwork : null;
        if (art != lastArt) {
            lastArt = art;
            if (art != null) {
                coverArt.setImageBitmap(art);
                coverArt.setVisibility(View.VISIBLE);
                vinyl.setVisibility(View.GONE);
            } else {
                coverArt.setImageDrawable(null);
                coverArt.setVisibility(View.GONE);
                vinyl.setVisibility(View.VISIBLE);
            }
        }
        if (m.title != null && !m.title.equals(lastTitle)) {
            lastTitle = m.title;
            if (art == null) vinyl.resetAngle();
        }
        vinyl.setPlaying(live && m.playing && art == null);

        if (m.hasData()) {
            Ui.setText(title, m.title);
            StringBuilder ab = new StringBuilder();
            if (m.artist != null && m.artist.length() > 0) ab.append(m.artist);
            if (m.album != null && m.album.length() > 0) {
                if (ab.length() > 0) ab.append(" · ");
                ab.append(m.album);
            }
            Ui.setText(artist, ab.length() > 0 ? ab.toString() : "未知歌手");
        } else if (src == 4 && bt) {
            Ui.setText(title, "蓝牙已连接");
            Ui.setText(artist, "等待曲目信息…");
        } else {
            Ui.setText(title, "未在播放");
            Ui.setText(artist, src == 1 ? "收音机" : src == 2 ? "USB 音乐" : "手机连接蓝牙后可控制播放");
        }

        int durS = (int) (m.durationMs / 1000L);
        int posS = m.progressSec();
        Ui.setText(cur, fmt(posS));
        Ui.setText(dur, fmt(durS));
        float p = durS > 0 ? Math.min(1f, posS / (float) durS) : 0f;
        /* v1.0.42：用 scaleX 代替每秒改 LayoutParams，省掉一次布局遍历。 */
        if (Math.abs(p - lastProg) >= 0.0005f) {
            lastProg = p;
            progFill.setScaleX(p);
        }

        /* 歌词区（封面下方、进度条与播控之间的红框区域）：
         * 蓝牙/车机音源无歌词时保持空白；本地播放器（轻澄音乐）有歌词时显示多行窗口，
         * 当前句加粗放大，上下句缩小变淡，按区域高度自适应字号铺满中间区域。
         * 只在内容/播放态变化时重建，避免每秒重排。 */
        String ly = m.lyricLine == null ? "" : m.lyricLine;
        String[] win = live ? m.lyricWindow : null;
        if (win != null && win.length == 0) win = null;
        boolean hasLyric = live && (ly.length() > 0 || win != null);
        StringBuilder lk = new StringBuilder();
        if (!hasLyric) {
            lk.append('0');
        } else {
            lk.append(m.playing ? '1' : '0').append('|').append(m.lyricCur).append('|');
            if (win != null) {
                for (int i = 0; i < win.length; i++) lk.append(win[i]).append('\u0001');
            } else {
                lk.append(ly);
            }
        }
        String lkey = lk.toString();
        if (!lkey.equals(lastLyricKey)) {
            lastLyricKey = lkey;
            CharSequence styled = buildLyric(m, hasLyric, ly, win, m.lyricCur);
            lyric.setText(styled);
            if (styled.length() > 0) fitLyric();
        }

        if (m.playing != lastPlaying) {
            lastPlaying = m.playing;
            playIco.setImageBitmap(Vec.minimSized(
                    m.playing ? com.nisalauncher.ns.ui.IconPaths.PAUSE
                              : com.nisalauncher.ns.ui.IconPaths.PLAY,
                    52, 0xFF323232, 0xFFFFFFFF));
        }
    }

    private static String fmt(int s) {
        return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }

    /** 构造多行歌词：当前句加粗放大并保持主题强调色，上下句缩小、降低透明度。 */
    private CharSequence buildLyric(DataHub.Music m, boolean hasLyric,
                                    String ly, String[] win, int cur) {
        if (!hasLyric) return "";
        int base = MinimSkin.lyric();
        if (win != null && win.length > 0) {
            int c = (cur >= 0 && cur < win.length) ? cur : 0;
            SpannableStringBuilder sb = new SpannableStringBuilder();
            for (int i = 0; i < win.length; i++) {
                if (i > 0) sb.append('\n');
                String line = win[i] == null ? "" : win[i];
                if (i == c && !m.playing && line.length() > 0) line = "已暂停 · " + line;
                int st = sb.length();
                sb.append(line);
                int en = sb.length();
                if (i == c) {
                    sb.setSpan(new StyleSpan(Typeface.BOLD), st, en,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new RelativeSizeSpan(1.26f), st, en,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new ForegroundColorSpan(base), st, en,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else {
                    sb.setSpan(new RelativeSizeSpan(0.78f), st, en,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new ForegroundColorSpan((base & 0x00FFFFFF) | 0x99000000),
                            st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            return sb;
        }
        if (ly.length() > 0) {
            String line = m.playing ? ly : "已暂停 · " + ly;
            SpannableStringBuilder sb = new SpannableStringBuilder(line);
            sb.setSpan(new ForegroundColorSpan(base), 0, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return sb;
        }
        return "";
    }

    /** v1.0.62：设置里改了歌词大小/颜色后即时刷新（清理缓存，下一次 update 重建着色与排版）。 */
    public void applyLyricStyle() {
        lyricScale = MinimSkin.lyricScale();
        lastLyricKey = null;
        if (lyric != null && lyric.getText() != null && lyric.getText().length() > 0) {
            fitLyric();
        }
    }

    /**
     * v1.0.60：多行歌词自适应——按行数与歌词区可用高度计算初始字号，
     * 再按实际测量高度收小，直到整段歌词能完整居中铺在中间区域。
     */
    private void fitLyric() {
        if (lyric == null || lyricScroll == null) return;
        lyric.post(new Runnable() {
            public void run() {
                CharSequence text = lyric.getText();
                if (text == null || text.length() == 0) return;
                int availW = lyricScroll.getWidth()
                        - lyric.getPaddingLeft() - lyric.getPaddingRight();
                int availH = lyricScroll.getHeight()
                        - lyric.getPaddingTop() - lyric.getPaddingBottom();
                if (availW <= 0 || availH <= 0) return;
                int lines = 1;
                for (int i = 0; i < text.length(); i++) {
                    if (text.charAt(i) == '\n') lines++;
                }
                float ls = lyricScale <= 0f ? 1f : lyricScale;
                float byHeight = availH / (lines * 1.18f);
                float size = Math.min(48f * sc * ls, Math.max(16f, byHeight * ls));
                while (true) {
                    lyric.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size);
                    lyric.measure(
                            android.view.View.MeasureSpec.makeMeasureSpec(
                                    availW, android.view.View.MeasureSpec.AT_MOST),
                            android.view.View.MeasureSpec.makeMeasureSpec(
                                    0, android.view.View.MeasureSpec.UNSPECIFIED));
                    if (lyric.getMeasuredHeight() <= availH || size <= 10f) break;
                    size -= 2f;
                }
                lyric.requestLayout();
            }
        });
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        fitLyric();
    }
}
