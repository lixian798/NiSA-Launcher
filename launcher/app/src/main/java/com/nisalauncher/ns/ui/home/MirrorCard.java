package com.nisalauncher.ns.ui.home;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.nisalauncher.ns.ui.Palette;
import com.nisalauncher.ns.ui.Ui;
import com.nisalauncher.ns.ui.mirror.Discovery;
import com.nisalauncher.ns.ui.mirror.HwStreamClient;
import com.nisalauncher.ns.ui.mirror.MirrorActivity;
import com.nisalauncher.ns.ui.mirror.MirrorStageView;
import com.nisalauncher.ns.ui.mirror.MirrorView;
import com.nisalauncher.ns.ui.mirror.StreamClient;

/**
 * v1.0.25（用户要求）：信息页右侧空区新增「投屏」大卡。
 *
 * <p>功能与「轻澄桌面」的投屏卡一致：内嵌实时预览（硬解 H.264 优先，自动回退 MJPEG），
 * 右下角小齿轮打开同一套「投屏设置」面板（连接/改地址/搜索手机/全屏显示/画面适配/红蓝/画质/帧率），
 * 全屏页直接复用 {@link MirrorActivity}。触摸画面会按归一化坐标回控手机，偏好与全屏页共用 nisa_prefs。
 */
public class MirrorCard extends FrameLayout implements MirrorView.Listener, HwStreamClient.Listener,
        StreamClient.Listener {

    private static final String SP = "nisa_prefs";
    private static final int[] FPS_OPTIONS = {15, 24, 30, 45, 60};
    private static final int CARD_R = 22;

    private final SharedPreferences sp;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newSingleThreadExecutor();

    private MirrorStageView view;
    private LinearLayout panel;
    private TextView addrView, hint, status;

    private HwStreamClient hw;
    private StreamClient client;

    private String host = "";
    private int sz = 720;
    private int fps = 30;
    private int swap = 0;
    /** 0=完整 1=裁剪 2=拉伸 */
    private int fit = 0;

    /** 信息页当前是否可见（只有可见才拉流，切走就断开省流量）。 */
    private boolean active;
    private boolean attached;

    private final Object frameLock = new Object();
    private boolean framePending;
    /** v1.0.27：当前画面宽高比（0=未知/未连接，用红框整块默认尺寸）。 */
    private float cardAspect;

    public MirrorCard(Context c) {
        super(c);
        sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
        loadPrefs();

        setBackground(Ui.glass(CARD_R, Palette.card(), Palette.CARD_BD));

        view = new MirrorStageView(c);
        /* 圆角遮罩底色：跟卡片底一致（独立一份 drawable，不能和卡片背景共用） */
        GradientDrawable maskBg = new GradientDrawable();
        maskBg.setShape(GradientDrawable.RECTANGLE);
        maskBg.setCornerRadius(CARD_R);
        maskBg.setColor(0xFF0D1018);
        view.setMaskDrawable(maskBg);
        view.setCornerRadius(CARD_R);
        view.setFitMode(fit);
        view.setListener(this);
        addView(view, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        /* 未连接时的提示浮层 */
        panel = Ui.col(c);
        panel.setGravity(Gravity.CENTER);
        addrView = Ui.text(c, "", 22, Palette.TX, true);
        addrView.setGravity(Gravity.CENTER);
        addrView.setSingleLine(true);
        panel.addView(addrView);
        hint = Ui.text(c, "右下角 ⚙ 设置里连接手机", 15, Palette.TX2, false);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = 12;
        panel.addView(hint, hintLp);
        status = Ui.text(c, "", 14, Palette.TX2, false);
        status.setGravity(Gravity.CENTER);
        status.setVisibility(GONE);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        stLp.topMargin = 10;
        panel.addView(status, stLp);
        FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        panelLp.gravity = Gravity.CENTER;
        addView(panel, panelLp);

        /* 右下角齿轮：所有控制都收进这里（加一层透明大点击区，好点） */
        View gearTouch = new View(c);
        gearTouch.setBackgroundColor(Color.TRANSPARENT);
        gearTouch.setClickable(true);
        gearTouch.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                openSettings();
            }
        });
        FrameLayout.LayoutParams touchLp = new FrameLayout.LayoutParams(60, 60);
        touchLp.gravity = Gravity.BOTTOM | Gravity.RIGHT;
        addView(gearTouch, touchLp);

        TextView gear = Ui.text(c, "⚙", 16, 0xFFFFFFFF, false);
        gear.setGravity(Gravity.CENTER);
        gear.setBackground(Ui.oval(0x99000000, 0x66FFFFFF));
        FrameLayout.LayoutParams gearLp = new FrameLayout.LayoutParams(26, 26);
        gearLp.gravity = Gravity.BOTTOM | Gravity.RIGHT;
        gearLp.rightMargin = 9;
        gearLp.bottomMargin = 9;
        addView(gear, gearLp);

        refreshAddr();
    }

    private void loadPrefs() {
        host = sp.getString("mirror_host", "");
        if (host == null) host = "";
        sz = sp.getInt("mirror_sz", 720);
        fps = sp.getInt("mirror_fps", 30);
        swap = sp.getInt("mirror_swap", 0);
        fit = sp.getInt("mirror_fit2", 0);
    }

    private void refreshAddr() {
        if (addrView != null) {
            addrView.setText(host.length() > 0 ? host : "未设置地址");
        }
        if (view != null) view.setFitMode(fit);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        if (active) autoConnect();
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        stop();
        super.onDetachedFromWindow();
    }

    /** 信息页切到/切走时调用：可见才拉流，切走立即断开。 */
    public void setActive(boolean on) {
        if (on == active) return;
        active = on;
        if (on) {
            loadPrefs();
            refreshAddr();
            if (attached) autoConnect();
        } else {
            stop();
        }
    }

    public void onActivityResume() {
        if (active && attached) {
            loadPrefs();
            refreshAddr();
            autoConnect();
        }
    }

    public void onActivityPause() {
        if (active) stop();
    }

    private boolean connected() {
        return hw != null || client != null;
    }

    private String base() {
        return "http://" + host + ":" + Discovery.PORT;
    }

    /** 回到信息页时，若上次已连过手机，自动重连预览。 */
    private void autoConnect() {
        String saved = sp.getString("mirror_host", "");
        if (saved != null && saved.length() > 0) {
            host = saved;
            refreshAddr();
        }
        if (!connected() && host.length() > 0) {
            connect();
        }
    }

    private void connect() {
        stopClientOnly();
        if (host.length() == 0) {
            discover();
            return;
        }
        say("正在连接 " + host + " …");
        // 优先新协议：TCP 8081 硬件 H.264；连不上或硬解失败再自动回退 MJPEG
        hw = new HwStreamClient(host, sz, fps, view, this);
        hw.start();
    }

    private void connectLegacy() {
        client = new StreamClient(base(), sz, Math.min(30, fps), swap, this);
        client.start();
    }

    private void stopClientOnly() {
        if (hw != null) {
            hw.stopClient();
            hw = null;
        }
        if (client != null) {
            client.stopClient();
            client = null;
        }
    }

    private void stop() {
        stopClientOnly();
        if (view != null) view.clearFrame();
        if (panel != null) panel.setVisibility(VISIBLE);
        if (status != null) status.setVisibility(GONE);
        refreshAddr();
        /* v1.0.27：断开后卡片回到红框整块默认尺寸 */
        if (cardAspect != 0f) {
            cardAspect = 0f;
            layoutByAspect();
        }
    }

    /* ---------- v1.0.27：按投屏画面实际尺寸（宽高比）调整卡片大小，不留黑边 ---------- */

    /**
     * 收到手机画面尺寸（硬解 onVideoSize / MJPEG 每帧尺寸）时调用：
     * 在红框区域（MIRROR_X/Y/W/H）内保持最大尺寸、按画面宽高比摆放卡片并居中，
     * 卡片比例与画面一致，「完整显示」时上下左右都不会再出现黑边。
     */
    private void applyCardAspect(int fw, int fh) {
        if (fw <= 0 || fh <= 0) return;
        float a = (float) fw / (float) fh;
        if (a < 0.4f) a = 0.4f;
        if (a > 2.8f) a = 2.8f;
        if (Math.abs(a - cardAspect) < 0.01f) return;
        cardAspect = a;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            layoutByAspect();
        } else {
            ui.post(new Runnable() {
                public void run() {
                    layoutByAspect();
                }
            });
        }
    }

    private void layoutByAspect() {
        FrameLayout.LayoutParams lp;
        try {
            lp = (FrameLayout.LayoutParams) getLayoutParams();
        } catch (Exception e) {
            return;
        }
        if (lp == null) return;
        int boxW = NavPanels.MIRROR_W;
        int boxH = NavPanels.MIRROR_H;
        int w;
        int h;
        if (cardAspect <= 0f) {
            w = boxW;
            h = boxH;
        } else {
            /* v1.0.35：按画面比例贴合红框后再整体放大 8%（宽高同比，保持画面比例、不留边），
             * 上边/右边锚点固定（top=56、right=屏宽-26），放大只向左下方向长。 */
            if (cardAspect >= (float) boxW / (float) boxH) {
                w = boxW;
                h = Math.round(boxW / cardAspect);
            } else {
                h = boxH;
                w = Math.round(boxH * cardAspect);
            }
            w = Math.round(w * 1.08f);
            h = Math.round(h * 1.08f);
            int sw = parentWidth();
            int maxW = Math.max(200, sw - 26 - 8);
            int maxH = getResources().getDisplayMetrics().heightPixels - 8;
            if (w > maxW) {
                h = Math.round(h * (float) maxW / w);
                w = maxW;
            }
            if (h > maxH) {
                w = Math.round(w * (float) maxH / h);
                h = maxH;
            }
        }
        lp.width = w;
        lp.height = h;
        /* v1.0.30：右边与底部音乐卡（Dock）右边竖向对齐（距屏右 26，同卡片主页应用卡右边），
         * 上边与信息页天气卡片上边对齐（NavZone.TOP_ROW_Y = 76）。
         * v1.0.49：用 TOP|RIGHT + rightMargin=26 锚定到父容器右边缘，父容器宽度随全屏变化时始终对齐。 */
        int sw = Math.max(parentWidth(), getResources().getDisplayMetrics().widthPixels);
        int right = sw - 26;
        int left = right - w;
        int top = NavPanels.MIRROR_Y;
        int maxW = Math.max(200, right - 26);
        if (w > maxW) {
            h = Math.round(h * (float) maxW / w);
            w = maxW;
        }
        int maxH = getResources().getDisplayMetrics().heightPixels - 16 - 72 - 6 - top;
        if (h > maxH) {
            w = Math.round(w * (float) maxH / h);
            h = maxH;
        }
        lp.width = w;
        lp.height = h;
        lp.gravity = Gravity.TOP | Gravity.RIGHT;
        lp.leftMargin = 0;
        lp.rightMargin = 26;
        lp.topMargin = top;
        setLayoutParams(lp);
    }

    /** 父容器（信息页 FrameLayout，设计空间宽度）实际宽度；未布局时回退到 DisplayMetrics。 */
    private int parentWidth() {
        try {
            View p = (View) getParent();
            if (p != null && p.getWidth() > 0) return p.getWidth();
        } catch (Throwable ignored) {
        }
        return getResources().getDisplayMetrics().widthPixels;
    }

    private void discover() {
        say("正在局域网里找手机…\n手机要先点「开始投屏」");
        Discovery.scan(new Discovery.Callback() {
            public void onFound(final String h) {
                ui.post(new Runnable() {
                    public void run() {
                        host = h;
                        sp.edit().putString("mirror_host", host).apply();
                        refreshAddr();
                        if (active) connect();
                    }
                });
            }

            public void onDone(final String message) {
                ui.post(new Runnable() {
                    public void run() {
                        if (!connected()) say(message);
                    }
                });
            }
        });
    }

    private void say(String text) {
        if (status != null) {
            status.setVisibility(VISIBLE);
            status.setText(text);
        }
    }

    /* ================= 设置面板（与轻澄桌面同一套入口与项） ================= */

    private TextView settingRow(Context c) {
        TextView t = Ui.text(c, "", 17, Palette.TX, false);
        t.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        t.setPadding(20, 0, 20, 0);
        t.setMinHeight(50);
        t.setClickable(true);
        t.setFocusable(false);
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(10);
        gd.setColor(0x1AFFFFFF);
        gd.setStroke(1, 0x14FFFFFF);
        t.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = 6;
        t.setLayoutParams(lp);
        return t;
    }

    private String fitName() {
        if (fit == 1) return "满铺裁剪";
        return fit == 2 ? "拉伸铺满" : "完整显示";
    }

    private static int nextFps(int cur) {
        for (int i = 0; i < FPS_OPTIONS.length; i++) {
            if (FPS_OPTIONS[i] == cur) return FPS_OPTIONS[(i + 1) % FPS_OPTIONS.length];
        }
        return 30;
    }

    private static int nextQuality(int cur) {
        if (cur == 360) return 480;
        if (cur == 480) return 720;
        return 360;
    }

    /** 齿轮面板：连接/改地址/搜索手机/全屏/画面适配/红蓝/画质/帧率 */
    private void openSettings() {
        final Context c = getContext();
        LinearLayout box = Ui.col(c);
        box.setPadding(4, 10, 4, 2);

        final TextView rConn = settingRow(c);
        final TextView rAddr = settingRow(c);
        final TextView rScan = settingRow(c);
        final TextView rFull = settingRow(c);
        final TextView rFit = settingRow(c);
        final TextView rSwap = settingRow(c);
        final TextView rQ = settingRow(c);
        final TextView rFps = settingRow(c);
        box.addView(rConn);
        box.addView(rAddr);
        box.addView(rScan);
        box.addView(rFull);
        box.addView(rFit);
        box.addView(rSwap);
        box.addView(rQ);
        box.addView(rFps);

        final Dialog dlg = new Dialog(c);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window dwin = dlg.getWindow();
        if (dwin != null) dwin.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));

        LinearLayout p = Ui.col(c);
        p.setBackground(Ui.glass(18f, 0xF21A222C, Palette.CARD_BD));
        p.setPadding(22, 16, 22, 8);

        TextView title = Ui.text(c, "投屏设置", 20, Palette.ACC, true);
        title.setPadding(0, 0, 0, 12);
        p.addView(title, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT));

        View line = new View(c);
        line.setBackgroundColor(0x22FFFFFF);
        p.addView(line, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 1));
        p.addView(box, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT));

        TextView close = Ui.text(c, "关闭", 17, Palette.TX, false);
        close.setGravity(Gravity.CENTER);
        close.setMinHeight(46);
        close.setClickable(true);
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, 46);
        closeLp.topMargin = 8;
        close.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
            }
        });
        p.addView(close, closeLp);

        final Runnable refresh = new Runnable() {
            public void run() {
                rConn.setText(connected() ? "断开投屏" : "连接投屏");
                rAddr.setText("改地址　" + (host != null && host.length() > 0 ? host : "未设置"));
                rScan.setText("搜索手机");
                rFull.setText("全屏显示");
                rFit.setText("画面　" + fitName());
                rSwap.setText("红蓝　" + (swap == 1 ? "互换" : "正常"));
                rQ.setText("画质　" + sz);
                rFps.setText("帧率　" + fps + "fps");
            }
        };
        refresh.run();

        rConn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (connected()) {
                    stop();
                    say("已断开");
                } else {
                    connectFromPanel();
                }
                refresh.run();
            }
        });
        rAddr.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
                askAddress();
            }
        });
        rScan.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
                discover();
            }
        });
        rFull.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
                stop();
                getContext().startActivity(new Intent(getContext(), MirrorActivity.class));
            }
        });
        rFit.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                fit = (fit + 1) % 3;
                sp.edit().putInt("mirror_fit2", fit).apply();
                if (view != null) view.setFitMode(fit);
                refresh.run();
            }
        });
        rSwap.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                swap = swap == 1 ? 0 : 1;
                sp.edit().putInt("mirror_swap", swap).apply();
                sendQuiet("/color?swap=" + swap);
                connect();
                refresh.run();
            }
        });
        rQ.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                sz = nextQuality(sz);
                sp.edit().putInt("mirror_sz", sz).apply();
                if (connected()) connect();
                refresh.run();
            }
        });
        rFps.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                fps = nextFps(fps);
                sp.edit().putInt("mirror_fps", fps).apply();
                if (connected()) connect();
                refresh.run();
            }
        });

        dlg.setContentView(p);
        dlg.show();
        Window sw = dlg.getWindow();
        if (sw != null) {
            int wide = Math.min(560, getResources().getDisplayMetrics().widthPixels - 80);
            sw.setLayout(wide, WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    private void connectFromPanel() {
        if (host == null || host.length() == 0) {
            askAddress();
            return;
        }
        if (active) connect();
    }

    private void askAddress() {
        panel.setVisibility(VISIBLE);
        status.setVisibility(VISIBLE);
        status.setText("输入手机地址后点「连接」");

        final Context c = getContext();
        final Dialog dlg = new Dialog(c);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window dwin = dlg.getWindow();
        if (dwin != null) dwin.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));

        LinearLayout p = Ui.col(c);
        p.setBackground(Ui.glass(18f, 0xF21A222C, Palette.CARD_BD));
        p.setPadding(22, 16, 22, 10);

        TextView title = Ui.text(c, "手机地址", 20, Palette.ACC, true);
        p.addView(title, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT));

        final EditText input = new EditText(c);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint("192.168.43.1");
        input.setHintTextColor(0xFF7A8A99);
        input.setTextColor(0xFFFFFFFF);
        input.setSingleLine(true);
        input.setText(host == null ? "" : host);
        input.setSelection(input.getText().length());
        p.addView(input, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT));

        View line = new View(c);
        line.setBackgroundColor(0x22FFFFFF);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, 1);
        lineLp.topMargin = 10;
        p.addView(line, lineLp);

        LinearLayout btnRow = Ui.row(c);
        TextView cancel = Ui.text(c, "取消", 17, Palette.TX, false);
        cancel.setGravity(Gravity.CENTER);
        cancel.setMinHeight(46);
        cancel.setClickable(true);
        cancel.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
                restorePanel();
            }
        });
        TextView ok = Ui.text(c, "连接", 17, Palette.ACC, true);
        ok.setGravity(Gravity.CENTER);
        ok.setMinHeight(46);
        ok.setClickable(true);
        ok.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                String h = normaliseHost(input.getText().toString());
                if (h.length() == 0) {
                    say("地址没填对，形如 192.168.43.1");
                    return;
                }
                dlg.dismiss();
                host = h;
                sp.edit().putString("mirror_host", host).apply();
                refreshAddr();
                restorePanel();
                if (active) connect();
            }
        });
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0,
                LayoutParams.WRAP_CONTENT, 1f);
        half.topMargin = 4;
        btnRow.addView(cancel, half);
        btnRow.addView(ok, new LinearLayout.LayoutParams(half));
        p.addView(btnRow, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT));

        dlg.setContentView(p);
        dlg.show();
        Window sw = dlg.getWindow();
        if (sw != null) {
            int wide = Math.min(460, getResources().getDisplayMetrics().widthPixels - 80);
            sw.setLayout(wide, WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    /** 地址弹窗关掉后：若画面正在显示就把提示浮层收起来，别压在视频上。 */
    private void restorePanel() {
        if (view != null && view.hasFrame()) {
            panel.setVisibility(GONE);
            status.setVisibility(GONE);
        } else {
            panel.setVisibility(VISIBLE);
            status.setVisibility(GONE);
        }
    }

    private static String normaliseHost(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.toLowerCase().startsWith("http://")) s = s.substring(7);
        if (s.toLowerCase().startsWith("https://")) s = s.substring(8);
        int slash = s.indexOf('/');
        if (slash > 0) s = s.substring(0, slash);
        int colon = s.indexOf(':');
        if (colon > 0) s = s.substring(0, colon);
        return s.trim();
    }

    /* ================= 触摸回控 ================= */

    public void onTap(float nx, float ny) {
        sendQuiet("/tap?nx=" + fmt(nx) + "&ny=" + fmt(ny));
    }

    public void onSwipe(float x1, float y1, float x2, float y2, int ms) {
        sendQuiet("/tap?nx=" + fmt(x1) + "&ny=" + fmt(y1)
                + "&nx2=" + fmt(x2) + "&ny2=" + fmt(y2) + "&ms=" + ms);
    }

    public void onHotArea() {
    }

    public void onBlankTap() {
    }

    private static String fmt(float v) {
        int n = Math.round(v * 10000f);
        return String.valueOf(n / 10000f);
    }

    private void sendQuiet(final String path) {
        if (host == null || host.length() == 0) return;
        final String url = base() + path;
        try {
            net.execute(new Runnable() {
                public void run() {
                    HttpURLConnection conn = null;
                    try {
                        conn = (HttpURLConnection) new URL(url).openConnection();
                        conn.setConnectTimeout(1500);
                        conn.setReadTimeout(1500);
                        conn.setUseCaches(false);
                        InputStream in = conn.getInputStream();
                        byte[] skip = new byte[256];
                        in.read(skip);
                        in.close();
                    } catch (Exception ignored) {
                    } finally {
                        if (conn != null) conn.disconnect();
                    }
                }
            });
        } catch (Exception ignored) {
        }
    }

    /* ================= 拉流回调 ================= */

    public void onState(final String text) {
        ui.post(new Runnable() {
            public void run() {
                if (hw != null || client != null) say(text);
            }
        });
    }

    public void onVideoSize(final int w, final int h) {
        ui.post(new Runnable() {
            public void run() {
                if (hw == null) return;
                if (view != null) view.setVideoSize(w, h);
                applyCardAspect(w, h);
            }
        });
    }

    public void onFirstFrame() {
        ui.post(new Runnable() {
            public void run() {
                if (hw == null || view == null) return;
                view.showHardwareFrame();
                if (panel != null) panel.setVisibility(GONE);
                if (status != null) status.setVisibility(GONE);
            }
        });
    }

    public void onFallback() {
        ui.post(new Runnable() {
            public void run() {
                if (hw == null) return;
                HwStreamClient old = hw;
                hw = null;
                old.stopClient();
                say("切换兼容模式…");
                if (active) connectLegacy();
            }
        });
    }

    public void onFrame(final Bitmap b) {
        synchronized (frameLock) {
            if (framePending) return;
            framePending = true;
        }
        ui.post(new Runnable() {
            public void run() {
                synchronized (frameLock) {
                    framePending = false;
                }
                if (view != null) view.setFrame(b);
                if (b != null) applyCardAspect(b.getWidth(), b.getHeight());
                if (panel != null && view != null && view.hasFrame()) {
                    panel.setVisibility(GONE);
                }
            }
        });
    }
}