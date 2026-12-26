package com.fntv.lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 电视直播入口页：分组 + 频道网格。
 *
 * 数据源优先级：
 *  1) 用户设置的 M3U 直播源（Prefs.live_source，本地路径或 URL）；
 *  2) /sdcard/fntv-live.m3u（存在时）；
 *  3) 服务器 LiveChannel 频道（官方 1.4.2 同款接口 /v/api/v1/item/list tags.type=LiveChannel）。
 *
 * 当前服务端实测没有直播频道，所以默认走 M3U；按菜单键或点右上角「直播源」可修改。
 */
public class LiveActivity extends Activity {
    private static final String TAG = "fntv";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout groupBar, subGroupBar, grid;
    private TextView tip, sourceBtn;
    private ScrollView scroll;
    private final List<Live.Channel> all = new ArrayList<Live.Channel>();
    private final Map<String, List<Live.Channel>> groups = new LinkedHashMap<String, List<Live.Channel>>();
    private String curGroup = "";
    private String curSubGroup = "";
    private String source = "";
    private String usedSource = "";
    private int cardW = 220, gap = 12;

    // ===== 聚焦预览（静音）=====
    private MediaPlayer pvMp;
    private SurfaceView pvSurface;
    private View pvCover;
    private int pvGen = 0;
    private LocalProxy pvProxy;

    private static class CardRef {
        Live.Channel ch; FrameLayout box; View cover;
        CardRef(Live.Channel c, FrameLayout b, View v) { ch = c; box = b; cover = v; }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Api.base = Prefs.server(this);
        Api.token = Prefs.token(this);
        ImageLoader.init(this);
        build();
        load();
    }

    private void build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B0C0F);
        root.setPadding(Ui.dp(this, 30), Ui.dp(this, 20), Ui.dp(this, 30), 0);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.text(this, "电视直播", 20f, Ui.TEXT, true),
                new LinearLayout.LayoutParams(0, -2, 1f));

        sourceBtn = Ui.text(this, "直播源：…", 13f, Ui.TEXT2, false);
        sourceBtn.setFocusable(true);
        sourceBtn.setClickable(true);
        sourceBtn.setPadding(Ui.dp(this, 14), Ui.dp(this, 7), Ui.dp(this, 14), Ui.dp(this, 7));
        sourceBtn.setBackground(Ui.round(0xCC0F1013, Ui.dp(this, 18)));
        sourceBtn.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                v.setBackground(Ui.round(has ? 0xFFFFFFFF : 0xCC0F1013, Ui.dp(LiveActivity.this, 18)));
                sourceBtn.setTextColor(has ? 0xFF101114 : Ui.TEXT2);
            }
        });
        sourceBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                editSource();
            }
        });
        head.addView(sourceBtn);
        root.addView(head);

        tip = Ui.text(this, "加载中…", 13f, Ui.TEXT3, false);
        tip.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        root.addView(tip);

        groupBar = new LinearLayout(this);
        groupBar.setOrientation(LinearLayout.HORIZONTAL);
        android.widget.HorizontalScrollView gh = new android.widget.HorizontalScrollView(this);
        gh.setHorizontalScrollBarEnabled(false);
        gh.addView(groupBar);
        root.addView(gh);

        subGroupBar = new LinearLayout(this);
        subGroupBar.setOrientation(LinearLayout.HORIZONTAL);
        android.widget.HorizontalScrollView sh = new android.widget.HorizontalScrollView(this);
        sh.setHorizontalScrollBarEnabled(false);
        sh.addView(subGroupBar);
        LinearLayout.LayoutParams shlp = new LinearLayout.LayoutParams(-1, -2);
        shlp.topMargin = Ui.dp(this, 8);
        root.addView(sh, shlp);

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setClipChildren(false);
        scroll.addView(grid);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, 0, 1f);
        slp.topMargin = Ui.dp(this, 10);
        root.addView(scroll, slp);

        setContentView(root);

        int avail = getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 30) * 2;
        gap = Ui.dp(this, 12);
        cardW = (avail - gap * 4) / 5;
        if (cardW < Ui.dp(this, 120)) cardW = Ui.dp(this, 120);
    }

    private void load() {
        source = Prefs.liveSource(this);
        final String src = source;
        tip.setText("加载中…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<Live.Channel> list = null;
                String err = null;
                String used = "";
                try {
                    ImageLoader.clearMem();
                    if (src != null && src.length() > 0) {
                        used = src;
                        list = Live.load(src);
                    } else {
                        File f = new File(Live.DEFAULT_M3U);
                        if (f.exists() && f.canRead()) {
                            used = Live.DEFAULT_M3U;
                            list = Live.load(Live.DEFAULT_M3U);
                        } else {
                            list = Live.loadServer();
                            used = "";
                        }
                    }
                } catch (Throwable t) {
                    err = t.toString();
                    Log.e(TAG, "live load failed", t);
                }
                final List<Live.Channel> r = list;
                final String e = err;
                final String u = used;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        apply(r, e, u);
                    }
                });
            }
        }).start();
    }

    private void apply(List<Live.Channel> list, String err, String used) {
        all.clear();
        groups.clear();
        groupBar.removeAllViews();
        grid.removeAllViews();
        usedSource = used == null ? "" : used;
        String label = usedSource.length() == 0 ? "服务器直播" : usedSource;
        if (label.length() > 28) label = "…" + label.substring(label.length() - 26);
        sourceBtn.setText("直播源：" + label);
        if (err != null) {
            tip.setText("直播源读取失败：" + err + "（按菜单键重新设置）");
        }
        if (list != null) all.addAll(list);
        if (all.isEmpty()) {
            if (err == null) {
                tip.setText("没有频道：服务器没有直播频道。按菜单键设置 M3U 直播源（/sdcard/fntv-live.m3u 或 http://…）");
            }
            return;
        }
        groups.putAll(Live.group(all));
        tip.setText("共 " + all.size() + " 个频道 / " + groups.size() + " 个分组" + (err == null ? "" : "（" + err + "）"));
        for (final String g : groups.keySet()) {
            groupBar.addView(groupTab(g));
        }
        curGroup = groups.keySet().iterator().next();
        focusTab(curGroup);
        rebuildSubGroups();
        renderGrid(true);
    }

    private View groupTab(final String g) {
        final TextView t = Ui.text(this, g, 14f, Ui.TEXT2, false);
        t.setFocusable(true);
        t.setFocusableInTouchMode(true);   // 触摸后遥控器仍能聚焦（4.3：非 touch-mode 可聚焦的 requestFocus 会失败）
        t.setClickable(true);
        t.setPadding(Ui.dp(this, 14), Ui.dp(this, 7), Ui.dp(this, 14), Ui.dp(this, 7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = Ui.dp(this, 8);
        t.setLayoutParams(lp);
        t.setBackground(Ui.round(g.equals(curGroup) ? 0x33FFFFFF : 0x1AFFFFFF, Ui.dp(this, 16)));
        t.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                // 直播页专用：焦点移到分组（左右键切）即切换分组，不必再按确定
                if (has && !g.equals(curGroup)) {
                    curGroup = g;
                    rebuildSubGroups();
                    renderGrid(false);
                    focusTab(g);
                }
                boolean sel = g.equals(curGroup);
                v.setBackground(Ui.round(has ? 0xFFFFFFFF : (sel ? 0x33FFFFFF : 0x1AFFFFFF), Ui.dp(LiveActivity.this, 16)));
                t.setTextColor(has ? 0xFF101114 : (sel ? Ui.TEXT : Ui.TEXT2));
            }
        });
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (g.equals(curGroup)) return;
                curGroup = g;
                rebuildSubGroups();
                renderGrid(false);
                focusTab(g);
            }
        });
        t.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                        View sub = subGroupView(curSubGroup);
                        if (sub != null && sub.requestFocus()) return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP && sourceBtn != null) {
                        return sourceBtn.requestFocus();
                    }
                }
                return false;
            }
        });
        return t;
    }

    /** 第二排：当前源（IPTV / migu）自带的 group-title 分组。 */
    private void rebuildSubGroups() {
        subGroupBar.removeAllViews();
        curSubGroup = "";
        List<Live.Channel> list = groups.get(curGroup);
        if (list == null) return;
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<String>();
        for (int i = 0; i < list.size(); i++) {
            String g = list.get(i).group == null ? "" : list.get(i).group;
            if (g.length() > 0) names.add(g);
        }
        for (String g : names) subGroupBar.addView(subGroupTab(g));
        if (!names.isEmpty()) curSubGroup = names.iterator().next();
        focusSubTab(curSubGroup);
    }

    private View subGroupTab(final String g) {
        final TextView t = Ui.text(this, g, 12f, Ui.TEXT2, false);
        t.setFocusable(true);
        t.setFocusableInTouchMode(true);
        t.setClickable(true);
        t.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = Ui.dp(this, 6);
        t.setLayoutParams(lp);
        t.setBackground(Ui.round(g.equals(curSubGroup) ? 0x33FFFFFF : 0x1AFFFFFF, Ui.dp(this, 14)));
        t.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                if (has && !g.equals(curSubGroup)) {
                    curSubGroup = g;
                    renderGrid(false);
                    focusSubTab(g);
                }
                boolean sel = g.equals(curSubGroup);
                v.setBackground(Ui.round(has ? 0xFFFFFFFF : (sel ? 0x33FFFFFF : 0x1AFFFFFF), Ui.dp(LiveActivity.this, 14)));
                t.setTextColor(has ? 0xFF101114 : (sel ? Ui.TEXT : Ui.TEXT2));
            }
        });
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (g.equals(curSubGroup)) return;
                curSubGroup = g;
                renderGrid(false);
                focusSubTab(g);
            }
        });
        t.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        View src = groupView(curGroup);
                        if (src != null && src.requestFocus()) return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                        View card = firstCard();
                        if (card != null && card.requestFocus()) return true;
                    }
                }
                return false;
            }
        });
        return t;
    }

    private void focusSubTab(String g) {
        for (int i = 0; i < subGroupBar.getChildCount(); i++) {
            View v = subGroupBar.getChildAt(i);
            boolean sel = g.equals(((TextView) v).getText().toString());
            v.setBackground(Ui.round(sel ? 0x33FFFFFF : 0x1AFFFFFF, Ui.dp(this, 14)));
            ((TextView) v).setTextColor(sel ? Ui.TEXT : Ui.TEXT2);
        }
    }

    private View subGroupView(String g) {
        for (int i = 0; i < subGroupBar.getChildCount(); i++) {
            View v = subGroupBar.getChildAt(i);
            if (v instanceof TextView && g.equals(((TextView) v).getText().toString())) return v;
        }
        return subGroupBar.getChildCount() > 0 ? subGroupBar.getChildAt(0) : null;
    }

    private View groupView(String g) {
        for (int i = 0; i < groupBar.getChildCount(); i++) {
            View v = groupBar.getChildAt(i);
            if (v instanceof TextView && g.equals(((TextView) v).getText().toString())) return v;
        }
        return null;
    }

    private View firstCard() {
        if (grid.getChildCount() == 0) return null;
        View row0 = grid.getChildAt(0);
        if (row0 instanceof LinearLayout && ((LinearLayout) row0).getChildCount() > 0) {
            return ((LinearLayout) row0).getChildAt(0);
        }
        return null;
    }

    private void focusTab(String g) {
        for (int i = 0; i < groupBar.getChildCount(); i++) {
            View v = groupBar.getChildAt(i);
            boolean sel = g.equals(((TextView) v).getText().toString());
            v.setBackground(Ui.round(sel ? 0x33FFFFFF : 0x1AFFFFFF, Ui.dp(this, 16)));
            ((TextView) v).setTextColor(sel ? Ui.TEXT : Ui.TEXT2);
        }
    }

    private List<Live.Channel> gridList;
    private int gridRendered;
    private boolean gridScrollHooked;

    private void renderGrid(final boolean focusFirst) {
        stopPreview();
        grid.removeAllViews();
        gridRendered = 0;
        List<Live.Channel> srcList = groups.get(curGroup);
        if (srcList == null) return;
        List<Live.Channel> filtered = new ArrayList<Live.Channel>();
        for (int i = 0; i < srcList.size(); i++) {
            Live.Channel c = srcList.get(i);
            if (curSubGroup.length() == 0 || curSubGroup.equals(c.group)) filtered.add(c);
        }
        gridList = filtered;
        if (!gridScrollHooked) {
            gridScrollHooked = true;
            scroll.getViewTreeObserver().addOnScrollChangedListener(
                    new android.view.ViewTreeObserver.OnScrollChangedListener() {
                        @Override
                        public void onScrollChanged() {
                            gridMaybeMore();
                        }
                    });
        }
        renderMoreChannels();
        if (focusFirst && grid.getChildCount() > 0) {
            View row0 = grid.getChildAt(0);
            if (row0 instanceof LinearLayout && ((LinearLayout) row0).getChildCount() > 0) {
                ((LinearLayout) row0).getChildAt(0).requestFocus();
            }
        }
    }

    /** 413 个频道一次全建（348 张卡）要十几秒且占满堆：每批 6 行 30 张（每行 5 个），滚近底部再补。 */
    private void renderMoreChannels() {
        if (gridList == null || gridRendered >= gridList.size()) return;
        int end = Math.min(gridList.size(), gridRendered + 6 * 5);
        LinearLayout row = null;
        for (int i = gridRendered; i < end; i++) {
            if (i % 5 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setClipChildren(false);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                rlp.topMargin = Ui.dp(this, 10);
                grid.addView(row, rlp);
            }
            View card = channelCard(gridList.get(i));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cardW, cardW);   // 正方形卡片
            lp.rightMargin = (i % 5 == 4) ? 0 : gap;
            row.addView(card, lp);
        }
        gridRendered = end;
        grid.post(new Runnable() {
            @Override
            public void run() {
                if (gridList == null || gridRendered >= gridList.size()) return;
                if (grid.getHeight() < scroll.getHeight() + Ui.dp(LiveActivity.this, 200)) renderMoreChannels();
            }
        });
    }

    private void gridMaybeMore() {
        if (gridList == null || gridRendered >= gridList.size()) return;
        int remain = grid.getHeight() - (scroll.getScrollY() + scroll.getHeight());
        if (remain < Ui.dp(this, 800)) renderMoreChannels();
    }

    private View channelCard(final Live.Channel ch) {
        final LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setFocusable(true);
        card.setFocusableInTouchMode(true);
        card.setClickable(true);
        card.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 12));
        card.setBackground(Ui.round(Ui.CARD2, Ui.dp(this, 10)));

        // 台标区：Imageview 台标 + 聚焦时盖一层 SurfaceView 做静音预览
        FrameLayout coverBox = new FrameLayout(this);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-1, 0, 1f);
        ilp.bottomMargin = Ui.dp(this, 8);
        card.addView(coverBox, ilp);

        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.FIT_CENTER);   // 台标图多为 3:2 / 4:3，CENTER_CROP 会把地方台台标放大裁掉边缘
        int cpad = Ui.dp(this, 6);
        cover.setPadding(cpad, cpad, cpad, cpad);
        coverBox.addView(cover, new FrameLayout.LayoutParams(-1, -1));
        if (ch.logo != null && ch.logo.length() > 0) {
            int iw = Math.min(cardW, 400);
            ImageLoader.load(Api.imgUrl(ch.logo, iw), cover, iw, 6f);
        }
        card.setTag(new CardRef(ch, coverBox, cover));

        final TextView name = Ui.text(this, ch.name, 16f, Ui.TEXT, true);
        card.addView(name, new LinearLayout.LayoutParams(-1, -2));

        String sub = ch.serverGuid.length() > 0 ? (ch.group == null || ch.group.length() == 0 ? "服务器直播" : ch.group) : (ch.lines.size() > 1 ? ch.lines.size() + " 条线路" : "直播");
        final TextView subView = Ui.text(this, sub, 12f, Ui.TEXT3, false);
        subView.setPadding(0, Ui.dp(this, 8), 0, 0);
        card.addView(subView, new LinearLayout.LayoutParams(-1, -2));

        card.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    // 4.3 上从卡片按「上」的焦点搜索找不到分组栏里的标签，自己把焦点送过去（先回自带分组行）
                    View sub = subGroupView(curSubGroup);
                    if (sub != null) return sub.requestFocus();
                    View src = groupView(curGroup);
                    if (src != null) return src.requestFocus();
                }
                return false;
            }
        });
        card.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                // 与首页海报卡片一致：不换白底，只加 2dp 蓝框（0xFF2F7BFF），文字颜色不变
                v.setBackground(Ui.round(Ui.CARD2, Ui.dp(LiveActivity.this, 10), has ? Ui.dp(LiveActivity.this, 2) : 0, 0xFF2F7BFF));
                name.setTextColor(Ui.TEXT);
                subView.setTextColor(Ui.TEXT3);
                if (v.getTag() instanceof CardRef) {
                    CardRef r = (CardRef) v.getTag();
                    if (has) startPreview(r.ch, r.box, r.cover);
                    else stopPreview();
                }
            }
        });
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopPreview();
                LivePlayerActivity.channels = all;
                android.content.Intent i = new android.content.Intent(LiveActivity.this, LivePlayerActivity.class);
                i.putExtra("name", ch.name);
                i.putExtra("group", curGroup);
                i.putExtra("server", ch.serverGuid);
                startActivity(i);
            }
        });
        return card;
    }

    // ===== 聚焦预览：在卡片框内静音播放该频道画面，点确定进入后由 LivePlayerActivity 正常出声播放 =====

    private void startPreview(final Live.Channel ch, final FrameLayout box, final View cover) {
        stopPreview();
        final int gen = ++pvGen;
        pvCover = cover;
        if (cover != null) cover.setVisibility(View.INVISIBLE);
        if (pvSurface == null) {
            pvSurface = new SurfaceView(this);
            pvSurface.getHolder().addCallback(new SurfaceHolder.Callback() {
                @Override public void surfaceCreated(SurfaceHolder h) {
                    if (pvMp != null) { try { pvMp.setDisplay(h); } catch (Throwable ignored) {} }
                }
                @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hgt) {}
                @Override public void surfaceDestroyed(SurfaceHolder h) {
                    if (pvMp != null) { try { pvMp.setDisplay(null); } catch (Throwable ignored) {} }
                }
            });
        }
        if (pvSurface.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) pvSurface.getParent()).removeView(pvSurface);
        }
        if (box != null) box.addView(pvSurface, new FrameLayout.LayoutParams(-1, -1));

        if (ch.lines != null && !ch.lines.isEmpty()) {
            playPreviewUrl(ch.lines.get(0), ch, gen);
        } else if (ch.url != null && ch.url.length() > 0) {
            playPreviewUrl(ch.url, ch, gen);
        } else if (ch.serverGuid != null && ch.serverGuid.length() > 0) {
            new Thread(new Runnable() {
                @Override public void run() {
                    final List<String> ls = new ArrayList<String>();
                    try {
                        JSONObject d = Api.livePlayInfo(ch.serverGuid);
                        JSONArray arr = d == null ? null : d.optJSONArray("live_channels");
                        if (arr != null) {
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject o = arr.optJSONObject(i);
                                if (o == null) continue;
                                String p = o.optString("path");
                                if (p != null && p.length() > 0) ls.add(p);
                            }
                        }
                    } catch (Throwable ignored) {}
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (gen != pvGen || ls.isEmpty()) return;
                            playPreviewUrl(ls.get(0), ch, gen);
                        }
                    });
                }
            }).start();
        }
    }

    private void playPreviewUrl(String url, final Live.Channel ch, final int gen) {
        if (gen != pvGen) return;
        String localUrl = url;
        if ((ch.referer != null && ch.referer.length() > 0) || (ch.ua != null && ch.ua.length() > 0)) {
            try {
                int k = url.indexOf("/", url.indexOf("://") + 3);
                String base = k < 0 ? url : url.substring(0, k);
                String path = k < 0 ? "/" : url.substring(k);
                releasePreviewProxy();
                pvProxy = new LocalProxy();
                int port = pvProxy.start(base, "", ch.ua, ch.referer);
                localUrl = "http://127.0.0.1:" + port + path;
            } catch (Throwable ignored) {}
        }
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
            mp.setVolume(0f, 0f);
            mp.setDataSource(localUrl);
            try { mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT); } catch (Throwable ignored) {}
            if (pvSurface != null && pvSurface.getHolder().getSurface() != null
                    && pvSurface.getHolder().getSurface().isValid()) {
                mp.setDisplay(pvSurface.getHolder());
            }
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer p) {
                    if (gen != pvGen) { try { p.release(); } catch (Throwable ignored) {} return; }
                    try { p.start(); } catch (Throwable ignored) {}
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer p, int what, int extra) {
                    Log.w(TAG, "preview error " + what + "/" + extra);
                    return true;
                }
            });
            pvMp = mp;
            mp.prepareAsync();
        } catch (Throwable ignored) {}
    }

    private void releasePreviewProxy() {
        if (pvProxy != null) {
            try { pvProxy.stop(); } catch (Throwable ignored) {}
            pvProxy = null;
        }
    }

    private void stopPreview() {
        pvGen++;
        if (pvMp != null) {
            try { pvMp.reset(); } catch (Throwable ignored) {}
            try { pvMp.release(); } catch (Throwable ignored) {}
            pvMp = null;
        }
        if (pvCover != null) pvCover.setVisibility(View.VISIBLE);
        pvCover = null;
        if (pvSurface != null && pvSurface.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) pvSurface.getParent()).removeView(pvSurface);
        }
        releasePreviewProxy();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopPreview();
    }

    @Override
    protected void onResume() {
        super.onResume();
        View f = getCurrentFocus();
        if (f != null && f.getTag() instanceof CardRef && pvMp == null) {
            CardRef r = (CardRef) f.getTag();
            startPreview(r.ch, r.box, r.cover);
        }
    }

    private void editSource() {
        final EditText et = new EditText(this);
        et.setText(source == null ? "" : source);
        et.setHint("/sdcard/fntv-live.m3u 或 http://…");
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        new AlertDialog.Builder(this)
                .setTitle("M3U 直播源（文件路径或 URL）")
                .setView(et)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String s = et.getText().toString().trim();
                        Prefs.setLiveSource(LiveActivity.this, s);
                        source = s;
                        load();
                    }
                })
                .setNeutralButton("用服务器直播", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        Prefs.setLiveSource(LiveActivity.this, "");
                        source = "";
                        load();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_MENU) {
            editSource();
            return true;
        }
        // 遥控器：从卡片按「上」先回自带分组行；在自带分组行按「上」回源栏（4.3 焦点搜索找不到 HorizontalScrollView 里的标签）
        if (code == KeyEvent.KEYCODE_DPAD_UP && subGroupBar != null && subGroupBar.findFocus() == null
                && groupBar.findFocus() == null && sourceBtn != null && !sourceBtn.hasFocus()) {
            View sub = subGroupView(curSubGroup);
            if (sub != null && sub.requestFocus()) return true;
        }
        return super.onKeyDown(code, e);
    }
}
