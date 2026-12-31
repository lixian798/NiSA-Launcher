package com.nisalauncher.ns.binder;

import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;

/**
 * 标准蓝牙音乐后端 —— 不用任何车厂 binder，只用系统公开的 A2DP / AVRCP 通道。
 *
 * <p>职责只有三件，而且三件全部走 AOSP 公开 API，任何安卓车机都支持：
 * <ol>
 *   <li><b>连接状态</b>：监听 {@code BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED}
 *       （A2DP 是否连上手机），启动时用 {@code getProfileConnectionState(A2DP)} 补一次初值；</li>
 *   <li><b>播放状态</b>：监听 {@code BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED}
 *       （AVRCP 推过来的 play/pause）；</li>
 *   <li><b>控制</b>：{@code AudioManager.dispatchMediaKeyEvent} 发标准媒体键，
 *       系统蓝牙栈会自动把它翻成 AVRCP 命令发给手机 —— 这就是「桌面按钮控制手机蓝牙音乐」
 *       在非 HSAE 车机上的通用做法，API 19 起可用；更低版本退化成
 *       {@code ACTION_MEDIA_BUTTON} 广播。</li>
 * </ol>
 *
 * <p>元数据（歌名/歌手/时长）不在这一层：它由
 * {@link com.nisalauncher.ns.recv.MediaNotificationService} 从系统媒体通知里读，
 * 那是 AVRCP 元数据在通用车机上唯一公开可见的落点。
 */
public final class StdBtMusic implements BtBackend {

    public interface Listener {
        void onEvent(String what, String detail);
    }

    private static final String TAG = "StdBtMusic";

    /** A2DP 播放状态变更广播的 extra key，AOSP 里没给公开常量。 */
    private static final String EXTRA_PLAYING_STATE =
            "android.bluetooth.a2dp.extra.PLAYING_STATE";

    private final Context ctx;
    private final AudioManager am;
    private final Listener listener;
    private final BroadcastReceiver rx;

    private volatile boolean a2dpConnected;
    private volatile boolean playing;
    private volatile boolean registered;

    /**
     * 最后一次「收到蓝牙侧信号」的时刻。个别车机的蓝牙栈
     * {@code getProfileConnectionState(A2DP)} 常年报未连接（HSAE 那台也这样），
     * 但 AVRCP 广播和媒体通知照常在跑 —— 那就把「收到信号」本身当作在连的证据。
     */
    private volatile long lastSignalAt;

    /** 信号有效期：10 分钟没有新信号才认为不算在连（暂停时通知还挂着，不会掉）。 */
    private static final long SIGNAL_WINDOW_MS = 10 * 60 * 1000L;

    private StdBtMusic(Context c, Listener l) {
        ctx = c;
        listener = l;
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        rx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                try {
                    handle(intent);
                } catch (Throwable t) {
                    Log.w(TAG, "rx error: " + t);
                }
            }
        };
    }

    /**
     * 连接标准通道。车机没有蓝牙硬件时返回 null（调用方会当成「没有蓝牙音乐」，
     * 界面按原有逻辑显示未连接，不报错）。
     */
    public static StdBtMusic connect(Context c, Listener l) {
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) return null;
            StdBtMusic b = new StdBtMusic(c.getApplicationContext(), l);
            if (!b.register(adapter)) return null;
            return b;
        } catch (Throwable t) {
            Log.w(TAG, "connect failed: " + t);
            return null;
        }
    }

    private boolean register(BluetoothAdapter adapter) {
        try {
            IntentFilter f = new IntentFilter();
            f.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
            f.addAction(BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED);
            f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
            ctx.registerReceiver(rx, f);
            registered = true;
        } catch (Throwable t) {
            Log.w(TAG, "registerReceiver failed: " + t);
            return false;
        }

        // 初值：桌面是在蓝牙早就连好的情况下启动的，等广播会一直等到下次重连
        try {
            int st = adapter.getProfileConnectionState(BluetoothProfile.A2DP);
            a2dpConnected = st == BluetoothProfile.STATE_CONNECTED;
        } catch (Throwable ignored) {
        }
        emit("conn", a2dpConnected ? "A2DP 已连接" : "A2DP 未连接");
        return true;
    }

    private void handle(Intent intent) {
        if (intent == null) return;
        String a = intent.getAction();
        if (a == null) return;

        if (BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED.equals(a)) {
            int st = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1);
            boolean now = st == BluetoothProfile.STATE_CONNECTED;
            // 任何一次状态广播都算蓝牙侧活着（含正在连接/正在断开）
            lastSignalAt = SystemClock.elapsedRealtime();
            if (now != a2dpConnected) {
                a2dpConnected = now;
                if (!now) {
                    playing = false;
                    emit("playing", "0");
                }
            }
            emit("conn", now ? "A2DP 已连接" : ("A2DP 断开(state=" + st + ")"));
        } else if (BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED.equals(a)) {
            int ps = intent.getIntExtra(EXTRA_PLAYING_STATE, -1);
            if (ps < 0) ps = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1);
            boolean now = ps == BluetoothA2dp.STATE_PLAYING;
            playing = now;
            lastSignalAt = SystemClock.elapsedRealtime();
            emit("playing", now ? "1" : "0");
        } else if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(a)) {
            int st = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1);
            if (st == BluetoothAdapter.STATE_OFF) {
                a2dpConnected = false;
                playing = false;
                lastSignalAt = 0;
                emit("playing", "0");
                emit("conn", "蓝牙已关闭");
            }
        }
    }

    /** 媒体通知到达 = 手机侧确实有 AVRCP 数据在流（由通知监听服务调用）。 */
    public void noteMetaSignal() {
        lastSignalAt = SystemClock.elapsedRealtime();
    }

    @Override
    public boolean isConnected() {
        if (a2dpConnected) return true;
        // 1) 最近收到过蓝牙侧信号（AVRCP 广播 / 媒体通知）就算在连；
        //    个别车机的 A2DP 连接状态常年报未连接，只能靠这条兜底。
        long last = lastSignalAt;
        if (last > 0 && SystemClock.elapsedRealtime() - last < SIGNAL_WINDOW_MS) return true;
        // 2) 兜底再问一次 profile 状态（广播丢了/开机就绪时）
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) return false;
            int st = adapter.getProfileConnectionState(BluetoothProfile.A2DP);
            a2dpConnected = st == BluetoothProfile.STATE_CONNECTED;
            return a2dpConnected;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 当前是否在播（AVRCP 推过来的状态）。 */
    public boolean isPlaying() {
        return playing;
    }

    @Override
    public void play() {
        key(KeyEvent.KEYCODE_MEDIA_PLAY);
    }

    @Override
    public void pause() {
        key(KeyEvent.KEYCODE_MEDIA_PAUSE);
    }

    @Override
    public void prev() {
        key(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
    }

    @Override
    public void next() {
        key(KeyEvent.KEYCODE_MEDIA_NEXT);
    }

    /**
     * 发一次标准媒体键。系统蓝牙栈会把它转成 AVRCP 命令发给已连接手机，
     * 所以不需要知道对方是什么播放器、也不需要任何厂商接口。
     */
    private void key(int code) {
        long now = SystemClock.uptimeMillis();
        try {
            if (Build.VERSION.SDK_INT >= 19 && am != null) {
                am.dispatchMediaKeyEvent(new KeyEvent(now, now,
                        KeyEvent.ACTION_DOWN, code, 0));
                am.dispatchMediaKeyEvent(new KeyEvent(now, now,
                        KeyEvent.ACTION_UP, code, 0));
            } else {
                KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0);
                KeyEvent up = new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0);
                ctx.sendBroadcast(new Intent(Intent.ACTION_MEDIA_BUTTON)
                        .putExtra(Intent.EXTRA_KEY_EVENT, down));
                ctx.sendBroadcast(new Intent(Intent.ACTION_MEDIA_BUTTON)
                        .putExtra(Intent.EXTRA_KEY_EVENT, up));
            }
            emit("key", "code=" + code);
        } catch (Throwable t) {
            emit("err", "dispatch 失败: " + t);
        }
    }

    @Override
    public void unregister() {
        if (!registered) return;
        registered = false;
        try {
            ctx.unregisterReceiver(rx);
        } catch (Throwable ignored) {
        }
    }

    private void emit(String what, String detail) {
        if (listener != null) listener.onEvent(what, detail);
    }
}
