package com.fntv.lite;

/**
 * 播放队列：详情页把「当前这一季」的集列表放进来，播放器播完一集就接着播下一集。
 *
 * 为什么用静态字段而不是 Intent extra：哆啦A梦 2446 集，光 guid 就有 100KB+，
 * 走 Intent 会撞 Binder 的 1MB 事务上限（真撞了就是 TransactionTooLargeException 闪退）。
 * 详情页和播放器在同一个进程里，静态字段零成本。
 */
final class PlayQueue {
    private static String[] guids = new String[0];
    private static String[] titles = new String[0];
    private static int idx = -1;
    private static String seasonGuid = "";
    private static String[] seasonGuids = new String[0];  // 整部剧的季列表，支持连续跨季
    private static int seasonIdx = -1;

    static synchronized void set(String[] g, String[] t, String sg) {
        guids = g == null ? new String[0] : g;
        titles = t == null ? new String[0] : t;
        seasonGuid = sg == null ? "" : sg;
        idx = -1;
    }

    /** 队列里定位到某一集；找不到返回 -1（电影、单集、季切换后 guid 不在本季）。 */
    static synchronized int indexOf(String g) {
        if (g == null || g.length() == 0) return -1;
        for (int i = 0; i < guids.length; i++) {
            if (g.equals(guids[i])) return i;
        }
        return -1;
    }

    static synchronized void seek(String g) {
        idx = indexOf(g);
    }

    static synchronized int size() {
        return guids.length;
    }

    static synchronized int index() {
        return idx;
    }

    static synchronized boolean hasNext() {
        return idx >= 0 && idx + 1 < guids.length && guids[idx + 1] != null && guids[idx + 1].length() > 0;
    }

    /** 前进/后退一集，返回该集 guid；越界返回 null。 */
    static synchronized String step(int d) {
        int n = idx + d;
        if (n < 0 || n >= guids.length) return null;
        if (guids[n] == null || guids[n].length() == 0) return null;
        idx = n;
        return guids[n];
    }

    static synchronized String titleAt(int i) {
        if (i < 0 || i >= titles.length || titles[i] == null) return "";
        return titles[i];
    }

    static synchronized String curTitle() {
        return titleAt(idx);
    }

    static synchronized void setSeasons(String[] g, int i) {
        seasonGuids = g == null ? new String[0] : g;
        seasonIdx = i;
    }

    /** 取下一季的 guid，并把指针移过去；没有下一季返回空串。 */
    static synchronized String nextSeason() {
        if (seasonGuids == null || seasonIdx + 1 >= seasonGuids.length) return "";
        seasonIdx++;
        return seasonGuids[seasonIdx];
    }

    static synchronized void clear() {
        guids = new String[0];
        titles = new String[0];
        idx = -1;
        seasonGuid = "";
        seasonGuids = new String[0];
        seasonIdx = -1;
    }
}
