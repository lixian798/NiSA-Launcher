package com.nisalauncher.ns.data;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

/**
 * v1.0.15：本机音乐应用（轻澄音乐 com.smartmusic.car）联动桥。
 *
 * <p>背景：轻澄音乐走 API19 兼容路线，没有 MediaSession，所以桌面原来只能拿到
 * 蓝牙 AVRCP 的歌名/播放态 —— 在「设置 → 音乐应用」里指定轻澄音乐后，
 * 点音乐卡能打开它，但卡片仍然显示「未连接 / 未在播放」，和 App 内实际播放状态不同步。
 *
 * <p>轻澄音乐的对外协议（CarLauncher 的 QingChengBridge 已在用同一套）：
 * <ul>
 *   <li>播放状态：它每 ~0.5 秒发一条 {@code com.smartmusic.car.STATE} 广播
 *       （title / artist / path / pos / dur / playing / lyric / lyric_next）；</li>
 *   <li>播控指令：外部发 {@code com.smartmusic.car.CMD}（cmd = toggle/next/prev/pause/resume…），
 *       显式 setPackage 保证 Android 8+ 也能投递到它的清单接收器。</li>
 * </ul>
 *
 * <p>这里只做两件事：
 * <ol>
 *   <li>收到 STATE → 写进 {@link DataHub} 的蓝牙音乐槽（updateTrack / updateProgress /
 *       updateLyricLine / updatePlayStatus），音乐卡自然显示歌名、歌手、歌词、进度和播放键状态；</li>
 *   <li>{@link #sendCmd} 把卡片的上一首/播放暂停/下一首转成 CMD 广播。</li>
 * </ol>
 *
 * <p>只在用户「设置 → 音乐应用」指定的就是轻澄音乐时生效；指定的是别的 App 时
 * 这里不收也不发，DataHub / 音乐卡保持原来的蓝牙逻辑。
 */
public class LocalMusicBridge {

    public static final String PKG = "com.smartmusic.car";
    public static final String ACTION_STATE = "com.smartmusic.car.STATE";
    public static final String ACTION_CMD = "com.smartmusic.car.CMD";

    public static final String CMD_TOGGLE = "toggle";
    public static final String CMD_NEXT = "next";
    public static final String CMD_PREV = "prev";
    public static final String CMD_PAUSE = "pause";
    public static final String CMD_RESUME = "resume";

    private static final String EX_TITLE = "title";
    private static final String EX_ARTIST = "artist";
    private static final String EX_POS = "pos";
    private static final String EX_DUR = "dur";
    private static final String EX_PLAYING = "playing";
    private static final String EX_LYRIC = "lyric";

    private final Context ctx;
    private final DataHub hub;
    private final Prefs prefs;
    private BroadcastReceiver recv;

    public LocalMusicBridge(Context c, DataHub hub, Prefs prefs) {
        this.ctx = c.getApplicationContext();
        this.hub = hub;
        this.prefs = prefs;
    }

    /** 当前「设置 → 音乐应用」指定的就是轻澄音乐。 */
    public boolean isDesignated() {
        return prefs != null && PKG.equals(prefs.getMusicApp());
    }

    public void start() {
        if (recv != null) return;
        recv = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent it) {
                onState(it);
            }
        };
        try {
            ctx.registerReceiver(recv, new IntentFilter(ACTION_STATE));
        } catch (Throwable t) {
            recv = null;
        }
    }

    public void stop() {
        if (recv == null) return;
        try {
            ctx.unregisterReceiver(recv);
        } catch (Throwable ignored) {
        }
        recv = null;
    }

    private void onState(Intent it) {
        if (it == null || !isDesignated()) return;
        try {
            String title = safe(it.getStringExtra(EX_TITLE));
            if (title.length() == 0) return;          // 队列空/没歌：不写，卡片保持占位提示
            String artist = safe(it.getStringExtra(EX_ARTIST));
            long pos = Math.max(0, it.getIntExtra(EX_POS, 0));
            long dur = Math.max(0, it.getIntExtra(EX_DUR, 0));
            boolean playing = it.getBooleanExtra(EX_PLAYING, false);
            String lyric = safe(it.getStringExtra(EX_LYRIC));

            hub.updateTrack(title, artist, null, dur);
            if (lyric.length() > 0) hub.updateLyricLine(lyric);
            hub.updateProgress(pos, dur);
            hub.updatePlayStatus(playing);
        } catch (Throwable ignored) {
        }
    }

    /** 发播控指令给轻澄音乐；setPackage 让它走显式投递（Android 8+ 也能到清单接收器）。 */
    public static void sendCmd(Context c, String cmd) {
        if (c == null || cmd == null || cmd.length() == 0) return;
        try {
            Intent i = new Intent(ACTION_CMD);
            i.putExtra("cmd", cmd);
            i.setPackage(PKG);
            c.sendBroadcast(i);
        } catch (Throwable ignored) {
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}