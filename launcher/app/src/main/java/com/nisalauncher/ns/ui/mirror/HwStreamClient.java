package com.nisalauncher.ns.ui.mirror;

import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.util.Log;
import android.view.Surface;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * CarLink 新协议客户端：TCP 8081 收 H.264，直接喂给车机硬解 MediaCodec，输出到 TextureView 的 Surface。
 * 连接不上新端口（手机端是老版本）或硬解初始化失败时回调 onFallback()，由宿主切回 MJPEG 兼容模式。
 */
public class HwStreamClient extends Thread {

    public interface Listener {
        void onState(String text);

        void onVideoSize(int w, int h);

        void onFirstFrame();

        /** 新协议不可用，建议切回 MJPEG。 */
        void onFallback();
    }

    private static final String TAG = "CarLinkHw";
    private static final int PORT = 8081;
    private static final int MAGIC = 0x434C5631;

    private final String host;
    private final int sz;
    private final int fps;
    private final MirrorStageView stage;
    private final Listener listener;

    private volatile boolean running = true;
    private volatile boolean everConnected;
    private volatile boolean fallbackSent;
    private volatile boolean surfaceFailed;
    private volatile Socket currentSocket;

    private final ArrayBlockingQueue<Msg> queue = new ArrayBlockingQueue<Msg>(90);
    private Thread decoderThread;

    private static final class Msg {
        static final int CONFIG = 1;
        static final int FRAME = 2;

        final int type;
        final byte[] data;
        final int w;
        final int h;
        final boolean key;
        final long ptsUs;

        Msg(int type, byte[] data, int w, int h, boolean key, long ptsUs) {
            this.type = type;
            this.data = data;
            this.w = w;
            this.h = h;
            this.key = key;
            this.ptsUs = ptsUs;
        }
    }

    public HwStreamClient(String host, int sz, int fps, MirrorStageView stage, Listener l) {
        super("CarLinkHwReader");
        this.host = host;
        this.sz = sz;
        this.fps = fps;
        this.stage = stage;
        this.listener = l;
    }

    public void stopClient() {
        running = false;
        surfaceFailed = true;
        queue.clear();
        interrupt();
        Socket s = currentSocket;
        currentSocket = null;
        if (s != null) {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
        Thread d = decoderThread;
        decoderThread = null;
        if (d != null) {
            d.interrupt();
        }
    }

    private void fallback() {
        if (!fallbackSent) {
            fallbackSent = true;
            running = false;
            listener.onFallback();
        }
    }

    private void state(final String s) {
        Log.i(TAG, s);
        listener.onState(s);
    }

    @Override
    public void run() {
        decoderThread = new Thread(new Runnable() {
            @Override
            public void run() {
                decodeLoop();
            }
        }, "CarLinkHwDecoder");
        decoderThread.setDaemon(true);
        decoderThread.start();

        while (running) {
            Socket sock = null;
            try {
                sock = new Socket();
                sock.setTcpNoDelay(true);
                sock.connect(new InetSocketAddress(host, PORT), 3500);
                currentSocket = sock;
                if (!running) {
                    try {
                        sock.close();
                    } catch (Exception ignored) {
                    }
                    break;
                }
                sock.setReceiveBufferSize(256 * 1024);
                everConnected = true;
                OutputStream out = sock.getOutputStream();
                out.write(("CLNK1 sz=" + sz + " fps=" + fps + "\n").getBytes("US-ASCII"));
                out.flush();
                state("硬件直连中…");

                DataInputStream in = new DataInputStream(new BufferedInputStream(sock.getInputStream(), 128 * 1024));
                while (running) {
                    int magic = in.readInt();
                    if (magic != MAGIC) {
                        throw new IOException("bad magic");
                    }
                    int type = in.readUnsignedByte();
                    int flags = in.readUnsignedByte();
                    in.readUnsignedShort();
                    int w = in.readInt();
                    int h = in.readInt();
                    long pts = in.readLong();
                    int len = in.readInt();
                    if (len < 0 || len > 8 * 1024 * 1024 || w < 0 || h < 0) {
                        throw new IOException("bad packet");
                    }
                    byte[] data = new byte[len];
                    in.readFully(data);
                    if (type == 1) {
                        // 新配置先清空旧帧，避免解码器切配置时落后
                        queue.clear();
                        queue.put(new Msg(Msg.CONFIG, data, w, h, true, 0));
                    } else if (type == 2) {
                        queue.put(new Msg(Msg.FRAME, data, w, h, (flags & 1) != 0, pts));
                    }
                }
            } catch (InterruptedException e) {
                break;
            } catch (Exception e) {
                if (!running) {
                    break;
                }
                Log.w(TAG, "hw reader: " + e);
                if (!everConnected) {
                    fallback();
                    break;
                }
                state("硬件流重连中…");
                sleepQuiet(600);
            } finally {
                if (currentSocket == sock) {
                    currentSocket = null;
                }
                try {
                    if (sock != null) {
                        sock.close();
                    }
                } catch (Exception ignored) {
                }
            }
        }
        // 让解码线程退出
        running = false;
        queue.clear();
        Thread d = decoderThread;
        if (d != null) {
            d.interrupt();
        }
    }

    private static void sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    private void decodeLoop() {
        MediaCodec codec = null;
        Surface surface = null;
        int curW = 0;
        int curH = 0;
        boolean awaitingKey = true;
        long pts = 0;
        boolean reportedFirst = false;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        ByteBuffer[] inBufs = null;

        while (running) {
            try {
                // 1) 先把解码器吐出来的帧全部释放到 Surface
                if (codec != null) {
                    boolean rendered = drainOutput(codec, info);
                    if (rendered && !reportedFirst) {
                        reportedFirst = true;
                        listener.onFirstFrame();
                    }
                }
                // 2) 取新包（v1.0.42：空转等待从 4ms 提到 16ms，手机没推流时少 75% 唤醒）
                Msg m = queue.poll(16, TimeUnit.MILLISECONDS);
                if (m == null) {
                    continue;
                }
                if (m.type == Msg.CONFIG) {
                    if (codec != null) {
                        try {
                            codec.stop();
                        } catch (Exception ignored) {
                        }
                        try {
                            codec.release();
                        } catch (Exception ignored) {
                        }
                        codec = null;
                        inBufs = null;
                    }
                    if (surface != null) {
                        try {
                            surface.release();
                        } catch (Exception ignored) {
                        }
                        surface = null;
                    }
                    SurfaceTexture st = stage.getSurfaceTextureWait(5000);
                    if (st == null) {
                        if (!running) {
                            break;
                        }
                        Log.w(TAG, "no SurfaceTexture");
                        listener.onState("等待显示表面失败");
                        continue;
                    }
                    try {
                        st.setDefaultBufferSize(m.w, m.h);
                    } catch (Exception ignored) {
                    }
                    surface = new Surface(st);
                    try {
                        MediaFormat fmt = MediaFormat.createVideoFormat("video/avc", m.w, m.h);
                        ByteBuffer b = ByteBuffer.wrap(m.data);
                        int l0 = b.getInt();
                        if (l0 > 0 && l0 <= b.remaining()) {
                            byte[] c0 = new byte[l0];
                            b.get(c0);
                            fmt.setByteBuffer("csd-0", ByteBuffer.wrap(c0));
                        }
                        if (b.remaining() >= 4) {
                            int l1 = b.getInt();
                            if (l1 > 0 && l1 <= b.remaining()) {
                                byte[] c1 = new byte[l1];
                                b.get(c1);
                                fmt.setByteBuffer("csd-1", ByteBuffer.wrap(c1));
                            }
                        }
                        codec = MediaCodec.createDecoderByType("video/avc");
                        codec.configure(fmt, surface, null, 0);
                        codec.start();
                        try {
                            inBufs = codec.getInputBuffers();   // v1.0.42：缓存输入缓冲数组
                        } catch (Exception ignored) {
                        }
                        curW = m.w;
                        curH = m.h;
                        awaitingKey = true;
                        pts = 0;
                        reportedFirst = false;
                        listener.onVideoSize(m.w, m.h);
                        Log.i(TAG, "decoder configured " + m.w + "x" + m.h);
                    } catch (Exception e) {
                        Log.e(TAG, "decoder init failed", e);
                        if (codec != null) {
                            try {
                                codec.release();
                            } catch (Exception ignored) {
                            }
                            codec = null;
                            inBufs = null;
                        }
                        listener.onState("硬解初始化失败");
                        fallback();
                        break;
                    }
                } else if (m.type == Msg.FRAME) {
                    if (codec == null) {
                        continue;
                    }
                    if (awaitingKey) {
                        if (!m.key) {
                            continue;
                        }
                        awaitingKey = false;
                    }
                    int inIdx = -1;
                    try {
                        inIdx = codec.dequeueInputBuffer(5000);
                    } catch (Exception e) {
                        Log.w(TAG, "dequeueInput: " + e);
                    }
                    if (inIdx >= 0) {
                        try {
                            ByteBuffer ib = (inBufs != null && inIdx < inBufs.length)
                                    ? inBufs[inIdx] : codec.getInputBuffers()[inIdx];
                            ib.clear();
                            if (m.data.length > ib.remaining()) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, 0);
                            } else {
                                ib.put(m.data);
                                pts = pts <= 0 ? 1 : pts + 16666;
                                codec.queueInputBuffer(inIdx, 0, m.data.length, pts, 0);
                            }
                        } catch (Exception e) {
                            Log.w(TAG, "queueInput: " + e);
                        }
                    }
                }
            } catch (InterruptedException e) {
                break;
            } catch (Exception e) {
                if (!running) {
                    break;
                }
                Log.w(TAG, "decode loop: " + e);
                sleepQuiet(10);
            }
        }

        if (codec != null) {
            try {
                codec.stop();
            } catch (Exception ignored) {
            }
            try {
                codec.release();
            } catch (Exception ignored) {
            }
        }
        if (surface != null) {
            try {
                surface.release();
            } catch (Exception ignored) {
            }
        }
    }

    private boolean drainOutput(MediaCodec codec, MediaCodec.BufferInfo info) {
        boolean rendered = false;
        while (true) {
            int idx;
            try {
                idx = codec.dequeueOutputBuffer(info, 0);
            } catch (Exception e) {
                return rendered;
            }
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                try {
                    MediaFormat of = codec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_WIDTH) && of.containsKey(MediaFormat.KEY_HEIGHT)) {
                        int w = of.getInteger(MediaFormat.KEY_WIDTH);
                        int h = of.getInteger(MediaFormat.KEY_HEIGHT);
                        if (w > 0 && h > 0) {
                            listener.onVideoSize(w, h);
                        }
                    }
                } catch (Exception ignored) {
                }
                continue;
            }
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER || idx == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
                return rendered;
            }
            if (idx >= 0) {
                try {
                    codec.releaseOutputBuffer(idx, true);
                    rendered = true;
                } catch (Exception ignored) {
                }
                continue;
            }
            return rendered;
        }
    }
}