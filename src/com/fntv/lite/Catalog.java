package com.fntv.lite;

import android.util.Log;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/* loaded from: classes.dex */
public class Catalog {
    public static class PageResult {
        public List<Row> fresh = new ArrayList<Row>();
        public int raw = 0;
    }

    public static class Row {
        public String seriesGuid;
        public int durationSec;
        public int episodes;
        public String guid;
        public String kind;
        public boolean lookup;
        public String poster;
        public String libGuid;
        /** 剧集的季 guid（Episode.parent_guid），用于取竖版季海报。 */
        public String seasonGuid;
        /** 真正的剧 guid（item/list 里 type=TV 那条的 guid），可能为空。 */
        public String tvGuid;
        public float ratio = 0.6666667f;
        public String sub;
        public String title;
        public boolean watched;
        public int watchedSec;
        public String year;
    }

    /** Season guid → 所属 Series guid；首页点开剧集时用它跳过 Season 层。 */
    public static final java.util.Map<String, String> SEASON_TO_SERIES = new java.util.concurrent.ConcurrentHashMap<String, String>();

    public static String seriesOf(String seasonGuid) {
        if (seasonGuid == null || seasonGuid.length() == 0) return seasonGuid;
        String s = SEASON_TO_SERIES.get(seasonGuid);
        return s == null || s.length() == 0 ? seasonGuid : s;
    }

    public static void cacheSeason(JSONObject jSONObject) {
        String sg = jSONObject.optString("guid");
        String ag = jSONObject.optString("parent_guid");
        if (ag.length() == 0) ag = jSONObject.optString("ancestor_guid");
        if (sg.length() > 0 && ag.length() > 0) SEASON_TO_SERIES.put(sg, ag);
    }

    /** 详情页按 guid 向上查到 Series 后回填，后续爆款列表可复用（不猜标题）。 */
    public static void linkSeasonSeries(String seasonGuid, String seriesGuid) {
        if (seasonGuid == null || seasonGuid.length() == 0) return;
        if (seriesGuid == null || seriesGuid.length() == 0 || seriesGuid.equals(seasonGuid)) return;
        SEASON_TO_SERIES.put(seasonGuid, seriesGuid);
    }

    private static final java.util.regex.Pattern SEASON_EN = java.util.regex.Pattern.compile("(?i)^season\\s*\\d+$");
    private static final java.util.regex.Pattern SEASON_ZH = java.util.regex.Pattern.compile("^第\\s*\\d+\\s*季$");

    /** 媒体库里识别失败的条目，标题直接是文件名（xxx.mp4 / S02E05 之类）。 */
    public static boolean junk(String t) {
        if (t == null) return true;
        String s = t.toLowerCase(java.util.Locale.ROOT);
        if (s.indexOf(".mp4") >= 0 || s.indexOf(".mkv") >= 0 || s.indexOf(".avi") >= 0
                || s.indexOf(".ts") >= 0 || s.indexOf(".rmvb") >= 0 || s.indexOf(".wmv") >= 0
                || s.indexOf(".flv") >= 0) return true;
        // 只剩一个季的壳（标题就是 "Season 2" / "第2季"），不是一部完整的剧
        if (SEASON_EN.matcher(t).matches()) return true;
        if (SEASON_ZH.matcher(t).matches()) return true;
        return false;
    }

    public static List<Row> loadContinue() throws Exception {
        JSONArray playList = Api.playList();
        ArrayList arrayList = new ArrayList();
        if (playList == null) {
            return arrayList;
        }
        for (int i = 0; i < playList.length(); i++) {
            JSONObject optJSONObject = playList.optJSONObject(i);
            if (optJSONObject != null) {
                Row row = new Row();
                row.guid = optJSONObject.optString("guid");
                String trim = optJSONObject.optString("tv_title").trim();
                if (trim.length() <= 0) {
                    trim = optJSONObject.optString("title").trim();
                }
                row.title = trim;
                row.poster = optJSONObject.optString("poster");
                row.libGuid = optJSONObject.optString("ancestor_guid");
                String sg2 = optJSONObject.optString("series_guid");
                if (sg2.length() > 0) row.seriesGuid = sg2;
                row.watchedSec = optJSONObject.optInt("ts", 0);
                row.durationSec = optJSONObject.optInt("duration", 0);
                row.watched = true;
                row.sub = "";
                row.seasonGuid = optJSONObject.optString("parent_guid");
                int optInt = optJSONObject.optInt("season_number", 0);
                int optInt2 = optJSONObject.optInt("episode_number", 0);
                if (optInt > 0 || optInt2 > 0) {
                    row.sub = (optInt > 0 ? "第 " + optInt + " 季" : "") + (optInt2 > 0 ? " 第 " + optInt2 + " 集" : "");
                }
                arrayList.add(row);
            }
        }
        return arrayList;
    }

    /** 收藏列表：favorite/list 返回 data.list，字段与 item/list 接近（guid/title/poster 等）。 */
    public static List<Row> loadFavorites(int limit) throws Exception {
        ArrayList arrayList = new ArrayList();
        JSONObject body = new JSONObject();
        body.put("page", 1);
        body.put("page_size", limit > 0 ? limit : 200);
        JSONObject d = Api.post("/v/api/v1/favorite/list", body.toString()).optJSONObject("data");
        JSONArray arr = d == null ? null : d.optJSONArray("list");
        if (arr == null) return arrayList;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Row row = new Row();
            row.guid = o.optString("guid");
            if (row.guid.length() == 0) row.guid = o.optString("item_guid");
            if (row.guid.length() == 0) continue;
            String t = o.optString("tv_title").trim();
            if (t.length() == 0) t = o.optString("title").trim();
            if (t.length() == 0) t = o.optString("name").trim();
            row.title = t.length() > 0 ? t : "未命名";
            row.poster = o.optString("poster");
            if (row.poster.length() == 0) row.poster = o.optString("posters");
            row.libGuid = o.optString("ancestor_guid");
            String sg = o.optString("series_guid");
            if (sg.length() > 0) row.seriesGuid = sg;
            String pg = o.optString("parent_guid");
            if (pg.length() > 0) row.seasonGuid = pg;
            row.kind = o.optString("type");
            if ("Episode".equals(row.kind)) {
                // 分集 poster 是 16:9 剧照，不能进竖卡；清空后走 PosterStore（季/剧竖海报）或首字占位
                row.poster = null;
            }
            int se = o.optInt("episode_number", 0);
            if (se > 0) row.sub = "第 " + se + " 集";
            arrayList.add(row);
        }
        return arrayList;
    }

    public static PageResult loadPageInfo(String str, int i, int i2, Map<String, Row> map) throws Exception {
        PageResult pageResult = new PageResult();
        parse(Api.items(str, i, i2), map, pageResult.fresh, pageResult);
        return pageResult;
    }

    /**
     * 统一解析一页 item/list。
     *
     * 铁律：剧集类（Episode/TV）的卡片只用 Season/Series 级竖版海报，
     * 永远不使用 Episode 自己的 poster —— 那是 16:9 分集截图，裁进竖卡就是一张人脸。
     * 拿不到竖版海报时 poster 留空，由界面显示「片名首字占位」，绝不用剧照顶上。
     */
    private static void parse(JSONArray items, Map<String, Row> map, List<Row> fresh, PageResult pr) {
        if (items == null) return;
        if (pr != null) pr.raw = items.length();

        // 第一遍：先把本页所有 Season / TV 的竖版海报登记下来，第二遍建卡时才能直接用
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            if ("Season".equals(o.optString("type"))) cacheSeason(o);
            PosterStore.remember(o);
        }

        // 第二遍：一页里可能一部剧占几十条，按剧聚合，一部剧只出一张卡
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            String type = o.optString("type");
            if ("Season".equals(type)) continue;

            boolean isSeries = "Episode".equals(type) || "TV".equals(type);
            String title = o.optString("tv_title").trim();
            if (title.length() == 0) title = o.optString("title").trim();
            String key = isSeries ? "tv:" + title : "g:" + o.optString("guid");

            Row row = map.get(key);
            if (row != null) {
                row.episodes++;
                if ("Episode".equals(type) && (row.seasonGuid == null || row.seasonGuid.length() == 0)) {
                    row.seasonGuid = o.optString("parent_guid");
                }
                if ("TV".equals(type) && (row.tvGuid == null || row.tvGuid.length() == 0)) {
                    row.tvGuid = o.optString("guid");
                }
                String better = posterFor(o, type, isSeries, row);
                if (better != null && better.length() > 0) row.poster = better;
                continue;
            }

            Row r = new Row();
            r.guid = o.optString("guid");
            r.seriesGuid = o.optString("ancestor_guid");   // 历史含义：媒体库 guid
            r.title = title;
            r.kind = isSeries ? "剧集" : "电影";
            r.lookup = isSeries;
            r.episodes = 1;
            if ("Episode".equals(type)) r.seasonGuid = o.optString("parent_guid");
            if ("TV".equals(type)) r.tvGuid = o.optString("guid");
            String releaseDate = o.optString("release_date");
            r.year = releaseDate.length() >= 4 ? releaseDate.substring(0, 4) : "";
            r.poster = posterFor(o, type, isSeries, r);
            map.put(key, r);
            if (fresh != null) fresh.add(r);
        }
    }

    /**
     * 取这张卡该用的海报（只返回竖版）。
     * 电影：用自身海报，但必须是竖版，横图宁可不显示也不裁人脸。
     * 剧集：只用 Season/Series 级海报，Episode 的 poster 一个字节都不碰。
     */
    private static String posterFor(JSONObject o, String type, boolean isSeries, Row row) {
        int w = o.optInt("poster_width", 0);
        int h = o.optInt("poster_height", 0);
        float ratio = (w > 0 && h > 0) ? (float) w / (float) h : (2f / 3f);
        String self = o.optString("poster");
        if (!isSeries) {
            if (self.length() > 0 && PosterStore.portrait(w, h)) {
                row.ratio = ratio;
                return self;
            }
            return null;
        }
        String p = PosterStore.seasonPoster(row.seasonGuid);
        if (p == null && row.tvGuid != null && row.tvGuid.length() > 0) p = PosterStore.seriesPoster(row.tvGuid);
        if (p == null && "TV".equals(type) && self.length() > 0 && PosterStore.portrait(w, h)) {
            row.ratio = ratio;
            return self;
        }
        if (p != null) row.ratio = 0.72f;
        return p;
    }


    public static List<Row> loadPage(String str, int i, int i2, Map<String, Row> map) throws Exception {
        return loadPageInfo(str, i, i2, map).fresh;
    }

    public static List<Row> loadGroups(String str, int i) throws Exception {
        // 4.3 只有 96MB 堆：一页 200 条响应 400KB+，new String 要连续 800KB，
        // 首页图片加载后堆到 91MB 会 OOM，异常被 catch 吞掉 → 库页显示「暂时没有内容」。
        // 实测服务端 page 就是页码、page_size 固定 200（传 40 无效，会跳页漏剧），
        // 所以保持 200/页，改在请求前腾出图片缓存 + GC（2026-11-30 实测修复）。
        if (ImageLoader.lowMem()) ImageLoader.clearMem();
        Map<String, Row> newIndex = newIndex();
        ArrayList<Row> arrayList = new ArrayList<Row>();
        for (int i2 = 1; i2 <= 40; i2++) {
            PageResult loadPageInfo;
            try {
                loadPageInfo = loadPageInfo(str, i2, 200, newIndex);
            } catch (Throwable t) {
                // 单页失败（超时/超大）不拖垮整库，保留前面已拿到的行
                break;
            }
            if (loadPageInfo.raw == 0) {
                break;
            }
            if (!loadPageInfo.fresh.isEmpty()) {
                arrayList.addAll(loadPageInfo.fresh);
            }
            if (arrayList.size() >= i) {
                break;
            }
        }
        PosterStore.saveIfDirty();
        return arrayList;
    }

    /**
     * 并发取页（3 页一批），聚合后凑到 want 部为止。
     * parse 会写 PosterStore 静态 Map，所以网络请求并发、解析仍串行。
     */
    public static List<Row> loadGroupsFast(String str, int want) throws Exception {
        if (ImageLoader.lowMem()) ImageLoader.clearMem();
        Map<String, Row> idx = newIndex();
        final ArrayList<Row> out = new ArrayList<Row>();
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(3);
        try {
            for (int base = 1; base <= 40 && out.size() < want; base += 3) {
                final ArrayList<java.util.concurrent.Future<JSONArray>> futs = new ArrayList<java.util.concurrent.Future<JSONArray>>();
                for (int k = 0; k < 3 && base + k <= 40; k++) {
                    final int p = base + k;
                    futs.add(pool.submit(new java.util.concurrent.Callable<JSONArray>() {
                        @Override
                        public JSONArray call() {
                            try { return Api.items(str, p, 200); } catch (Throwable t) { return null; }
                        }
                    }));
                }
                boolean end = false;
                for (int k = 0; k < futs.size(); k++) {
                    JSONArray arr = null;
                    try { arr = futs.get(k).get(30, java.util.concurrent.TimeUnit.SECONDS); } catch (Throwable ignored) { }
                    if (arr == null || arr.length() == 0) { end = true; break; }
                    parse(arr, idx, out, null);
                    if (out.size() >= want) break;
                }
                if (end) break;
            }
        } finally {
            pool.shutdownNow();
            PosterStore.saveIfDirty();
        }
        return out;
    }

    /** 首页并行预取用：只发这一页的网络请求（不碰静态缓存，可并发调用）。 */
    public static JSONArray firstPage(String str) throws Exception {
        return Api.items(str, 1, 200);
    }

    /**
     * 首页并行预取用：把预取到的第一页解析成行（结果与 loadGroups 的第一页等价）。
     * 会写 PosterStore 的静态 Map，所以必须单线程调用。
     */
    public static List<Row> parseFirstPage(String str, JSONArray items) {
        PageResult pr = new PageResult();
        parse(items, newIndex(), pr.fresh, pr);
        return pr.fresh;
    }

    public static Map<String, Row> newIndex() {
        return new LinkedHashMap<String, Row>();
    }
}
