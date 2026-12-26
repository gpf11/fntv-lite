package com.fntv.lite;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import org.json.JSONArray;
import org.json.JSONObject;

/* loaded from: classes.dex */
public class Api {
    static final String API_KEY = "16CCEB3D-AB42-077D-36A1-F355324E4237";
    static final String IMG_PREFIX = "/v/api/v1/sys/img";
    static final String SIGN_KEY = "NDzZTVxnRKP8Z0jXg1VAMonaG8akvh";
    public static String base = "";
    public static String token = "";

    public static class ApiException extends Exception {
        public ApiException(int i, String str) {
            super(str);
        }
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    public static String md5(String str) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5").digest(str.getBytes("UTF-8"));
            char[] out = new char[digest.length * 2];
            for (int i = 0; i < digest.length; i++) {
                int v = digest[i] & 0xFF;
                out[i * 2] = HEX[v >>> 4];
                out[i * 2 + 1] = HEX[v & 0x0F];
            }
            return new String(out);
        } catch (Exception e) {
            return "";
        }
    }

    private static final Random RAND = new Random();

    static String signHeader(String str, String str2) {
        int nextInt = RAND.nextInt(900000) + 100000;
        long currentTimeMillis = System.currentTimeMillis();
        return "nonce=" + nextInt + "&timestamp=" + currentTimeMillis + "&sign=" + md5(SIGN_KEY + "_" + str + "_" + nextInt + "_" + currentTimeMillis + "_" + md5(str2) + "_" + API_KEY);
    }

    public static String imgUrl(String str, int i) {
        if (str == null || str.length() == 0) {
            return null;
        }
        return base + IMG_PREFIX + str + "?w=" + i;
    }

    // 老电视（Android 4.3）堆很小：之前无上限读取，一次大响应就可能 OutOfMemoryError
    // 把后台线程直接打死。这里限 512 KB，超过就当接口异常处理。
    private static final int MAX_BODY = 4 * 1024 * 1024;

    static byte[] readAllBytes(InputStream inputStream, int limit) throws Exception {
        ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream(Math.min(limit, 64 * 1024));
        byte[] bArr = new byte[8192];
        int total = 0;
        while (true) {
            int read = inputStream.read(bArr);
            if (read <= 0) {
                return byteArrayOutputStream.toByteArray();
            }
            total += read;
            if (total > limit) {
                throw new ApiException(-1, "response too large " + total);
            }
            byteArrayOutputStream.write(bArr, 0, read);
        }
    }

    static JSONObject exec(String str, String str2, Map<String, String> map, String str3) throws Exception {
        return exec(str, str2, map, str3, MAX_BODY);
    }

    static JSONObject exec(String str, String str2, Map<String, String> map, String str3, int maxBody) throws Exception {
        // GET 幂等：4.3 上 stale keep-alive / 瞬时超时第一次可能抛 IOException，重试一次
        int attempts = "GET".equals(str) ? 2 : 1;
        Exception last = null;
        for (int a = 0; a < attempts; a++) {
            try {
                return execOnce(str, str2, map, str3, maxBody);
            } catch (java.io.IOException ioe) {
                last = ioe;
                android.util.Log.e("fntv", "http " + str + " try " + a + " fail: " + ioe);
                if (a + 1 < attempts) {
                    try { Thread.sleep(300); } catch (InterruptedException ignored) { }
                }
            }
        }
        throw last;
    }

    static JSONObject execOnce(String str, String str2, Map<String, String> map, String str3, int maxBody) throws Exception {
        String str4 = base + str2;
        String str5 = "";
        if ("GET".equals(str)) {
            if (map != null && !map.isEmpty()) {
                ArrayList<String> arrayList = new ArrayList(map.keySet());
                Collections.sort(arrayList);
                StringBuilder sb = new StringBuilder();
                for (String str6 : arrayList) {
                    if (sb.length() > 0) {
                        sb.append('&');
                    }
                    sb.append(str6).append('=').append(URLEncoder.encode(map.get(str6), "UTF-8"));
                }
                str4 = str4 + "?" + sb.toString();
                str5 = URLDecoder.decode(sb.toString(), "UTF-8");
            }
        } else if (str3 != null) {
            str5 = str3;
        }
        HttpURLConnection httpURLConnection = null;
        InputStream errorStream = null;
        try {
            httpURLConnection = (HttpURLConnection) new URL(str4).openConnection();
            httpURLConnection.setRequestMethod(str);
            httpURLConnection.setConnectTimeout(10000);
            httpURLConnection.setReadTimeout(20000);
            httpURLConnection.setRequestProperty("authx", signHeader(str2, str5));
            String str7 = token;
            if (str7 != null && str7.length() > 0) {
                httpURLConnection.setRequestProperty("Authorization", token);
            }
            httpURLConnection.setRequestProperty("Accept", "application/json");
            httpURLConnection.setRequestProperty("x-trim-client", "tv");
            httpURLConnection.setRequestProperty("x-trim-client-version", "640");
            if (str3 != null) {
                httpURLConnection.setDoOutput(true);
                httpURLConnection.setRequestProperty("Content-Type", "application/json");
                OutputStream outputStream = httpURLConnection.getOutputStream();
                outputStream.write(str3.getBytes("UTF-8"));
                outputStream.flush();
                outputStream.close();
            }
            int responseCode = httpURLConnection.getResponseCode();
            errorStream = responseCode >= 400 ? httpURLConnection.getErrorStream() : httpURLConnection.getInputStream();
            if (errorStream == null) {
                throw new ApiException(responseCode, "HTTP " + responseCode);
            }
            JSONObject jSONObject = new JSONObject(new String(readAllBytes(errorStream, maxBody), "UTF-8"));
            int optInt = jSONObject.optInt("code", -999);
            if (optInt != 0) {
                throw new ApiException(optInt, jSONObject.optString("msg", "error " + optInt));
            }
            return jSONObject;
        } finally {
            if (errorStream != null) {
                try { errorStream.close(); } catch (Throwable ignored) { }
            }
            if (httpURLConnection != null) {
                try { httpURLConnection.disconnect(); } catch (Throwable ignored) { }
            }
        }
    }

    public static JSONObject get(String str, Map<String, String> map) throws Exception {
        return exec("GET", str, map, null);
    }

    public static JSONObject post(String str, String str2) throws Exception {
        return exec("POST", str, null, str2);
    }

    public static JSONObject put(String str, String str2) throws Exception {
        return exec("PUT", str, null, str2);
    }

    /**
     * Android 的 HttpURLConnection 不支持「DELETE + 请求体」，而飞牛服务端只认 DELETE+body
     * （POST/PUT 都返回 501，query 参数无效），所以这里手写一个请求。
     */
    public static JSONObject delete(String path, String body) throws Exception {
        java.net.URL u = new java.net.URL(base + path);
        if ("https".equalsIgnoreCase(u.getProtocol())) return deleteHttps(path, body, u);
        String host = u.getHost();
        int port = u.getPort() > 0 ? u.getPort() : 80;
        java.net.Socket s = new java.net.Socket();
        s.connect(new java.net.InetSocketAddress(host, port), 10000);
        s.setSoTimeout(20000);
        try {
            byte[] payload = body == null ? new byte[0] : body.getBytes("UTF-8");
            StringBuilder h = new StringBuilder(512);
            h.append("DELETE ").append(path).append(" HTTP/1.1\r\n");
            h.append("Host: ").append(host).append(':').append(port).append("\r\n");
            h.append("authx: ").append(signHeader(path, body == null ? "" : body)).append("\r\n");
            if (token != null && token.length() > 0) {
                h.append("Authorization: ").append(token).append("\r\n");
            }
            h.append("Accept: application/json\r\n");
            h.append("x-trim-client: tv\r\n");
            h.append("x-trim-client-version: 640\r\n");
            h.append("Content-Type: application/json\r\n");
            h.append("Content-Length: ").append(payload.length).append("\r\n");
            h.append("Connection: close\r\n\r\n");
            java.io.OutputStream os = s.getOutputStream();
            os.write(h.toString().getBytes("UTF-8"));
            os.write(payload);
            os.flush();

            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            InputStream in = s.getInputStream();
            byte[] t = new byte[4096];
            int n;
            while ((n = in.read(t)) > 0) {
                raw.write(t, 0, n);
                if (raw.size() > 262144) {
                    break;
                }
            }
            byte[] all = raw.toByteArray();
            int split = -1;
            for (int i = 0; i + 3 < all.length; i++) {
                if (all[i] == '\r' && all[i + 1] == '\n' && all[i + 2] == '\r' && all[i + 3] == '\n') {
                    split = i + 4;
                    break;
                }
            }
            if (split < 0) {
                throw new ApiException(-1, "响应格式错误");
            }
            String head = new String(all, 0, split, "UTF-8").toLowerCase(java.util.Locale.ROOT);
            String text;
            if (head.contains("transfer-encoding: chunked")) {
                text = dechunk(all, split);
            } else {
                int len = -1;
                for (String line : head.split("\r\n")) {
                    if (line.startsWith("content-length:")) {
                        try {
                            len = Integer.parseInt(line.substring(15).trim());
                        } catch (Throwable ignored) {
                        }
                    }
                }
                int end = len > 0 ? Math.min(all.length, split + len) : all.length;
                text = new String(all, split, end - split, "UTF-8");
            }
            JSONObject o = new JSONObject(text);
            int code = o.optInt("code", -999);
            if (code != 0) {
                throw new ApiException(code, o.optString("msg", "error " + code));
            }
            return o;
        } finally {
            try {
                s.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /** https 下的 DELETE：走 HttpsURLConnection（4.3 的 HttpURLConnection 支持 DELETE）。 */
    private static JSONObject deleteHttps(String path, String body, java.net.URL u) throws Exception {
        javax.net.ssl.HttpsURLConnection c = (javax.net.ssl.HttpsURLConnection) u.openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        c.setRequestMethod("DELETE");
        c.setRequestProperty("authx", signHeader(path, body == null ? "" : body));
        if (token != null && token.length() > 0) c.setRequestProperty("Authorization", token);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("x-trim-client", "tv");
        c.setRequestProperty("x-trim-client-version", "640");
        c.setRequestProperty("Content-Type", "application/json");
        byte[] payload = body == null ? new byte[0] : body.getBytes("UTF-8");
        if (payload.length > 0) {
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(payload.length);
            java.io.OutputStream os = c.getOutputStream();
            os.write(payload);
            os.close();
        }
        int resp = c.getResponseCode();
        java.io.InputStream is = resp >= 400 ? c.getErrorStream() : c.getInputStream();
        String text = is == null ? "" : new String(readAllBytes(is, 256 * 1024), "UTF-8");
        c.disconnect();
        JSONObject o = new JSONObject(text);
        int code = o.optInt("code", -999);
        if (code != 0) throw new ApiException(code, o.optString("msg", "error " + code));
        return o;
    }

    static String dechunk(byte[] all, int start) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int p = start;
        while (p < all.length) {
            int lineEnd = -1;
            for (int i = p; i + 1 < all.length; i++) {
                if (all[i] == '\r' && all[i + 1] == '\n') {
                    lineEnd = i;
                    break;
                }
            }
            if (lineEnd < 0) {
                break;
            }
            String sizeStr = new String(all, p, lineEnd - p, "UTF-8").trim();
            int semi = sizeStr.indexOf(';');
            if (semi > 0) {
                sizeStr = sizeStr.substring(0, semi);
            }
            int size;
            try {
                size = Integer.parseInt(sizeStr, 16);
            } catch (Throwable e) {
                break;
            }
            p = lineEnd + 2;
            if (size == 0) {
                break;
            }
            int end = Math.min(all.length, p + size);
            out.write(all, p, end - p);
            p = end + 2;
        }
        return new String(out.toByteArray(), "UTF-8");
    }

    /** 收藏列表缓存（服务器只在 favorite/list 里给收藏，item/{guid} 对剧集级 guid 会 Permission Error） */
    private static volatile java.util.Set<String> favSet;
    private static volatile long favAt;

    static boolean isFav(String str) {
        try {
            if (favSet == null || System.currentTimeMillis() - favAt > 30000) {
                java.util.Set<String> set = java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
                JSONObject body = new JSONObject();
                body.put("page", 1);
                body.put("page_size", 200);
                JSONObject d = post("/v/api/v1/favorite/list", body.toString()).optJSONObject("data");
                JSONArray arr = d == null ? null : d.optJSONArray("list");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o != null) set.add(o.optString("guid"));
                    }
                }
                favSet = set;
                favAt = System.currentTimeMillis();
            }
            java.util.Set<String> fs = favSet;
            return fs != null && fs.contains(str);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 收藏 / 取消收藏，返回切换后是否已收藏。注意接口是 PUT 收藏、DELETE 取消（POST 会 501） */
    public static boolean toggleFavorite(String str) throws Exception {
        JSONObject body = new JSONObject();
        body.put("item_guid", str);
        if (isFav(str)) {
            delete("/v/api/v1/item/favorite", body.toString());
            if (favSet != null) favSet.remove(str);
            return false;
        }
        put("/v/api/v1/item/favorite", body.toString());
        if (favSet != null) favSet.add(str);
        return true;
    }

    /** 标记「已看/未看」：已看 ts=整段时长、watched=1；未看 ts=0、watched=0。 */
    public static void reportWatchState(String itemGuid, String mediaGuid, String videoGuid,
                                        int ts, int dur, boolean watched) throws Exception {
        JSONObject o = recordBody(itemGuid, mediaGuid, videoGuid, "", ts);
        o.put("watched", watched ? 1 : 0);
        o.put("duration", dur > 0 ? dur : 0);
        o.put("resolution", "");
        post("/v/api/v1/play/record", o.toString());
    }

    private static JSONObject recordBody(String itemGuid, String mediaGuid, String videoGuid,
                                         String playLink, int ts) throws Exception {
        JSONObject o = new JSONObject();
        o.put("item_guid", itemGuid == null ? "" : itemGuid);
        o.put("media_guid", mediaGuid == null ? "" : mediaGuid);
        o.put("video_guid", videoGuid == null ? "" : videoGuid);
        o.put("play_link", playLink == null ? "" : playLink);
        o.put("ts", ts);
        o.put("user_guid", "");
        o.put("bitrate", 0);
        o.put("audio_guid", "");
        o.put("subtitle_guid", "");
        return o;
    }

    public static String login(String str, String str2) throws Exception {
        JSONObject jSONObject = new JSONObject();
        jSONObject.put("username", str);
        jSONObject.put("password", str2);
        JSONObject optJSONObject = post("/v/api/v1/login", jSONObject.toString()).optJSONObject("data");
        if (optJSONObject == null) {
            throw new ApiException(-1, "登录失败");
        }
        return optJSONObject.optString("token", "");
    }

    /** GET /v/api/v1/user/info → data.username（扫码登录后补用户名用） */
    public static String userInfo() throws Exception {
        JSONObject d = get("/v/api/v1/user/info", null).optJSONObject("data");
        return d == null ? "" : d.optString("username", "");
    }

    /** POST /v/api/v1/user/logout（退出登录；失败可忽略） */
    public static void logout() throws Exception {
        post("/v/api/v1/user/logout", "{}");
    }

    public static JSONObject libraries() throws Exception {
        return get("/v/api/v1/mediadb/list", null);
    }

    public static JSONArray items(String str, int i, int i2) throws Exception {
        JSONObject jSONObject = new JSONObject();
        jSONObject.put("ancestor_guid", str);
        jSONObject.put("page", i);
        jSONObject.put("page_size", i2);
        JSONObject optJSONObject = post("/v/api/v1/item/list", jSONObject.toString()).optJSONObject("data");
        return optJSONObject == null ? new JSONArray() : optJSONObject.optJSONArray("list");
    }

    public static JSONObject item(String str) throws Exception {
        return get("/v/api/v1/item/" + str, null).optJSONObject("data");
    }

    public static JSONArray seasons(String str) throws Exception {
        return get("/v/api/v1/season/list/" + str, null).optJSONArray("data");
    }

    /**
     * 剧集列表。哆啦A梦这种上千集的剧，响应有 1~3MB：一次性读成 String 再解析必 OOM
     * （实测 3.5MB 分配直接 OutOfMemoryError），服务端又不认 page/page_size。
     * 所以改成 JsonReader 流式解析：边读边建 JSONArray，只留界面要用的字段。
     */
    public static JSONArray episodes(String str) throws Exception {
        if (ImageLoader.lowMem()) ImageLoader.clearMem();
        String path = "/v/api/v1/episode/list/" + str;
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(base + path).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(10000);
        c.setReadTimeout(30000);
        c.setRequestProperty("authx", signHeader(path, ""));
        if (token != null && token.length() > 0) c.setRequestProperty("Authorization", token);
        c.setRequestProperty("Accept", "application/json");
        int httpCode = c.getResponseCode();
        java.io.InputStream in = httpCode >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) throw new ApiException(httpCode, "HTTP " + httpCode);
        android.util.JsonReader r = new android.util.JsonReader(new java.io.InputStreamReader(in, "UTF-8"));
        JSONArray out = new JSONArray();
        int bizCode = 0;
        String msg = "";
        try {
            r.beginObject();
            while (r.hasNext()) {
                String name = r.nextName();
                if ("code".equals(name)) {
                    bizCode = r.peek() == android.util.JsonToken.NUMBER ? r.nextInt() : 0;
                } else if ("msg".equals(name)) {
                    msg = jsonStr(r);
                } else if ("data".equals(name)) {
                    if (r.peek() == android.util.JsonToken.BEGIN_ARRAY) {
                        r.beginArray();
                        while (r.hasNext()) out.put(readEpisode(r));
                        r.endArray();
                    } else {
                        r.skipValue();
                    }
                } else {
                    r.skipValue();
                }
            }
            r.endObject();
        } finally {
            try {
                r.close();
            } catch (Throwable ignored) {
            }
            try {
                c.disconnect();
            } catch (Throwable ignored) {
            }
        }
        if (httpCode >= 400) throw new ApiException(httpCode, "HTTP " + httpCode);
        if (bizCode != 0) throw new ApiException(bizCode, msg.length() > 0 ? msg : "error " + bizCode);
        android.util.Log.i("fntv", "eps3 -> " + out.length());
        return out;
    }

    /** 只取界面要用的几个字段，其余跳过（省内存）。 */
    private static JSONObject readEpisode(android.util.JsonReader r) throws java.io.IOException {
        JSONObject o = new JSONObject();
        r.beginObject();
        while (r.hasNext()) {
            String n = r.nextName();
            if ("guid".equals(n)) {
                put(o, "guid", jsonStr(r));
            } else if ("title".equals(n)) {
                put(o, "title", jsonStr(r));
            } else if ("episode_number".equals(n)) {
                if (r.peek() == android.util.JsonToken.NUMBER) {
                    put(o, "episode_number", Integer.valueOf(r.nextInt()));
                } else {
                    jsonStr(r);
                }
            } else if ("posters".equals(n)) {
                put(o, "posters", jsonStr(r));
            } else if ("poster".equals(n)) {
                put(o, "poster", jsonStr(r));
            } else {
                r.skipValue();
            }
        }
        r.endObject();
        return o;
    }

    private static void put(JSONObject o, String k, Object v) {
        try {
            o.put(k, v);
        } catch (Throwable ignored) {
        }
    }

    private static String jsonStr(android.util.JsonReader r) throws java.io.IOException {
        android.util.JsonToken t = r.peek();
        if (t == android.util.JsonToken.NULL) {
            r.nextNull();
            return "";
        }
        if (t == android.util.JsonToken.STRING) return r.nextString();
        if (t == android.util.JsonToken.NUMBER) return String.valueOf(r.nextDouble());
        if (t == android.util.JsonToken.BOOLEAN) return String.valueOf(r.nextBoolean());
        r.skipValue();
        return "";
    }

    public static JSONObject streams(String str) throws Exception {
        return get("/v/api/v1/stream/list/" + str, null).optJSONObject("data");
    }

    /* ======================= 电视直播（逆向自官方 1.4.2） ======================= */

    /**
     * 服务器直播频道：POST /v/api/v1/item/list {tags:{type:["LiveChannel"]}, sort title asc}。
     * 官方 CategoryListViewModel 对 LiveChannel 强制 sort_column=title / sort_type=asc。
     */
    /** GET /v/api/v1/mdb/list → data: 全部媒体库（IPTV 库带 iptv.source_url）。 */
    public static JSONArray mdbList() throws Exception {
        JSONArray a = get("/v/api/v1/mdb/list", null).optJSONArray("data");
        return a == null ? new JSONArray() : a;
    }

    public static JSONArray liveChannels() throws Exception {
        JSONArray all = new JSONArray();
        // 413 条 × 200/页 在 96MB 堆上会 OOM（实测 live load failed: java.lang.OutOfMemoryError
        // at ByteArrayOutputStream.expand）。先清图片内存缓存，页面改 100 条，峰值减半。
        if (ImageLoader.lowMem()) ImageLoader.clearMem();
        for (int page = 1; page <= 12; page++) {
            JSONObject b = new JSONObject();
            b.put("sort_type", "asc");
            b.put("sort_column", "title");
            b.put("exclude_grouped_video", 1);
            b.put("page", page);
            b.put("page_size", 100);
            JSONObject tags = new JSONObject();
            JSONArray types = new JSONArray();
            types.put("LiveChannel");
            tags.put("type", types);
            b.put("tags", tags);
            JSONObject d = post("/v/api/v1/item/list", b.toString()).optJSONObject("data");
            if (d == null) break;
            JSONArray list = d.optJSONArray("list");
            if (list == null || list.length() == 0) break;
            for (int i = 0; i < list.length(); i++) all.put(list.opt(i));
            int total = d.optInt("total", -1);
            if (total >= 0 && all.length() >= total) break;
            if (list.length() < 100) break;
        }
        return all;
    }

    /**
     * 直播频道播放信息：POST /v/api/v1/play/info {item_guid,...} → PlayInfoModel。
     * 关键字段 live_channels: [{guid, path, file_name, ...}]，每条是一个播放线路。
     */
    public static JSONObject livePlayInfo(String guid) throws Exception {
        JSONObject b = new JSONObject();
        b.put("item_guid", guid == null ? "" : guid);
        b.put("media_guid", "");
        b.put("video_guid", "");
        b.put("audio_guid", "");
        b.put("subtitle_guid", "");
        return post("/v/api/v1/play/info", b.toString()).optJSONObject("data");
    }

    public static JSONArray playList() throws Exception {
        HashMap<String, String> hashMap = new HashMap<String, String>();
        hashMap.put("page", "1");
        hashMap.put("page_size", "20");
        return get("/v/api/v1/play/list", hashMap).optJSONArray("data");
    }

    public static JSONArray search(String str) throws Exception {
        HashMap<String, String> hashMap = new HashMap<String, String>();
        hashMap.put("q", str);
        return get("/v/api/v1/search/list", hashMap).optJSONArray("data");
    }

    /**
     * 电视遥控器只能打拼音：把拼音问百度联想接口要中文候选词，
     * 服务器搜索（含 5666 的在线搜索）只认中文，用它把 q 翻成中文。
     * 非纯 ASCII 输入或失败时返回原串。
     */
    public static ArrayList<String> pinyinSuggest(String str) {
        ArrayList<String> out = new ArrayList<String>();
        if (str == null) return out;
        String s = str.trim();
        if (s.length() == 0) {
            out.add(str);
            return out;
        }
        boolean ascii = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == ' ' || c == '\'')) {
                ascii = false;
                break;
            }
        }
        if (!ascii) {
            out.add(s);
            return out;
        }
        try {
            String u = "https://www.baidu.com/sugrec?pre=1&p=3&ie=utf-8&json=1&prod=pc&wd=" + URLEncoder.encode(s, "UTF-8");
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(4000);
            c.setReadTimeout(4000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0");
            int code = c.getResponseCode();
            if (code >= 200 && code < 300) {
                String raw = new String(readAllBytes(c.getInputStream(), 64 * 1024), "UTF-8");
                JSONObject j = new JSONObject(raw);
                JSONArray g = j.optJSONArray("g");
                for (int i = 0; g != null && i < g.length() && out.size() < 4; i++) {
                    JSONObject o = g.optJSONObject(i);
                    String t = o == null ? "" : o.optString("q", "").trim();
                    if (t.length() == 0 || !hasCjk(t) || out.contains(t)) continue;
                    out.add(t);
                }
            }
            c.disconnect();
        } catch (Throwable ignored) {
        }
        if (out.isEmpty()) out.add(s);
        return out;
    }

    private static boolean hasCjk(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) return true;
        }
        return false;
    }

    public static void reportProgress(String itemGuid, String mediaGuid, String videoGuid,
                                      String playLink, int ts, String resolution) throws Exception {
        JSONObject o = recordBody(itemGuid, mediaGuid, videoGuid, playLink, ts);
        o.put("watched", 1);
        o.put("resolution", resolution == null ? "" : resolution);
        post("/v/api/v1/play/record", o.toString());
    }

    public static String play(String str, String str2, String str3, long j) throws Exception {
        return play(str, str2, str3, j, "");
    }

    public static String play(String str, String str2, String str3, long j, String str4) throws Exception {
        JSONObject jSONObject = new JSONObject();
        jSONObject.put("media_guid", str);
        if (str2 == null) {
            str2 = "";
        }
        jSONObject.put("video_guid", str2);
        if (str3 == null) {
            str3 = "";
        }
        jSONObject.put("resolution", str3);
        jSONObject.put("start_timestamp", j);
        if (str4 != null && str4.length() > 0) {
            jSONObject.put("audio_guid", str4);
        }
        JSONObject optJSONObject = post("/v/api/v1/play/play", jSONObject.toString()).optJSONObject("data");
        if (optJSONObject == null) {
            return null;
        }
        return optJSONObject.optString("play_link", null);
    }

    /* ======================= 扫码登录（逆向自官方 1.4.2） ======================= */

    /** PUT /v/api/v1/logincode/generate（无 body）→ data.code */
    public static String loginCodeGenerate() throws Exception {
        JSONObject r = put("/v/api/v1/logincode/generate", null);
        JSONObject d = r.optJSONObject("data");
        return d == null ? "" : d.optString("code", "");
    }

    /** GET /v/api/v1/logincode/{code} → data{status, token, valid} */
    public static JSONObject loginCodePoll(String code) throws Exception {
        return get("/v/api/v1/logincode/" + code, null).optJSONObject("data");
    }

    /* ======================= 字幕（逆向自官方 1.4.2） ======================= */

    /** POST /v/api/v1/subtitle/search {lan, media_guid} → data.subtitles */
    public static JSONArray subtitleSearch(String mediaGuid, String lan) throws Exception {
        JSONObject b = new JSONObject();
        b.put("lan", lan == null ? "zh-CN" : lan);
        b.put("media_guid", mediaGuid == null ? "" : mediaGuid);
        JSONObject d = post("/v/api/v1/subtitle/search", b.toString()).optJSONObject("data");
        JSONArray a = d == null ? null : d.optJSONArray("subtitles");
        return a == null ? new JSONArray() : a;
    }

    /**
     * POST /v/api/v1/subtitle/download {media_guid, trim_id, sync_download:0} → data = SubtitleStream
     * 只有 isExitFile==false 的搜索结果走这里（需要服务端去下载）。
     */
    public static JSONObject subtitleDownload(String mediaGuid, String trimId) throws Exception {
        JSONObject b = new JSONObject();
        b.put("media_guid", mediaGuid == null ? "" : mediaGuid);
        b.put("trim_id", trimId == null ? "" : trimId);
        b.put("sync_download", 0);
        return post("/v/api/v1/subtitle/download", b.toString()).optJSONObject("data");
    }

    /**
     * 下载二进制（字幕文件）。urlOrPath 可以是完整 URL（stream.url）或 "/v/api/v1/subtitle/dl/{guid}" 相对路径。
     * 同源请求补 authx 签名；字幕后端可能不需要鉴权，但带了也无妨。
     */
    /** 同源判断（scheme + host + port），用于只向自己的服务器附带凭据。 */
    public static boolean isSameOrigin(String url) {
        if (url == null || base == null || base.length() == 0) return false;
        try {
            URL a = new URL(base);
            URL b = new URL(url);
            int pa = a.getPort() > 0 ? a.getPort() : (a.getProtocol().equalsIgnoreCase("https") ? 443 : 80);
            int pb = b.getPort() > 0 ? b.getPort() : (b.getProtocol().equalsIgnoreCase("https") ? 443 : 80);
            return a.getProtocol().equalsIgnoreCase(b.getProtocol())
                    && a.getHost().equalsIgnoreCase(b.getHost()) && pa == pb;
        } catch (Throwable t) {
            return false;
        }
    }

    public static byte[] downloadBytes(String urlOrPath, int maxBytes) throws Exception {
        if (urlOrPath == null || urlOrPath.length() == 0) throw new ApiException(-1, "下载地址为空");
        String full = urlOrPath.startsWith("/") ? base + urlOrPath : urlOrPath;
        HttpURLConnection c = (HttpURLConnection) new URL(full).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(10000);
        c.setReadTimeout(30000);
        boolean sameOrigin = isSameOrigin(full);
        if (sameOrigin) {
            c.setRequestProperty("authx", signHeader(urlOrPath.startsWith("/") ? urlOrPath : new URL(full).getPath(), ""));
        }
        c.setRequestProperty("x-trim-client", "tv");
        c.setRequestProperty("x-trim-client-version", "640");
        if (sameOrigin && token != null && token.length() > 0) c.setRequestProperty("Authorization", token);
        int resp = c.getResponseCode();
        InputStream in = resp >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) throw new ApiException(resp, "HTTP " + resp);
        if (resp >= 400) {
            String msg = new String(readAllBytes(in, 4096), "UTF-8");
            throw new ApiException(resp, "HTTP " + resp + ": " + msg);
        }
        try {
            return readAllBytes(in, maxBytes);
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
            try { c.disconnect(); } catch (Throwable ignored) {}
        }
    }
}
