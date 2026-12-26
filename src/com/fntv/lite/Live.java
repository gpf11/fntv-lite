package com.fntv.lite;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 电视直播数据：M3U 直播源解析 + 服务器 LiveChannel 频道。
 *
 * 官方 1.4.2 的直播是「服务器 LiveChannel 条目 + play/info 的 live_channels 线路」，
 * 但当前 fnOS 影视服务端（8005/5666）实测没有配置任何直播频道（item/list 返回 total=0），
 * 所以客户端降级为：本地/远程 M3U 直播源（同组同名视为同一频道的多线路）。
 */
public class Live {
    public static class Channel {
        public String name = "";
        public String group = "";
        public String url = "";       // 第一条线路
        public String logo = "";
        public String referer = "";
        public String ua = "";
        public String serverGuid = ""; // 服务器 LiveChannel 的 guid
        public String libGuid = "";    // 所属媒体库 guid（服务器 LiveChannel 的 ancestor_guid）
        public String srcGroup = "";   // 源名（migu/IPTV，前端频道页分组栏用）；group 是自带分组（group-title，播放页频道列表用）
        public List<String> lines = new ArrayList<String>(); // 多线路 URL（M3U 同名合并）
        public List<String> lineUas = new ArrayList<String>();    // 每条线路自己的 UA（#EXTVLCOPT）
        public List<String> lineRefs = new ArrayList<String>();   // 每条线路自己的 Referer
    }

    public static final int MAX_M3U = 2 * 1024 * 1024;
    public static final String DEFAULT_M3U = "/sdcard/fntv-live.m3u";

    /** 读取 M3U（本地文件或 http/https），返回频道列表；失败抛异常。 */
    public static List<Channel> load(String source) throws Exception {
        if (source == null) throw new Exception("直播源为空");
        byte[] data;
        if (source.startsWith("http://") || source.startsWith("https://")) {
            data = fetch(source);
        } else {
            data = readFile(source);
        }
        return parseM3u(decode(data));
    }

    private static byte[] readFile(String path) throws Exception {
        FileInputStream in = new FileInputStream(path);
        try {
            return readAll(in, MAX_M3U);
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static byte[] fetch(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", "fntv-lite/1.62");
        int code = c.getResponseCode();
        if (code >= 400) {
            try { c.disconnect(); } catch (Throwable ignored) {}
            throw new Exception("HTTP " + code);
        }
        InputStream in = c.getInputStream();
        if (in == null) throw new Exception("HTTP " + code);
        try {
            return readAll(in, MAX_M3U);
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
            try { c.disconnect(); } catch (Throwable ignored) {}
        }
    }

    private static byte[] readAll(InputStream in, int limit) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n, total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > limit) throw new Exception("直播源文件过大");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    /** 中文 IPTV 源常见 GBK 编码：UTF-8 解出大量替换符时改用 GBK。 */
    private static String decode(byte[] data) {
        String s = new String(data, java.nio.charset.Charset.forName("UTF-8"));
        int bad = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '\uFFFD') bad++;
        }
        if (bad > 3) {
            try {
                String g = new String(data, "GBK");
                if (g.length() > 0) return g;
            } catch (Throwable ignored) {}
        }
        return s;
    }

    /** 解析 M3U：EXTINF 属性 group-title/tvg-logo，下一行 URL；同名同组视为多线路。 */
    public static List<Channel> parseM3u(String text) {
        List<Channel> out = new ArrayList<Channel>();
        if (text == null) return out;
        String[] lines = text.split("\\r?\\n");
        String name = null, group = "", logo = "", referer = "", ua = "";
        Map<String, Channel> byKey = new LinkedHashMap<String, Channel>();
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.length() == 0) continue;
            if (line.startsWith("#EXTINF")) {
                name = attr(line, "tvg-name");
                group = attr(line, "group-title");
                logo = attr(line, "tvg-logo");
                referer = "";
                ua = "";
                int comma = line.lastIndexOf(',');
                String tail = comma >= 0 ? line.substring(comma + 1).trim() : "";
                if (tail.length() > 0) name = tail;
                if (name == null || name.length() == 0) name = "未命名";
                continue;
            }
            if (line.startsWith("#EXTGRP:")) {
                String g = line.substring(8).trim();
                if (g.length() > 0) group = g;
                continue;
            }
            if (line.startsWith("#EXTVLCOPT")) {
                String low = line.toLowerCase(java.util.Locale.ROOT);
                int eq = line.indexOf('=');
                if (eq > 0) {
                    String v = line.substring(eq + 1).trim();
                    if (low.startsWith("#extvlcopt:http-referrer=")) referer = v;
                    else if (low.startsWith("#extvlcopt:http-user-agent=")) ua = v;
                }
                continue;
            }
            if (line.startsWith("#")) continue;
            if (name == null) continue;
            String key = group + "\u0000" + name;
            Channel c = byKey.get(key);
            if (c == null) {
                c = new Channel();
                c.name = name;
                c.group = group.length() == 0 ? "未分组" : group;
                c.url = line;
                c.logo = logo;
                c.referer = referer;
                c.ua = ua;
                c.lines.add(line);
                c.lineRefs.add(referer);
                c.lineUas.add(ua);
                byKey.put(key, c);
                out.add(c);
            } else if (!c.lines.contains(line)) {
                c.lines.add(line);
                c.lineRefs.add(referer);
                c.lineUas.add(ua);
            }
            name = null;
            group = "";
            logo = "";
            referer = "";
            ua = "";
        }
        return out;
    }

    private static String attr(String line, String key) {
        String k = key + "=\"";
        int i = line.indexOf(k);
        if (i < 0) return "";
        int start = i + k.length();
        int end = line.indexOf('"', start);
        return end > start ? line.substring(start, end) : "";
    }

    /** 服务器上的 LiveChannel 频道（POST /v/api/v1/item/list tags.type=LiveChannel）。 */
    public static List<Channel> loadServer() throws Exception {
        JSONArray arr = Api.liveChannels();
        List<Channel> out = new ArrayList<Channel>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Channel c = new Channel();
            String t = o.optString("title").trim();
            if (t.length() == 0) t = o.optString("name").trim();
            c.name = t.length() > 0 ? t : "未命名";
            String grp = o.optString("ancestor_name").trim();
            c.group = grp.length() > 0 ? grp : "服务器直播";
            c.srcGroup = c.group;
            c.logo = o.optString("poster").trim();
            c.serverGuid = o.optString("guid");
            c.libGuid = o.optString("ancestor_guid");
            if (c.serverGuid.length() == 0) continue;
            out.add(c);
        }
        // 服务器 LiveChannel 不带「源自带分组」（M3U 的 group-title），这里按 IPTV 库的 iptv.source_url
        // 再取一份 M3U，用 频道名→group-title 把分组补上（拿不到就保留库名）。
        try {
            JSONArray mdbs = Api.mdbList();
            for (int i = 0; i < mdbs.length(); i++) {
                JSONObject m = mdbs.optJSONObject(i);
                if (m == null || !"IPTV".equals(m.optString("category"))) continue;
                String lg = m.optString("guid");
                JSONObject ip = m.optJSONObject("iptv");
                String u = ip == null ? "" : ip.optString("source_url").trim();
                if (lg.length() == 0 || !(u.startsWith("http://") || u.startsWith("https://"))) continue;
                List<Channel> parsed;
                try {
                    parsed = load(u);
                } catch (Throwable t) {
                    continue;
                }
                Map<String, String> nameToGroup = new java.util.HashMap<String, String>();
                for (int k = 0; k < parsed.size(); k++) {
                    Channel p = parsed.get(k);
                    if (p.group != null && p.group.length() > 0 && !"未分组".equals(p.group)) {
                        nameToGroup.put(p.name, p.group);
                    }
                }
                for (int k = 0; k < out.size(); k++) {
                    Channel c = out.get(k);
                    if (lg.equals(c.libGuid)) {
                        String g = nameToGroup.get(c.name);
                        if (g != null && g.length() > 0) c.group = g;
                    }
                }
            }
        } catch (Throwable t) {
            android.util.Log.w("fntv", "live group enrich fail " + t);
        }
        return out;
    }

    /** 把直播源解析成按分组保序的 Map。 */
    public static Map<String, List<Channel>> group(List<Channel> channels) {
        Map<String, List<Channel>> map = new LinkedHashMap<String, List<Channel>>();
        for (int i = 0; i < channels.size(); i++) {
            Channel c = channels.get(i);
            // 前端频道页按「源名」分组（migu / IPTV，恢复原样）；没有源名的（直读 M3U）用自带分组
            String g = c.srcGroup.length() > 0 ? c.srcGroup
                    : (c.group == null || c.group.length() == 0 ? "未分组" : c.group);
            List<Channel> list = map.get(g);
            if (list == null) {
                list = new ArrayList<Channel>();
                map.put(g, list);
            }
            list.add(c);
        }
        return map;
    }
}
