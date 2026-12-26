package com.fntv.lite;

import java.util.ArrayList;
import java.util.List;

/**
 * 外挂字幕解析：SRT / ASS(SSA) / WebVTT → 时间轴文本 cue。
 * 只用于显示（不做样式渲染），所以统一成「起止毫秒 + 纯文本」。
 */
public final class Subtitle {
    private Subtitle() {
    }

    public static final class Cue {
        public long start;
        public long end;
        public String text;

        Cue(long s, long e, String t) {
            start = s;
            end = e;
            text = t;
        }
    }

    /** 自动判定格式并解析。data 是字幕文件原始字节。 */
    public static List<Cue> parse(byte[] data) {
        List<Cue> out = new ArrayList<Cue>();
        if (data == null || data.length == 0) return out;
        String s = decode(data);
        if (s == null) return out;
        String low = s.length() > 4096 ? s.substring(0, 4096).toLowerCase(java.util.Locale.ROOT) : s.toLowerCase(java.util.Locale.ROOT);
        if (low.contains("[script info]") || low.contains("[v4+ styles]") || low.contains("dialogue:")) {
            parseAss(s, out);
        } else {
            parseTimed(s, out); // SRT 和 VTT 都用 "-->" 行，通用
        }
        // 统一按开始时间排序：播放器 updateSubtitle 用二分查找
        java.util.Collections.sort(out, new java.util.Comparator<Cue>() {
            @Override
            public int compare(Cue a, Cue b) {
                return a.start < b.start ? -1 : (a.start > b.start ? 1 : 0);
            }
        });
        return out;
    }

    private static String decode(byte[] d) {
        try {
            if (d.length >= 3 && (d[0] & 0xFF) == 0xEF && (d[1] & 0xFF) == 0xBB && (d[2] & 0xFF) == 0xBF) {
                return new String(d, 3, d.length - 3, "UTF-8");
            }
            if (d.length >= 2 && (d[0] & 0xFF) == 0xFE && (d[1] & 0xFF) == 0xFF) {
                return new String(d, 2, d.length - 2, "UTF-16BE");
            }
            if (d.length >= 2 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xFE) {
                return new String(d, 2, d.length - 2, "UTF-16LE");
            }
            String s = new String(d, "UTF-8");
            int bad = 0;
            for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '\uFFFD') bad++;
            if (bad > Math.max(3, s.length() / 50)) {
                try {
                    return new String(d, "GBK");
                } catch (Throwable ignored) {
                }
            }
            return s;
        } catch (Throwable t) {
            return new String(d);
        }
    }

    private static String[] lines(String s) {
        return s.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
    }

    /** SRT / WebVTT 通用：找 "-->" 行，收集后续非空文本行。 */
    private static void parseTimed(String s, List<Cue> out) {
        String[] ls = lines(s);
        int i = 0;
        while (i < ls.length) {
            String line = ls[i].trim();
            int arrow = line.indexOf("-->");
            if (arrow > 0) {
                long start = toMs(line.substring(0, arrow));
                String rest = line.substring(arrow + 3).trim();
                int sp = rest.indexOf(' ');
                String endPart = sp > 0 ? rest.substring(0, sp) : rest;
                long end = toMs(endPart);
                StringBuilder text = new StringBuilder();
                i++;
                while (i < ls.length && ls[i].trim().length() > 0) {
                    if (text.length() > 0) text.append('\n');
                    text.append(cleanText(ls[i]));
                    i++;
                }
                if (end > start && text.length() > 0) {
                    out.add(new Cue(start, end, text.toString()));
                }
            } else {
                i++;
            }
        }
    }

    /** ASS/SSA：解析 [Events] 段里的 Format/Dialogue。 */
    private static void parseAss(String s, List<Cue> out) {
        String[] ls = lines(s);
        int startIdx = -1;
        int endIdx = -1;
        int textIdx = -1;
        int fieldCount = 10;
        boolean inEvents = false;
        for (int i = 0; i < ls.length; i++) {
            String t = ls[i].trim();
            if (t.startsWith("[") && t.endsWith("]")) {
                inEvents = t.equalsIgnoreCase("[Events]");
                continue;
            }
            if (!inEvents) continue;
            if (t.regionMatches(true, 0, "Format:", 0, 7)) {
                String[] f = t.substring(7).split(",");
                fieldCount = f.length;
                for (int k = 0; k < f.length; k++) {
                    String n = f[k].trim().toLowerCase(java.util.Locale.ROOT);
                    if (n.equals("start")) startIdx = k;
                    else if (n.equals("end")) endIdx = k;
                    else if (n.equals("text")) textIdx = k;
                }
            } else if (t.regionMatches(true, 0, "Dialogue:", 0, 9)) {
                if (startIdx < 0 || endIdx < 0 || textIdx < 0) {
                    // 没有 Format 行时按标准 10 字段
                    startIdx = 1;
                    endIdx = 2;
                    textIdx = 9;
                    fieldCount = 10;
                }
                String body = t.substring(9).trim();
                String[] parts = body.split(",", fieldCount);
                if (parts.length <= Math.max(textIdx, endIdx)) continue;
                long st = toMs(parts[startIdx]);
                long en = toMs(parts[endIdx]);
                String tx = cleanText(parts[textIdx]);
                if (en > st && tx.length() > 0) out.add(new Cue(st, en, tx));
            }
        }
    }

    /** 去 HTML 标签（<i>/<b>/<font> 等）与 ASS 花括号覆盖标签，\N 转换行。 */
    private static final java.util.regex.Pattern ASS_TAG = java.util.regex.Pattern.compile("\\{[^}]*\\}");
    private static final java.util.regex.Pattern HTML_TAG = java.util.regex.Pattern.compile("<[^>]+>");

    private static String cleanText(String s) {
        if (s == null) return "";
        s = ASS_TAG.matcher(s).replaceAll("");
        s = s.replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ");
        s = HTML_TAG.matcher(s).replaceAll("");
        return s.trim();
    }

    /**
     * 解析 "HH:MM:SS,mmm" / "H:MM:SS.cc"（ASS 厘秒）/ "MM:SS.mmm" 等成毫秒。
     * 解析不了返回 0。
     */
    static long toMs(String t) {
        if (t == null) return 0;
        t = t.trim();
        try {
            // 找出时间字段（去掉 VTT 的 position/align 等设置）
            int sp = t.indexOf(' ');
            if (sp > 0) t = t.substring(0, sp);
            String[] p = t.split(":");
            long h = 0, m = 0;
            String secPart;
            if (p.length >= 3) {
                h = Long.parseLong(p[0].trim());
                m = Long.parseLong(p[1].trim());
                secPart = p[2].trim();
            } else if (p.length == 2) {
                m = Long.parseLong(p[0].trim());
                secPart = p[1].trim();
            } else {
                secPart = p[0].trim();
            }
            // 分离秒与毫秒/厘秒（. 或 ,）
            long sec = 0, ms = 0;
            int dot = Math.max(secPart.lastIndexOf('.'), secPart.lastIndexOf(','));
            if (dot > 0) {
                sec = Long.parseLong(secPart.substring(0, dot).trim());
                String frac = secPart.substring(dot + 1).trim();
                if (frac.length() == 1) ms = Long.parseLong(frac) * 100;
                else if (frac.length() == 2) ms = Long.parseLong(frac) * 10;
                else if (frac.length() >= 3) ms = Long.parseLong(frac.substring(0, 3));
            } else {
                sec = Long.parseLong(secPart.trim());
            }
            return ((h * 60 + m) * 60 + sec) * 1000 + ms;
        } catch (Throwable e) {
            return 0;
        }
    }
}
