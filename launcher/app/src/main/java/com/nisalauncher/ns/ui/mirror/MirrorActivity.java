package com.nisalauncher.ns.ui.mirror;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 投屏全屏页（保留自原 CarLink 车机端）。纯原生 MJPEG 查看器，无浏览器、无地址栏。
 * 由桌面大卡片的「全屏」按钮进入；断开后 finish() 回到桌面。
 */
public class MirrorActivity extends Activity implements MirrorView.Listener, StreamClient.Listener, HwStreamClient.Listener {

    private static final int[] QUALITY = {360, 480, 720};
    private static final int[] FPS_OPTIONS = {15, 24, 30, 45, 60};
    private static final int DEFAULT_FPS = 30;

    private MirrorStageView view;
    private TextView status;
    private LinearLayout bar;
    private Button btnAddr, btnSearch, btnConnect, btnFit, btnSwap, btnQuality, btnFps, btnExit;

    private SharedPreferences sp;
    /** 手机地址与桌面卡片共用同一份偏好，任一处改都能同步 */
    private SharedPreferences hostSp;
    private StreamClient client;
    private HwStreamClient hw;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newSingleThreadExecutor();

    private final Object uiLock = new Object();
    private boolean framePending;

    private String host = "";
    private int sz = 720;
    private int fps = DEFAULT_FPS;
    private int swap = 0;
    /** 0=完整 1=裁剪 2=拉伸 */
    private int fitMode = 0;
    private boolean barVisible = false;

    private final Runnable autoHideBar = new Runnable() {
        @Override
        public void run() {
            if (connected() && view.hasFrame()) {
                showBar(false);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        sp = getSharedPreferences("nisa_prefs", MODE_PRIVATE);
        hostSp = sp;
        host = hostSp.getString("mirror_host", "");
        sz = sp.getInt("mirror_sz", 720);
        fps = sp.getInt("mirror_fps", DEFAULT_FPS);
        swap = sp.getInt("mirror_swap", 0);
        fitMode = sp.getInt("mirror_fit2", 0);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF000000);

        view = new MirrorStageView(this);
        root.addView(view, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        status = new TextView(this);
        status.setTextColor(0xFFECEFF1);
        status.setTextSize(18);
        status.setGravity(android.view.Gravity.CENTER);
        status.setVisibility(View.GONE);
        root.addView(status, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(10), dp(8), dp(10), dp(8));

        btnAddr = barButton("地址");
        btnSearch = barButton("搜索手机");
        btnConnect = barButton("连接");
        btnFit = barButton("完整 显示");
        btnSwap = barButton("红蓝 正常");
        btnQuality = barButton("画质 480");
        btnFps = barButton("帧率 30");
        btnExit = barButton("退出");
        bar.addView(btnAddr);
        bar.addView(btnSearch);
        bar.addView(btnConnect);
        bar.addView(btnFit);
        bar.addView(btnSwap);
        bar.addView(btnQuality);
        bar.addView(btnFps);
        bar.addView(btnExit);
        root.addView(bar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        setContentView(root);

        view.setListener(this);
        view.setFitMode(fitMode);
        refreshButtons();

        btnAddr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askAddress();
            }
        });
        btnSearch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                discover();
            }
        });
        btnConnect.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (connected()) {
                    stopClient();
                    say("已断开");
                } else {
                    connect();
                }
            }
        });
        btnFit.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                fitMode = (fitMode + 1) % 3;
                view.setFitMode(fitMode);
                sp.edit().putInt("mirror_fit2", fitMode).apply();
                refreshButtons();
                keepBarForAWhile();
            }
        });
        btnSwap.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                swap = swap == 0 ? 1 : 0;
                sp.edit().putInt("mirror_swap", swap).apply();
                refreshButtons();
                sendQuiet("/color?swap=" + swap);
                keepBarForAWhile();
            }
        });
        btnQuality.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sz = nextQuality(sz);
                sp.edit().putInt("mirror_sz", sz).apply();
                refreshButtons();
                if (connected()) {
                    connect();
                }
                keepBarForAWhile();
            }
        });
        btnFps.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                fps = nextFps(fps);
                sp.edit().putInt("mirror_fps", fps).apply();
                refreshButtons();
                if (connected()) {
                    connect();
                }
                keepBarForAWhile();
            }
        });
        btnExit.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopClient();
                finish();
            }
        });

        goFullscreen();
        showBar(true);
        ui.postDelayed(autoHideBar, 9000);

        if (host.length() > 0) {
            connect();
        } else {
            discover();
        }
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private Button barButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(13);
        b.setMinHeight(dp(40));
        b.setPadding(dp(12), dp(6), dp(12), dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private int nextFps(int cur) {
        for (int i = 0; i < FPS_OPTIONS.length; i++) {
            if (FPS_OPTIONS[i] == cur) {
                return FPS_OPTIONS[(i + 1) % FPS_OPTIONS.length];
            }
        }
        return 30;
    }

    private int nextQuality(int cur) {
        for (int i = 0; i < QUALITY.length; i++) {
            if (QUALITY[i] == cur) {
                return QUALITY[(i + 1) % QUALITY.length];
            }
        }
        return 480;
    }

    private boolean connected() {
        return hw != null || client != null;
    }

    private void refreshButtons() {
        btnFit.setText(fitMode == 1 ? "裁剪 铺满" : (fitMode == 2 ? "拉伸 铺满" : "完整 显示"));
        btnSwap.setText(swap == 0 ? "红蓝 正常" : "红蓝 互换");
        btnQuality.setText("画质 " + sz);
        btnFps.setText("帧率 " + fps);
        btnConnect.setText(connected() ? "断开" : "连接");
        btnAddr.setText(host.length() > 0 ? host : "地址");
    }

    private void goFullscreen() {
        Window w = getWindow();
        w.setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        View d = w.getDecorView();
        d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            goFullscreen();
        }
    }

    private void showBar(boolean show) {
        barVisible = show;
        bar.setVisibility(show ? View.VISIBLE : View.GONE);
        ui.removeCallbacks(autoHideBar);
    }

    private void keepBarForAWhile() {
        showBar(true);
        ui.postDelayed(autoHideBar, 6000);
    }

    @Override
    public void onHotArea() {
        if (barVisible) {
            showBar(false);
        } else {
            refreshButtons();
            keepBarForAWhile();
        }
    }

    @Override
    public void onBlankTap() {
        if (!barVisible) {
            refreshButtons();
        }
        keepBarForAWhile();
    }

    private String base() {
        return "http://" + host + ":" + Discovery.PORT;
    }

    private void connect() {
        stopClient();
        if (host.length() == 0) {
            discover();
            return;
        }
        say("正在连接 " + host + " …");
        hw = new HwStreamClient(host, sz, fps, view, this);
        hw.start();
        refreshButtons();
    }

    private void connectLegacy() {
        client = new StreamClient(base(), sz, Math.min(30, fps), swap, this);
        client.start();
        refreshButtons();
    }

    private void stopClient() {
        if (hw != null) {
            hw.stopClient();
            hw = null;
        }
        if (client != null) {
            client.stopClient();
            client = null;
        }
        if (view != null) {
            view.clearFrame();
        }
        refreshButtons();
    }

    private void discover() {
        say("正在局域网里找手机…\n手机要先点「开始投屏」");
        Discovery.scan(new Discovery.Callback() {
            @Override
            public void onFound(final String h) {
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        host = h;
                        hostSp.edit().putString("mirror_host", host).apply();
                        refreshButtons();
                        connect();
                    }
                });
            }

            @Override
            public void onDone(final String message) {
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!connected()) {
                            say(message + "\n点屏幕顶部可调出控制条");
                        }
                    }
                });
            }
        });
    }

    private void askAddress() {
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setHint("192.168.43.1");
        et.setText(host);
        new AlertDialog.Builder(this)
                .setTitle("手机地址")
                .setView(et)
                .setPositiveButton("连接", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        String h = normaliseHost(et.getText().toString());
                        if (h.length() == 0) {
                            say("地址没填对，形如 192.168.43.1");
                            return;
                        }
                        host = h;
                        hostSp.edit().putString("mirror_host", host).apply();
                        connect();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
        goFullscreen();
    }

    private static String normaliseHost(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.toLowerCase().startsWith("http://")) {
            s = s.substring(7);
        }
        if (s.toLowerCase().startsWith("https://")) {
            s = s.substring(8);
        }
        int slash = s.indexOf('/');
        if (slash > 0) {
            s = s.substring(0, slash);
        }
        int colon = s.indexOf(':');
        if (colon > 0) {
            s = s.substring(0, colon);
        }
        return s.trim();
    }

    @Override
    public void onVideoSize(final int w, final int h) {
        ui.post(new Runnable() {
            @Override
            public void run() {
                if (hw != null) {
                    view.setVideoSize(w, h);
                }
            }
        });
    }

    @Override
    public void onFirstFrame() {
        ui.post(new Runnable() {
            @Override
            public void run() {
                if (hw != null) {
                    view.showHardwareFrame();
                    status.setVisibility(View.GONE);
                }
            }
        });
    }

    @Override
    public void onFallback() {
        ui.post(new Runnable() {
            @Override
            public void run() {
                if (hw == null) {
                    return;
                }
                HwStreamClient old = hw;
                hw = null;
                old.stopClient();
                say("切换兼容模式…");
                connectLegacy();
            }
        });
    }

    @Override
    public void onFrame(final Bitmap b) {
        synchronized (uiLock) {
            if (framePending) {
                return;
            }
            framePending = true;
        }
        ui.post(new Runnable() {
            @Override
            public void run() {
                synchronized (uiLock) {
                    framePending = false;
                }
                view.setFrame(b);
                if (status.getVisibility() != View.GONE) {
                    status.setVisibility(View.GONE);
                }
            }
        });
    }

    @Override
    public void onState(final String text) {
        ui.post(new Runnable() {
            @Override
            public void run() {
                if (text == null) {
                    if (view.hasFrame()) {
                        status.setVisibility(View.GONE);
                    }
                } else {
                    status.setVisibility(View.VISIBLE);
                    status.setText(text);
                }
            }
        });
    }

    private void say(String text) {
        status.setVisibility(View.VISIBLE);
        status.setText(text);
    }

    @Override
    public void onTap(final float nx, final float ny) {
        sendQuiet("/tap?nx=" + fmt(nx) + "&ny=" + fmt(ny));
    }

    @Override
    public void onSwipe(final float x1, final float y1, final float x2, final float y2, final int ms) {
        sendQuiet("/tap?nx=" + fmt(x1) + "&ny=" + fmt(y1)
                + "&nx2=" + fmt(x2) + "&ny2=" + fmt(y2) + "&ms=" + ms);
    }

    private static String fmt(float v) {
        int n = Math.round(v * 10000f);
        return String.valueOf(n / 10000f);
    }

    private void sendQuiet(final String path) {
        if (host.length() == 0) {
            return;
        }
        final String url = base() + path;
        try {
            net.execute(new Runnable() {
                @Override
                public void run() {
                    HttpURLConnection c = null;
                    try {
                        c = (HttpURLConnection) new URL(url).openConnection();
                        c.setConnectTimeout(1500);
                        c.setReadTimeout(1500);
                        c.setUseCaches(false);
                        InputStream in = c.getInputStream();
                        byte[] skip = new byte[256];
                        in.read(skip);
                        in.close();
                    } catch (Exception ignored) {
                    } finally {
                        if (c != null) {
                            c.disconnect();
                        }
                    }
                }
            });
        } catch (Exception ignored) {
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // 方向盘 / 硬件媒体键转发到手机当前媒体会话
        switch (keyCode) {
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                sendQuiet("/key?code=" + KeyEvent.KEYCODE_MEDIA_NEXT);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_DPAD_LEFT:
                sendQuiet("/key?code=" + KeyEvent.KEYCODE_MEDIA_PREVIOUS);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                sendQuiet("/key?code=" + KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public void onBackPressed() {
        if (!barVisible) {
            refreshButtons();
            keepBarForAWhile();
        } else {
            showBar(false);
        }
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        stopClient();
        net.shutdownNow();
        super.onDestroy();
    }
}
