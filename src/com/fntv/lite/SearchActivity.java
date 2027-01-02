package com.fntv.lite;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 搜索页：屏幕键盘（遥控器可操作）+ 中文标题 + 拼音首字母；服务端 /search/list 与本地索引合并。
 * 老版卡死是因为它在本地把每个库全量扫 12×200 条；这里索引后台建一次并落盘。
 */
public class SearchActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView queryView, hintView;
    private LinearLayout resultBox;
    private StringBuilder query = new StringBuilder();
    private List<Item> index = new ArrayList<Item>();
    private int fixCount;
    private final java.util.List<Object[]> fixJobs = new ArrayList<Object[]>();
    private boolean fixing;
    private boolean building;
    private Runnable pending;
    // 从媒体库页面进来时限定只搜这个库
    private String libGuid, libName;
    // 结果网格：列数按屏宽自适应，保证一行不出屏
    private int gridCols, gridW, gridH, gridGap;

    static class Item {
        String guid, title, poster, init, seriesGuid, libGuid;
        String titleLow, initLow;   // 预转小写，localFilter 不用每次 toLowerCase
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Api.base = Prefs.server(this);
        Api.token = Prefs.token(this);
        ImageLoader.init(this);
        PosterStore.init(this);
        libGuid = getIntent().getStringExtra("lib");
        libName = getIntent().getStringExtra("libName");
        if (libGuid != null && libGuid.length() == 0) libGuid = null;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(Ui.dp(this, 32), Ui.dp(this, 20), Ui.dp(this, 32), Ui.dp(this, 16));
        int gridAvail = getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 32) * 2;
        gridGap = Ui.dp(this, 12);
        gridCols = Math.max(1, (gridAvail + gridGap) / (Ui.dp(this, 132) + gridGap));
        gridW = (gridAvail - gridGap * (gridCols - 1)) / gridCols;
        gridH = Math.round(gridW * 198f / 132f);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView headTitle = Ui.text(this,
                libName != null && libName.length() > 0 ? (libName + " 内搜索") : "搜索",
                24f, Ui.TEXT, true);
        headTitle.setPadding(0, 0, Ui.dp(this, 18), 0);
        head.addView(headTitle);

        queryView = Ui.text(this, "", 22f, Ui.TEXT, false);
        queryView.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), Ui.dp(this, 8));
        queryView.setBackground(Ui.round(Ui.CARD, Ui.dp(this, 8), Ui.dp(this, 1), Ui.LINE));
        head.addView(queryView, new LinearLayout.LayoutParams(0, -2, 1f));

        hintView = Ui.text(this,
                libGuid == null ? "输入拼音首字母或片名" : "只在本库内搜索",
                14f, Ui.TEXT3, false);
        hintView.setPadding(Ui.dp(this, 16), 0, 0, 0);
        head.addView(hintView);
        root.addView(head);

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, Ui.dp(this, 14), 0, 0);

        page.addView(buildKeyboard());

        resultBox = new LinearLayout(this);
        resultBox.setOrientation(LinearLayout.VERTICAL);
        resultBox.setPadding(0, Ui.dp(this, 14), 0, 0);
        page.addView(resultBox);

        sv.addView(page);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);

        buildIndexOnce();
        updateHint();
        String preset = getIntent().getStringExtra("q");
        if (preset != null && preset.length() > 0) {
            query.append(preset);
            onQueryChanged();
        }
    }

    private View buildKeyboard() {
        LinearLayout keys = new LinearLayout(this);
        keys.setOrientation(LinearLayout.VERTICAL);
        String rows = "abcdefghijklmnopqrstuvwxyz";
        int perRow = 9;
        for (int i = 0; i < rows.length(); i += perRow) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setPadding(0, 0, 0, Ui.dp(this, 8));
            for (int k = i; k < Math.min(rows.length(), i + perRow); k++) {
                final String ch = String.valueOf(rows.charAt(k));
                line.addView(key(ch, 18f, new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        append(ch);
                    }
                }), keyLp());
            }
            keys.addView(line);
        }
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.addView(key("删除", 16f, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (query.length() > 0) query.deleteCharAt(query.length() - 1);
                onQueryChanged();
            }
        }), keyLp());
        line.addView(key("清空", 16f, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                query.setLength(0);
                onQueryChanged();
            }
        }), keyLp());
        line.addView(key("服务器搜索", 15f, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                serverSearch(query.toString());
            }
        }), wideKeyLp());
        keys.addView(line);
        return keys;
    }

    private LinearLayout.LayoutParams keyLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 84), Ui.dp(this, 44));
        lp.rightMargin = Ui.dp(this, 8);
        return lp;
    }

    private LinearLayout.LayoutParams wideKeyLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 132), Ui.dp(this, 44));
        lp.rightMargin = Ui.dp(this, 8);
        return lp;
    }

    private View key(String label, float size, final View.OnClickListener click) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(Ui.round(Ui.CARD, Ui.dp(this, 6), Ui.dp(this, 1), Ui.LINE));
        f.setFocusable(true);
        f.setClickable(true);
        TextView t = Ui.text(this, label, size, Ui.TEXT2, false);
        f.addView(t, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        f.setOnClickListener(click);
        f.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                v.setBackground(Ui.round(has ? 0xFFFFFFFF : Ui.CARD, Ui.dp(SearchActivity.this, 6),
                        has ? 0 : Ui.dp(SearchActivity.this, 1), has ? 0xFFFFFFFF : Ui.LINE));
                if (v instanceof FrameLayout) {
                    FrameLayout f = (FrameLayout) v;
                    for (int i = 0; i < f.getChildCount(); i++) {
                        View c = f.getChildAt(i);
                        if (c instanceof TextView) ((TextView) c).setTextColor(has ? 0xFF101114 : Ui.TEXT2);
                    }
                }
            }
        });
        return f;
    }

    private void append(String s) {
        if (query.length() >= 20) return;
        query.append(s);
        onQueryChanged();
    }

    private void onQueryChanged() {
        String q = query.toString().trim();
        queryView.setText(q);
        if (q.length() == 0) {
            resultBox.removeAllViews();
            updateHint();
            return;
        }
        localFilter(q);
        if (pending != null) ui.removeCallbacks(pending);
        pending = new Runnable() {
            @Override
            public void run() {
                serverSearch(query.toString().trim());
            }
        };
        ui.postDelayed(pending, 400);
    }

    private void updateHint() {
        if (building) hintView.setText("正在建立索引…");
        else hintView.setText("索引 " + index.size() + " 条 · 可输拼音首字母");
    }

    // ---------- 索引 ----------

    private File indexFile() {
        return new File(getCacheDir(), "search5.json");
    }

    private void buildIndexOnce() {
        List<Item> cached = readIndex();
        if (cached != null && cached.size() > 0) {
            index = cached;
            updateHint();
        }
        if (cached != null && cached.size() > 0 && System.currentTimeMillis() - indexFile().lastModified() < 6 * 3600 * 1000L) {
            return;
        }
        if (building) return;
        building = true;
        updateHint();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Item> out = new ArrayList<Item>();
                Map<String, Item> seen = new LinkedHashMap<String, Item>();
                try {
                    JSONObject libs = Api.libraries();
                    JSONArray data = libs == null ? null : libs.optJSONArray("data");
                    for (int i = 0; data != null && i < data.length(); i++) {
                        JSONObject lib = data.optJSONObject(i);
                        if (lib == null) continue;
                        String g = lib.optString("guid");
                        if (g.length() == 0) continue;
                        // 一次拉 300 条会把老电视的堆打爆（电视剧库现在有 1498 条，
                        // 10 个库 × 300 条的 JSON + String 临时对象直接 OutOfMemoryError）。
                        // 改成每库最多 6 页（服务端 page_size 实际每页 200 条），每 3 页回收一次。
                        for (int pg = 1; pg <= 6; pg++) {
                            List<Catalog.Row> rows = Catalog.loadPage(g, pg, 50, Catalog.newIndex());
                            if (rows.size() == 0) break;
                            for (int k = 0; k < rows.size(); k++) {
                                Catalog.Row r = rows.get(k);
                                if (r.title == null || r.title.length() == 0) continue;
                                String key = r.title.trim();
                                if (seen.containsKey(key)) continue;
                                Item it = new Item();
                                it.guid = r.guid;
                                it.title = key;
                                it.poster = r.poster;
                                it.seriesGuid = r.seriesGuid;
                                it.libGuid = g;
                                it.init = safeInitials(key);
                                it.titleLow = key.toLowerCase(java.util.Locale.ROOT);
                                it.initLow = it.init == null ? "" : it.init.toLowerCase(java.util.Locale.ROOT);
                                seen.put(key, it);
                                out.add(it);
                            }
                            rows.clear();
                            if (pg % 3 == 0) System.gc();
                        }
                    }
                } catch (Throwable t) {
                    android.util.Log.i("fntv", "index err " + t);
                }
                try {
                    writeIndex(out);
                } catch (Throwable ignored2) {
                    System.gc();
                }
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        building = false;
                        if (out.size() > 0) index = out;
                        updateHint();
                        if (query.length() > 0) localFilter(query.toString().trim());
                    }
                });
            }
        }).start();
    }

    private static String safeInitials(String s) {
        try {
            return Pinyin.initials(s);
        } catch (Throwable t) {
            return "";
        }
    }

    private void writeIndex(List<Item> list) {
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < list.size(); i++) {
                Item it = list.get(i);
                JSONObject o = new JSONObject();
                o.put("g", it.guid);
                o.put("t", it.title);
                o.put("p", it.poster == null ? "" : it.poster);
                o.put("i", it.init);
                o.put("s", it.seriesGuid == null ? "" : it.seriesGuid);
                o.put("l", it.libGuid == null ? "" : it.libGuid);
                arr.put(o);
            }
            FileOutputStream fos = new FileOutputStream(indexFile());
            try {
                fos.write(arr.toString().getBytes("UTF-8"));
            } finally {
                try { fos.close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {
        }
    }

    private List<Item> readIndex() {
        try {
            File f = indexFile();
            if (!f.exists()) return null;
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            JSONArray arr = new JSONArray(sb.toString());
            List<Item> out = new ArrayList<Item>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Item it = new Item();
                it.guid = o.optString("g");
                it.title = o.optString("t");
                it.poster = o.optString("p");
                it.init = o.optString("i");
                it.seriesGuid = o.optString("s");
                it.libGuid = o.optString("l");   // 以前漏读 → 库内搜索（libGuid!=null）永远 0 条
                it.titleLow = it.title.toLowerCase(java.util.Locale.ROOT);
                it.initLow = it.init == null ? "" : it.init.toLowerCase(java.util.Locale.ROOT);
                out.add(it);
            }
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------- 搜索 ----------

    private void localFilter(String q) {
        String lower = q.toLowerCase(java.util.Locale.ROOT);
        List<Item> hits = new ArrayList<Item>();
        List<Integer> ranks = new ArrayList<Integer>();
        for (int i = 0; i < index.size(); i++) {
            Item it = index.get(i);
            if (libGuid != null && !libGuid.equals(it.libGuid)) continue;
            String t = it.titleLow;
            String ini = it.initLow == null ? "" : it.initLow;
            int r = -1;
            if (ini.startsWith(lower)) r = 4;         // 首字母前缀最优先
            else if (t.startsWith(lower)) r = 3;
            else if (ini.contains(lower)) r = 2;      // 首字母模糊（中间任意位置）
            else if (t.contains(lower)) r = 1;
            if (r < 0) continue;
            int pos = hits.size();
            while (pos > 0 && ranks.get(pos - 1) < r) pos--;
            hits.add(pos, it);
            ranks.add(pos, r);
            if (hits.size() > 40) { hits.remove(40); ranks.remove(40); }
        }
        String tip = hits.size() > 0 ? null
                : (libGuid != null ? "本库里没有匹配的片名" : "本地索引里没有，试试点“服务器搜索”");
        show(hits, tip);
    }

    /** 纯 ASCII 输入（首字母/全拼）时，从本地索引里取匹配的中文标题，作为服务器搜索候选。 */
    private ArrayList<String> localPinyinCandidates(String q) {
        ArrayList<String> out = new ArrayList<String>();
        String lower = q.toLowerCase(java.util.Locale.ROOT);
        for (int i = 0; i < index.size() && out.size() < 4; i++) {
            Item it = index.get(i);
            if (it.initLow == null || it.title == null || it.title.length() == 0) continue;
            if (it.initLow.startsWith(lower) && !out.contains(it.title)) out.add(it.title);
        }
        return out;
    }

    private int searchGen;

    private void serverSearch(final String q) {
        if (q == null || q.length() == 0) return;
        final int gen = ++searchGen;   // 连续输入（q→qy→qyn）时旧请求后返回会盖掉新结果
        hintView.setText("服务器搜索中…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Item> hits = new ArrayList<Item>();
                final java.util.HashSet<String> seen = new java.util.HashSet<String>();
                String matched = "";
                try {
                    ArrayList<String> cands = new ArrayList<String>();
                    boolean ascii = true;
                    for (int i = 0; i < q.length(); i++) if (q.charAt(i) > 127) { ascii = false; break; }
                    if (ascii) cands.addAll(localPinyinCandidates(q));
                    if (!ascii || cands.isEmpty()) {
                        ArrayList<String> sug = Api.pinyinSuggest(q);
                        for (int i = 0; i < sug.size(); i++) {
                            if (!cands.contains(sug.get(i))) cands.add(sug.get(i));
                        }
                    }
                    for (int ci = 0; ci < cands.size() && hits.size() < 40; ci++) {
                        String cq = cands.get(ci);
                        try {
                            JSONArray arr = Api.search(cq);
                            int before = hits.size();
                            for (int i = 0; arr != null && i < arr.length() && hits.size() < 40; i++) {
                                JSONObject o = arr.optJSONObject(i);
                                if (o == null) continue;
                                String ty = o.optString("type");
                                if ("Person".equals(ty)) continue;
                                // 分集结果是 16:9 剧照，塞进竖卡就是一张人脸；同剧的 TV 条目会单独返回
                                if ("Episode".equals(ty)) continue;
                                Item it = new Item();
                                it.guid = o.optString("guid");
                                it.title = o.optString("title").trim();
                                it.poster = o.optString("poster");
                                it.seriesGuid = o.optString("ancestor_guid");
                                if (it.title.length() == 0) continue;
                                if (!seen.add(it.guid)) continue;
                                hits.add(it);
                            }
                            if (hits.size() > before) matched = cq;
                        } catch (Throwable ignored) {
                        }
                    }
                } catch (Throwable ignored) {
                }
                final String mq = matched;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != searchGen) return;
                        String suffix = (mq.length() == 0 || mq.equals(q)) ? "" : "（按「" + mq + "」）";
                        hintView.setText(hits.size() == 0 ? "服务器也没有结果" : "服务器命中 " + hits.size() + " 条" + suffix);
                        if (hits.size() > 0) show(hits, null);
                    }
                });
            }
        }).start();
    }

    private String lastShowFp;

    private void show(List<Item> hits, String emptyTip) {
        StringBuilder fpb = new StringBuilder();
        for (int i = 0; i < hits.size(); i++) fpb.append(hits.get(i).guid).append('|');
        String fp = fpb.toString();
        if (fp.equals(lastShowFp)) return;   // 结果没变不重建卡片
        lastShowFp = fp;
        resultBox.removeAllViews();
        if (hits.size() == 0) {
            TextView t = Ui.text(this, emptyTip == null ? "没有结果" : emptyTip, 16f, Ui.TEXT3, false);
            t.setPadding(0, Ui.dp(this, 20), 0, 0);
            resultBox.addView(t);
            return;
        }
        LinearLayout line = null;
        int perRow = gridCols;
        for (int i = 0; i < hits.size(); i++) {
            if (i % perRow == 0) {
                line = new LinearLayout(this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setPadding(0, 0, 0, Ui.dp(this, 12));
                resultBox.addView(line);
            }
            View c = card(hits.get(i));
            if (i % perRow == perRow - 1 || i == hits.size() - 1) {
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) c.getLayoutParams();
                lp.rightMargin = 0;
            }
            line.addView(c);
        }
    }

    private void kickFix() {
        if (fixing || fixJobs.size() == 0) return;
        fixing = true;
        final java.util.List<Object[]> jobs = new ArrayList<Object[]>(fixJobs);
        fixJobs.clear();
        new Thread(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < jobs.size(); i++) {
                    try {
                        Thread.sleep(80);
                    } catch (InterruptedException ignored) {
                    }
                    final ImageView iv = (ImageView) jobs.get(i)[0];
                    final String title = (String) jobs.get(i)[1];
                    String p = PosterStore.resolve("", "", title);
                    if (p == null || p.length() == 0) continue;
                    final String url = Api.imgUrl(p, 300);
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            ImageLoader.load(url, iv, 300);
                        }
                    });
                }
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        fixing = false;
                        kickFix();
                    }
                });
            }
        }).start();
    }

    private View card(final Item it) {
        FrameLayout card = new FrameLayout(this);
        card.setFocusable(true);
        card.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(gridW, gridH + Ui.dp(this, 30));
        lp.rightMargin = gridGap;
        card.setLayoutParams(lp);

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        card.addView(inner, new FrameLayout.LayoutParams(-1, -1));

        FrameLayout frame = new FrameLayout(this);
        frame.setBackground(Ui.round(Ui.PLACE, Ui.dp(this, 6)));
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        if (it.poster == null || it.poster.length() == 0) {
            String init = it.title == null ? "" : it.title.trim();
            if (init.length() > 0) {
                TextView ph = Ui.text(this, init.substring(0, 1), 30f, 0x66FFFFFF, true);
                ph.setGravity(android.view.Gravity.CENTER);
                frame.addView(ph, new FrameLayout.LayoutParams(-1, -1));
            }
        }
        inner.addView(frame, new LinearLayout.LayoutParams(gridW, gridH));
        TextView t = Ui.text(this, it.title, 13f, Ui.TEXT2, false);
        t.setPadding(0, Ui.dp(this, 6), 0, 0);
        inner.addView(t);

        if (it.poster != null && it.poster.length() > 0) {
            ImageLoader.load(Api.imgUrl(it.poster, 300), iv, 300);
        }
        card.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                // 画在 foreground 上，海报子视图盖不住，整张卡（海报+片名）都能框住
                ((FrameLayout) v).setForeground(has
                        ? Ui.round(0x222F7BFF, Ui.dp(SearchActivity.this, 8), Ui.dp(SearchActivity.this, 2), 0xFF2F7BFF)
                        : null);
                if (has) {
                    v.post(new Runnable() {
                        @Override
                        public void run() {
                            v.requestRectangleOnScreen(
                                    new Rect(0, 0, v.getWidth(), v.getHeight()), true);
                        }
                    });
                }
            }
        });
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(SearchActivity.this, DetailActivity.class);
                i.putExtra("guid", it.guid);
                i.putExtra("title", it.title);
                startActivity(i);
            }
        });
        return card;
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_BACK) {
            finish();
            return true;
        }
        return super.onKeyDown(code, e);
    }
}
