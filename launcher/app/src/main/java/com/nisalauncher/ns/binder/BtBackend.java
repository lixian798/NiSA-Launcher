package com.nisalauncher.ns.binder;

/**
 * 蓝牙音乐后端抽象。
 *
 * <p>同一个「蓝牙槽」上可以挂两种实现：
 * <ul>
 *   <li>{@link BtMusicClient} —— 车厂私有 binder（HSAE NTDA3 平台，
 *       com.hsae.auto.IBINDER_BT_MUSIC_MANAGER），元数据 + 进度 + 一首歌歌词全有；</li>
 *   <li>{@link StdBtMusic} —— 标准 A2DP / AVRCP 通道，任何安卓车机都能用，
 *       只靠系统蓝牙协议栈，不碰任何厂商 binder。</li>
 * </ul>
 *
 * <p>{@link com.nisalauncher.ns.data.DataHub} 只依赖这个接口，
 * 于是「换掉私有通道」不需要动 UI、也不需要动音乐槽的写入逻辑。
 */
public interface BtBackend {

    /** 蓝牙音乐是否处于可控制状态（已连接）。 */
    boolean isConnected();

    void play();

    void pause();

    void prev();

    void next();

    /** 注销回调、释放监听（重复调用必须安全）。 */
    void unregister();
}
