package com.fntv.lite;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** 媒体库内容页：点首页的媒体库卡进来，按网格列出这个库的影片。 */
public class LibActivity extends Activity {
    private static final int PER_ROW = 6;
    // 卡片尺寸按屏幕宽度自适应：6 列 + 6 个间距正好铺满，左右留白才对称
    private int cardW = 136, cardH = 192, gapPx = 12;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout sheet;
    private ScrollView scroll;
    private TextView tip;
    private String libGuid, libTitle;
    /** 收藏模式：复用这套网格，只是数据源换成 favorite/list。 */
    private boolean favMode;
    private FrameLayout searchBtn;
    private final java.util.List<Object[]> pending = new ArrayList<Object[]>();
    private boolean fixing;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        favMode = getIntent().getBooleanExtra("fav", false);
        libGuid = getIntent().getStringExtra("lib");
        libTitle = getIntent().getStringExtra("title");
        if (!favMode && (libGuid == null || libGuid.length() == 0)) {
            finish();
            return;
        }
        if (libGuid == null) libGuid = "";
        Api.base = Prefs.server(this);
        Api.token = Prefs.token(this);
        ImageLoader.init(this);
        PosterStore.init(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B0C0F);
        root.setPadding(Ui.dp(this, 30), Ui.dp(this, 20), Ui.dp(this, 30), 0);

        // 6 列均分可用宽度：avail = 屏宽 - 左右各 30dp，减去 6 个列间距（每卡都带 rightMargin）
        int padPx = Ui.dp(this, 30) * 2;
        int avail = getResources().getDisplayMetrics().widthPixels - padPx;
        gapPx = Ui.dp(this, 12);
        cardW = (avail - gapPx * 5) / 6;   // 6 列 + 5 个间隙 = avail，末列不再带右间距
        cardH = Math.round(cardW * 192f / 136f);
        if (cardW < Ui.dp(this, 100)) { cardW = Ui.dp(this, 136); cardH = Ui.dp(this, 192); gapPx = Ui.dp(this, 12); }

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.text(this, favMode ? "我的收藏" : (libTitle == null ? "媒体库" : libTitle), 20f, Ui.TEXT, true),
                new LinearLayout.LayoutParams(0, -2, 1f));

        // 右上角放大镜：尺寸/图形对齐首页顶栏按钮（30dp 方块、18dp 图标、圆角 15dp 圆形）
        searchBtn = new FrameLayout(this);
        // 列表还没加载出来时先不让焦点落在放大镜上（否则用户等不及按确定就跳进搜索页）
        searchBtn.setFocusable(false);
        searchBtn.setClickable(true);
        final ImageView searchIcon = new ImageView(this);
        searchIcon.setImageDrawable(Icons.icon(this, Icons.SEARCH, Ui.dp(this, 18), Ui.TEXT2));
        searchBtn.addView(searchIcon, new FrameLayout.LayoutParams(
                Ui.dp(this, 18), Ui.dp(this, 18), Gravity.CENTER));
        searchBtn.setBackgroundColor(0x00000000);
        searchBtn.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                v.setBackground(Ui.round(has ? 0xFFFFFFFF : 0x00000000, Ui.dp(LibActivity.this, 15)));
                searchIcon.setImageDrawable(Icons.icon(LibActivity.this, Icons.SEARCH,
                        Ui.dp(LibActivity.this, 18), has ? 0xFF101114 : Ui.TEXT2));
            }
        });
        searchBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(LibActivity.this, SearchActivity.class);
                i.putExtra("lib", libGuid);
                i.putExtra("libName", libTitle);
                startActivity(i);
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30));
        // 外面套一层和首页顶栏同款的深色胶囊托盘，未聚焦时才看得出这是个按钮
        LinearLayout tray = new LinearLayout(this);
        tray.setBackground(Ui.round(0xCC0F1013, Ui.dp(this, 22)));
        tray.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4));
        tray.addView(searchBtn, slp);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.leftMargin = Ui.dp(this, 12);
        head.addView(tray, tlp);
        root.addView(head);

        tip = Ui.text(this, "加载中…", 13f, Ui.TEXT3, false);
        tip.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 10));
        root.addView(tip);

        scroll = new ScrollView(this);
        sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setClipChildren(false);
        scroll.addView(sheet);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -1, 1f));

        setContentView(root);
        load();
    }

    private void load() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<Catalog.Row> rows = null;
                try {
                    rows = favMode ? Catalog.loadFavorites(200) : Catalog.loadGroupsFast(libGuid, 120);
                } catch (Throwable t) {
                    // 别静默吞掉：4.3 堆小，OOM 是 Error 不是 Exception，出问题要能在 logcat 看到
                    android.util.Log.e("fntv", "lib load failed", t);
                }
                final List<Catalog.Row> r = rows;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        render(r);
                    }
                });
            }
        }).start();
    }

    private List<Catalog.Row> allRows;
    private int renderedCount;
    private boolean scrollHooked;

    private void render(List<Catalog.Row> rows) {
        sheet.removeAllViews();
        allRows = null;
        renderedCount = 0;
        if (rows == null) {
            tip.setText("加载失败（电视内存不足），按返回键退出后重进");
            searchBtn.setFocusable(true);
            searchBtn.requestFocus();
            return;
        }
        if (rows.size() == 0) {
            tip.setText(favMode ? "还没有收藏，去详情页点爱心收藏" : "这个库还没有内容");
            searchBtn.setFocusable(true);
            searchBtn.post(new Runnable() {
                @Override
                public void run() {
                    searchBtn.requestFocus();
                }
            });
            return;
        }
        List<Catalog.Row> valid = new ArrayList<Catalog.Row>();
        for (int i = 0; i < rows.size(); i++) {
            Catalog.Row r = rows.get(i);
            if (!Catalog.junk(r.title)) valid.add(r);
        }
        allRows = valid;
        tip.setText(valid.size() + " 部 · 按返回键回首页");
        searchBtn.setFocusable(true);
        if (!scrollHooked) {
            scrollHooked = true;
            scroll.getViewTreeObserver().addOnScrollChangedListener(
                    new android.view.ViewTreeObserver.OnScrollChangedListener() {
                        @Override
                        public void onScrollChanged() {
                            maybeMore();
                        }
                    });
        }
        renderMore();   // 先画 4 行 24 张，屏幕填不满再补
        focusFirst(sheet);
    }

    /** 老电视一次建 120 张卡要十几秒还吃 96MB 堆：滚到哪建到哪，每次补 4 行。 */
    private void renderMore() {
        if (allRows == null || renderedCount >= allRows.size()) return;
        int end = Math.min(allRows.size(), renderedCount + PER_ROW * 4);
        LinearLayout line = null;
        for (int i = renderedCount; i < end; i++) {
            if (i % PER_ROW == 0) {
                line = new LinearLayout(this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setClipChildren(false);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, -2);
                llp.bottomMargin = Ui.dp(this, 16);
                sheet.addView(line, llp);
            }
            line.addView(card(allRows.get(i), (i % PER_ROW) == PER_ROW - 1));
        }
        renderedCount = end;
        upgradePending();
        sheet.post(new Runnable() {
            @Override
            public void run() {
                if (allRows == null || renderedCount >= allRows.size()) return;
                if (sheet.getHeight() < scroll.getHeight() + Ui.dp(LibActivity.this, 200)) renderMore();
            }
        });
    }

    private void maybeMore() {
        if (allRows == null || renderedCount >= allRows.size()) return;
        int remain = sheet.getHeight() - (scroll.getScrollY() + scroll.getHeight());
        if (remain < Ui.dp(this, 500)) renderMore();
    }

    private boolean focusFirst(View v) {
        if (v == null) return false;
        if (v.isFocusable() && v.getVisibility() == View.VISIBLE) return v.requestFocus();
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (focusFirst(g.getChildAt(i))) return true;
            }
        }
        return false;
    }

    private void upgradePending() {
        if (fixing || pending.size() == 0) return;
        fixing = true;
        final List<Object[]> jobs = new ArrayList<Object[]>(pending);
        pending.clear();
        new Thread(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < jobs.size(); i++) {
                    try {
                        Thread.sleep(80);
                    } catch (InterruptedException ignored) {
                    }
                    if (i > 0 && i % 8 == 0) System.gc();
                    try {
                        final ImageView iv = (ImageView) jobs.get(i)[0];
                        final String title = (String) jobs.get(i)[1];
                        final String seasonGuid = (String) jobs.get(i)[2];
                        final String tvGuid = (String) jobs.get(i)[3];
                        String p = PosterStore.resolve(seasonGuid, tvGuid, title);
                        jobs.set(i, null);
                        if (p == null || p.length() == 0) continue;
                        final String url = Api.imgUrl(p, 400);
                        ui.post(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    ImageLoader.load(url, iv, 320, 7f);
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
                        fixing = false;
                        upgradePending();
                    }
                });
            }
        }).start();
    }

    private View card(final Catalog.Row r, boolean lastInRow) {
        FrameLayout card = new FrameLayout(this);
        card.setFocusable(true);
        card.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cardW, cardH);
        lp.rightMargin = lastInRow ? 0 : gapPx;
        card.setLayoutParams(lp);
        card.setBackground(Ui.round(Ui.PLACE, Ui.dp(this, 7)));

        // 片名首字永远垫在底层：有海报时被盖住，没海报或海报解不出来时就露出来，
        // 永远不会出现「纯灰块」。
        String init = r.title == null ? "" : r.title.trim();
        if (init.length() > 0) {
            TextView ph = Ui.text(this, init.substring(0, 1), 40f, 0x66FFFFFF, true);
            ph.setGravity(Gravity.CENTER);
            card.addView(ph, new FrameLayout.LayoutParams(-1, -1));
        }
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        card.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        if (r.poster != null && r.poster.length() > 0) {
            ImageLoader.load(Api.imgUrl(r.poster, 320), iv, 320, 7f);
        }
        if (r.poster == null || r.poster.length() == 0) {
            pending.add(new Object[]{iv, r.title, r.seasonGuid == null ? "" : r.seasonGuid,
                    r.tvGuid == null ? "" : r.tvGuid});
        }

        View scrim = new View(this);
        scrim.setBackground(Ui.scrim(this, 7));
        card.addView(scrim, new FrameLayout.LayoutParams(-1, Ui.dp(this, 56), Gravity.BOTTOM));

        TextView t = Ui.text(this, r.title, 11.5f, Ui.TEXT, false);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(Ui.dp(this, 7), 0, Ui.dp(this, 7), Ui.dp(this, 6));
        card.addView(t, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        card.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                ((FrameLayout) v).setForeground(has
                        ? Ui.round(0x222F7BFF, Ui.dp(LibActivity.this, 7), Ui.dp(LibActivity.this, 2), 0xFF2F7BFF)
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
                Intent i = new Intent(LibActivity.this, DetailActivity.class);
                i.putExtra("guid", r.guid);
                i.putExtra("fromLib", true);
                i.putExtra("title", r.title);
                i.putExtra("lib", libGuid);
                startActivity(i);
            }
        });
        return card;
    }
}
