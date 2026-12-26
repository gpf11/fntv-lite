package com.fntv.lite;

import android.content.Context;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Iterator;
import java.util.Map;
import org.json.JSONObject;

/**
 * 剧集海报的唯一权威来源。
 *
 * 为什么要有这个类：
 * 飞牛影视 item/list 返回的「剧集」条目是单集（type=Episode），它的 poster 是 16:9 的
 * 分集截图（3840×2160），塞进竖版卡片裁出来就只剩一张人脸。历史上为了修这个到处
 * 按标题去 search/list 里猜海报，既会串到别的剧、又会搜到演员头像，还容易 OOM。
 *
 * 真正正确的链路（2026-11-29 实测，三个接口都是 200）：
 *   Episode.parent_guid  → Season.guid   → Season.posters（竖版 2000×2667）
 *   Season.parent_guid   → Series.guid   → Series.posters（竖版 1279×1787）
 * 全程按 guid 走，不猜标题、不串剧、不带人脸。
 *
 * 本类只登记「确认竖版」的海报（宽高比 <= 1.2），横图一律丢弃；
 * 并持久化到 filesDir/poster_map.json，冷启动第一帧就能拿到正确海报，不闪。
 */
public class PosterStore {

    private static final Map<String, String> SEASON = new ConcurrentHashMap<String, String>();  // season guid → poster
    private static final Map<String, String> SERIES = new ConcurrentHashMap<String, String>();  // series guid → poster
    private static final Map<String, String> TITLE = new ConcurrentHashMap<String, String>();   // 剧名 → poster（兜底）

    private static Context ctx;
    private static boolean loaded;
    private static volatile boolean dirty;

    public static void init(Context c) {
        if (c != null && ctx == null) ctx = c.getApplicationContext();
        if (loaded) return;
        loaded = true;
        try {
            File f = file();
            if (f == null || !f.exists()) return;
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            JSONObject o = new JSONObject(sb.toString());
            copyInto(o.optJSONObject("season"), SEASON);
            copyInto(o.optJSONObject("series"), SERIES);
            copyInto(o.optJSONObject("title"), TITLE);
        } catch (Throwable ignored) {
        }
    }

    private static void copyInto(JSONObject src, Map<String, String> dst) {
        if (src == null) return;
        Iterator it = src.keys();
        while (it.hasNext()) {
            String k = String.valueOf(it.next());
            String v = src.optString(k);
            if (k.length() > 0 && v != null && v.length() > 0) dst.put(k, v);
        }
    }

    private static File file() {
        if (ctx == null) return null;
        try {
            return new File(ctx.getFilesDir(), "poster_map.json");
        } catch (Throwable t) {
            return null;
        }
    }

    /** 竖版判定：宽高比 <= 1.2 才算海报，横图（剧照）一律不认。 */
    public static boolean portrait(int w, int h) {
        // 尺寸未知（影视扩展的在线条目 poster_width/height=0）没法判横竖，先当竖版用；
        // 有尺寸的条目照旧，横图仍然拦掉。
        if (w <= 0 || h <= 0) return true;
        return ((float) w / (float) h) <= 1.2f;
    }

    /**
     * 登记一条 item/list 或 item/{guid} 返回的条目。
     * 只登记竖版海报；详情接口字段叫 posters，列表接口叫 poster，两个都认。
     */
    public static void remember(JSONObject o) {
        if (o == null) return;
        String type = o.optString("type");
        String p = o.optString("posters");
        if (p == null || p.length() == 0) p = o.optString("poster");
        if (p == null || p.length() == 0) return;
        int w = o.optInt("poster_width", 0);
        int h = o.optInt("poster_height", 0);
        if (!portrait(w, h)) return;

        String guid = o.optString("guid");
        if ("Season".equals(type)) {
            if (guid.length() > 0) SEASON.put(guid, p);
            String tv = o.optString("tv_title").trim();
            if (tv.length() > 0) TITLE.put(tv, p);
            dirty = true;
        } else if ("TV".equals(type)) {
            if (guid.length() > 0) SERIES.put(guid, p);
            String t = o.optString("title").trim();
            if (t.length() > 0) TITLE.put(t, p);
            dirty = true;
        }
    }

    public static String seasonPoster(String guid) {
        if (guid == null || guid.length() == 0) return null;
        return SEASON.get(guid);
    }

    public static String seriesPoster(String guid) {
        if (guid == null || guid.length() == 0) return null;
        return SERIES.get(guid);
    }

    public static String titlePoster(String title) {
        if (title == null) return null;
        return TITLE.get(title.trim());
    }

    /**
     * 拿一个剧集的竖版海报。顺序：季 guid → 剧 guid → 剧名兜底 → 按季 guid 查详情（可能再进一层剧）。
     * 全部走 guid 级联，绝不调 search/list（那是人脸和串剧的来源）。
     * 返回 null 时调用方应显示「片名首字占位」，而不是拿剧照顶上。
     */
    public static String resolve(String seasonGuid, String seriesGuid, String title) {
        String p = seasonPoster(seasonGuid);
        if (p != null) return p;
        p = seriesPoster(seriesGuid);
        if (p != null) return p;
        return titlePoster(title);
    }

    /** 后台落盘，攒够一批写一次；失败无所谓，下次还会写。 */
    public static void saveIfDirty() {
        if (!dirty || ctx == null) return;
        dirty = false;
        try {
            JSONObject o = new JSONObject();
            o.put("season", dump(SEASON));
            o.put("series", dump(SERIES));
            o.put("title", dump(TITLE));
            File f = file();
            if (f == null) return;
            FileOutputStream fos = new FileOutputStream(f);
            try {
                fos.write(o.toString().getBytes("UTF-8"));
            } finally {
                try { fos.close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {
        }
    }

    private static JSONObject dump(Map<String, String> m) throws Exception {
        JSONObject o = new JSONObject();
        for (Map.Entry<String, String> e : m.entrySet()) o.put(e.getKey(), e.getValue());
        return o;
    }
}
