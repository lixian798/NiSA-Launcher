package com.nisalauncher.ns.data;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Environment;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.security.MessageDigest;
import java.util.ArrayList;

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
 *       setLocalLyrics / updatePlayStatus），音乐卡自然显示歌名、歌手、歌词、进度和播放键状态；</li>
 *   <li>{@link #sendCmd} 把卡片的上一首/播放暂停/下一首转成 CMD 广播。</li>
 * </ol>
 *
 * <p>v1.0.60：歌词改为多行窗口显示。优先直接读取歌曲旁边的 .lrc 或轻澄音乐的
 * 联网歌词缓存（与轻澄音乐同一路径/算法），取当前句及前后各 3 句填满极简卡歌词区；
 * 读不到 .lrc 时用历史记录拼「上两句 + 当前句 + 下一句」；没有歌词时清空保持空白。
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
    private static final String EX_PATH = "path";
    private static final String EX_POS = "pos";
    private static final String EX_DUR = "dur";
    private static final String EX_PLAYING = "playing";
    private static final String EX_LYRIC = "lyric";
    private static final String EX_LYRIC_NEXT = "lyric_next";

    private static final int LYRIC_BEFORE = 3;
    private static final int LYRIC_AFTER = 3;

    private final Context ctx;
    private final DataHub hub;
    private final Prefs prefs;
    private BroadcastReceiver recv;

    private String lyricPath = "";
    private String lastShown = "", prev1 = "", prev2 = "";
    private String lrcTriedLyric = "";
    private ArrayList<String> lrcLines;
    private String lastLyricKey = "";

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
            String path = safe(it.getStringExtra(EX_PATH));
            long pos = Math.max(0, it.getIntExtra(EX_POS, 0));
            long dur = Math.max(0, it.getIntExtra(EX_DUR, 0));
            boolean playing = it.getBooleanExtra(EX_PLAYING, false);
            String lyric = safe(it.getStringExtra(EX_LYRIC)).trim();
            String lyricNext = safe(it.getStringExtra(EX_LYRIC_NEXT)).trim();

            boolean trackChanged = path.length() > 0 && !path.equals(lyricPath);
            if (trackChanged) {
                lyricPath = path;
                lastShown = "";
                prev1 = "";
                prev2 = "";
                lrcLines = null;
                lrcTriedLyric = "";
                lastLyricKey = "";
            }
            if (lyric.length() > 0 && !lyric.equals(lastShown)) {
                prev2 = prev1;
                prev1 = lastShown;
                lastShown = lyric;
            }

            hub.updateTrack(title, artist, null, dur);
            pushLyrics(lyric, lyricNext);
            hub.updateProgress(pos, dur);
            hub.updatePlayStatus(playing);
        } catch (Throwable ignored) {
        }
    }

    /** 组装多行歌词窗口并写入 DataHub。 */
    private void pushLyrics(String lyric, String next) {
        if (lyric.length() == 0) {
            String key = "empty|" + next;
            if (key.equals(lastLyricKey)) return;
            lastLyricKey = key;
            hub.setLocalLyrics(null, -1, "", next);
            return;
        }

        // 优先读整首 .lrc，取当前句前后各 3 句；读不到再回退历史三句。
        if (lrcLines == null && lyricPath.length() > 0
                && !lyric.equals(lrcTriedLyric)) {
            lrcTriedLyric = lyric;
            lrcLines = loadLrcLines(lyricPath);
        }

        String[] win = null;
        int cur = -1;
        if (lrcLines != null && lrcLines.size() > 0) {
            int idx = findLine(lrcLines, lyric);
            if (idx >= 0) {
                int from = Math.max(0, idx - LYRIC_BEFORE);
                int to = Math.min(lrcLines.size(), idx + LYRIC_AFTER + 1);
                int maxN = LYRIC_BEFORE + LYRIC_AFTER + 1;
                if (to - from > maxN) {
                    to = from + maxN;
                }
                if (to - from < maxN && from > 0) {
                    from = Math.max(0, to - maxN);
                }
                ArrayList<String> w = new ArrayList<String>(to - from);
                for (int i = from; i < to; i++) w.add(lrcLines.get(i));
                win = w.toArray(new String[w.size()]);
                cur = idx - from;
            }
        }
        if (win == null) {
            ArrayList<String> w = new ArrayList<String>(5);
            if (prev2.length() > 0 && !prev2.equals(prev1)) w.add(prev2);
            if (prev1.length() > 0 && !prev1.equals(lyric)) w.add(prev1);
            cur = w.size();
            w.add(lyric);
            if (next.length() > 0 && !next.equals(lyric)) w.add(next);
            win = w.toArray(new String[w.size()]);
        }

        StringBuilder kb = new StringBuilder();
        kb.append(cur).append('|').append(next).append('|');
        for (int i = 0; i < win.length; i++) kb.append(win[i]).append('\u0001');
        String key = kb.toString();
        if (key.equals(lastLyricKey)) return;
        lastLyricKey = key;
        hub.setLocalLyrics(win, cur, lyric, next);
    }

    private static int findLine(ArrayList<String> lines, String lyric) {
        for (int i = 0; i < lines.size(); i++) {
            if (lyric.equals(lines.get(i))) return i;
        }
        return -1;
    }

    /** 读取与轻澄音乐同源的 .lrc：优先歌曲同目录同名文件，其次联网歌词缓存。 */
    private ArrayList<String> loadLrcLines(String audioPath) {
        File f = null;
        try {
            int dot = audioPath.lastIndexOf('.');
            if (dot > 0) {
                File side = new File(audioPath.substring(0, dot) + ".lrc");
                if (side.isFile() && side.length() > 0) f = side;
            }
            if (f == null) {
                File cache = lrcCacheFile(audioPath);
                if (cache != null && cache.isFile() && cache.length() > 0) f = cache;
            }
        } catch (Throwable ignored) {
        }
        if (f == null) return null;
        ArrayList<String> out = new ArrayList<String>();
        BufferedReader br = null;
        try {
            br = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) {
                String text = stripLrcLine(line);
                if (text != null && text.length() > 0) out.add(text);
            }
        } catch (Throwable ignored) {
        } finally {
            if (br != null) try {
                br.close();
            } catch (Throwable ignored) {
            }
        }
        return out.isEmpty() ? null : out;
    }

    private File lrcCacheFile(String audioPath) {
        try {
            File dataRoot = null;
            File ext = ctx.getExternalFilesDir(null);
            if (ext != null) {
                File p1 = ext.getParentFile();          // .../Android/data/com.nisalauncher.ns
                File p2 = p1 != null ? p1.getParentFile() : null; // .../Android/data
                dataRoot = p2;
            }
            if (dataRoot == null) {
                dataRoot = new File(Environment.getExternalStorageDirectory(), "Android/data");
            }
            File dir = new File(new File(new File(dataRoot, PKG), "files"), "lyric");
            return new File(dir, md5(audioPath) + ".lrc");
        } catch (Throwable t) {
            return null;
        }
    }

    private static String stripLrcLine(String raw) {
        if (raw == null) return null;
        String line = raw.trim();
        if (line.length() == 0) return null;
        boolean hasStamp = false;
        int guard = 0;
        while (line.startsWith("[") && guard++ < 12) {
            int close = line.indexOf(']');
            if (close < 0) break;
            String tag = line.substring(1, close);
            line = line.substring(close + 1);
            if (isStamp(tag)) hasStamp = true;
            else if (tag.indexOf(':') >= 0) return null; // [ti:] [ar:] 等元信息
        }
        if (!hasStamp) return null;
        String text = line.trim();
        return text.length() > 0 ? text : null;
    }

    private static boolean isStamp(String tag) {
        if (tag == null || tag.length() < 4) return false;
        int colon = tag.indexOf(':');
        if (colon <= 0) return false;
        for (int i = 0; i < colon; i++) {
            if (!Character.isDigit(tag.charAt(i))) return false;
        }
        for (int i = colon + 1; i < tag.length(); i++) {
            char ch = tag.charAt(i);
            if (!Character.isDigit(ch) && ch != '.' && ch != ':') return false;
        }
        return true;
    }

    private static String md5(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] b = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < b.length; i++) {
                String h = Integer.toHexString(b[i] & 0xFF);
                if (h.length() == 1) sb.append('0');
                sb.append(h);
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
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
