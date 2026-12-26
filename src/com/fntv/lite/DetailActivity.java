package com.fntv.lite;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** 详情页：照官方结构——面包屑、标题、徽章、评分、简介、胶囊按钮、选集。 */
public class DetailActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String guid, title0 = "", ancestorName = "", libGuid = "";
    private int startTs = 0;
    private LinearLayout body;
    private LinearLayout col;
    private LinearLayout epBox;
    private android.widget.HorizontalScrollView epHs;
    private final java.util.List<Integer> epNums = new java.util.ArrayList<Integer>();
    private JSONArray epAll;                 // 全集（可能 2000+ 集）
    private final java.util.HashMap<String, Integer> epByGuid = new java.util.HashMap<String, Integer>();
    private int maxEpAll;
    private int rangeFocusIdx = -1, rangeShownActive = -1;
    private boolean resumeLoading;
    private LinearLayout epHost;             // 选集卡片容器，只放当前区间的 30 集
    private int rangeFrom = 1, rangeTo = 30;
    private int rangeStartIdx = -1, rangeEndIdx = -1;
    private final java.util.List<FrameLayout> rangeChips = new java.util.ArrayList<FrameLayout>();
    private int rangeActive = 0;
    private String curEpGuid, curEpTitle;
    private TextView playBtn;
    private ImageView watchedIcon;
    private String seasonGuid;
    private String firstPlayable;
    private int curEpNum = -1;                       // 当前是第几集（同步可得）
    private String firstEpGuid;                      // 第一集：没有观看进度时默认播它
    private String firstEpTitle = "";
    private int firstEpNum = -1;
    private volatile JSONArray playListCache;        // /play/list 原始结果，选集加载完后再匹配一次
    private String resumeGuid = "";                  // 上次看到一半的那一集
    private int loadRetry = 0;                       // 加载失败自动重试次数（首次进入偶发失败兜底）
    private int resumeTs, resumeDur, resumeEp = -1;  // 那一集的进度
    private final java.util.HashMap<String, View> epCards = new java.util.HashMap<String, View>();
    private JSONArray seasons;
    private boolean fromLib;
    private TextView audioBtn;                       // 详情页音轨预选按钮（多音轨才显示）
    private JSONArray audioStreams;                  // 当前条目的音轨列表（stream/list）
    private android.widget.LinearLayout audioPanel;  // 音轨浮层

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ImageLoader.init(this);
        PosterStore.init(this);
        guid = getIntent().getStringExtra("guid");
        title0 = getIntent().getStringExtra("title") == null ? "" : getIntent().getStringExtra("title");
        libGuid = getIntent().getStringExtra("lib") == null ? "" : getIntent().getStringExtra("lib");
        startTs = getIntent().getIntExtra("ts", 0);
        fromLib = getIntent().getBooleanExtra("fromLib", false);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        final ImageView bg = new ImageView(this);
        bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bg.setAlpha(0.68f);   // 背景压暗一点，正文和海报更清楚
        root.addView(bg, new FrameLayout.LayoutParams(-1, -1));
        View scrim = new View(this);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xD90F1013, 0xB80F1013, 0x800F1013, 0x4D0F1013});
        scrim.setBackground(g);
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        View top = new View(this);
        top.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xCC0F1013, 0x000F1013}));
        root.addView(top, new FrameLayout.LayoutParams(-1, Ui.dp(this, 80)));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        // 内容整体下移：原来紧贴顶部、底部空一大片；改成上下留白接近，视觉居中
        body.setPadding(Ui.dp(this, 56), Ui.dp(this, 36), Ui.dp(this, 56), Ui.dp(this, 40));
        scroll.addView(body);
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        body.addView(Ui.text(this, "加载中…", 12f, Ui.TEXT3, false));
        load(bg);
    }

    private void load(final ImageView bg) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                JSONObject item = null;
                JSONArray eps = null, sea = null;
                JSONObject art = null;   // 详情页竖海报 + 背景：只用 Series/Season（飞牛刮削），不用 Episode 剧照
                String err = null;
                try {
                    Throwable itemErr = null;
                    for (int attempt = 0; attempt < 2; attempt++) {
                        try {
                            item = Api.item(guid);
                            itemErr = null;
                            break;
                        } catch (Throwable t) {
                            itemErr = t;
                            item = null;
                            android.util.Log.e("fntv", "detail item attempt=" + attempt + " fail: " + t, t);
                            // 仅网络类瞬时错误重试；Series / Season 的 guid 直接查条目会返回业务错误，交给后面列表兜底
                            if (attempt == 0 && t instanceof java.io.IOException) {
                                try { Thread.sleep(400); } catch (InterruptedException ignored) { }
                            } else {
                                break;
                            }
                        }
                    }
                    if (item == null && itemErr instanceof java.io.IOException) {
                        err = "条目请求失败：" + itemErr.toString();
                    }
                    String type = item == null ? "" : item.optString("type");
                    if ("MediaDB".equals(type)) {
                        // 传进来的是媒体库，取库里的第一条再判断
                        JSONArray arr = Api.items(guid, 1, 1);
                        if (arr != null && arr.length() > 0) {
                            JSONObject first = arr.optJSONObject(0);
                            if (first != null) {
                                item = Api.item(first.optString("guid"));
                                type = item == null ? "" : item.optString("type");
                            }
                        }
                    }
                    if ("Episode".equals(type)) {
                        String seasonG = item.optString("parent_guid");
                        eps = seasonG.length() > 0 ? safeEps(seasonG) : null;
                        // 飞牛：Episode --parent_guid--> Season --parent_guid--> Series
                        JSONObject seasonItem = safeItem(seasonG);
                        if (seasonItem != null) PosterStore.remember(seasonItem);
                        String seriesG = seasonItem == null ? "" : seasonItem.optString("parent_guid");
                        String cachedSeries = Catalog.seriesOf(seasonG);
                        if (seriesG.length() == 0 && !cachedSeries.equals(seasonG)) seriesG = cachedSeries;
                        if (seriesG.length() == 0) seriesG = seasonG;
                        Catalog.linkSeasonSeries(seasonG, seriesG);
                        if (!seriesG.equals(seasonG)) sea = safeSeasons(seriesG);
                        if (eps == null || eps.length() == 0) eps = safeEps(seriesG);

                        JSONObject seriesItem = seriesG.equals(seasonG) ? null : safeItem(seriesG);
                        if (seriesItem != null) PosterStore.remember(seriesItem);
                        art = artOf(null);
                        String artPoster = "";
                        int artW = 0, artH = 0;
                        if (seriesItem != null) {
                            artPoster = seriesItem.optString("posters");
                            if (artPoster.length() == 0) artPoster = seriesItem.optString("poster");
                            artW = seriesItem.optInt("poster_width", 0);
                            artH = seriesItem.optInt("poster_height", 0);
                            if (art != null) art.put("backdrop", seriesItem.optString("backdrops"));
                        }
                        if (artPoster.length() == 0 && seasonItem != null) {
                            artPoster = seasonItem.optString("posters");
                            if (artPoster.length() == 0) artPoster = seasonItem.optString("poster");
                            artW = seasonItem.optInt("poster_width", 0);
                            artH = seasonItem.optInt("poster_height", 0);
                        }
                        // 绝不回退 Episode 自己的 16:9 剧照当竖版海报/背景
                        if (art != null) {
                            art.put("poster", artPoster);
                            art.put("pw", artW);
                            art.put("ph", artH);
                        }
                    } else if ("TV".equals(type)) {
                        eps = safeEps(guid);
                        sea = safeSeasons(guid);
                        art = artOf(item);
                    } else if ("Season".equals(type)) {
                        JSONObject seasonSelf = safeItem(guid);
                        if (seasonSelf != null) PosterStore.remember(seasonSelf);
                        String sg = seasonSelf == null ? "" : seasonSelf.optString("parent_guid");
                        if (sg.length() == 0) {
                            String cached = Catalog.seriesOf(guid);
                            if (!cached.equals(guid)) sg = cached;
                        }
                        Catalog.linkSeasonSeries(guid, sg);
                        JSONObject seriesItem = safeItem(sg);
                        if (seriesItem != null) {
                            PosterStore.remember(seriesItem);
                            art = artOf(seriesItem);
                            sea = safeSeasons(sg);
                        } else {
                            art = artOf(seasonSelf != null ? seasonSelf : item);
                        }
                        eps = safeEps(guid);
                    } else if (item == null) {
                        sea = safeSeasons(guid);
                        eps = safeEps(guid);
                        if ((sea == null || sea.length() == 0)) {
                            String sg = Catalog.seriesOf(guid);
                            if (!sg.equals(guid)) {
                                sea = safeSeasons(sg);
                                eps = safeEps(sg);
                            }
                        }
                        if (eps == null || eps.length() == 0) {
                            // 传入的可能是 Season：从季里挑一集当主条目
                            eps = safeEps(guid);
                        }
                        if (eps != null && eps.length() > 0) {
                            JSONObject first = eps.optJSONObject(0);
                            if (first != null) {
                                try {
                                    item = Api.item(first.optString("guid"));
                                } catch (Throwable ignored) {
                                }
                            }
                        }
                        art = artOf(item);
                    } else if (!"Movie".equals(type)) {
                        eps = safeEps(guid);
                        art = artOf(item);
                    } else {
                        art = artOf(item);
                    }
                } catch (Throwable t) {
                    err = t.toString();
                }
                final JSONObject fi = item;
                final JSONArray fe = eps, fs = sea;
                final String ferr = err;
                final JSONObject fart = art;
                try {
                    String t2 = fi == null ? "null" : fi.optString("type");
                    Object po = fi == null ? null : fi.opt("posters");
                    Object pb = fi == null ? null : fi.opt("backdrops");
                    android.util.Log.i("fntv", "detail loaded fromLib=" + fromLib + " type=" + t2 + " err=" + err);
                } catch (Throwable ignored) {
                }
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        render(bg, fi, fs, fe, ferr, fart);
                    }
                });
            }
        }).start();
    }

    /** 后台取 stream/list，多音轨时亮起详情页「♪ 音轨」按钮。 */
    private void loadAudioStreams(final String probeGuid) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                JSONArray as = null;
                try {
                    JSONObject st = Api.streams(probeGuid);
                    as = st == null ? null : st.optJSONArray("audio_streams");
                } catch (Throwable ignored) {
                }
                final JSONArray fas = as;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (fas != null && fas.length() > 1 && audioBtn != null) {
                            audioStreams = fas;
                            audioBtn.setVisibility(View.VISIBLE);
                        }
                    }
                });
            }
        }).start();
    }

    /** 详情页音轨浮层：对齐播放器里的音轨面板，选中写入 PlayerActivity.preferAudio。 */
    private void showAudioPicker() {
        if (audioPanel != null) {
            ((ViewGroup) audioPanel.getParent()).removeView(audioPanel);
            audioPanel = null;
            return;
        }
        if (audioStreams == null || audioStreams.length() == 0) return;
        android.widget.LinearLayout p = new android.widget.LinearLayout(this);
        p.setOrientation(android.widget.LinearLayout.VERTICAL);
        p.setBackground(Ui.round(0xF2101216, Ui.dp(this, 14)));
        p.setPadding(Ui.dp(this, 18), Ui.dp(this, 14), Ui.dp(this, 18), Ui.dp(this, 14));
        p.addView(Ui.text(this, "音轨（起播时生效）", 13f, Ui.TEXT, true));
        String cur = PlayerActivity.preferAudio;
        for (int i = 0; i < audioStreams.length(); i++) {
            final JSONObject a = audioStreams.optJSONObject(i);
            if (a == null) continue;
            final String g = a.optString("guid");
            StringBuilder lb = new StringBuilder();
            String lang = a.optString("language", a.optString("language_tag", ""));
            String title = a.optString("title", a.optString("display_title", ""));
            if (title.length() > 0) lb.append(title);
            else if (lang.length() > 0) {
                lb.append(lang.equalsIgnoreCase("chi") || lang.equalsIgnoreCase("zho") ? "中文" :
                        lang.equalsIgnoreCase("eng") ? "英语" : lang);
            } else lb.append("音轨 ").append(i + 1);
            String codec = a.optString("codec", a.optString("codec_name", ""));
            String ch = a.optString("channels", "");
            String profile = a.optString("profile", "");
            StringBuilder extra = new StringBuilder();
            if (codec.length() > 0) extra.append(codec);
            if (profile.length() > 0) {
                if (extra.length() > 0) extra.append(' ');
                extra.append(profile);
            }
            if (ch.length() > 0 && !"0".equals(ch)) {
                if (extra.length() > 0) extra.append(" · ");
                extra.append(ch).append("声道");
            }
            if (extra.length() > 0) lb.append("  ·  ").append(extra);
            final boolean active = g.equals(cur);
            TextView row = Ui.text(this, (active ? "● " : "○ ") + lb, 13f,
                    active ? 0xFF4DA3FF : Ui.TEXT, false);
            row.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
            row.setBackground(Ui.round(0x00000000, Ui.dp(this, 8)));
            row.setFocusable(true);
            row.setClickable(true);
            row.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean has) {
                    v.setBackground(Ui.round(has ? 0x26FFFFFF : 0x00000000, Ui.dp(DetailActivity.this, 8)));
                }
            });
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    PlayerActivity.preferAudio = g;
                    closeAudioPanel();
                    toast("已选择音轨，播放时生效");
                }
            });
            p.addView(row);
        }
        audioPanel = p;
        // 靠下方居中浮层，遥控器焦点直接落到当前选中行
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                Ui.dp(this, 420), android.widget.FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER;
        ((ViewGroup) getWindow().getDecorView()).addView(p, lp);
        p.post(new Runnable() {
            @Override
            public void run() {
                View first = p.getChildAt(1);
                if (first != null) first.requestFocus();
            }
        });
    }

    private void closeAudioPanel() {
        if (audioPanel != null && audioPanel.getParent() instanceof ViewGroup) {
            ((ViewGroup) audioPanel.getParent()).removeView(audioPanel);
        }
        audioPanel = null;
        if (playBtn != null) playBtn.requestFocus();
    }

    private JSONArray safeEps(String g) {
        if (g == null || g.length() == 0) return null;
        try {
            return Api.episodes(g);
        } catch (Throwable t) {
            android.util.Log.e("fntv", "eps " + g + " failed: " + t, t);
            return null;
        }
    }

    private JSONArray safeSeasons(String g) {
        if (g == null || g.length() == 0) return null;
        try {
            return Api.seasons(g);
        } catch (Throwable t) {
            return null;
        }
    }

    private JSONObject safeItem(String g) {
        if (g == null || g.length() == 0) return null;
        try {
            return Api.item(g);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 把一条 item 的竖海报 + 背景摘出来（Episode 不允许走这里）。 */
    private static JSONObject artOf(JSONObject o) {
        JSONObject a = new JSONObject();
        try {
            if (o == null) {
                a.put("poster", "");
                a.put("backdrop", "");
                return a;
            }
            String p = o.optString("posters");
            if (p.length() == 0) p = o.optString("poster");
            a.put("poster", p);
            a.put("pw", o.optInt("poster_width", 0));
            a.put("ph", o.optInt("poster_height", 0));
            String b = o.optString("backdrops");
            if (b.length() == 0) b = p;
            a.put("backdrop", b);
        } catch (Throwable ignored) {
        }
        return a;
    }

    private void render(final ImageView bg, JSONObject item, JSONArray sea, JSONArray eps, String err, JSONObject art) {
        body.removeAllViews();
        if (err != null || item == null) {
            if (loadRetry < 1) {
                // 首次进入偶发失败（首页并发/网络抖动）：自动重拉一次，等于替用户做了「返回再进」
                loadRetry++;
                body.addView(Ui.text(this, "加载中，正在重试…", 14f, Ui.TEXT2, false));
                ui.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (!isFinishing()) load(bg);
                    }
                }, 800);
                return;
            }
            if (err != null) {
                body.addView(Ui.text(this, "加载失败：" + err, 14f, Ui.TEXT2, false));
            } else {
                body.addView(Ui.text(this, "没有拿到条目信息", 14f, Ui.TEXT2, false));
            }
            return;
        }
        loadRetry = 0;
        ancestorName = item.optString("ancestor_name");
        curEpGuid = "Episode".equals(item.optString("type")) ? item.optString("guid") : null;
        curEpTitle = "Episode".equals(item.optString("type")) ? item.optString("title") : null;
        curEpNum = curEpGuid == null ? -1 : epNumOf(curEpGuid, eps);
        calcFirstEp(eps);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        body.addView(row);
        // 侧栏海报：按海报真实宽高比定容器尺寸，配合 FIT_CENTER 做到「完整显示、不裁剪、几乎不留边」。
        // 之前是固定 240×280 + CENTER_CROP，比例(0.857)比海报(约0.72)更宽，裁掉了上下两截。
        int pinW = 196;
        int pinH = 296;
        boolean posterWide = false;
        try {
            int pw = art == null ? 0 : art.optInt("pw", 0);
            int ph = art == null ? 0 : art.optInt("ph", 0);
            if (pw > 0 && ph > 0) {
                float pr = (float) pw / (float) ph;
                if (pr <= 0.95f) {
                    // 竖版海报：容器贴着图片比例，完整显示不裁边
                    pinH = Math.min(296, Math.round(pinW / pr));
                } else {
                    // 横图/方图（例如进来的是单集，poster 是 16:9 剧照）：仍按竖框裁切填充，别留大黑边
                    posterWide = true;
                }
            }
        } catch (Throwable ignored) {
        }
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        // 与右侧海报等高，剩余高度用来把按钮行往下吸（见下面的 spacer）
        col.setMinimumHeight(Ui.dp(this, Math.min(280, pinH)));
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout posterCol = new LinearLayout(this);
        posterCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Ui.dp(this, pinW), -2);
        plp.leftMargin = Ui.dp(this, 32);
        plp.topMargin = Ui.dp(this, 0);
        row.addView(posterCol, plp);
        FrameLayout pf = new FrameLayout(this);
        pf.setBackground(Ui.round(Ui.PLACE, Ui.dp(this, 6)));
        String artTitle = item.optString("tv_title").trim();
        if (artTitle.length() == 0) artTitle = item.optString("title");
        if (artTitle.length() == 0) artTitle = title0;
        if (artTitle.length() > 0) {
            TextView aph = Ui.text(this, artTitle.substring(0, 1), 48f, 0x66FFFFFF, true);
            aph.setGravity(Gravity.CENTER);
            pf.addView(aph, new FrameLayout.LayoutParams(-1, -1));
        }
        ImageView pin = new ImageView(this);
        // 竖版海报用 FIT_CENTER：按原图比例完整缩放，不裁边；横图用 CENTER_CROP 填满
        pin.setScaleType(posterWide ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
        pf.addView(pin, new FrameLayout.LayoutParams(-1, -1));
        posterCol.addView(pf, new LinearLayout.LayoutParams(Ui.dp(this, pinW), Ui.dp(this, pinH)));
        String pp = art == null ? "" : art.optString("poster");
        if (pp.length() > 0) ImageLoader.load(Api.imgUrl(pp, 400), pin, 400);
        String title = item.optString("tv_title").trim();
        if (title.length() == 0) title = item.optString("title");
        if (title.length() == 0) title = title0;
        title0 = title;

        // 面包屑
        TextView crumb = Ui.text(this,
                (ancestorName.length() > 0 ? ancestorName + "  ·  " : "") + title, 11f, Ui.TEXT3, false);
        col.addView(crumb);

        // 标题
        TextView t = Ui.text(this, title, 26f, Ui.TEXT, true);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(0, Ui.dp(this, 6), 0, 0);
        col.addView(t);

        // 徽章
        LinearLayout badges = new LinearLayout(this);
        badges.setOrientation(LinearLayout.HORIZONTAL);
        badges.setPadding(0, Ui.dp(this, 10), 0, 0);
        JSONObject ms = item.optJSONObject("media_stream");
        if (ms != null) {
            addBadges(badges, ms.optJSONArray("resolutions"));
            addBadges(badges, ms.optJSONArray("color_range_type"));
            addBadges(badges, ms.optJSONArray("audio_type"));
        }
        if (badges.getChildCount() > 0) col.addView(badges);

        // meta
        TextView meta = Ui.text(this, metaOf(item), 12f, Ui.TEXT2, false);
        meta.setPadding(0, Ui.dp(this, 8), 0, 0);
        col.addView(meta);

        // 简介（扩展/在线条目的 overview 会带 <p> 等 HTML，先洗成纯文本）
        String ov = stripHtml(item.optString("overview"));
        if (ov.length() > 0) {
            // 简介默认全文；但超过 6 行时截断（带省略号）——4.3 屏只有 540dp 高，
            // 7 行以上的超长简介会把底部选集卡挤出屏幕（1.32 凡人修仙传实测出屏 14dp）。
            TextView d = Ui.text(this, ov, 15f, Ui.TEXT2, false);
            // Ui.text 默认单行+省略号，必须显式取消，否则多长都只显示一行
            d.setSingleLine(false);
            d.setMaxLines(6);
            d.setEllipsize(TextUtils.TruncateAt.END);
            d.setLineSpacing(Ui.dp(this, 7), 1f);
            d.setPadding(0, Ui.dp(this, 8), Ui.dp(this, 4), 0);
            col.addView(d);
        }

        // 弹性间隔：简介写完后剩下的高度都留在这里，按钮行就会贴到海报底部，
        // 而不是挤在顶部、下面拖一大片空白
        View gap = new View(this);
        col.addView(gap, new LinearLayout.LayoutParams(-1, 0, 1f));

        // 按钮行
        LinearLayout acts = new LinearLayout(this);
        acts.setOrientation(LinearLayout.HORIZONTAL);
        acts.setGravity(Gravity.CENTER_VERTICAL);
        acts.setPadding(0, Ui.dp(this, 20), 0, 0);

        // 默认播放目标：有观看进度 → 续播那一集；没有进度 → 第一集。
        // 以前直接用首页卡片带进来的那一集（列表里常常是最新一集，比如第 12 集），
        // 所以没看过的剧，播放按钮会显示「播放 第12集」而不是第 1 集（2026-12-03 用户反馈）。
        firstPlayable = firstEpGuid != null && firstEpGuid.length() > 0 ? firstEpGuid
                : (curEpGuid != null && curEpGuid.length() > 0 ? curEpGuid : guid);
        // play/list 通常比 item+episode 两个请求快，续播信息可能已经到了；没到就先用「播放 第N集」
        final TextView play = pill("▶  播放", 13f, 0xE6FFFFFF, 0xFF101114, Ui.dp(this, 92), Ui.dp(this, 32));
        play.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        play.setLayoutParams(new LinearLayout.LayoutParams(-2, Ui.dp(this, 32)));
        playBtn = play;
        updatePlayBtnLabel();
        play.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playFromButton();
            }
        });
        acts.addView(play);

        TextView fav = pill("♡", 15f, 0x26FFFFFF, Ui.TEXT, Ui.dp(this, 32), Ui.dp(this, 32));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32));
        flp.leftMargin = Ui.dp(this, 8);
        fav.setLayoutParams(flp);
        fav.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        String msg;
                        try {
                            msg = Api.toggleFavorite(guid) ? "已加入收藏" : "已取消收藏";
                        } catch (Throwable t) {
                            msg = "收藏失败：" + t.getMessage();
                        }
                        final String m = msg;
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                toast(m);
                            }
                        });
                    }
                }).start();
            }
        });
        acts.addView(fav);

        // 「标记已看/未看」：圆形图标按钮（眼睛+勾），对齐飞牛原版样式
        final FrameLayout watched = new FrameLayout(this);
        watched.setFocusable(true);
        watched.setClickable(true);
        watched.setBackground(Ui.round(0x26FFFFFF, Ui.dp(this, 16)));
        watchedIcon = new ImageView(this);
        watchedIcon.setImageDrawable(Icons.icon(this, Icons.EYE_CHECK, Ui.dp(this, 18),
                isWatched() ? 0xFF4DA3FF : Ui.TEXT2));
        watched.addView(watchedIcon, new FrameLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18), Gravity.CENTER));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32));
        wlp.leftMargin = Ui.dp(this, 8);
        watched.setLayoutParams(wlp);
        watched.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                v.setBackground(Ui.round(has ? 0xFFFFFFFF : 0x26FFFFFF, Ui.dp(DetailActivity.this, 16)));
                watchedIcon.setImageDrawable(Icons.icon(DetailActivity.this, Icons.EYE_CHECK,
                        Ui.dp(DetailActivity.this, 18),
                        has ? 0xFF101114 : (isWatched() ? 0xFF4DA3FF : Ui.TEXT2)));
            }
        });
        watched.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleWatched();
            }
        });
        acts.addView(watched);

        // 「音轨」胶囊：多音轨片源才显示。详情页预选音轨 → PlayerActivity.preferAudio 带进播放器。
        // 官方飞牛TV 把音轨/清晰度选择放在详情页起播前，这里对齐这个行为（2026-12-23）。
        audioBtn = pill("♪  音轨", 12f, 0x26FFFFFF, Ui.TEXT, Ui.dp(this, 76), Ui.dp(this, 32));
        LinearLayout.LayoutParams alp2 = new LinearLayout.LayoutParams(Ui.dp(this, 76), Ui.dp(this, 32));
        alp2.leftMargin = Ui.dp(this, 8);
        audioBtn.setLayoutParams(alp2);
        audioBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAudioPicker();
            }
        });
        acts.addView(audioBtn);
        audioBtn.setVisibility(View.GONE);   // 拿到 audio_streams 且 >1 条时才放开
        col.addView(acts);

        // 季切换
        int activeSeason = 0;
        if (sea != null && eps != null && curEpGuid != null) {
            for (int i = 0; i < sea.length(); i++) {
                JSONObject sc = sea.optJSONObject(i);
                if (sc == null) continue;
                if (sc.optString("guid").equals(item.optString("parent_guid"))) {
                    activeSeason = i;
                    break;
                }
            }
        }
        if (sea != null && sea.length() > 1) {
            LinearLayout chips = new LinearLayout(this);
            chips.setOrientation(LinearLayout.HORIZONTAL);
            chips.setPadding(0, Ui.dp(this, 14), 0, 0);
            for (int i = 0; i < sea.length(); i++) {
                final JSONObject s = sea.optJSONObject(i);
                if (s == null) continue;
                final String sg = s.optString("guid");
                String name = s.optString("title");
                if (name.length() == 0) name = "第 " + s.optInt("season_number", i + 1) + " 季";
                TextView chip = chipTag(name, i == activeSeason);
                chips.addView(chip);
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        seasonGuid = sg;
                        loadEpisodes(sg);
                    }
                });
            }
            col.addView(chips);
            seasonGuid = sea.optJSONObject(activeSeason) == null ? guid
                    : sea.optJSONObject(activeSeason).optString("guid");
        }

        // 选集：原来在左侧栏里，用户要求挪到底部（原「更多」的位置）并放大
        epBox = new LinearLayout(this);
        epBox.setOrientation(LinearLayout.VERTICAL);
        epBox.setPadding(0, Ui.dp(this, 6), 0, 0);
        body.addView(epBox);
        fillEps(eps);

        // 背景图
        String bgPath = art == null ? "" : art.optString("backdrop");
        if (bgPath.length() > 0) {
            ImageLoader.load(Api.imgUrl(bgPath, 960), bg, 960);
        }

        // 进详情页就把焦点放在「播放」上，否则焦点可能停在无 click 的 view 上，按确定没反应
        if (playBtn != null) {
            playBtn.post(new Runnable() {
                @Override
                public void run() {
                    playBtn.requestFocus();
                }
            });
        }

        // 音轨预选：render 里已算好 resumeGuid/firstEpGuid，然后再后台探测 stream/list 的音轨（慢接口）
        String probe = resumeGuid != null && resumeGuid.length() > 0
                ? resumeGuid : (firstEpGuid != null && firstEpGuid.length() > 0 ? firstEpGuid : guid);
        loadAudioStreams(probe);
    }

    private void fillEps(JSONArray eps) {
        if (epBox == null) return;
        epBox.removeAllViews();
        epNums.clear();
        epByGuid.clear();
        rangeChips.clear();
        epCards.clear();
        rangeActive = 0;
        rangeFocusIdx = -1;
        rangeShownActive = -1;
        maxEpAll = 0;
        if (eps == null || eps.length() == 0) return;
        // 集数序列（用于区间跳转定位）+ guid→集号 映射（避免每次线性扫全集）
        int maxEp = 0;
        for (int i = 0; i < eps.length(); i++) {
            JSONObject e = eps.optJSONObject(i);
            if (e == null) continue;
            int n = e.optInt("episode_number", i + 1);
            epNums.add(n);
            epByGuid.put(e.optString("guid"), n);
            if (n > maxEp) maxEp = n;
        }
        maxEpAll = maxEp;
        epAll = eps;
        calcFirstEp(eps);
        // 切季/首次加载：旧进度不属于这一季就清掉，再按 /play/list 重新匹配
        if (resumeGuid.length() > 0 && epNumOf(resumeGuid) < 0) {
            resumeGuid = "";
            resumeEp = -1;
            resumeTs = 0;
            resumeDur = 0;
        }
        android.util.Log.i("fntv", "fillEps n=" + eps.length() + " nums=" + (epNums.isEmpty() ? "-" : epNums.get(0) + ".." + epNums.get(epNums.size() - 1)) + " max=" + maxEp);
        // 几百集的剧：给一排「1-30 / 31-60 / …」快速跳转，正好填在按钮和选集之间的空当
        if (maxEp > 30) {
            epBox.addView(rangeBar(maxEp));
        }
        TextView head = Ui.text(this, "选集", 16f, Ui.TEXT, true);
        head.setPadding(0, Ui.dp(this, 2), 0, 0);
        epBox.addView(head);
        epHost = new LinearLayout(this);
        epHost.setOrientation(LinearLayout.VERTICAL);
        epBox.addView(epHost);
        // 只渲染当前区间：哆啦A梦 2446 集，一次全建卡片会把 4.3 的堆直接撑爆。
        // 续播进来时（比如第 45 集）直接落在它所在的区间，而不是永远从第 1 集那段开始。
        int from = 1;
        if (curEpNum > 30) from = ((curEpNum - 1) / 30) * 30 + 1;
        showRange(from, Math.min(from + 29, maxEp));
        // 选集卡建完后，按 /play/list 匹配本剧进度（同一部剧的其他集也要能续播）
        applyResumeBest(matchResume(playListCache, epByGuid, title0, guid));
        updatePlayBtnLabel();
    }

    /** 当前区间里最后一个集号（1-30 段就是 30，末段可能更小）。 */
    private int maxEpNum() {
        return maxEpAll;
    }

    /** 只渲染 [from,to] 集数范围内的卡片（最多 30 张）。 */
    private void showRange(int from, int to) {
        showRange(from, to, -1);
    }

    /**
     * 渲染 [from,to] 并可选地把焦点放到 focusEp 那一集。
     * 之所以要能「跨区间接续」：用户希望从第 30 集一路按右就到 31、32，
     * 不必先点上面的 31-60 区间条（2026-12-02 反馈）。
     */
    private void showRange(int from, int to, final int focusEp) {
        if (epHost == null || epAll == null) return;
        rangeFrom = from;
        rangeTo = to;
        epHost.removeAllViews();
        epHs = null;
        int startIdx = -1, endIdx = -1;
        for (int i = 0; i < epNums.size(); i++) {
            int n = epNums.get(i);
            if (n >= from && n <= to) {
                if (startIdx < 0) startIdx = i;
                endIdx = i;
            }
        }
        if (startIdx < 0) return;
        rangeStartIdx = startIdx;
        rangeEndIdx = endIdx;
        rangeActive = Math.max(0, (from - 1) / 30);
        final java.util.List<View> cards = new java.util.ArrayList<View>();
        final java.util.List<ImageView> ivs = new java.util.ArrayList<ImageView>();
        final java.util.List<String> urls = new java.util.ArrayList<String>();
        EpScroll hs = new EpScroll(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipChildren(false);
        hs.setClipToPadding(false);
        hs.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Ui.dp(this, 8), 0, 0);
        final java.util.HashMap<Integer, View> byNum = new java.util.HashMap<Integer, View>();
        for (int i = startIdx; i <= endIdx; i++) {
            JSONObject e = epAll.optJSONObject(i);
            if (e == null) continue;
            View c = epCard(e, i, ivs, urls);
            cards.add(c);
            row.addView(c);
            byNum.put(epNums.get(i), c);
        }
        hs.bind(cards, ivs, urls);
        hs.addView(row);
        epHost.addView(hs);
        epHs = hs;
        hs.post(new Runnable() {
            @Override
            public void run() {
                if (epHs instanceof EpScroll) ((EpScroll) epHs).loadVisible();
            }
        });
        refreshRangeChips();
        if (focusEp > 0) {
            final View target = byNum.get(focusEp);
            if (target != null) {
                hs.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        target.requestFocus();
                        if (epHs != null) {
                            // 焦点卡贴到可视区最左边，接续感更自然
                            epHs.smoothScrollTo(target.getLeft() - Ui.dp(DetailActivity.this, 4), 0);
                        }
                    }
                }, 60);
            }
        }
    }

    /** 选集区间条：每 30 集一个按钮，点了就把选集横滚到那一集。 */
    private View rangeBar(final int maxEp) {
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        // 关键：容器自己不能抢焦点，否则遥控器停在容器上、按确定什么都不发生
        hs.setFocusable(false);
        hs.setDescendantFocusability(android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipChildren(false);
        hs.setClipToPadding(false);
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        for (int start = 1; start <= maxEp; start += 30) {
            final int from = start;
            final int to = Math.min(start + 29, maxEp);
            final int idx = rangeChips.size();
            // 用 FrameLayout 壳做焦点载体（TextView 直接 setFocusable 在这套层级里拿不到焦点），
            // 和选集卡一致，遥控器才能停在区间上。
            FrameLayout chip = new FrameLayout(this);
            chip.setFocusable(true);
            chip.setClickable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 76), Ui.dp(this, 30));
            lp.rightMargin = Ui.dp(this, 8);
            chip.setLayoutParams(lp);
            chip.setBackground(Ui.round(0x14FFFFFF, 6));
            TextView chipTxt = Ui.text(this, from + "-" + to, 11f, Ui.TEXT2, false);
            chipTxt.setGravity(Gravity.CENTER);
            chip.addView(chipTxt, new FrameLayout.LayoutParams(-1, -1));
            chip.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean has) {
                    refreshRangeChips();
                }
            });
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    rangeActive = idx;
                    refreshRangeChips();
                    showRange(from, to);
                    // 切完区间把焦点交给这一区间的第一张卡，遥控器不用再往回摸
                    if (epHost != null && epHost.getChildCount() > 0) {
                        View hs = epHost.getChildAt(0);
                        if (hs instanceof android.view.ViewGroup) {
                            android.view.ViewGroup g = (android.view.ViewGroup) hs;
                            if (g.getChildCount() > 0 && g.getChildAt(0) instanceof android.view.ViewGroup) {
                                android.view.ViewGroup row2 = (android.view.ViewGroup) g.getChildAt(0);
                                if (row2.getChildCount() > 0) row2.getChildAt(0).requestFocus();
                            }
                        }
                    }
                }
            });
            chip.setId(1000 + idx);
            rangeChips.add(chip);
            bar.addView(chip);
        }
        if (!rangeChips.isEmpty()) {
            rangeChips.get(0).setBackground(Ui.round(0x402F7BFF, 6));
        }
        hs.addView(bar);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, Ui.dp(this, 0), 0, Ui.dp(this, 2));
        wrap.addView(hs);
        return wrap;
    }

    /** 刷新区间按钮底色：只改「旧焦点 / 新焦点 / 旧选中 / 新选中」这几个 chip，不再全量重建 Drawable。 */
    private void refreshRangeChips() {
        int focused = -1;
        for (int i = 0; i < rangeChips.size(); i++) {
            if (rangeChips.get(i).isFocused()) { focused = i; break; }
        }
        if (focused == rangeFocusIdx && rangeActive == rangeShownActive) return;
        int[] todo = {rangeFocusIdx, focused, rangeShownActive, rangeActive};
        rangeFocusIdx = focused;
        rangeShownActive = rangeActive;
        for (int k = 0; k < todo.length; k++) {
            int i = todo[k];
            if (i < 0 || i >= rangeChips.size()) continue;
            FrameLayout c = rangeChips.get(i);
            boolean f = i == focused;
            int color = f ? 0x552F7BFF : (i == rangeActive ? 0x402F7BFF : 0x14FFFFFF);
            c.setBackground(Ui.round(color, 6));
            c.setForeground(f ? Ui.round(0x002F7BFF, Ui.dp(this, 6), Ui.dp(this, 2), 0xFF2F7BFF) : null);
        }
    }

    private void loadEpisodes(final String sg) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                JSONArray eps = null;
                try {
                    eps = Api.episodes(sg);
                } catch (Throwable ignored) {
                }
                final JSONArray fe = eps;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        fillEps(fe);
                    }
                });
            }
        }).start();
    }

    /**
     * 选集横滚容器：只给「看得见的那几张」加载剧照。
     * 4.3 堆只有 96MB，像凡人修仙传 202 集如果一次全加载（202 × 0.3MB ≈ 46MB）必 OOM，
     * 表现就是详情页只剩简介、选集整块不见（2026-11-30 实测）。
     */
    static class EpScroll extends android.widget.HorizontalScrollView {
        private java.util.List<View> cards;
        private java.util.List<ImageView> ivs;
        private java.util.List<String> urls;
        private boolean[] loaded;

        EpScroll(android.content.Context c) {
            super(c);
        }

        void bind(java.util.List<View> cards, java.util.List<ImageView> ivs, java.util.List<String> urls) {
            this.cards = cards;
            this.ivs = ivs;
            this.urls = urls;
            this.loaded = new boolean[cards.size()];
        }

        void loadVisible() {
            if (cards == null || getWidth() == 0) return;
            int pw = getWidth();
            int sx = getScrollX();
            for (int i = 0; i < cards.size(); i++) {
                if (loaded[i]) continue;
                View c = cards.get(i);
                int left = c.getLeft();
                int right = left + c.getWidth();
                // 多加载左右各一屏，滚动时不用等
                if (right < sx - pw || left > sx + 2 * pw) continue;
                loaded[i] = true;
                String u = urls.get(i);
                if (u != null && u.length() > 0) ImageLoader.load(u, ivs.get(i), 256);
            }
        }

        @Override
        protected void onScrollChanged(int l, int t, int oldl, int oldt) {
            super.onScrollChanged(l, t, oldl, oldt);
            loadVisible();
        }
    }

    private View epCard(final JSONObject e, int idx, java.util.List<ImageView> ivs, java.util.List<String> urls) {
        // 外层壳：焦点描边画在 foreground 上，否则会被图片的不透明背景盖住（只露出下半截）
        FrameLayout wrap = new FrameLayout(this);
        wrap.setFocusable(true);
        wrap.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 196), -2);
        lp.rightMargin = Ui.dp(this, 12);
        wrap.setLayoutParams(lp);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(card, new FrameLayout.LayoutParams(-1, -2));

        FrameLayout fr = new FrameLayout(this);
        fr.setBackground(Ui.round(Ui.PLACE, Ui.dp(this, 4)));
        // 集数垫底：个别集的剧照在老电视上解不出来时，露出「第122集」而不是一个灰块
        int num0 = e.optInt("episode_number", idx + 1);
        TextView phNum = Ui.text(this, "第" + num0 + "集", 17f, 0x66FFFFFF, false);
        phNum.setGravity(Gravity.CENTER);
        fr.addView(phNum, new FrameLayout.LayoutParams(-1, -1));
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        fr.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        card.addView(fr, new LinearLayout.LayoutParams(Ui.dp(this, 196), Ui.dp(this, 110)));

        String p = e.optString("posters");
        if (p.length() == 0) p = e.optString("poster");
        ivs.add(iv);
        urls.add(p.length() > 0 ? Api.imgUrl(p, 256) : "");

        String name = e.optString("title").trim();
        int num = num0;
        String cap = "第 " + num + " 集";
        if (name.length() > 0) cap = cap + "  " + name;
        TextView lbl = Ui.text(this, cap, 13f, Ui.TEXT, false);
        lbl.setSingleLine(true);
        lbl.setEllipsize(TextUtils.TruncateAt.END);
        lbl.setPadding(Ui.dp(this, 5), Ui.dp(this, 2), Ui.dp(this, 5), Ui.dp(this, 4));
        lbl.setBackground(Ui.scrim(this, 4));
        fr.addView(lbl, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        final String g = e.optString("guid");
        final String tt = e.optString("title");
        epCards.put(g, wrap);
        // 这一集就是上次看到一半的那一集：常驻高亮 + 底部进度条
        if (g.equals(resumeGuid)) decorateCur(wrap, resumeTs, resumeDur);
        // 跨区间接续：焦点停在本段最后一集时按「右」直接进下一段（30→31），
        // 不用先跑上去点区间条；第一张按「左」同理回到上一段的最后一集。
        wrap.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, android.view.KeyEvent ev) {
                if (ev.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
                    int max = maxEpNum();
                    if (idx >= rangeEndIdx && rangeTo < max) {
                        int from = rangeTo + 1;
                        showRange(from, Math.min(from + 29, max), from);
                        return true;
                    }
                } else if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT) {
                    if (idx <= rangeStartIdx && rangeFrom > 1) {
                        int to = rangeFrom - 1;
                        showRange(Math.max(1, to - 29), to, to);
                        return true;
                    }
                }
                return false;
            }
        });
        wrap.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                ((FrameLayout) v).setForeground(has
                        ? Ui.round(0x332F7BFF, Ui.dp(DetailActivity.this, 5),
                        Ui.dp(DetailActivity.this, 2), 0xFF2F7BFF)
                        : null);
            }
        });
        wrap.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                play(g, tt, false);
            }
        });
        return wrap;
    }

    /**
     * 返回首页。不能只靠 finish()：老电视内存紧，首页常被系统回收掉，
     * 这时 finish() 会直接掉到桌面，用户以为「App 退出了」。
     */
    private void goHome() {
        android.content.Intent i = new android.content.Intent(this, HomeActivity.class);
        i.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
        finish();
    }

    @Override
    public boolean onKeyDown(int code, android.view.KeyEvent e) {
        if (code == android.view.KeyEvent.KEYCODE_BACK) {
            // 音轨浮层开着 → 先关浮层
            if (audioPanel != null) {
                closeAudioPanel();
                return true;
            }
            // 从媒体库进来的回库页（LibActivity 还在 back stack 上）；从首页进来的回首页
            if (fromLib) {
                finish();
            } else {
                goHome();
            }
            return true;
        }
        return super.onKeyDown(code, e);
    }

    private void addBadges(LinearLayout box, JSONArray arr) {
        if (arr == null) return;
        for (int i = 0; i < arr.length() && i < 2; i++) {
            String s = arr.optString(i);
            if (s.length() == 0) continue;
            TextView t = new TextView(this);
            t.setText(s.toUpperCase(java.util.Locale.ROOT).replace("_", " "));
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
            t.setTextColor(0xD9FFFFFF);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setBackground(Ui.round(0x26FFFFFF, Ui.dp(this, 3), Ui.dp(this, 1), 0x4DFFFFFF));
            t.setPadding(Ui.dp(this, 6), Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 2));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = Ui.dp(this, 6);
            box.addView(t, lp);
        }
    }

    private TextView chipTag(String label, boolean active) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        t.setTextColor(active ? 0xFF101114 : Ui.TEXT2);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setBackground(Ui.round(active ? 0xFFFFFFFF : 0x26FFFFFF, Ui.dp(this, 12)));
        t.setPadding(Ui.dp(this, 14), Ui.dp(this, 4), Ui.dp(this, 14), Ui.dp(this, 4));
        t.setFocusable(true);
        t.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = Ui.dp(this, 8);
        t.setLayoutParams(lp);
        final boolean a = active;
        t.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                if (has) {
                    v.setBackground(Ui.round(0xFF2F7BFF, Ui.dp(DetailActivity.this, 12)));
                    ((TextView) v).setTextColor(0xFFFFFFFF);
                } else if (a) {
                    v.setBackground(Ui.round(0xFFFFFFFF, Ui.dp(DetailActivity.this, 12)));
                    ((TextView) v).setTextColor(0xFF101114);
                } else {
                    v.setBackground(Ui.round(0x26FFFFFF, Ui.dp(DetailActivity.this, 12)));
                    ((TextView) v).setTextColor(Ui.TEXT2);
                }
            }
        });
        return t;
    }

    private TextView pill(String label, float sp, int bg, int fg, int w, int h) {
        final TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(fg);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setBackground(Ui.round(bg, h / 2));
        t.setFocusable(true);
        t.setClickable(true);
        t.setLayoutParams(new LinearLayout.LayoutParams(w, h));
        t.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                v.setBackground(Ui.round(has ? 0xFF2F7BFF : 0xE6FFFFFF, v.getHeight() / 2));
                ((TextView) v).setTextColor(has ? 0xFFFFFFFF : 0xFF101114);
            }
        });
        return t;
    }

    private String metaOf(JSONObject o) {
        StringBuilder sb = new StringBuilder();
        String d = o.optString("release_date");
        if (d.length() >= 4) sb.append(d.substring(0, 4));
        int rt = o.optInt("runtime", 0);
        if (rt > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(rt).append(" 分钟");
        }
        JSONArray cs = o.optJSONArray("production_countries");
        if (cs != null && cs.length() > 0) {
            String c = countryName(cs.optString(0));
            if (c.length() > 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(c);
            }
        }
        double v = o.optDouble("vote_average", 0);
        if (v > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("★").append(String.format(java.util.Locale.US, "%.1f", v));
        }
        int seasons = o.optInt("local_number_of_seasons", 0);
        if (seasons > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(seasons).append(" 季");
        }
        return sb.toString();
    }

    static String countryName(String code) {
        if (code == null) return "";
        if ("CN".equals(code)) return "中国";
        if ("HK".equals(code)) return "中国香港";
        if ("TW".equals(code)) return "中国台湾";
        if ("JP".equals(code)) return "日本";
        if ("KR".equals(code)) return "韩国";
        if ("US".equals(code)) return "美国";
        if ("BR".equals(code)) return "巴西";
        if ("IN".equals(code)) return "印度";
        if ("TH".equals(code)) return "泰国";
        if ("CA".equals(code)) return "加拿大";
        if ("AU".equals(code)) return "澳大利亚";
        if ("RU".equals(code)) return "俄罗斯";
        if ("IT".equals(code)) return "意大利";
        if ("ES".equals(code)) return "西班牙";
        if ("GB".equals(code)) return "英国";
        if ("FR".equals(code)) return "法国";
        if ("DE".equals(code)) return "德国";
        return code;
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    /** 从选集数组里查某一集的集号 */
    static int epNumOf(String g, JSONArray eps) {
        if (g == null || eps == null) return -1;
        for (int i = 0; i < eps.length(); i++) {
            JSONObject e = eps.optJSONObject(i);
            if (e != null && g.equals(e.optString("guid"))) return e.optInt("episode_number", i + 1);
        }
        return -1;
    }

    /** 用 guid→集号 映射查集号（O(1)）。 */
    private int epNumOf(String g) {
        if (g == null) return -1;
        Integer n = epByGuid.get(g);
        return n == null ? -1 : n;
    }

    /**
     * 续播信息：从 /play/list（首页「继续观看」用的同一个接口）里找 ts 和总时长。
     * 优先匹配「当前 guid」，匹配不到就按同一部剧匹配（同一季的集、或 tv_title 相同）——
     * 否则从普通剧集卡片进来（guid 是最新一集）永远匹配不上以前看的那一集。
     */
    @Override
    protected void onResume() {
        super.onResume();
        // 从播放器退回来时，播放器刚把真实位置写进静态字段。先用它立刻刷新按钮和进度条，
        // 否则 playBtn 还停在本页打开那一刻的旧进度，再点播放就从头播（2026-12-03 用户反馈）。
        // 注意：播放的可能不是进页时那一集（没进度时默认播第一集），所以还要判断是不是本剧的集。
        boolean fresh = PlayerActivity.exitGuid != null
                && (PlayerActivity.exitGuid.equals(guid) || epNumOf(PlayerActivity.exitGuid) > 0);
        if (fresh) {
            resumeGuid = PlayerActivity.exitGuid;
            resumeTs = PlayerActivity.exitTs;
            if (PlayerActivity.exitDur > 0) resumeDur = PlayerActivity.exitDur;
            int n = epNumOf(resumeGuid);
            if (n > 0) resumeEp = n;
            PlayerActivity.exitGuid = null;
            applyResume();
        }
        loadResume();   // 再异步对一次服务端，谁新听谁的
    }

    private void loadResume() {
        if (resumeLoading) return;
        resumeLoading = true;
        final java.util.HashMap<String, Integer> mapSnap = new java.util.HashMap<String, Integer>(epByGuid);
        final String tSnap = title0, gSnap = guid;
        new Thread(new Runnable() {
            @Override
            public void run() {
                JSONArray list = null;
                try {
                    list = Api.playList();
                } catch (Throwable ignored) {
                }
                if (list != null) playListCache = list;
                final JSONObject best = list == null ? null : matchResume(list, mapSnap, tSnap, gSnap);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        resumeLoading = false;
                        applyResumeBest(best);
                        applyResume();
                    }
                });
            }
        }).start();
    }

    /**
     * 从 /play/list 里匹配本剧的观看进度（纯函数，可在后台线程跑）。
     * 顺序：当前 guid 精确命中 → 同一季的集 → tv_title 相同的剧（跨季）。
     */
    private static JSONObject matchResume(JSONArray list, java.util.HashMap<String, Integer> epMap,
                                          String title0, String guid) {
        if (list == null || list.length() == 0) return null;
        JSONObject best = null;
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o == null) continue;
            String g = o.optString("guid");
            if (g.length() == 0) continue;
            if (guid != null && guid.equals(g)) return o;
            if (best == null && epMap.containsKey(g)) best = o;
            if (best == null) {
                String tt = o.optString("tv_title").trim();
                if (tt.length() > 0 && title0.length() > 0 && tt.equals(title0)) best = o;
            }
        }
        return best;
    }

    /** 应用匹配到的观看进度（UI 线程）。已经匹配过、且那一集就在当前季时不覆盖。 */
    private void applyResumeBest(JSONObject best) {
        if (best == null) return;
        if (resumeGuid.length() > 0 && epNumOf(resumeGuid) > 0) return;
        resumeGuid = best.optString("guid");
        resumeTs = best.optInt("ts", 0);
        resumeDur = best.optInt("duration", 0);
        resumeEp = best.optInt("episode_number", 0);
        if (resumeEp <= 0) resumeEp = epNumOf(resumeGuid);
        android.util.Log.i("fntv", "resume matched ep=" + resumeEp + " ts=" + resumeTs + "/" + resumeDur
                + " title=" + best.optString("tv_title"));
    }

    /** 播放按钮文案：有进度显示「继续 第N集」，没进度显示「播放 第1集」。 */
    private void updatePlayBtnLabel() {
        if (playBtn == null) return;
        if (resumeEp > 0) {
            boolean nearEnd = resumeDur > 0 && resumeTs > resumeDur - 30;
            playBtn.setText(nearEnd ? ("▶  播放 第" + resumeEp + "集") : ("▶  继续 第" + resumeEp + "集"));
        } else if (startTs > 0 && curEpNum > 0) {
            // 从「继续观看」进来、play/list 还没回来：先按首页带来的进度显示
            playBtn.setText("▶  继续 第" + curEpNum + "集");
        } else if (firstEpNum > 0) {
            playBtn.setText("▶  播放 第" + firstEpNum + "集");
        } else {
            playBtn.setText("▶  播放");
        }
    }

    /** 算出第一集（按 episode_number 最小，不假设接口顺序）。 */
    private void calcFirstEp(JSONArray eps) {
        firstEpGuid = null;
        firstEpTitle = "";
        firstEpNum = -1;
        if (eps == null) return;
        for (int i = 0; i < eps.length(); i++) {
            JSONObject e = eps.optJSONObject(i);
            if (e == null) continue;
            int n = e.optInt("episode_number", i + 1);
            if (n <= 0) n = i + 1;
            if (firstEpNum < 0 || n < firstEpNum) {
                firstEpNum = n;
                firstEpGuid = e.optString("guid");
                firstEpTitle = e.optString("title");
            }
        }
    }

    private String titleOfEp(String g) {
        if (epAll == null || g == null) return "";
        for (int i = 0; i < epAll.length(); i++) {
            JSONObject e = epAll.optJSONObject(i);
            if (e != null && g.equals(e.optString("guid"))) return e.optString("title");
        }
        return "";
    }

    /** 当前集是否已看完（进度到片尾 30 秒以内）。 */
    private boolean isWatched() {
        return resumeDur > 0 && resumeTs >= resumeDur - 30;
    }

    /** 标记已看/未看：已看=把当前集进度写到片尾，未看=清零。 */
    private void toggleWatched() {
        if (curEpGuid == null || curEpGuid.length() == 0) {
            toast("没有可标记的剧集");
            return;
        }
        final boolean wasWatched = isWatched();
        final int[] durBox = new int[]{resumeDur};
        toast(wasWatched ? "正在取消已看…" : "正在标记已看…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String msg;
                boolean ok = false;
                try {
                    String mediaGuid = "", videoGuid = "";
                    int dur = 0;
                    try {
                        JSONObject st = Api.streams(curEpGuid);
                        JSONArray files = st == null ? null : st.optJSONArray("files");
                        if (files != null && files.length() > 0) {
                            JSONObject f = files.optJSONObject(0);
                            mediaGuid = f.optString("guid");
                            dur = f.optInt("duration", 0);
                            if (dur <= 0) dur = f.optInt("duration_sec", 0);
                        }
                        JSONArray vs = st == null ? null : st.optJSONArray("video_streams");
                        if (vs != null && vs.length() > 0) videoGuid = vs.optJSONObject(0).optString("guid");
                    } catch (Throwable ignored) {
                    }
                    if (dur <= 0) dur = resumeDur;
                    if (!wasWatched && dur <= 0) {
                        msg = "拿不到片长，无法标记已看";
                    } else {
                        Api.reportWatchState(curEpGuid, mediaGuid, videoGuid,
                                wasWatched ? 0 : dur, dur, !wasWatched);
                        durBox[0] = dur;
                        ok = true;
                        msg = wasWatched ? "已标记为未看" : "已标记为已看";
                    }
                } catch (Throwable t) {
                    msg = "操作失败：" + t.getMessage();
                }
                final String m = msg;
                final boolean fok = ok;
                final boolean nowWatched = !wasWatched;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (fok && nowWatched) {
                            resumeGuid = curEpGuid;
                            resumeEp = curEpNum;
                            resumeDur = durBox[0];
                            resumeTs = durBox[0];
                            startTs = 0;
                        } else if (fok) {
                            resumeGuid = "";
                            resumeTs = 0;
                            resumeDur = 0;
                            resumeEp = -1;
                            startTs = 0;
                        }
                        updatePlayBtnLabel();
                        if (watchedIcon != null) {
                            watchedIcon.setImageDrawable(Icons.icon(DetailActivity.this, Icons.EYE_CHECK,
                                    Ui.dp(DetailActivity.this, 18),
                                    isWatched() ? 0xFF4DA3FF : Ui.TEXT2));
                        }
                        HomeActivity.dirtyContinue = true;
                        toast(m);
                    }
                });
            }
        }).start();
    }

    /** 「播放/继续」按钮：有进度续播那一集；没进度从第一集开始。 */
    private void playFromButton() {
        if (resumeEp > 0 && resumeGuid != null && resumeGuid.length() > 0) {
            String t = titleOfEp(resumeGuid);
            play(resumeGuid, t.length() == 0 ? title0 : title0 + "  " + t, true);
        } else if (startTs > 0 && curEpGuid != null && curEpGuid.length() > 0) {
            // 从「继续观看」进来但 play/list 还没返回：用首页带来的那一集和进度兜底
            play(curEpGuid, curEpTitle == null || curEpTitle.length() == 0 ? title0 : title0 + "  " + curEpTitle, true);
        } else if (firstEpGuid != null && firstEpGuid.length() > 0) {
            String t = firstEpTitle;
            play(firstEpGuid, t == null || t.length() == 0 ? title0 : title0 + "  " + t, false);
        } else {
            play(firstPlayable, title0, false);
        }
    }

    private void applyResume() {
        if (resumeGuid == null || resumeGuid.length() == 0) return;
        updatePlayBtnLabel();
        if (watchedIcon != null) {
            watchedIcon.setImageDrawable(Icons.icon(this, Icons.EYE_CHECK, Ui.dp(this, 18),
                    isWatched() ? 0xFF4DA3FF : Ui.TEXT2));
        }
        View card = epCards.get(resumeGuid);
        if (card != null) decorateCur(card, resumeTs, resumeDur);
    }

    /** 给「上次看到一半的那一集」加常驻蓝框 + 卡片底部进度条。
     *
     * 进度条放在封面下面单独一行：早先试过叠在封面里，会被集名标签的底色盖住，
     * 只从标签左边 padding 的缝里露出一点点（2026-12-02 实测）。
     */
    private void decorateCur(View wrap, int ts, int dur) {
        try {
            wrap.setBackground(Ui.round(0x332F7BFF, Ui.dp(this, 5), Ui.dp(this, 2), 0xFF2F7BFF));
            if (!(wrap instanceof android.view.ViewGroup)) return;
            android.view.ViewGroup outer = (android.view.ViewGroup) wrap;
            if (!(outer.getChildAt(0) instanceof LinearLayout)) return;
            LinearLayout card = (LinearLayout) outer.getChildAt(0);
            View old = card.findViewWithTag("curbar");
            if (old instanceof FrameLayout) {
                View fg0 = ((FrameLayout) old).getChildAt(0);
                if (fg0 != null && dur > 0) {
                    float r = Math.min(1f, (float) ts / (float) dur);
                    int w0 = Math.max(Ui.dp(this, 3), Math.round(Ui.dp(this, 196) * r));
                    fg0.getLayoutParams().width = w0;
                    fg0.requestLayout();
                }
                return;   // 已经在，只更新进度
            }

            FrameLayout bar = new FrameLayout(this);
            bar.setTag("curbar");
            bar.setBackgroundColor(0xFF1C2733);   // 未播放部分：深蓝灰
            card.addView(bar, new LinearLayout.LayoutParams(-1, Ui.dp(this, 8)));
            View fg = new View(this);
            fg.setBackgroundColor(0xFF2F7BFF);
            float ratio = dur > 0 ? Math.min(1f, (float) ts / (float) dur) : 0f;
            int w = Math.max(Ui.dp(this, 3), Math.round(Ui.dp(this, 196) * ratio));
            bar.addView(fg, new FrameLayout.LayoutParams(w, -1));
        } catch (Throwable t) {
            android.util.Log.e("fntv", "decorate failed", t);
        }
    }

    /** 选某一集播放。
     *
     * resume=true 只给「播放/继续」按钮用：它播的是从首页继续观看进来的那一集（curEpGuid），
     * 这时 startTs 才有意义。
     *
     * 选集卡片必须走 resume=false —— 以前两者共用一个 startTs，结果从首页「继续观看」
     * 进详情页（ts=37:12 那种）之后，点任何一集都从 37:12 开始播（2026-12-02 用户报障）。
     */
    private void play(String g, String epTitle, boolean resume) {
        if (g == null || g.length() == 0) return;
        // 只有「就是上次看到一半的那一集」才允许续播；换了集一律从头
        // 续播起点：优先用 playList 里最新的进度。首页「继续观看」的 ts 可能是缓存旧值
        // （返回首页不刷新时差的能到几分钟），只拿它兜底（2026-12-03 用户反馈「又从头播」）。
        int ts = 0;
        if (resume) {
            // 已快看完的（距片尾不到 30 秒）不再从片尾续起，跟按钮上的「播放」语义一致
            boolean nearEnd = resumeDur > 0 && resumeTs > resumeDur - 30;
            if (resumeTs > 0 && g.equals(resumeGuid) && !nearEnd) {
                ts = resumeTs;
            } else if (startTs > 0 && g.equals(curEpGuid)) {
                ts = startTs;
            }
        }
        android.util.Log.i("fntv", "play ts=" + ts + " (startTs=" + startTs + " resumeTs=" + resumeTs + ")");

        // 播放队列：当前这一季的全部集，播完自动跳下一集（队列用静态字段传，见 PlayQueue）
        if (epAll != null && epAll.length() > 0) {
            String[] gs = new String[epAll.length()];
            String[] ts2 = new String[epAll.length()];
            for (int k = 0; k < epAll.length(); k++) {
                JSONObject e = epAll.optJSONObject(k);
                gs[k] = e == null ? "" : e.optString("guid");
                ts2[k] = e == null ? "" : e.optString("title");
            }
            PlayQueue.set(gs, ts2, seasonGuid);
            PlayQueue.seek(g);
            // 把整部剧的季列表交给播放器：本季播完自动接下一季（多季剧）
            if (seasons != null && seasons.length() > 0) {
                String[] sg = new String[seasons.length()];
                int cur = -1;
                for (int k = 0; k < seasons.length(); k++) {
                    JSONObject sc = seasons.optJSONObject(k);
                    sg[k] = sc == null ? "" : sc.optString("guid");
                    if (seasonGuid != null && seasonGuid.equals(sg[k])) cur = k;
                }
                PlayQueue.setSeasons(sg, cur);
            } else {
                PlayQueue.setSeasons(null, -1);
            }
        } else {
            PlayQueue.clear();
        }

        Intent i = new Intent(this, PlayerActivity.class);
        i.putExtra("guid", g);
        i.putExtra("title", epTitle == null || epTitle.length() == 0 ? title0 : epTitle);
        i.putExtra("ts", ts);
        startActivity(i);
    }

    /** 去掉 HTML 标签并把常见实体还原（扩展/在线条目的 overview 是 HTML）。 */
    private static final java.util.regex.Pattern BR_P = java.util.regex.Pattern.compile("(?i)<br\\s*/?>");
    private static final java.util.regex.Pattern P_END = java.util.regex.Pattern.compile("(?i)</p\\s*>");
    private static final java.util.regex.Pattern TAG_P = java.util.regex.Pattern.compile("<[^>]*>");

    private static String stripHtml(String s) {
        if (s == null || s.length() == 0) return "";
        try {
            String t = BR_P.matcher(s).replaceAll("\n");
            t = P_END.matcher(t).replaceAll("\n");
            t = TAG_P.matcher(t).replaceAll("");
            t = t.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
                    .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'");
            return t.trim();
        } catch (Throwable e) {
            return s;
        }
    }
}
