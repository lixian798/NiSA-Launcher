package com.nisalauncher.ns.recv;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import com.nisalauncher.ns.data.DataHub;

/**
 * 通用车机的蓝牙音乐元数据入口。
 *
 * <p>背景：AVRCP 推来的歌名/歌手/时长，在非 HSAE 车机上没有公开 API 能直接读。
 * 但系统蓝牙应用收到 AVRCP 元数据后，几乎都会挂一条 MediaStyle 通知；
 * 通知里的 extras 就是唯一公开、跨厂商稳定的数据落点。
 *
 * <p>所以这一层只做一件事：把「媒体通知」的 extras 翻译成
 * {@link DataHub#updateTrack} / {@link DataHub#updateProgress}。
 * 控制键和连接状态在 {@link com.nisalauncher.ns.binder.StdBtMusic}，两路互不依赖。
 *
 * <p>需要用户在系统里允许一次「通知使用权」（API 18 起，车机一般都有这个开关）；
 * 没开就等于只拿到控制、没有歌名 —— 不会崩，也不会刷日志。
 */
public class MediaNotificationService extends NotificationListenerService {

    /** MediaSession token 的 extras key（API 21 起由系统媒体栈写入）。 */
    private static final String EXTRA_MEDIA_SESSION = "android.mediaSession";

    /** 通知分类（API 21 才公开常量，这里用协议字符串，编译目标停在 android-19 也能过）。 */
    private static final String CATEGORY_TRANSPORT = "transport";
    private static final String CATEGORY_SERVICE = "service";

    private String lastTitle = "";
    private String lastArtist = "";
    private long lastDuration = -1;

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            if (sbn == null || sbn.getNotification() == null) return;
            // 自己的通知、系统状态类通知直接丢
            if (getPackageName().equals(sbn.getPackageName())) return;

            Notification n = sbn.getNotification();
            Bundle ex = n.extras;
            if (ex == null) return;
            if (!isMediaNotification(n, ex)) return;

            String title = str(ex, Notification.EXTRA_TITLE);
            String artist = str(ex, Notification.EXTRA_TEXT);
            if (TextUtils.isEmpty(artist)) artist = str(ex, Notification.EXTRA_SUB_TEXT);
            if (TextUtils.isEmpty(artist)) artist = str(ex, "android.infoText");

            long duration = 0;
            Object max = ex.get(Notification.EXTRA_PROGRESS_MAX);
            if (max instanceof Integer) duration = ((Integer) max).longValue();
            else if (max instanceof Long) duration = ((Long) max).longValue();

            boolean changed = false;
            if (!TextUtils.isEmpty(title) && !title.equals(lastTitle)) {
                lastTitle = title;
                changed = true;
            }
            if (!TextUtils.isEmpty(artist) && !artist.equals(lastArtist)) {
                lastArtist = artist;
                changed = true;
            }
            if (duration > 0 && duration != lastDuration) {
                lastDuration = duration;
                changed = true;
            }
            if (!changed) return;

            DataHub hub = DataHub.get(this);
            // 能收到媒体通知 = 手机侧确实有 AVRCP 数据在流，算作「蓝牙在用」
            hub.noteBtSignal();
            hub.updateTrack(TextUtils.isEmpty(lastTitle) ? null : lastTitle,
                    TextUtils.isEmpty(lastArtist) ? null : lastArtist,
                    null, lastDuration > 0 ? lastDuration : 0);

            Object pos = ex.get(Notification.EXTRA_PROGRESS);
            if (pos instanceof Integer && lastDuration > 0) {
                hub.updateProgress(((Integer) pos).longValue(), lastDuration);
            } else if (pos instanceof Long && lastDuration > 0) {
                hub.updateProgress(((Long) pos).longValue(), lastDuration);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        // 媒体通知消失通常等于「音乐停了/断开了」，但连接状态以 A2DP 广播为准，
        // 这里不动音乐槽，避免把「切到别的界面」误判成停止播放。
    }

    /**
     * 判定是不是媒体通知。三条任一成立即可：
     * 带 MediaSession token（API 21+）、分类是 transport、或带进度条且标题符合媒体样式。
     */
    private static boolean isMediaNotification(Notification n, Bundle ex) {
        if (ex.containsKey(EXTRA_MEDIA_SESSION)) return true;
        // 分类常量在 android-19 的 jar 里没有（API 21 才公开），这里用协议字符串，
        // 保证编译目标停在 android-19 也能过，运行时行为与常量完全一致。
        if (CATEGORY_TRANSPORT.equals(n.category)) return true;
        if (CATEGORY_SERVICE.equals(n.category)
                && ex.containsKey(Notification.EXTRA_PROGRESS_MAX)) return true;
        return false;
    }

    private static String str(Bundle b, String key) {
        if (b == null) return null;
        Object o = b.get(key);
        return o instanceof CharSequence ? o.toString() : null;
    }

    /** 用户是否已经授予「通知使用权」（设置页/诊断用）。 */
    public static boolean isEnabled(Context c) {
        if (Build.VERSION.SDK_INT < 18) return false;
        try {
            String flat = Settings.Secure.getString(c.getContentResolver(),
                    "enabled_notification_listeners");
            if (TextUtils.isEmpty(flat)) return false;
            ComponentName me = new ComponentName(c, MediaNotificationService.class);
            return flat.contains(me.flattenToString())
                    || flat.contains(c.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }
}
