package com.nisalauncher.ns.ui.mirror;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Finds the phone on the local network by probing /info on every host of this /24 on port 8080.
 * Typing an IP with a soft keyboard on a head unit is painful, so this runs first.
 */
public class Discovery {

    public interface Callback {
        void onFound(String host);

        void onDone(String message);
    }

    public static final int PORT = 8080;

    /** e.g. "192.168.43." — null when no usable IPv4 interface is up. */
    public static String localPrefix() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) {
                    continue;
                }
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        String ip = a.getHostAddress();
                        int dot = ip.lastIndexOf('.');
                        if (dot > 0) {
                            return ip.substring(0, dot + 1);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public static void scan(final Callback cb) {
        final String prefix = localPrefix();
        if (prefix == null) {
            cb.onDone("车机没有连上 Wi-Fi 或手机热点");
            return;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                final AtomicBoolean found = new AtomicBoolean(false);
                ExecutorService pool = Executors.newFixedThreadPool(16);
                for (int i = 1; i <= 254; i++) {
                    if (found.get()) {
                        break;
                    }
                    final String host = prefix + i;
                    pool.execute(new Runnable() {
                        @Override
                        public void run() {
                            if (found.get()) {
                                return;
                            }
                            if (probe(host)) {
                                if (found.compareAndSet(false, true)) {
                                    cb.onFound(host);
                                }
                            }
                        }
                    });
                }
                pool.shutdown();
                try {
                    pool.awaitTermination(30, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                }
                if (!found.get()) {
                    cb.onDone("没找到手机，确认手机已点「开始投屏」且在同一 Wi-Fi");
                }
            }
        }, "cc-scan");
        t.setDaemon(true);
        t.start();
    }

    private static boolean probe(String host) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL("http://" + host + ":" + PORT + "/info").openConnection();
            c.setConnectTimeout(320);
            c.setReadTimeout(700);
            c.setUseCaches(false);
            if (c.getResponseCode() != 200) {
                return false;
            }
            InputStream in = c.getInputStream();
            byte[] b = new byte[768];
            int n = in.read(b);
            in.close();
            if (n <= 0) {
                return false;
            }
            String body = new String(b, 0, n, "UTF-8");
            return body.contains("\"ver\"") && body.contains("\"w\"");
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }
}
