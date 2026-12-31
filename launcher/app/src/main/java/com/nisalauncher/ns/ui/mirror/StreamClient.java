package com.nisalauncher.ns.ui.mirror;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Reads the phone's multipart/x-mixed-replace JPEG stream and hands decoded bitmaps to the UI.
 * Falls back to polling /frame.jpg when the stream connection keeps breaking.
 */
public class StreamClient extends Thread {

    public interface Listener {
        void onFrame(Bitmap b);

        /** null means "hide the status text". */
        void onState(String text);
    }

    private static final String TAG = "CarCastCar";

    private volatile boolean running = true;
    private final String base;
    private final int sz;
    private final int fps;
    private final int swap;
    private final Listener listener;

    private byte[] buf = new byte[192 * 1024];
    private final Bitmap[] pool = new Bitmap[3];
    private int poolIdx;

    public StreamClient(String base, int sz, int fps, int swap, Listener l) {
        super("cc-stream");
        setDaemon(true);
        this.base = base;
        this.sz = sz;
        this.fps = fps;
        this.swap = swap;
        this.listener = l;
    }

    public void stopClient() {
        running = false;
        interrupt();
    }

    @Override
    public void run() {
        int fails = 0;
        while (running) {
            try {
                streamOnce();
                fails = 0;
            } catch (Exception e) {
                if (!running) {
                    break;
                }
                fails++;
                Log.w(TAG, "stream failed: " + e);
                if (fails >= 3) {
                    state("实时流不稳定，改用逐帧模式…");
                    try {
                        pollLoop();
                    } catch (Exception e2) {
                        Log.w(TAG, "poll failed: " + e2);
                    }
                    fails = 0;
                } else {
                    state("连接中断，正在重连…");
                    sleepQuiet(700L * fails);
                }
            }
        }
    }

    private void state(String s) {
        if (listener != null && running) {
            listener.onState(s);
        }
    }

    private void sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    private void streamOnce() throws Exception {
        String url = base + "/stream?sz=" + sz + "&fps=" + fps + "&swap=" + swap
                + "&t=" + System.currentTimeMillis();
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(8000);
        c.setUseCaches(false);
        c.setRequestProperty("Accept", "*/*");
        c.setRequestProperty("Connection", "close");
        InputStream in = new BufferedInputStream(c.getInputStream(), 64 * 1024);
        state("已连接，等待画面…");
        try {
            int frames = 0;
            while (running) {
                String line = readLine(in);
                if (line == null) {
                    if (frames == 0) {
                        throw new EOFException("empty stream");
                    }
                    return;
                }
                if (line.length() == 0) {
                    continue;
                }
                if (!line.startsWith("--")) {
                    continue;
                }
                if (line.endsWith("--")) {
                    return; // closing boundary
                }
                int len = -1;
                while (true) {
                    String h = readLine(in);
                    if (h == null) {
                        throw new EOFException("part headers");
                    }
                    if (h.length() == 0) {
                        break;
                    }
                    String low = h.toLowerCase();
                    if (low.startsWith("content-length:")) {
                        len = Integer.parseInt(low.substring(15).trim());
                    }
                }
                if (len <= 0) {
                    continue;
                }
                readFully(in, len);
                Bitmap b = decode(len);
                if (b != null) {
                    frames++;
                    if (listener != null) {
                        listener.onFrame(b);
                    } else {
                        return;
                    }
                }
                readLine(in); // trailing CRLF after the payload
                if (frames == 1) {
                    state(null);
                }
            }
        } finally {
            try {
                in.close();
            } catch (Exception ignored) {
            }
            c.disconnect();
        }
    }

    private void pollLoop() throws Exception {
        int bad = 0;
        while (running) {
            try {
                String url = base + "/frame.jpg?sz=" + sz + "&swap=" + swap
                        + "&t=" + System.currentTimeMillis();
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(3000);
                c.setReadTimeout(4000);
                c.setUseCaches(false);
                int len = c.getContentLength();
                if (len > 0) {
                    ensure(len);
                    InputStream in = c.getInputStream();
                    int off = 0;
                    while (off < len) {
                        int n = in.read(buf, off, len - off);
                        if (n <= 0) {
                            break;
                        }
                        off += n;
                    }
                    in.close();
                    c.disconnect();
                    if (off == len) {
                        Bitmap b = decode(len);
                        if (b != null && listener != null) {
                            listener.onFrame(b);
                            bad = 0;
                            state(null);
                        }
                    }
                } else {
                    c.disconnect();
                    bad++;
                }
            } catch (Exception e) {
                bad++;
            }
            if (bad >= 8) {
                throw new Exception("poll gave up");
            }
            int frameMs = Math.max(70, 1000 / Math.max(4, fps));
            sleepQuiet(frameMs);
        }
    }

    private void ensure(int len) {
        if (buf.length < len + 16) {
            buf = new byte[len + 16];
        }
    }

    private void readFully(InputStream in, int len) throws Exception {
        ensure(len);
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) {
                throw new EOFException("payload truncated");
            }
            off += n;
        }
    }

    /* v1.0.42：复用行缓冲 / Options / 临时缓冲，MJPEG 兜底解码每帧少分配数个对象。 */
    private final byte[] lineBuf = new byte[640];
    private final BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
    private final byte[] decodeTemp = new byte[16 * 1024];

    private String readLine(InputStream in) throws Exception {
        int n = 0;
        int c = in.read();
        if (c < 0) {
            return null;
        }
        while (c >= 0 && c != '\n') {
            if (c != '\r') {
                if (n < lineBuf.length) lineBuf[n++] = (byte) c;
                if (n > 512) {
                    break;
                }
            }
            c = in.read();
        }
        return new String(lineBuf, 0, n, "UTF-8");
    }

    private Bitmap decode(int len) {
        Bitmap reuse = pool[poolIdx];
        Bitmap b = null;
        BitmapFactory.Options o = decodeOpts;
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        o.inTempStorage = decodeTemp;
        if (reuse != null && !reuse.isRecycled()) {
            o.inMutable = true;
            o.inBitmap = reuse;
            try {
                b = BitmapFactory.decodeByteArray(buf, 0, len, o);
            } catch (Throwable t) {
                b = null;
            }
        }
        if (b == null) {
            o.inBitmap = null;
            o.inMutable = false;
            try {
                b = BitmapFactory.decodeByteArray(buf, 0, len, o);
            } catch (Throwable t) {
                b = null;
            }
        }
        if (b != null) {
            pool[poolIdx] = b;
            poolIdx = (poolIdx + 1) % pool.length;
        }
        return b;
    }
}
