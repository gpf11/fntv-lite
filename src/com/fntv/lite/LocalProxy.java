package com.fntv.lite;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 极简本地代理：MediaPlayer 不会带 Authorization 头，所以把请求转给 127.0.0.1，
 * 由这里补上 token 再转发到影视服务器（HLS 分片是相对路径，会自然回到本代理）。
 *
 * 2026-12-02 修「快退就退回媒体库」：
 *  1. 以前不区分状态码，206 之外一律回 "200 OK"。上游 416/500 时等于告诉播放器
 *     「这是正常的完整响应」，播放器读不到数据就当成播完 → onCompletion → 退出播放页。
 *     现在原样透传状态码和错误体。
 *  2. 线程池从固定 4 个改成 cached：快退会 abort 旧连接再开新连接，旧连接还卡在 read 上，
 *     4 个名额很容易被占满，新请求排队 → 播放器长时间无数据。
 */
public class LocalProxy {
    private ServerSocket server;
    private String base;
    private String token;
    private String userAgent;
    private String referer;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private volatile boolean running;

    public int start(String base, String token) throws IOException {
        return start(base, token, null, null);
    }

    /** 直播源用：额外带 User-Agent / Referer（#EXTVLCOPT:http-user-agent / http-referrer）。 */
    public int start(String base, String token, String userAgent, String referer) throws IOException {
        this.base = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        this.token = token;
        this.userAgent = userAgent;
        this.referer = referer;
        server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        running = true;
        Thread loop = new Thread(new Runnable() {
            @Override
            public void run() {
                while (running) {
                    try {
                        final Socket s = server.accept();
                        pool.execute(new Runnable() {
                            @Override
                            public void run() {
                                handle(s);
                            }
                        });
                    } catch (Throwable t) {
                        if (!running) return;
                        // 瞬时异常（fd 暂时耗尽等）不要杀死监听线程，退回应一下继续收
                        try { Thread.sleep(50); } catch (InterruptedException ignored) { }
                    }
                }
            }
        });
        loop.setDaemon(true);
        loop.start();
        return server.getLocalPort();
    }

    public void stop() {
        running = false;
        try {
            server.close();
        } catch (Throwable ignored) {
        }
        pool.shutdownNow();
    }

    private void handle(Socket sock) {
        HttpURLConnection conn = null;
        try {
            sock.setSoTimeout(15000);
            BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
            String requestLine = readLine(in);
            if (requestLine == null) {
                sock.close();
                return;
            }
            String[] parts = requestLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "GET";
            String path = parts.length > 1 ? parts[1] : "/";
            String range = null;
            String line;
            while ((line = readLine(in)) != null && line.length() > 0) {
                String lower = line.toLowerCase(java.util.Locale.ROOT);
                if (lower.startsWith("range:")) range = line.substring(6).trim();
            }
            if (!path.startsWith("/")) path = "/" + path;
            conn = (HttpURLConnection) new URL(base + path).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(15000);
            conn.setRequestMethod(method);
            conn.setRequestProperty("Authorization", token);
            if (userAgent != null && userAgent.length() > 0) {
                conn.setRequestProperty("User-Agent", userAgent);
            }
            if (referer != null && referer.length() > 0) {
                conn.setRequestProperty("Referer", referer);
            }
            if (range != null) conn.setRequestProperty("Range", range);
            int code = conn.getResponseCode();
            String type = conn.getContentType();
            int len = conn.getContentLength();
            android.util.Log.i("fntv", "proxy " + method + " -> " + code + " len=" + len);

            OutputStream out = sock.getOutputStream();
            StringBuilder head = new StringBuilder();
            head.append("HTTP/1.1 ").append(code).append(' ').append(reason(code)).append("\r\n");
            if (type != null) head.append("Content-Type: ").append(type).append("\r\n");
            if (len >= 0) head.append("Content-Length: ").append(len).append("\r\n");
            String cr = conn.getHeaderField("Content-Range");
            if (cr != null) head.append("Content-Range: ").append(cr).append("\r\n");
            head.append("Accept-Ranges: bytes\r\n");
            head.append("Connection: close\r\n\r\n");
            out.write(head.toString().getBytes("UTF-8"));

            if (!"HEAD".equalsIgnoreCase(method)) {
                InputStream body = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
                if (body != null) {
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = body.read(buf)) > 0) out.write(buf, 0, n);
                }
            }
            out.flush();
        } catch (Throwable t) {
            // 播放器断连很正常，忽略
        } finally {
            try {
                sock.close();
            } catch (Throwable ignored) {
            }
            if (conn != null) conn.disconnect();
        }
    }

    /** 日志里别把 200 字符的 guid 全打出来 */
    private static String shortPath(String p) {
        return p.length() <= 60 ? p : p.substring(0, 60) + "…";
    }

    private static String reason(int code) {
        switch (code) {
            case 200: return "OK";
            case 206: return "Partial Content";
            case 301: return "Moved Permanently";
            case 302: return "Found";
            case 304: return "Not Modified";
            case 400: return "Bad Request";
            case 401: return "Unauthorized";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            case 416: return "Range Not Satisfiable";
            case 500: return "Internal Server Error";
            case 502: return "Bad Gateway";
            case 503: return "Service Unavailable";
            default: return "Unknown";
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') bos.write(c);
            if (bos.size() > 8192) break;
        }
        if (c == -1 && bos.size() == 0) return null;
        return new String(bos.toByteArray(), "UTF-8");
    }
}
