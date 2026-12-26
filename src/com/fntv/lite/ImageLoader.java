package com.fntv.lite;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 图片：内存 LRU + 磁盘缓存 + 按目标宽度采样（防止 4K 原图解码 OOM）。 */
public class ImageLoader {
    private static File dir;
    private static LruCache<String, Bitmap> mem;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // 并发从 4 降到 2：老电视上 BitmapFactory 多线程同时解码会偶发 getBitmap 返回 null，
    // 表现就是「图片变成灰块且永远不恢复」。
    private static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(
            2, 2, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>());
    /** 失败重试计数（低内存瞬时跳过时延迟再试，最多 3 次）。 */
    private static final java.util.concurrent.ConcurrentHashMap<String, Integer> RETRY =
            new java.util.concurrent.ConcurrentHashMap<String, Integer>();

    public static void init(Context c) {
        // 目录名带版本：换格式（webp -> 优先 jpeg）后旧缓存不能复用，否则还是解不出
        dir = new File(c.getCacheDir(), "img3");
        if (!dir.exists()) dir.mkdirs();
        if (mem == null) {
            int max = (int) Math.min(Runtime.getRuntime().maxMemory() / 16, 6L * 1024 * 1024);
            mem = new LruCache<String, Bitmap>(max) {
                @Override
                protected int sizeOf(String k, Bitmap v) {
                    return v.getByteCount();
                }
            };
        }
    }

    /** 4.3 堆只有 96MB：拉大响应前先腾出图片缓存，给 new String(bytes) 留连续内存。 */
    public static void clearMem() {
        try {
            if (mem != null) mem.evictAll();
        } catch (Throwable ignored) {
        }
    }

    private static File file(String url) {
        return new File(dir, Api.md5(url) + ".img");
    }

    private static String key(String url, int w) {
        return url + "@" + w;
    }

    /** 只读内存缓存，永不做磁盘解码（磁盘解码一律放到后台线程）。 */
    public static Bitmap memGet(String url, int w) {
        return mem == null ? null : mem.get(key(url, w));
    }

    public static void load(final String url, final ImageView iv, final int w) {
        load(url, iv, w, 10f);
    }

    public static void load(final String url, final ImageView iv, final int w, final float radiusDp) {
        if (url == null || url.length() == 0) return;
        iv.setTag(url);
        Bitmap hit = memGet(url, w);
        if (hit != null) {
            iv.setImageDrawable(RoundImageDrawable.wrap(hit, iv, radiusDp));
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                if (!url.equals(iv.getTag())) return;
                final Bitmap bmp = fetch(url, w);
                if (bmp == null) {
                    // 首页刷新重建视图时旧视图还没被回收，瞬时堆紧张会把整屏图片 skip 掉，
                    // GC 之后内存其实够用——延迟重试几次，别让海报一直空着。
                    Integer n = RETRY.get(url);
                    int c = n == null ? 1 : n + 1;
                    if (c <= 3) {
                        RETRY.put(url, c);
                        MAIN.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                if (url.equals(iv.getTag())) load(url, iv, w, radiusDp);
                            }
                        }, 1500L);
                    } else {
                        RETRY.remove(url);
                    }
                    return;
                }
                RETRY.remove(url);
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (url.equals(iv.getTag())) {
                            iv.setImageDrawable(RoundImageDrawable.wrap(bmp, iv, radiusDp));
                        }
                    }
                });
            }
        });
    }

    /** 剩余 Java 堆是否已经紧张（4.3 只有 96MB，解码时还要按文件大小分配临时 buffer）。 */
    static boolean lowMem() {
        try {
            Runtime r = Runtime.getRuntime();
            long free = r.maxMemory() - (r.totalMemory() - r.freeMemory());
            // 18MB 阈值太保守：首页/库页建完视图后剩余堆常年 15~17MB，导致所有图被 skip
            // （表现：全是首字占位、没有海报）。降到 8MB；解码失败/oom 已经有 try/catch 兜底。
            return free < 8L * 1024 * 1024;
        } catch (Throwable t) {
            return false;
        }
    }

    private static Bitmap fetch(String url, int w) {
        Bitmap hit = memGet(url, w);
        if (hit != null) return hit;
        if (lowMem()) {
            clearMem();
            System.gc();
            if (lowMem()) {
                android.util.Log.w("fntv", "img skip lowmem");
                return null;
            }
        }
        File f = file(url);
        try {
            if (!f.exists() || f.length() == 0) download(url, f);
            Bitmap d = decode(f, w);
            if (d == null) {
                // 4.3 上并发解码会偶发失败（文件其实是好的），重试一次；
                // 仍失败多半是堆紧张，先清图片缓存 + GC 再试。
                try { Thread.sleep(30); } catch (InterruptedException ignored) { }
                d = decode(f, w);
            }
            if (d == null) {
                clearMem();
                d = decode(f, w);
            }
            if (d == null) {
                // 兜底：Android 4.3 的老 WebP 解码器解不了「高/宽不是 4 的倍数」的图
                // （服务端按宽等比缩放，高度会是 599、561 这种奇数）。
                // 追加 h 参数让服务端输出偶数高度，成功后覆盖缓存文件，下次直接命中。
                d = refetchAligned(f, url, w);
                if (d != null) {
                    if (mem != null) mem.put(key(url, w), d);
                    return d;
                }
                // 只有「小到不可能是图片」的才删（服务端异常时也回 200，但只有几十字节）；
                // 其余保留，下次启动还能再试，避免反复重下。
                StringBuilder hx = new StringBuilder();
                java.io.FileInputStream fis = null;
                try {
                    fis = new java.io.FileInputStream(f);
                    byte[] hb = new byte[20];
                    int hn = fis.read(hb);
                    for (int i = 0; i < hn && i < 20; i++) {
                        hx.append(String.format(java.util.Locale.US, "%02x", hb[i]));
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (fis != null) try { fis.close(); } catch (Throwable ignored) {}
                }
                android.util.Log.w("fntv", "img decode fail w=" + w + " bytes=" + f.length());
                if (f.length() < 1024) f.delete();
                return null;
            }
            if (mem != null) mem.put(key(url, w), d);
            return d;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void download(String url, File f) throws Exception {
        HttpURLConnection conn = null;
        InputStream in = null;
        FileOutputStream out = null;
        File tmp = new File(f.getAbsolutePath() + ".part");
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Connection", "keep-alive");
            // 4.3 的 BitmapFactory 解不了部分 WebP（VP8X/带 alpha），让服务端优先给 JPEG
            conn.setRequestProperty("Accept", "image/jpeg,image/png,image/webp;q=0.5");
            if (Api.isSameOrigin(url) && Api.token != null && Api.token.length() > 0) {
                conn.setRequestProperty("Authorization", Api.token);
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new Exception("http " + code);
            }
            in = conn.getInputStream();
            out = new FileOutputStream(tmp);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.close();
            out = null;
            in.close();
            in = null;
            if (tmp.length() < 1024) {   // 正常图片不可能这么小，一定是错误响应
                tmp.delete();
                throw new Exception("too small " + tmp.length());
            }
            if (!tmp.renameTo(f)) {
                tmp.delete();
                throw new Exception("rename failed");
            }
        } finally {
            try { if (out != null) out.close(); } catch (Throwable ignored) { }
            try { if (in != null) in.close(); } catch (Throwable ignored) { }
            if (conn != null) conn.disconnect();
        }
    }

    /** 按目标宽度二分采样，RGB_565，避免 3840×2160 原图直接进堆。 */
    /** 解码失败时，用「固定 2:3 高宽比」的 URL 再取一次，拿偶数尺寸的图。 */
    private static Bitmap refetchAligned(File f, String url, int w) {
        if (url == null || url.indexOf("&h=") >= 0) return null;
        File alt = new File(f.getAbsolutePath() + ".alt");
        // 两种兜底：先补 h 让高度变偶数；还不行就砍一半宽度（小图的 VP8 编码更"老派"，
        // 4.3 的解码器基本都吃得下）。
        String[] tries = {
                url + "&h=" + (int) (w * 3f / 2f),
                url.replace("?w=" + w, "?w=" + Math.max(160, w / 2)),
                // 最后一招：要原图（不带 ?w=）。服务端转码出来的 webp 4.3 解不了，
                // 但原图是 progressive JPEG，4.3 能解；解码时按宽度自动降采样，不会 OOM。
                url.replaceAll("\\?w=\\d+$", "")
        };
        for (int i = 0; i < tries.length; i++) {
            try {
                download(tries[i], alt);
                Bitmap d = decode(alt, w);
                if (d != null) {
                    f.delete();
                    if (!alt.renameTo(f)) alt.delete();
                    return d;
                }
            } catch (Throwable t) {
            }
            alt.delete();
        }
        return null;
    }

    private static Bitmap decode(File f, int w) {
        // 2026-12-26 实测（debuggerd 堆栈）：两台解码线程同时进 SkJPEGImageDecoder::onDecode
        // 会在 MsOS_LockMutex 死锁（pool-1-thread-1/2 永远停在 libskia.so）。
        // 一旦死锁，图片线程池 2 个线程全废：之后所有海报/台标都不再加载。
        // 4.3 的 Skia JPEG 解码不可并发，这里全局串行。
        synchronized (DECODE_LOCK) {
            return decodeLocked(f, w);
        }
    }

    private static final Object DECODE_LOCK = new Object();

    private static Bitmap decodeLocked(File f, int w) {
        String path = f.getAbsolutePath();
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, o);
        int sample = 1;
        if (w > 0 && o.outWidth > 0) {
            while (o.outWidth / (sample * 2) >= w) sample *= 2;
        }
        // Android 4.3 的老 WebP 解码器有三个坑：部分图片在 RGB_565 下返回 null、
        // 宽高不是 4 的倍数时也可能失败。逐级降级，别让一张图变成永远的灰块。
        Bitmap d = tryDecode(path, sample, Bitmap.Config.RGB_565);
        if (d != null) return d;
        d = tryDecode(path, sample, Bitmap.Config.ARGB_8888);
        if (d != null) return d;
        d = tryDecode(path, sample, null);
        if (d != null) return d;
        return tryDecode(path, 1, null);
    }

    private static Bitmap tryDecode(String path, int sample, Bitmap.Config cfg) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            if (cfg != null) o.inPreferredConfig = cfg;
            return BitmapFactory.decodeFile(path, o);
        } catch (Throwable t) {
            return null;
        }
    }
}
