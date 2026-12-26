package com.fntv.lite;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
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
import java.util.List;

/**
 * 首页：照官方飞牛TV 的结构做——左侧图标栏 + 顶部 hero（标题/评分/简介/播放）+ 下方分区行。
 * 一次构建、不重排；先渲染本地快照，再后台刷新。
 */
public class HomeActivity extends Activity {
    private static final String TAG = "fntv";
    static final float CARD_W = 136, CARD_H = 192;
    static final float WIDE_W = 248, WIDE_H = 140;
    static final float LIB_W = 244, LIB_H = 122;   // 媒体库卡：3 张海报拼贴 + 库名

    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout rowsBox;
    private ScrollView scroll;
    private TextView hint;
    private final List<Object[]> pending = new ArrayList<Object[]>();
    private long builtAt;
    private int renderGen;
    private String lastFingerprint;
    private List<Section> lazySections;
    private int lazyNext;
    private boolean lazyHooked;
    private long renderT0;
    private boolean refreshing;
    private java.util.concurrent.ExecutorService libPool;
    private java.util.List<java.util.concurrent.Future<JSONArray>> libFuts;
    private volatile boolean refreshCancelled;
    private volatile boolean pendingRefresh;   // onResume 撞上正在刷新时先记下，旧刷新结束自动补一次
    private boolean upgrading;
    private long backAt;

    // 光标位置：从详情页/播放器回来时恢复到原来那张卡（2026-12-03 用户反馈回首页光标跑到最上方）
    static volatile String lastFocusGuid = null;
    static volatile String lastFocusTitle = null;
    static volatile int lastFocusSection = -1;
    static volatile int lastFocusPos = -1;
    static volatile int lastScrollY = 0;
    private final java.util.Map<String, View> cardByGuid = new java.util.HashMap<String, View>();
    private final java.util.Map<String, View> cardByTitle = new java.util.HashMap<String, View>();
    private final java.util.List<java.util.List<View>> cardsBySection = new java.util.ArrayList<java.util.List<View>>();

    static class Item {
        String guid, title, poster, sub, sub2, seriesGuid, libGuid;
        String seasonGuid, tvGuid;   // 剧集取竖版海报用（Season / Series guid），不用剧照
        int wSec, dSec;
        int sec = -1, pos = -1;      // 所在行 / 行内位置，重塑后用来找回焦点
        float ratio = 0.6667f;
    }

    static class Section {
        String title;
        String libGuid;
        boolean wide;
        List<Item> items = new ArrayList<Item>();
        List<String> posters = new ArrayList<String>();   // 服务器给的库封面（原版媒体库卡就用这个）
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ImageLoader.init(this);
        PosterStore.init(this);
        Api.base = Prefs.server(this);
        Api.token = Prefs.token(this);
        if (Api.token == null || Api.token.length() == 0) {
            toLogin();
            return;
        }
        buildShell();
        load();
    }

    private void toLogin() {
        startActivity(new Intent(this, LoginActivity.class));
        finish();
    }

    // ---------------- 骨架 ----------------

    private void buildShell() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(body, new FrameLayout.LayoutParams(-1, -1));


        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(this, 30), Ui.dp(this, 10), Ui.dp(this, 26), 0);
        body.addView(content, new LinearLayout.LayoutParams(0, -1, 1f));

        rowsBox = new LinearLayout(this);
        rowsBox.setOrientation(LinearLayout.VERTICAL);
        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.addView(rowsBox);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, 0, 1f);
        // 顶栏占 8dp(topMargin)+48dp(高)=56dp，内容从 10dp 内边距 + 56dp 起 → 66dp 起，海报不再被顶栏背景框压住
        slp.topMargin = Ui.dp(this, 56);
        content.addView(scroll, slp);

        // 图标改到右上角横排，左侧不再占一条，内容整体左移
        // 大卡 view 宽 248dp，但蓝框描边画在里面，可见边缘是 244dp（实测 72..559px）；顶栏取 244dp 才跟它并齐
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(Ui.dp(this, WIDE_W - 4), -2,
                Gravity.TOP | Gravity.LEFT);
        tp.topMargin = Ui.dp(this, 8);
        tp.leftMargin = Ui.dp(this, 36);   // 海报左边缘在 36dp（content 30dp + 卡片 6dp 边距），背景框左边缘与之并齐
        root.addView(buildTopBar(), tp);

        // 底部悬浮提示条（再按一次退出、已加入收藏之类都走它）
        hint = Ui.text(this, "", 15f, 0xFFFFFFFF, false);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(Ui.dp(this, 22), Ui.dp(this, 10), Ui.dp(this, 22), Ui.dp(this, 10));
        hint.setBackground(Ui.round(0xE6111318, Ui.dp(this, 8), Ui.dp(this, 1), 0x33FFFFFF));
        hint.setVisibility(View.GONE);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hlp.bottomMargin = Ui.dp(this, 34);
        root.addView(hint, hlp);

        setContentView(root);
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);   // 加宽到媒体库宽度后，四个按钮在框内居中排开
        bar.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4));
        // 背景框要比底色亮一档、加一圈细描边，才能看出是个「框」（原来 0xCC0F1013 跟 Ui.BG 几乎同色）
        // 只留描边框，里面透明（1.114）
        bar.setBackground(Ui.round(0x00000000, Ui.dp(this, 7), Ui.dp(this, 1), 0x26FFFFFF));   // R 角与媒体库大卡获焦蓝框一致（7dp）
        // 用户定的顺序：从左到右 小人(账号)、爱心(收藏)、电视(直播)、放大镜(搜索)
        int[] types = {Icons.USER, Icons.HEART, Icons.TV, Icons.SEARCH};
        String[] names = {"账号", "收藏", "电视直播", "搜索"};
        for (int i = 0; i < types.length; i++) {
            bar.addView(railButton(types[i], names[i]));
        }
        return bar;
    }

    private View railButton(final int type, final String name) {
        final FrameLayout f = new FrameLayout(this);
        f.setFocusable(true);
        f.setClickable(true);
        final ImageView iv = new ImageView(this);
        iv.setImageDrawable(Icons.icon(this, type, Ui.dp(this, 30), Ui.TEXT2));
        f.addView(iv, new FrameLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30), Gravity.CENTER));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40));
        lp.leftMargin = Ui.dp(this, 5);
        lp.rightMargin = Ui.dp(this, 5);
        f.setLayoutParams(lp);
        f.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                v.setBackground(Ui.round(has ? 0xFFFFFFFF : 0x00000000, Ui.dp(HomeActivity.this, 20)));
                int ic = has ? 0xFF101114 : Ui.TEXT2;
                iv.setImageDrawable(Icons.icon(HomeActivity.this, type, Ui.dp(HomeActivity.this, 30), ic));
            }
        });
        f.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onRailClick(type);
            }
        });
        return f;
    }

    private void onRailClick(int type) {
        if (type == Icons.TV) {
            startActivity(new Intent(this, LiveActivity.class));
        } else if (type == Icons.SEARCH) {
            startActivity(new Intent(this, SearchActivity.class));
        } else if (type == Icons.USER) {
            // 官方 1.4.2：人像 → AccountManagerActivity「账号管理」页（服务器地址+账号+退出/切换/添加用户）
            startActivity(new Intent(this, AccountActivity.class));
        } else if (type == Icons.HEART) {
            // 收藏按钮只负责进收藏页；收藏/取消收藏在详情页和收藏页里操作
            Intent i = new Intent(this, LibActivity.class);
            i.putExtra("fav", true);
            i.putExtra("title", "我的收藏");
            startActivity(i);
        }
    }

    private void toast(String s) {
        hint.setText(s);
        hint.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideHint);
        ui.postDelayed(hideHint, 2600);
    }

    private final Runnable hideHint = new Runnable() {
        @Override
        public void run() {
            hint.setVisibility(View.GONE);
        }
    };

    // ---------------- 数据 ----------------

    /** 缓存格式版本：渲染逻辑一变就加一，旧缓存自动作废，避免「先用旧数据画一遍再刷新」。 */
    private static final String CACHE_VER = "V7";

    private void load() {
        List<Section> cached = readCache();
        if (cached != null && cached.size() > 0) {
            render(cached);
            builtAt = System.currentTimeMillis();
        }
        refresh();
    }

    /** 播放器退出后会写进度；回到首页时据此重新拉一次「继续观看」。 */
    public static volatile boolean dirtyContinue = false;

    @Override
    protected void onResume() {
        super.onResume();
        if (dirtyContinue) {
            dirtyContinue = false;
            refresh();   // 刷完会重建列表，render() 里按记录的焦点恢复
        } else {
            // 从详情页/播放器回来，焦点如果丢了（Activity 被回收重建、或列表被重建过），
            // 恢复到最后一次停留的那张卡，而不是回到最上方（2026-12-03 用户反馈）。
            View f = getCurrentFocus();
            if (f == null) {
                rowsBox.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        restoreFocus();
                    }
                }, 80);
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (scroll != null) lastScrollY = scroll.getScrollY();
        // 焦点停在顶部搜索/收藏图标上时不覆盖记录，保留最后一张剧集卡
        View f = getCurrentFocus();
        if (f != null) rememberCurrentFocus();
        // 进详情/播放器/回桌面后停掉首页预取：别再和详情页的请求抢 4.3 的 HTTP 连接
        // （首次进详情报错的诱因之一，见 ref/diag-detail-firstload.md）
        refreshCancelled = true;
        if (libFuts != null) {
            for (int i = 0; i < libFuts.size(); i++) {
                try { libFuts.get(i).cancel(true); } catch (Throwable ignored) { }
            }
        }
        if (libPool != null) libPool.shutdownNow();
    }

    private void refresh() {
        if (refreshing) {
            pendingRefresh = true;
            return;
        }
        refreshing = true;
        refreshCancelled = false;
        pendingRefresh = false;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Section> out = new ArrayList<Section>();
                try {
                    JSONObject libs = Api.libraries();
                    JSONArray data = libs == null ? null : libs.optJSONArray("data");
                    android.util.Log.i("fntv", "home libs n=" + (data == null ? -1 : data.length()));
                    List<Catalog.Row> cont = Catalog.loadContinue();
                    if (cont.size() > 0) {
                        Section s = new Section();
                        s.title = "继续观看";
                        s.wide = true;
                        for (int i = 0; i < cont.size() && i < 12; i++) {
                            s.items.add(from(cont.get(i)));
                        }
                        out.add(s);
                    }
                    // 服务器 mediadb/list 的顺序把本地库混在在线扩展库中间（如「2026春节晚会」），
                    // 首页统一排成「在线扩展库在前、本地库在后」，两组各自保持服务器原顺序。
                    // 在线扩展库的特征：refresh_disabled=true（8 个：🎬热门电影…🎤海量综艺）。
                    final java.util.List<JSONObject> libList = new ArrayList<JSONObject>();
                    final java.util.List<JSONObject> localList = new ArrayList<JSONObject>();
                    for (int i = 0; data != null && i < data.length(); i++) {
                        JSONObject lib = data.optJSONObject(i);
                        if (lib == null || "IPTV".equals(lib.optString("category"))) continue;
                        if (lib.optBoolean("refresh_disabled", false)) libList.add(lib);
                        else localList.add(lib);
                    }
                    libList.addAll(localList);
                    // 网络是大头：18 个库串行要 10~20 秒，改成 4 线程预取第一页，
                    // 解析仍按原顺序串行做（PosterStore 静态 Map 不是线程安全的）。
                    libPool = java.util.concurrent.Executors.newFixedThreadPool(4);
                    libFuts = new ArrayList<java.util.concurrent.Future<JSONArray>>();
                    for (int i = 0; i < libList.size(); i++) {
                        final String fg = libList.get(i).optString("guid");
                        libFuts.add(libPool.submit(new java.util.concurrent.Callable<JSONArray>() {
                            @Override
                            public JSONArray call() {
                                try {
                                    return Catalog.firstPage(fg);
                                } catch (Throwable t) {
                                    return null;
                                }
                            }
                        }));
                    }
                    // 只在堆紧张时清（无条件 clearMem 会清掉首页刚显示好的图片缓存）
                    if (ImageLoader.lowMem()) ImageLoader.clearMem();
                    for (int i = 0; i < libList.size(); i++) {
                        if (refreshCancelled) break;
                        JSONObject lib = libList.get(i);
                        String g = lib.optString("guid");
                        String name = lib.optString("title");
                        if (name.length() == 0) name = lib.optString("name");
                        if (g.length() == 0 || name.length() == 0) continue;
                        List<Catalog.Row> rows;
                        try {
                            JSONArray page = libFuts.get(i).get(30, java.util.concurrent.TimeUnit.SECONDS);
                            rows = page != null ? Catalog.parseFirstPage(g, page) : Catalog.loadGroups(g, 12);
                            if (rows.size() < 12 && page != null) {
                                // 剧集型库一页 200 条里同一部剧占几百条（动漫库 5508 条、第一页
                                // 179 条是「动物兄弟」），聚合后只剩 5 部；并发补取前 3 页凑 12 部。
                                rows = Catalog.loadGroupsFast(g, 12);
                            }
                        } catch (Throwable t) {
                            android.util.Log.i("fntv", "home lib " + name + " FAIL " + t);
                            continue;
                        }
                        android.util.Log.i("fntv", "home lib " + name + " rows=" + rows.size());
                        if (rows.size() == 0) continue;
                        Section s = new Section();
                        s.title = name;
                        s.libGuid = g;
                        s.wide = false;
                        JSONArray ps = lib.optJSONArray("posters");
                        for (int m = 0; ps != null && m < ps.length(); m++) {
                            String pu = ps.optString(m);
                            if (pu != null && pu.length() > 0) s.posters.add(pu);
                        }
                        for (int k = 0; k < rows.size() && k < 20; k++) s.items.add(from(rows.get(k)));
                        out.add(s);
                    }
                } catch (Throwable t) {
                    android.util.Log.i("fntv", "home refresh catch " + t);
                }
                if (libPool != null) libPool.shutdownNow();
                if (!refreshCancelled && out.size() > 0) writeCache(out);
                if (!refreshCancelled) PosterStore.saveIfDirty();
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        refreshing = false;
                        if (!refreshCancelled && out.size() > 0) {
                            // 数据没变就别重建（缓存先画了一遍，网络回来再全量重建 = 主线程卡 2.9s）
                            if (!fingerprint(out).equals(lastFingerprint)) render(out);
                            builtAt = System.currentTimeMillis();
                        } else if (!refreshCancelled && rowsBox.getChildCount() == 0) {
                            showEmpty();
                        }
                        if (pendingRefresh) {
                            pendingRefresh = false;
                            refresh();
                        }
                    }
                });
            }
        }).start();
    }

    private Item from(Catalog.Row r) {
        Item it = new Item();
        it.guid = r.guid;
        it.title = r.title;
        it.poster = r.poster;
        it.seriesGuid = r.seriesGuid;
        it.libGuid = r.libGuid;
        it.seasonGuid = r.seasonGuid;
        it.tvGuid = r.tvGuid;
        it.ratio = r.ratio;
        it.wSec = r.watchedSec;
        it.dSec = r.durationSec;
        it.sub = r.sub;
        it.sub2 = r.year != null && r.year.length() > 0 ? r.year : (r.kind != null ? r.kind : "");
        return it;
    }

    private void showEmpty() {
        TextView t = Ui.text(this, "没有拿到数据，检查服务器地址或重新登录", 14f, Ui.TEXT3, false);
        t.setPadding(0, Ui.dp(this, 30), 0, 0);
        rowsBox.addView(t);
    }

    // ---------------- 渲染 ----------------

    private static String fingerprint(List<Section> sections) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < sections.size(); i++) {
            Section s = sections.get(i);
            sb.append(s.title).append('|');
            for (int k = 0; k < s.items.size(); k++) sb.append(s.items.get(k).guid).append(',');
            sb.append('\n');
        }
        return sb.toString();
    }

    private void render(final List<Section> sections) {
        final int gen = ++renderGen;
        lastFingerprint = fingerprint(sections);
        long t0 = System.currentTimeMillis();
        renderT0 = t0;
        pending.clear();
        // 重建前把滚动位置和当前焦点记下来，重建完再按它恢复
        if (scroll != null) lastScrollY = scroll.getScrollY();
        rememberCurrentFocus();
        cardByGuid.clear();
        cardByTitle.clear();
        cardsBySection.clear();
        rowsBox.removeAllViews();
        View rail = libRailView(sections);
        if (rail != null) rowsBox.addView(rail);
        if (sections.size() == 0) showEmpty();
        upgradePending();
        // 18 个分区 × 20 张卡一次性建完，老电视主线程要十几秒（屏幕黑、遥控没反应）。
        // 先建前 2 个分区（马上有内容、焦点可用），其余的每帧再补 2 个分区。
        final int first = Math.min(2, sections.size());
        for (int i = 0; i < first; i++) {
            rowsBox.addView(sectionView(sections.get(i), i));
        }
        android.util.Log.i("fntv", "home render first2 ms=" + (System.currentTimeMillis() - t0));
        lazySections = sections;
        lazyNext = first;
        if (!lazyHooked && scroll != null) {
            lazyHooked = true;
            scroll.getViewTreeObserver().addOnScrollChangedListener(
                    new android.view.ViewTreeObserver.OnScrollChangedListener() {
                        @Override
                        public void onScrollChanged() {
                            homeMaybeMore();
                        }
                    });
        }
        rowsBox.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (gen != renderGen) return;
                restoreFocus();
            }
        }, 80);
        rowsBox.post(new Runnable() {
            @Override
            public void run() {
                if (gen == renderGen) homeMaybeMore();
            }
        });
    }

    /** 滚近底部才建下一批分区（2 个/批），启动时不再把 18 个分区全建完。 */
    private void homeMaybeMore() {
        if (lazySections == null || lazyNext >= lazySections.size()) return;
        if (rowsBox.getHeight() == 0) return;   // 还没布局，等下一帧
        int remain = rowsBox.getHeight() - (scroll.getScrollY() + scroll.getHeight());
        if (remain > Ui.dp(this, 600)) return;
        final int gen = renderGen;
        buildSections(2);
        rowsBox.post(new Runnable() {
            @Override
            public void run() {
                if (gen == renderGen) homeMaybeMore();
            }
        });
    }

    private void buildSections(int n) {
        if (lazySections == null) return;
        int end = Math.min(lazySections.size(), lazyNext + n);
        for (int i = lazyNext; i < end; i++) {
            rowsBox.addView(sectionView(lazySections.get(i), i));
        }
        lazyNext = end;
        if (lazyNext >= lazySections.size()) {
            android.util.Log.i("fntv", "home render all ms=" + (System.currentTimeMillis() - renderT0));
        }
    }

    /** 重建前记录当前焦点卡片的身份（guid/title/行内位置）。 */
    private void rememberCurrentFocus() {
        View f = getCurrentFocus();
        if (f == null) return;
        for (java.util.Map.Entry<String, View> e : cardByGuid.entrySet()) {
            if (e.getValue() == f) {
                lastFocusGuid = e.getKey();
                return;
            }
        }
        for (java.util.Map.Entry<String, View> e : cardByTitle.entrySet()) {
            if (e.getValue() == f) {
                lastFocusTitle = e.getKey();
                return;
            }
        }
    }

    /** 恢复焦点到进详情页之前那张卡；找不到才退回第一张。 */
    private void restoreFocus() {
        if (rowsBox == null) return;
        View target = null;
        if (lastFocusGuid != null) target = cardByGuid.get(lastFocusGuid);
        if (target == null && lastFocusGuid != null && lazySections != null) {
            // 焦点卡片在还没建的分区里：补建到那一节
            while (lazyNext < lazySections.size() && !cardByGuid.containsKey(lastFocusGuid)) buildSections(2);
            target = cardByGuid.get(lastFocusGuid);
        }
        if (target == null && lastFocusTitle != null) target = cardByTitle.get(lastFocusTitle);
        if (target == null && lastFocusSection >= 0 && lastFocusSection < cardsBySection.size()) {
            java.util.List<View> row = cardsBySection.get(lastFocusSection);
            if (lastFocusPos >= 0 && lastFocusPos < row.size()) target = row.get(lastFocusPos);
        }
        if (target == null) {
            focusFirst(rowsBox);
            return;
        }
        if (lastScrollY > 0 && scroll != null) scroll.scrollTo(0, lastScrollY);
        if (!target.requestFocus()) {
            // 布局可能还差一帧，再试一次就放弃，避免无限重试
            final View t = target;
            rowsBox.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (t.getParent() != null) t.requestFocus();
                }
            }, 80);
        }
    }

    private boolean focusFirst(View v) {
        if (v == null) return false;
        if (v.isFocusable() && v.getVisibility() == View.VISIBLE) {
            return v.requestFocus();
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (focusFirst(g.getChildAt(i))) return true;
            }
        }
        return false;
    }

    /** 首页最上面那排媒体库（仿原版：封面用库内 3 张海报拼贴，随库内容变化）。 */
    private View libRailView(List<Section> sections) {
        List<Section> libs = new ArrayList<Section>();
        for (int i = 0; i < sections.size(); i++) {
            Section s = sections.get(i);
            if (s.wide) continue;
            if (s.libGuid == null || s.libGuid.length() == 0) continue;
            if (s.items.size() == 0) continue;
            libs.add(s);
        }
        if (libs.size() == 0) return null;

        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(0, 0, 0, Ui.dp(this, 16));
        block.setClipChildren(false);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        row.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        for (int i = 0; i < libs.size(); i++) {
            row.addView(libCard(libs.get(i)));
        }

        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipChildren(false);
        hs.setClipToPadding(false);
        hs.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        hs.addView(row);
        block.addView(hs);
        return block;
    }

    /** 库里挑 3 张竖版海报当封面（优先竖版，不够再补横版）。 */
    private List<Item> pickCovers(Section s, int n) {
        List<Item> out = new ArrayList<Item>();
        for (int pass = 0; pass < 2 && out.size() < n; pass++) {
            for (int i = 0; i < s.items.size() && out.size() < n; i++) {
                Item it = s.items.get(i);
                if (it.poster == null || it.poster.length() == 0) continue;
                if (Catalog.junk(it.title)) continue;
                if (pass == 0 && it.ratio > 1.2f) continue;
                if (out.contains(it)) continue;
                out.add(it);
            }
        }
        return out;
    }

    private View libCard(final Section s) {
        FrameLayout card = new FrameLayout(this);
        card.setFocusable(true);
        card.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, LIB_W), -2);
        lp.rightMargin = Ui.dp(this, 12);
        card.setLayoutParams(lp);
        card.setBackground(Ui.round(0x14FFFFFF, Ui.dp(this, 10), Ui.dp(this, 1), 0x1FFFFFFF));

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), 0);
        card.addView(inner, new FrameLayout.LayoutParams(-1, -2));

        int gap = Ui.dp(this, 2);
        int cellH = Ui.dp(this, LIB_H);
        int cellW = (Ui.dp(this, LIB_W) - Ui.dp(this, 8) - gap * 2) / 3;
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        List<Item> covers = pickCovers(s, 3);
        boolean serverCover = s.posters.size() > 0;
        for (int i = 0; i < 3; i++) {
            FrameLayout cell = new FrameLayout(this);
            cell.setBackground(Ui.round(0x16FFFFFF, Ui.dp(this, 8)));
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cell.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(cellW, cellH);
            if (i > 0) clp.leftMargin = gap;
            strip.addView(cell, clp);
            if (serverCover) {
                // 服务器（mediadb/list 的 posters 数组）给的就是库封面，原版也用它，
                // 一定是剧集/电影海报，不会出现分集剧照的人脸，也不用再搜一遍。
                if (i < s.posters.size()) {
                    ImageLoader.load(Api.imgUrl(s.posters.get(i), 256), iv, 256, 8f);
                }
            } else if (i < covers.size()) {
                Item it = covers.get(i);
                if (it.poster != null && it.poster.length() > 0) {
                    ImageLoader.load(Api.imgUrl(it.poster, 256), iv, 256, 8f);
                }
                // 回退：接口给的 poster 是「分集剧照」，横图裁成竖条就是一张人脸，
                // 而 ratio 在没返回宽高时默认 0.667（竖版），宽高比校验根本挡不住，
                // 所以有标题就进队列按标题换官方海报。
                if ((it.poster == null || it.poster.length() == 0) && pending.size() < 60) {
                    pending.add(new Object[]{iv,
                            it.seasonGuid == null ? "" : it.seasonGuid,
                            it.tvGuid == null ? "" : it.tvGuid,
                            it.title});
                }
            }
        }
        inner.addView(strip, new LinearLayout.LayoutParams(-1, cellH));

        TextView name = Ui.text(this, s.title, 14f, Ui.TEXT, false);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        inner.addView(name, new LinearLayout.LayoutParams(-1, Ui.dp(this, 34)));

        if (s.libGuid != null && s.libGuid.length() > 0) {
            cardByGuid.put(s.libGuid, card);
            card.setTag(s.libGuid);
        }
        bindFocus(card, 1f, null);
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(HomeActivity.this, LibActivity.class);
                i.putExtra("lib", s.libGuid);
                i.putExtra("title", s.title);
                startActivity(i);
            }
        });
        return card;
    }

    private View sectionView(final Section s, int secIdx) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(0, 0, 0, Ui.dp(this, 10));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = Ui.text(this, s.title, 14f, Ui.TEXT, true);
        head.addView(t);
        block.addView(head);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        row.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        java.util.List<View> rowCards = new java.util.ArrayList<View>();
        cardsBySection.add(rowCards);
        int pos = 0;
        // 老电视内存紧（96MB 堆）+ 主线程建卡慢：每分区 20 张砍到 12 张，
        // 进库页还能看全部（LibActivity 也有分页）。
        for (int i = 0; i < s.items.size() && i < 12; i++) {
            Item it = s.items.get(i);
            if (Catalog.junk(it.title)) continue;   // 别把 xxx.mp4 当成卡片
            it.sec = secIdx;
            it.pos = pos++;
            View card = s.wide ? wideCard(it) : posterCard(it);
            rowCards.add(card);
            row.addView(card);
        }
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipChildren(false);
        hs.setClipToPadding(false);
        hs.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        row.setClipChildren(false);
        block.setClipChildren(false);
        hs.addView(row);
        block.addView(hs);
        return block;
    }

    /** 卡片登记：重建后按 guid / 标题找回原来那张（同名多行时保留第一次出现的）。 */
    private void registerCard(View card, Item it) {
        if (it == null) return;
        if (it.guid != null && it.guid.length() > 0 && !cardByGuid.containsKey(it.guid)) {
            cardByGuid.put(it.guid, card);
        }
        if (it.title != null && it.title.length() > 0 && !cardByTitle.containsKey(it.title)) {
            cardByTitle.put(it.title, card);
        }
    }

    private View posterCard(final Item it) {
        FrameLayout card = new FrameLayout(this);
        card.setFocusable(true);
        card.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, CARD_W), -2);
        lp.rightMargin = Ui.dp(this, 12);
        card.setLayoutParams(lp);

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        card.addView(inner, new FrameLayout.LayoutParams(-1, -2));

        FrameLayout frame = new FrameLayout(this);
        frame.setBackground(Ui.round(Ui.PLACE, Ui.dp(this, 5)));
        // 片名首字垫在最底层：有海报时被盖住；没海报、或海报解不出来时露出来，不会只剩灰块
        String init = it.title == null ? "" : it.title.trim();
        if (init.length() > 0) {
            TextView ph = Ui.text(this, init.substring(0, 1), 34f, 0x66FFFFFF, true);
            ph.setGravity(Gravity.CENTER);
            frame.addView(ph, new FrameLayout.LayoutParams(-1, -1));
        }
        final ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        inner.addView(frame, new LinearLayout.LayoutParams(Ui.dp(this, CARD_W), Ui.dp(this, CARD_H)));

        // 标题叠在海报底部渐变上，焦点框才能完整包住（也避免行高被撑到屏幕外）
        TextView cap = Ui.text(this, it.title, 13f, Ui.TEXT, false);
        cap.setSingleLine(true);
        cap.setEllipsize(TextUtils.TruncateAt.END);
        cap.setPadding(Ui.dp(this, 6), Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 5));
        cap.setBackground(Ui.scrim(this, 5));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        frame.addView(cap, clp);

        if (it.poster != null && it.poster.length() > 0) {
            ImageLoader.load(Api.imgUrl(it.poster, 256), iv, 256);
        }
        // 分集的 poster 是横版剧照（1280x720），直接裁成竖卡只剩一张人脸；所以横图/没图都要换。
        // 但只能换成「按标题精确搜到的剧集海报」（Catalog.seriesPoster 已挡掉 Person 演员图），
        // 不能全部入队：几十次 search 在 Android 4.3 上会 OOM（实测踩过）。
        // 注意：不能只看 ratio —— 接口对 Episode 往往不返回 poster 宽高，
        // ratio 就停在默认 0.667（竖版），1280×720 的横图剧照被误判成「已经是好图」，
        // 于是整行都显示人脸。这里只要有标题就入队，靠 Catalog.seriesPoster 的缓存兜成本。
        // 只有确实没有竖版海报的卡才进队列；按 Season/Series guid 级联查，绝不按标题搜索
        if ((it.poster == null || it.poster.length() == 0)
                && it.title != null && it.title.length() > 0 && pending.size() < 24) {
            pending.add(new Object[]{iv,
                    it.seasonGuid == null ? "" : it.seasonGuid,
                    it.tvGuid == null ? "" : it.tvGuid,
                    it.title});
        }
        registerCard(card, it);
        bindFocus(card, 1.02f, it);
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                open(it);
            }
        });
        return card;
    }

    private View wideCard(final Item it) {
        FrameLayout card = new FrameLayout(this);
        card.setFocusable(true);
        card.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, WIDE_W), -2);
        lp.rightMargin = Ui.dp(this, 12);
        card.setLayoutParams(lp);

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(0, 0, 0, Ui.dp(this, 2));
        card.addView(inner, new FrameLayout.LayoutParams(-1, -2));

        FrameLayout frame = new FrameLayout(this);
        frame.setBackground(Ui.round(Ui.PLACE, Ui.dp(this, 5)));
        final ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        inner.addView(frame, new LinearLayout.LayoutParams(Ui.dp(this, WIDE_W), Ui.dp(this, WIDE_H)));

        if (it.dSec > 0) {
            // 原版是蓝色进度条，且嵌在封面内侧 —— 内缩 6dp、底部留 5dp，两端口袋圆角，
            // 这样不会把封面的圆角底边遮成直角。
            int barH = Ui.dp(this, 3);
            int inset = Ui.dp(this, 6);
            int bottomGap = Ui.dp(this, 5);
            float pct = it.dSec == 0 ? 0 : Math.min(1f, (float) it.wSec / (float) it.dSec);
            int full = Ui.dp(this, WIDE_W) - inset * 2;

            View barBg = new View(this);
            barBg.setBackground(Ui.round(0x55FFFFFF, barH / 2));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-1, barH, Gravity.BOTTOM);
            blp.leftMargin = inset;
            blp.rightMargin = inset;
            blp.bottomMargin = bottomGap;
            frame.addView(barBg, blp);

            View barFg = new View(this);
            barFg.setBackground(Ui.round(0xFF2F7BFF, barH / 2));
            FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                    Math.max(barH, (int) (full * pct)), barH, Gravity.BOTTOM);
            flp.leftMargin = inset;
            flp.bottomMargin = bottomGap;
            frame.addView(barFg, flp);
        }

        TextView cap = Ui.text(this, it.title, 13f, Ui.TEXT, false);
        cap.setSingleLine(true);
        cap.setEllipsize(TextUtils.TruncateAt.END);
        cap.setPadding(Ui.dp(this, 4), Ui.dp(this, 5), Ui.dp(this, 4), 0);
        inner.addView(cap, new LinearLayout.LayoutParams(-1, -2));

        TextView sub = Ui.text(this, subLine(it), 11f, Ui.TEXT3, false);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        sub.setPadding(Ui.dp(this, 4), Ui.dp(this, 2), Ui.dp(this, 4), 0);
        inner.addView(sub, new LinearLayout.LayoutParams(-1, -2));

        if (it.poster != null) ImageLoader.load(Api.imgUrl(it.poster, 400), iv, 400);
        registerCard(card, it);
        bindFocus(card, 1.02f, it);
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                open(it);
            }
        });
        return card;
    }

    private String subLine(Item it) {
        StringBuilder sb = new StringBuilder();
        if (it.sub != null && it.sub.length() > 0) sb.append(it.sub.trim());
        if (it.dSec > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(Ui.mmss(it.wSec)).append(" / ").append(Ui.mmss(it.dSec));
        } else if (it.sub2 != null && it.sub2.length() > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(it.sub2);
        }
        return sb.toString();
    }

    private void bindFocus(final View card, final float scale, final Item it) {
        card.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                if (v instanceof FrameLayout) {
                    ((FrameLayout) v).setForeground(has
                            ? Ui.round(0x222F7BFF, Ui.dp(HomeActivity.this, 7), Ui.dp(HomeActivity.this, 2), 0xFF2F7BFF)
                            : null);
                }
                if (has) {
                    // 记住这张卡：从详情页/播放器回来时按它恢复光标
                    if (it != null) {
                        lastFocusGuid = it.guid;
                        lastFocusTitle = it.title;
                        lastFocusSection = it.sec;
                        lastFocusPos = it.pos;
                    } else if (v.getTag() instanceof String) {
                        lastFocusGuid = (String) v.getTag();
                        lastFocusTitle = null;
                        lastFocusSection = -1;
                        lastFocusPos = -1;
                    }
                    followScroll(v);
                    v.post(new Runnable() {
                        @Override
                        public void run() {
                            v.requestRectangleOnScreen(
                                    new android.graphics.Rect(0, 0, v.getWidth(), v.getHeight()), true);
                        }
                    });
                }
            }
        });
    }

    /** 让焦点卡片在横向行里居中，避免走到行尾时跑出屏幕。 */
    private void followScroll(View v) {
        android.view.ViewParent p = v.getParent();
        if (!(p instanceof android.view.ViewGroup)) return;
        android.view.ViewGroup row = (android.view.ViewGroup) p;
        android.view.ViewParent pp = row.getParent();
        if (!(pp instanceof android.widget.HorizontalScrollView)) return;
        android.widget.HorizontalScrollView hs = (android.widget.HorizontalScrollView) pp;
        int w = hs.getWidth();
        if (w <= 0) return;
        int target = v.getLeft() - (w - v.getWidth()) / 2;
        int max = Math.max(0, row.getWidth() - w);
        if (target < 0) target = 0;
        if (target > max) target = max;
        hs.smoothScrollTo(target, 0);
    }

    private void open(final Item it) {
        Intent i = new Intent(this, DetailActivity.class);
        i.putExtra("guid", it.guid);
        i.putExtra("fromLib", false);
        i.putExtra("title", it.title);
        i.putExtra("lib", it.libGuid);
        i.putExtra("ts", it.wSec);
        startActivity(i);
    }

    private void upgradePending() {
        if (upgrading || pending.size() == 0) return;
        upgrading = true;
        final List<Object[]> jobs = new ArrayList<Object[]>(pending);
        pending.clear();
        new Thread(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < jobs.size(); i++) {
                    try {
                        Thread.sleep(80);   // 给 GC 留点时间，老电视堆很小
                    } catch (InterruptedException ignored) {
                    }
                    if (i > 0 && i % 8 == 0) System.gc();
                    // 整段包 try/catch(Throwable)：只要有一个任务 OOM 没兜住，进程就直接闪退
                    try {
                        final ImageView iv = (ImageView) jobs.get(i)[0];
                        String seasonGuid = (String) jobs.get(i)[1];
                        String tvGuid = jobs.get(i).length > 2 ? (String) jobs.get(i)[2] : "";
                        String title = jobs.get(i).length > 3 ? (String) jobs.get(i)[3] : "";
                        final float radius = 10f;
                        String p = PosterStore.resolve(seasonGuid, tvGuid, title);
                        jobs.set(i, null);
                        if (p == null) continue;
                        final String url = Api.imgUrl(p, 300);
                        ui.post(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    ImageLoader.load(url, iv, 300, radius);
                                } catch (Throwable ignored2) {
                                }
                            }
                        });
                    } catch (Throwable t) {
                        System.gc();
                    }
                }
                jobs.clear();
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        upgrading = false;
                        upgradePending();
                    }
                });
            }
        }).start();
    }

    // ---------------- 缓存 ----------------

    private File cacheFile() {
        return new File(getCacheDir(), "home.json");
    }

    private void writeCache(List<Section> sections) {
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < sections.size(); i++) {
                Section s = sections.get(i);
                JSONObject so = new JSONObject();
                so.put("t", s.title);
                so.put("w", s.wide);
                // 这两项以前没写进缓存 → 冷启动时媒体库排因为 libGuid 为空被整排跳过，
                // 必须等网络回来重绘才出现，就是用户看到的「媒体库慢半拍」。
                so.put("lg", s.libGuid == null ? "" : s.libGuid);
                JSONArray ps = new JSONArray();
                for (int m = 0; m < s.posters.size(); m++) {
                    String pu = s.posters.get(m);
                    if (pu != null && pu.length() > 0) ps.put(pu);
                }
                so.put("ps", ps);
                JSONArray items = new JSONArray();
                for (int k = 0; k < s.items.size(); k++) {
                if (s.libGuid != null && s.libGuid.length() > 0) s.items.get(k).libGuid = s.libGuid;
                    Item it = s.items.get(k);
                    JSONObject io = new JSONObject();
                    io.put("g", it.guid);
                    io.put("t", it.title);
                    io.put("p", it.poster == null ? "" : it.poster);
                    io.put("s", it.sub == null ? "" : it.sub);
                    io.put("s2", it.sub2 == null ? "" : it.sub2);
                    io.put("sg", it.seriesGuid == null ? "" : it.seriesGuid);
                    io.put("sq", it.seasonGuid == null ? "" : it.seasonGuid);
                    io.put("tg", it.tvGuid == null ? "" : it.tvGuid);
                    io.put("ws", it.wSec);
                    io.put("ds", it.dSec);
                    items.put(io);
                }
                so.put("i", items);
                arr.put(so);
            }
            File cf = cacheFile();
            File tf = new File(cf.getAbsolutePath() + ".tmp");
            FileOutputStream fos = new FileOutputStream(tf);
            fos.write((CACHE_VER + arr.toString()).getBytes("UTF-8"));
            fos.close();
            if (!tf.renameTo(cf)) tf.delete();   // 原子替换：写一半被杀也不会留下坏缓存
        } catch (Throwable ignored) {
        }
    }

    private List<Section> readCache() {
        try {
            File f = cacheFile();
            if (!f.exists()) return null;
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            String body = sb.toString();
            if (!body.startsWith(CACHE_VER)) {
                f.delete();
                return null;
            }
            JSONArray arr = new JSONArray(body.substring(CACHE_VER.length()));
            List<Section> out = new ArrayList<Section>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject so = arr.optJSONObject(i);
                if (so == null) continue;
                Section s = new Section();
                s.title = so.optString("t");
                s.wide = so.optBoolean("w");
                s.libGuid = so.optString("lg");
                if (s.libGuid != null && s.libGuid.length() == 0) s.libGuid = null;
                JSONArray cps = so.optJSONArray("ps");
                for (int m = 0; cps != null && m < cps.length(); m++) {
                    String pu = cps.optString(m);
                    if (pu != null && pu.length() > 0) s.posters.add(pu);
                }
                JSONArray items = so.optJSONArray("i");
                for (int k = 0; items != null && k < items.length(); k++) {
                    JSONObject io = items.optJSONObject(k);
                    if (io == null) continue;
                    Item it = new Item();
                    it.guid = io.optString("g");
                    it.title = io.optString("t");
                    it.poster = io.optString("p");
                    it.sub = io.optString("s");
                    it.sub2 = io.optString("s2");
                    it.seriesGuid = io.optString("sg");
                    it.seasonGuid = io.optString("sq");
                    it.tvGuid = io.optString("tg");
                    it.wSec = io.optInt("ws");
                    it.dSec = io.optInt("ds");
                    s.items.add(it);
                }
                out.add(s);
            }
            return out;
        } catch (Throwable t) {
            android.util.Log.i("fntv", "cache read fail " + t);
            return null;
        }
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_BACK) {
            // 以前这里直接 return true 把返回键吞掉了，所以按了没反应、也退不出去。
            // 现在：第一次提示，2 秒内再按一次才真正退出。
            long now = System.currentTimeMillis();
            if (now - backAt < 2000) {
                backAt = 0;
                hideHint.run();
                finish();
            } else {
                backAt = now;
                toast("再按一次返回键退出");
            }
            return true;
        }
        return super.onKeyDown(code, e);
    }
}
