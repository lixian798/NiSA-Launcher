package com.nisalauncher.ns.data;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * v1.0.52：车机自带蓝牙音乐（Chery-T1A 等）联动桥。
 *
 * <p>车机蓝牙音乐 App 是 {@code com.chery.bt}（系统里显示为「蓝牙」），
 * 真正播放和元数据由 {@code com.chery.media} 通过自带的 MediaSession 服务发布：
 * <ul>
 *   <li>服务动作 {@code com.yfve.media.MEDIA_SESSION}（com.yfve.avn 里的
 *       ProxyMediaSessionService），返回 {@code com.media.session.ISessionManager}；</li>
 *   <li>{@code getSessions(null, 0)} 拿到所有活动会话，挑出包名 com.chery.media
 *       且 tag 含 BT 的控制器；</li>
 *   <li>控制器 binder 上直接读 getMetadata / getPlaybackState，拿到歌名、歌手、
 *       专辑、时长、播放态与进度；</li>
 *   <li>播控走车机现成的 {@code com.chery.vr.btmusic.request} 广播，
 *       extra {@code BT_REQUEST} = PLAY / PAUSE / NEXT / PAST。</li>
 * </ul>
 *
 * <p>只有当用户在「设置 → 音乐应用」选了「车机蓝牙音乐」（包名 com.chery.bt）时
 * 才绑定和轮询；没选时不占任何资源。轮询由 DataHub 的 1 秒仲裁 tick 驱动。
 */
public final class CarBtMusicBridge {

    /** 车机蓝牙音乐 App 包名（Chery-T1A 系统应用 com.chery.bt，桌面显示名「蓝牙」）。 */
    public static final String PKG_BT = "com.chery.bt";
    /** 设置页与卡片占位统一用这个易懂的名字。 */
    public static final String LABEL_BT = "车机蓝牙音乐";

    private static final String PKG_MEDIA = "com.chery.media";
    private static final String ACTION_MEDIA_SESSION = "com.yfve.media.MEDIA_SESSION";
    private static final String ACTION_BT_CMD = "com.chery.vr.btmusic.request";
    private static final String EX_BT_REQUEST = "BT_REQUEST";

    public static final String CMD_PLAY = "PLAY";
    public static final String CMD_PAUSE = "PAUSE";
    public static final String CMD_NEXT = "NEXT";
    public static final String CMD_PREV = "PAST";

    private static final String DESC_MANAGER = "com.media.session.ISessionManager";
    private static final String DESC_CONTROLLER = "com.media.session.ISessionController";

    private static final int TX_GET_SESSIONS = 2;
    private static final int TX_GET_PACKAGE = 6;
    private static final int TX_GET_TAG = 7;
    private static final int TX_GET_METADATA = 23;
    private static final int TX_GET_PLAYBACK_STATE = 24;

    private static final int STATE_PLAYING = 3;

    private static final String KEY_TITLE = "android.media.metadata.TITLE";
    private static final String KEY_ARTIST = "android.media.metadata.ARTIST";
    private static final String KEY_ALBUM = "android.media.metadata.ALBUM";
    private static final String KEY_DURATION = "android.media.metadata.DURATION";

    private static final String TAG = "NiSACarBt";
    private static final long REBIND_MS = 5000;
    private static final long PROGRESS_SYNC_MS = 5000;
    private static final long PROGRESS_DRIFT_MS = 1500;

    private final Context ctx;
    private final DataHub hub;
    private final Prefs prefs;

    private IBinder manager;
    private boolean registered;
    private boolean binding;
    private long lastBindAt;
    private long lastLogAt;

    private boolean wasDesignated;
    private boolean sessionSeen;
    private boolean slotOwned;

    private String cTitle = "", cArtist = "", cAlbum = "";
    private Bitmap cArt;
    private long cDuration;
    private boolean cPlaying;
    private long lastProgressPos;
    private long lastProgressAt;

    private static final class Playback {
        boolean valid;
        int state;
        long position;
        float speed;
        long updateTime;
    }

    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            manager = service;
            binding = false;
            log("媒体会话服务已连接");
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            manager = null;
            binding = false;
            log("媒体会话服务断开，稍后重连");
        }
    };

    public CarBtMusicBridge(Context c, DataHub hub, Prefs prefs) {
        this.ctx = c.getApplicationContext();
        this.hub = hub;
        this.prefs = prefs;
    }

    /** 当前「设置 → 音乐应用」是否选中了车机蓝牙音乐。 */
    public boolean isDesignated() {
        return prefs != null && PKG_BT.equals(prefs.getMusicApp());
    }

    /** 最近一次轮询是否看到了车机蓝牙音乐会话（顶栏状态芯片用）。 */
    public boolean hasSession() {
        return sessionSeen;
    }

    /** 由 DataHub.arbTick 每秒调用一次：按需绑定并同步蓝牙音乐状态。 */
    public void tick() {
        boolean des = isDesignated();
        if (!des) {
            if (wasDesignated) {
                wasDesignated = false;
                if (slotOwned) {
                    slotOwned = false;
                    hub.clearMusicSlot();
                }
                sessionSeen = false;
                resetCache();
                unbind();
            }
            return;
        }

        if (!wasDesignated) {
            wasDesignated = true;
            sessionSeen = false;
            slotOwned = false;
            resetCache();
            hub.clearMusicSlot();
        }

        long now = SystemClock.elapsedRealtime();
        if (manager == null) {
            if (!binding && now - lastBindAt >= REBIND_MS) {
                if (registered) unbind();
                bind(now);
            }
            return;
        }

        try {
            poll(now);
        } catch (RemoteException re) {
            manager = null;
            binding = false;
            if (registered) unbind();
            log("读取蓝牙音乐会话失败，将重连: " + re);
        } catch (Throwable t) {
            logThrottled("读取蓝牙音乐会话异常: " + t);
        }
    }

    /** DataHub.stop() 时释放绑定。 */
    public void stop() {
        wasDesignated = false;
        sessionSeen = false;
        slotOwned = false;
        resetCache();
        unbind();
    }

    /* ------------------------------------------------------------ binding */

    private void bind(long now) {
        lastBindAt = now;
        try {
            Intent it = new Intent(ACTION_MEDIA_SESSION);
            it.addCategory(Intent.CATEGORY_DEFAULT);
            ResolveInfo ri = resolveService(it);
            if (ri == null || ri.serviceInfo == null) {
                logThrottled("未找到车机媒体会话服务");
                return;
            }
            ServiceInfo si = ri.serviceInfo;
            it.setComponent(new ComponentName(si.packageName, si.name));
            binding = true;
            registered = ctx.bindService(it, conn, Context.BIND_AUTO_CREATE);
            if (!registered) {
                binding = false;
                logThrottled("绑定车机媒体会话服务返回 false");
            }
        } catch (Throwable t) {
            binding = false;
            registered = false;
            logThrottled("绑定车机媒体会话服务失败: " + t);
        }
    }

    private ResolveInfo resolveService(Intent it) {
        try {
            List<ResolveInfo> list = ctx.getPackageManager().queryIntentServices(it, 0);
            if (list == null || list.isEmpty()) return null;
            for (int i = 0; i < list.size(); i++) {
                ResolveInfo ri = list.get(i);
                if (ri == null || ri.serviceInfo == null) continue;
                String pkg = ri.serviceInfo.packageName;
                String name = ri.serviceInfo.name;
                if ("com.yfve.avn".equals(pkg)
                        || (name != null && name.contains("ProxyMediaSessionService"))) {
                    return ri;
                }
            }
            return list.get(0);
        } catch (Throwable t) {
            return null;
        }
    }

    private void unbind() {
        manager = null;
        binding = false;
        if (!registered) return;
        registered = false;
        try {
            ctx.unbindService(conn);
        } catch (Throwable ignored) {
        }
    }

    /* --------------------------------------------------------------- poll */

    private void poll(long now) throws RemoteException {
        ArrayList<IBinder> sessions = getSessions();
        IBinder target = null;
        if (sessions != null) {
            for (int i = 0; i < sessions.size(); i++) {
                IBinder c = sessions.get(i);
                if (c == null) continue;
                String pkg = getString(c, TX_GET_PACKAGE);
                String tag = getString(c, TX_GET_TAG);
                if (PKG_MEDIA.equals(pkg)
                        && tag != null
                        && tag.toUpperCase(Locale.US).contains("BT")) {
                    target = c;
                    break;
                }
            }
        }

        if (target == null) {
            if (sessionSeen || slotOwned) {
                sessionSeen = false;
                if (slotOwned) {
                    slotOwned = false;
                    hub.clearMusicSlot();
                }
                resetCache();
            }
            return;
        }
        sessionSeen = true;

        Bundle meta = getMetadata(target);
        String title = pickText(meta, KEY_TITLE, "title");
        String artist = pickText(meta, KEY_ARTIST, "artist");
        String album = pickText(meta, KEY_ALBUM, "album");
        long duration = pickLong(meta, KEY_DURATION, "duration");
        Bitmap artwork = pickArtwork(meta);

        if (title.length() == 0 && artist.length() == 0) {
            /* 会话在（蓝牙已连）但还没拿到曲名：清掉旧歌，保持待机占位 */
            if (slotOwned) {
                slotOwned = false;
                hub.clearMusicSlot();
                resetCache();
            }
            return;
        }

        boolean trackChanged = false;
        if (!title.equals(cTitle) || !artist.equals(cArtist)
                || !album.equals(cAlbum) || (duration > 0 && duration != cDuration)) {
            boolean titleOrArtistChanged = !title.equals(cTitle) || !artist.equals(cArtist);
            if (titleOrArtistChanged) trackChanged = true;
            cTitle = title;
            cArtist = artist;
            cAlbum = album;
            if (duration > 0) cDuration = duration;
            else if (titleOrArtistChanged) cDuration = 0;
            hub.updateTrack(title, artist, album, cDuration > 0 ? cDuration : duration);
            slotOwned = true;
        }
        if (artwork != cArt) {
            cArt = artwork;
            hub.updateArtwork(artwork);
        }

        Playback pb = getPlayback(target);
        if (pb == null || !pb.valid) return;

        boolean playing = pb.state == STATE_PLAYING;
        long pos = pb.position;
        if (playing && pb.speed > 0f && pb.updateTime > 0) {
            long dt = now - pb.updateTime;
            if (dt > 0 && dt < 600000L) pos += (long) (dt * pb.speed);
        }
        if (pos < 0) pos = 0;
        if (cDuration > 0 && pos > cDuration) pos = cDuration;

        boolean playChanged = playing != cPlaying;
        long expected = cPlaying ? lastProgressPos + (now - lastProgressAt) : lastProgressPos;
        boolean needSync = trackChanged || playChanged
                || lastProgressAt == 0
                || now - lastProgressAt >= PROGRESS_SYNC_MS
                || Math.abs(pos - expected) > PROGRESS_DRIFT_MS;
        if (needSync) {
            hub.updateProgress(pos, cDuration);
            lastProgressPos = pos;
            lastProgressAt = now;
        }
        cPlaying = playing;
        hub.updatePlayStatus(playing);
    }

    private ArrayList<IBinder> getSessions() throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_MANAGER);
            data.writeInt(0);       // ComponentName listener = null
            data.writeInt(0);       // userId = 0（车机单用户）
            if (!manager.transact(TX_GET_SESSIONS, data, reply, 0)) return null;
            reply.readException();
            int n = reply.readInt();
            if (n <= 0) return null;
            ArrayList<IBinder> out = new ArrayList<IBinder>(n);
            for (int i = 0; i < n; i++) {
                IBinder b = reply.readStrongBinder();
                if (b != null) out.add(b);
            }
            return out;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private String getString(IBinder ctrl, int code) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_CONTROLLER);
            if (!ctrl.transact(code, data, reply, 0)) return null;
            reply.readException();
            return reply.readString();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private Bundle getMetadata(IBinder ctrl) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_CONTROLLER);
            if (!ctrl.transact(TX_GET_METADATA, data, reply, 0)) return null;
            reply.readException();
            int present = reply.readInt();
            if (present == 0) return null;
            return reply.readBundle(CarBtMusicBridge.class.getClassLoader());
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private Playback getPlayback(IBinder ctrl) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_CONTROLLER);
            if (!ctrl.transact(TX_GET_PLAYBACK_STATE, data, reply, 0)) return null;
            reply.readException();
            int present = reply.readInt();
            if (present == 0) return null;
            Playback pb = new Playback();
            pb.valid = true;
            pb.state = reply.readInt();
            pb.position = reply.readLong();
            pb.speed = reply.readFloat();
            pb.updateTime = reply.readLong();
            return pb;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    /* ---------------------------------------------------------- commands */

    /** 给车机蓝牙音乐发播控指令（通过车机自带的 VR 蓝牙音乐广播接收器）。 */
    public static void sendCmd(Context c, String cmd) {
        if (c == null || cmd == null || cmd.length() == 0) return;
        try {
            Intent i = new Intent(ACTION_BT_CMD);
            i.putExtra(EX_BT_REQUEST, cmd);
            i.setPackage(PKG_MEDIA);
            c.sendBroadcast(i);
        } catch (Throwable ignored) {
        }
    }

    /* ----------------------------------------------------------- helpers */

    private void resetCache() {
        cTitle = "";
        cArtist = "";
        cAlbum = "";
        cArt = null;
        cDuration = 0;
        cPlaying = false;
        lastProgressPos = 0;
        lastProgressAt = 0;
    }

    private static String pickText(Bundle b, String k1, String k2) {
        if (b == null) return "";
        try {
            Object v = b.get(k1);
            if (v == null) v = b.get(k2);
            if (v == null) return "";
            return String.valueOf(v).trim();
        } catch (Throwable t) {
            return "";
        }
    }

    /** v1.0.57：尝试从车机媒体会话元数据取专辑封面（Bitmap 或 JPEG 字节）；没有则 null。 */
    private static Bitmap pickArtwork(Bundle b) {
        if (b == null) return null;
        String[] keys = {
                "android.media.metadata.ALBUM_ART",
                "android.media.metadata.ART",
                "album_art", "art", "artwork"
        };
        try {
            for (int i = 0; i < keys.length; i++) {
                Object v = b.get(keys[i]);
                if (v instanceof Bitmap) return (Bitmap) v;
                if (v instanceof byte[]) {
                    byte[] d = (byte[]) v;
                    Bitmap bmp = BitmapFactory.decodeByteArray(d, 0, d.length);
                    if (bmp != null) return bmp;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static long pickLong(Bundle b, String k1, String k2) {
        if (b == null) return 0;
        try {
            Object v = b.containsKey(k1) ? b.get(k1) : b.get(k2);
            if (v instanceof Number) return Math.max(0L, ((Number) v).longValue());
            if (v != null) return Math.max(0L, Long.parseLong(String.valueOf(v)));
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private void log(String s) {
        try {
            Log.i(TAG, s);
        } catch (Throwable ignored) {
        }
    }

    private void logThrottled(String s) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastLogAt < 10000) return;
        lastLogAt = now;
        log(s);
    }
}
