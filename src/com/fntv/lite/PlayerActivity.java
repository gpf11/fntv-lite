package com.fntv.lite;

import android.app.Activity;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** 内置播放器：MediaPlayer + 本地代理（补 Authorization），支持续播与进度上报。 */
public class PlayerActivity extends Activity implements SurfaceHolder.Callback {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private MediaPlayer mp;
    private FitSurface surface;
    private LocalProxy proxy;
    private TextView tip, titleView, timeView;
    /** 退出时把「真实看到哪」交给详情页，避免它还用进页那一刻的旧进度（2026-12-03）。 */
    public static volatile String exitGuid = null;
    public static volatile int exitTs = -1;
    public static volatile int exitDur = 0;

    private View seekBox;                           // 快进/后退提示的整体容器
    private TextView seekHud;                       // 提示里的时间大字
    private ImageView seekIcon;                     // 双三角图标（朝右/朝左）
    private android.graphics.Bitmap triRight, triLeft;
    private final Runnable hideSeekHud = new Runnable() {
        @Override
        public void run() {
            if (seekBox != null) seekBox.setVisibility(View.GONE);
        }
    };
    private ProgressBar bar;
    private View overlay;
    private TextView prevBtn, nextBtn;                 // 控制条上的「上一集 / 下一集」
    private boolean navPrev;                           // 本次切集是往回切（只用于提示文案）

    private String itemGuid, title, mediaGuid = "", videoGuid = "", res = "", link = "", localUrl = "";
    private int startTs, duration, lastReport;
    private boolean prepared, released;
    private boolean switching;   // 正在切下一集，onCompletion/onError 不要再 finish
    private boolean handling;    // 正在处理播完/出错，防止 onError 和 onCompletion 重复触发
    private int lastGoodPos;     // 最后一次确认「真的在播」的位置（秒）
    private int lastTickPos;
    private int retries;         // 连续重连次数
    private int seekTarget = -1; // 刚发出的 seek 目标（秒），用于超时检查
    private long seekAtMs;
    private long playStartMs;
    private JSONArray audios;
    private String curAudio;
    private android.widget.LinearLayout audioPanel;
    /** 详情页预选的音轨 guid（跨 Activity 传递偏好）；播放器内切换后也写回，本次会话内记住。 */
    public static String preferAudio;

    /* ---------- 字幕（手搓版自己渲染的外挂字幕层） ---------- */
    private TextView subView;                 // 底部叠加字幕文字
    private java.util.List<Subtitle.Cue> cues; // 当前字幕时间轴（null=无字幕）
    private String subTitle;                  // 当前字幕名（显示在面板里）
    private JSONArray subtitleStreams;        // stream/list 返回的字幕流（isExitFile=true 时按 trimId 匹配）
    private int subSizeLevel = 1;             // 0 小 / 1 中 / 2 大
    private long subOffsetMs = 0;             // 字幕偏移：正 = 字幕延后出现
    private int subLoadGen = 0;               // 切集/换字幕时 ++，丢弃过期的字幕异步回调
    private String lastSubText = "";          // 上次显示的字幕文字（只在变化时 setText）
    private int playGen = 0;                  // resolve/切集/换音轨代际：过期回调直接丢弃

    /* tick 用固定 Runnable + removeCallbacks 重排，避免 onPrepared 多次叠加多条 tick 链 */
    private final Runnable tickR = new Runnable() {
        @Override
        public void run() {
            if (released || mp == null) return;
            try {
                int pos = mp.getCurrentPosition() / 1000;
                if (prepared && pos > 0 && pos != lastTickPos) {
                    lastGoodPos = pos;
                    lastTickPos = pos;
                    if (retries > 0 && SystemClock.uptimeMillis() - playStartMs > 60000) retries = 0;
                }
                if (seekTarget >= 0 && SystemClock.uptimeMillis() - seekAtMs > 6000) {
                    int want = seekTarget;
                    seekTarget = -1;
                    if (Math.abs(pos - want) > 30) recover("跳转超时");
                }
                if (duration > 0) bar.setProgress((int) (1000L * pos / duration));
                timeView.setText(Ui.mmss(pos) + " / " + Ui.mmss(duration));
                if (pos - lastReport >= 20) {
                    lastReport = pos;
                    report();
                }
            } catch (Throwable ignored) {
            }
            if (!released && mp != null) ui.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        itemGuid = getIntent().getStringExtra("guid");
        title = getIntent().getStringExtra("title");
        startTs = getIntent().getIntExtra("ts", 0);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        surface = new FitSurface(this);
        surface.getHolder().addCallback(this);
        root.addView(surface, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        FrameLayout.LayoutParams subLp = new FrameLayout.LayoutParams(-1, -2,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        subLp.bottomMargin = Ui.dp(this, 100);
        root.addView(buildSubtitleView(), subLp);
        root.addView(buildTip(), new FrameLayout.LayoutParams(-1, -1));
        root.addView(buildSeekHud(), new FrameLayout.LayoutParams(-1, -1));
        root.addView(buildOverlay(), new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        resolve();
    }

    /**
     * 快进/后退提示：两个重叠的正三角（和系统「快进」符号一致，单个三角是「正常播放」的符号，
     * 按惯例不能混用）+ 时间大字。整块黑底圆角居中，1.2 秒后自己收起。
     */
    private View buildSeekHud() {
        FrameLayout box = new FrameLayout(this);
        box.setFocusable(false);
        box.setVisibility(View.GONE);

        triRight = doubleTri(true);
        triLeft = doubleTri(false);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 22), Ui.dp(this, 9), Ui.dp(this, 26), Ui.dp(this, 9));
        row.setBackground(Ui.round(0xB3000000, Ui.dp(this, 10)));

        seekIcon = new ImageView(this);
        seekIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        seekIcon.setImageBitmap(triRight);
        row.addView(seekIcon, new LinearLayout.LayoutParams(triRight.getWidth(), triRight.getHeight()));

        seekHud = Ui.text(this, "", 30f, 0xE0FFFFFF, true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.leftMargin = Ui.dp(this, 12);
        row.addView(seekHud, tlp);

        box.addView(row, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        seekBox = box;
        return box;
    }

    /** 画两个重叠的正三角，指向 right 为快进，否则快退。两个三角错开 62% 宽度，形成 38% 重叠。 */
    private android.graphics.Bitmap doubleTri(boolean right) {
        int tw = Ui.dp(this, 19);
        int h = Ui.dp(this, 25);
        int gap = Math.round(tw * 0.62f);
        int w = gap + tw;
        android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(w, h,
                android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(bmp);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        for (int i = 0; i < 2; i++) {
            float x0 = i * gap;
            android.graphics.Path path = new android.graphics.Path();
            if (right) {
                path.moveTo(x0, 2);
                path.lineTo(x0 + tw, h / 2f);
                path.lineTo(x0, h - 2);
            } else {
                path.moveTo(x0 + tw, 2);
                path.lineTo(x0, h / 2f);
                path.lineTo(x0 + tw, h - 2);
            }
            path.close();
            c.drawPath(path, p);
        }
        return bmp;
    }

    private void showSeekHud(String text, boolean forward) {
        if (seekBox == null) return;
        seekIcon.setImageBitmap(forward ? triRight : triLeft);
        seekHud.setText(text);
        seekBox.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideSeekHud);
        ui.postDelayed(hideSeekHud, 1200);   // 连续按会不断续期，松手 1.2 秒后消失
    }

    private View buildSubtitleView() {
        subView = Ui.text(this, "", 23f, 0xFFFFFFFF, true);
        subView.setTextSize(23f * subScaleFactor(subSizeLevel));
        subView.setGravity(Gravity.CENTER_HORIZONTAL);
        subView.setShadowLayer(4f, 0f, 2f, 0xFF000000);
        subView.setPadding(Ui.dp(this, 60), 0, Ui.dp(this, 60), 0);
        return subView;
    }

    private View buildTip() {
        tip = Ui.text(this, "加载中…", 20f, Ui.TEXT2, false);
        tip.setGravity(Gravity.CENTER);
        return tip;
    }

    private View buildOverlay() {
        overlay = new FrameLayout(this);
        overlay.setVisibility(View.GONE);
        LinearLayoutBar();
        return overlay;
    }

    private void LinearLayoutBar() {
        android.widget.LinearLayout bottom = new android.widget.LinearLayout(this);
        bottom.setOrientation(android.widget.LinearLayout.VERTICAL);
        bottom.setBackgroundColor(0xE6101114);
        bottom.setPadding(Ui.dp(this, 40), Ui.dp(this, 14), Ui.dp(this, 40), Ui.dp(this, 18));

        android.widget.LinearLayout top = new android.widget.LinearLayout(this);
        top.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        titleView = Ui.text(this, title == null ? "" : title, 18f, Ui.TEXT, true);
        top.addView(titleView, new android.widget.LinearLayout.LayoutParams(0, -2, 1f));
        timeView = Ui.text(this, "", 15f, Ui.TEXT2, false);
        top.addView(timeView);
        bottom.addView(top);

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        // 和首页「继续观看」卡片上的进度条统一：半透明白底 + 0xFF2F7BFF 蓝。
        // 4.3 没有 setProgressTintList（API 21+），只能自己塞 ClipDrawable 当进度层。
        android.graphics.drawable.GradientDrawable fgDraw = new android.graphics.drawable.GradientDrawable();
        fgDraw.setColor(0xFF2F7BFF);
        fgDraw.setCornerRadius(Ui.dp(this, 3));
        android.graphics.drawable.ClipDrawable clip = new android.graphics.drawable.ClipDrawable(
                fgDraw, Gravity.LEFT, android.graphics.drawable.ClipDrawable.HORIZONTAL);
        clip.setLevel(0);
        bar.setProgressDrawable(clip);
        bar.setBackground(Ui.round(0x55FFFFFF, Ui.dp(this, 3)));
        android.widget.LinearLayout.LayoutParams blp = new android.widget.LinearLayout.LayoutParams(-1, Ui.dp(this, 6));
        blp.topMargin = Ui.dp(this, 10);
        bottom.addView(bar, blp);

        android.widget.LinearLayout foot = new android.widget.LinearLayout(this);
        foot.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(0, Ui.dp(this, 10), 0, 0);
        TextView hint = Ui.text(this, "确定 播放/暂停    左/右 快退快进    上/下 呼出选集    菜单 音轨/字幕    返回 收起/退出", 13f, Ui.TEXT3, false);
        hint.setPadding(0, 0, 0, 0);
        foot.addView(hint, new android.widget.LinearLayout.LayoutParams(0, -2, 1f));
        // 上一集 / 下一集：照官方底部控制条的文字 tab 风格（白字→聚焦白底黑字圆角）
        prevBtn = navButton("上一集");
        nextBtn = navButton("下一集");
        android.widget.LinearLayout.LayoutParams plp = new android.widget.LinearLayout.LayoutParams(-2, Ui.dp(this, 30));
        plp.rightMargin = Ui.dp(this, 12);
        foot.addView(prevBtn, plp);
        android.widget.LinearLayout.LayoutParams nlp = new android.widget.LinearLayout.LayoutParams(-2, Ui.dp(this, 30));
        foot.addView(nextBtn, nlp);
        bottom.addView(foot);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        ((ViewGroup) overlay).addView(bottom, lp);
    }

    /** 播放设置面板：音轨 + 字幕（同一面板，遥控器上下选）。 */
    private void showAudioPanel() {
        ui.removeCallbacks(hideTask);
        closePanel();
        android.widget.LinearLayout p = new android.widget.LinearLayout(this);
        p.setOrientation(android.widget.LinearLayout.VERTICAL);
        p.setBackground(Ui.round(0xF2101114, Ui.dp(this, 10), Ui.dp(this, 1), 0x40FFFFFF));
        p.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        p.addView(Ui.text(this, "音轨", 13f, Ui.TEXT, true));
        for (int i = 0; audios != null && i < audios.length(); i++) {
            final JSONObject a = audios.optJSONObject(i);
            if (a == null) continue;
            StringBuilder lb = new StringBuilder();
            lb.append(i + 1).append(". ");
            String t2 = a.optString("title").trim();
            String lang = a.optString("language").trim();
            if (t2.length() > 0) lb.append(t2);
            else if (lang.length() > 0) lb.append(langName(lang));
            else lb.append("音轨");
            String codec = a.optString("codec").trim();
            if (codec.length() > 0) lb.append(" · ").append(codec.toUpperCase(java.util.Locale.ROOT));
            int ch = a.optInt("channels", 0);
            if (ch == 0) ch = a.optInt("channel", 0);
            if (ch > 0) lb.append(" · ").append(ch).append("ch");
            String label = lb.toString();
            final String g = a.optString("guid");
            boolean active = g.equals(curAudio);
            TextView row = Ui.text(this, active ? "● " + label : label, 12f, active ? Ui.TEXT : Ui.TEXT2, active);
            row.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8));
            row.setFocusable(true);
            row.setClickable(true);
            row.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean has) {
                    v.setBackground(Ui.round(has ? 0x33FFFFFF : 0x00000000, Ui.dp(PlayerActivity.this, 5)));
                }
            });
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchAudio(g);
                }
            });
            p.addView(row, new android.widget.LinearLayout.LayoutParams(-1, -2));
        }
        // ---- 字幕区 ----
        TextView sh = Ui.text(this, "字幕", 13f, Ui.TEXT, true);
        sh.setPadding(0, Ui.dp(this, 10), 0, 0);
        p.addView(sh);
        p.addView(Ui.text(this, cues == null ? "当前：无字幕" : "当前：" + (subTitle == null ? "字幕" : subTitle),
                11f, Ui.TEXT3, false));
        if (cues != null) {
            p.addView(panelRow("关闭字幕", false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    clearSubtitle();
                    closePanel();
                    showOverlay();
                }
            }), new android.widget.LinearLayout.LayoutParams(-1, -2));
        }
        p.addView(panelRow("字幕大小：" + subSizeName() + "（点一下换档）", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                subSizeLevel = (subSizeLevel + 1) % 3;
                applySubSize();
                showAudioPanel();
            }
        }), new android.widget.LinearLayout.LayoutParams(-1, -2));
        p.addView(panelRow("字幕偏移：" + offsetLabel() + "（点一下 +0.5s）", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                subOffsetMs = subOffsetMs >= 2000 ? -2000 : subOffsetMs + 500;
                updateSubtitle(safePosMs());
                showAudioPanel();
            }
        }), new android.widget.LinearLayout.LayoutParams(-1, -2));
        if (subtitleStreams != null && subtitleStreams.length() > 0) {
            p.addView(panelRow("片源字幕流（" + subtitleStreams.length() + "）", false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    subStreamPage = 0;
                    showSubStreamsPanel();
                }
            }), new android.widget.LinearLayout.LayoutParams(-1, -2));
        }
        p.addView(panelRow("搜索字幕（中文）", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                searchSubs("zh-CN");
            }
        }), new android.widget.LinearLayout.LayoutParams(-1, -2));
        p.addView(panelRow("搜索字幕（英文）", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                searchSubs("en");
            }
        }), new android.widget.LinearLayout.LayoutParams(-1, -2));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(this, 320), -2,
                Gravity.BOTTOM | Gravity.RIGHT);
        lp.rightMargin = Ui.dp(this, 40);
        lp.bottomMargin = Ui.dp(this, 120);
        ((ViewGroup) overlay).addView(p, lp);
        audioPanel = p;
        focusFirstRow(p);
    }

    private void focusFirstRow(android.widget.LinearLayout p) {
        for (int i = 0; i < p.getChildCount(); i++) {
            View v = p.getChildAt(i);
            if (v.isFocusable()) {
                v.requestFocus();
                return;
            }
        }
    }

    /** 面板统一的一行（可聚焦、可点击、焦点高亮）。 */
    private TextView panelRow(String text, boolean active, View.OnClickListener click) {
        TextView row = Ui.text(this, text, 12f, active ? Ui.TEXT : Ui.TEXT2, active);
        row.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8));
        row.setFocusable(true);
        row.setClickable(true);
        row.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                v.setBackground(Ui.round(has ? 0x33FFFFFF : 0x00000000, Ui.dp(PlayerActivity.this, 5)));
            }
        });
        if (click != null) row.setOnClickListener(click);
        return row;
    }

    private void closePanel() {
        if (audioPanel != null) {
            ((ViewGroup) overlay).removeView(audioPanel);
            audioPanel = null;
        }
    }

    /* ---------------- 字幕 ---------------- */

    /** 每 250ms 用播放位置刷新字幕文字（与 tick() 的 1 秒进度刷新分开，字幕要跟得紧）。 */
    private final Runnable subTicker = new Runnable() {
        @Override
        public void run() {
            if (released) return;
            try {
                if (mp != null && prepared && cues != null) {
                    updateSubtitle(mp.getCurrentPosition());
                    ui.postDelayed(this, 250);   // 没字幕时不空转
                }
            } catch (Throwable ignored) {
            }
        }
    };

    private static float subScaleFactor(int lvl) {
        if (lvl == 0) return 18f / 23f;
        if (lvl == 2) return 30f / 23f;
        return 1f;
    }

    private String subSizeName() {
        return subSizeLevel == 0 ? "小" : (subSizeLevel == 2 ? "大" : "中");
    }

    private String offsetLabel() {
        double v = subOffsetMs / 1000.0;
        return (v >= 0 ? "+" : "") + String.format(java.util.Locale.US, "%.1f", v) + "s";
    }

    private void applySubSize() {
        if (subView != null) subView.setTextSize(23f * subScaleFactor(subSizeLevel));
    }

    private void updateSubtitle(long posMs) {
        if (subView == null) return;
        long p = posMs + subOffsetMs;
        if (p < 0) p = 0;
        String show = "";
        java.util.List<Subtitle.Cue> cs = cues;
        if (cs != null && cs.size() > 0) {
            // cues 已按 start 排序（Subtitle.parse 末尾），二分查找 O(log n)
            int lo = 0, hi = cs.size() - 1, hit = -1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                Subtitle.Cue c = cs.get(mid);
                if (p < c.start) hi = mid - 1;
                else if (p >= c.end) lo = mid + 1;
                else { hit = mid; break; }
            }
            if (hit >= 0) show = cs.get(hit).text;
        }
        if (!show.equals(lastSubText)) {
            lastSubText = show;
            subView.setText(show);
        }
    }

    private void clearSubtitle() {
        subLoadGen++;
        ui.removeCallbacks(subTicker);
        cues = null;
        subTitle = null;
        lastSubText = "";
        if (subView != null) subView.setText("");
    }

    /** 搜索字幕（lan=zh/en），拿到列表显示在面板里。 */
    private void searchSubs(final String lan) {
        closePanel();
        tip.setText("正在搜索字幕…");
        final int gen = ++subLoadGen;
        new Thread(new Runnable() {
            @Override
            public void run() {
                JSONArray arr = null;
                String err = null;
                try {
                    arr = Api.subtitleSearch(mediaGuid, lan);
                } catch (Throwable t) {
                    err = t.toString();
                }
                final JSONArray fa = arr;
                final String fe = err;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (released || gen != subLoadGen) return;
                        if (fe != null) {
                            tip.setText("字幕搜索失败：" + fe);
                            showAudioPanel();
                            return;
                        }
                        tip.setText("字幕搜索：找到 " + fa.length() + " 条");
                        showSubtitleResults(fa);
                    }
                });
            }
        }).start();
    }

    private JSONArray subResults;             // 最近一次字幕搜索结果（分页显示）
    private int subPage = 0;
    private int subStreamPage = 0;
    private static final int SUB_PAGE_SIZE = 6;  // 电视 960x540dp，一页 6 条正好不溢出

    private void showSubtitleResults(JSONArray arr) {
        subResults = arr;
        subPage = 0;
        showSubtitleResultsPage();
    }

    private void showSubtitleResultsPage() {
        ui.removeCallbacks(hideTask);
        closePanel();
        JSONArray arr = subResults;
        int total = arr == null ? 0 : arr.length();
        int pages = total <= 0 ? 1 : (total + SUB_PAGE_SIZE - 1) / SUB_PAGE_SIZE;
        if (subPage >= pages) subPage = pages - 1;
        if (subPage < 0) subPage = 0;
        android.widget.LinearLayout p = new android.widget.LinearLayout(this);
        p.setOrientation(android.widget.LinearLayout.VERTICAL);
        p.setBackground(Ui.round(0xF2101114, Ui.dp(this, 10), Ui.dp(this, 1), 0x40FFFFFF));
        p.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        p.addView(Ui.text(this, pages > 1 ? ("选择字幕（" + (subPage + 1) + "/" + pages + "）") : "选择字幕",
                13f, Ui.TEXT, true));
        if (total == 0) {
            p.addView(Ui.text(this, "没有找到字幕", 12f, Ui.TEXT3, false));
        } else {
            int from = subPage * SUB_PAGE_SIZE;
            int to = Math.min(total, from + SUB_PAGE_SIZE);
            for (int i = from; i < to; i++) {
                final JSONObject r = arr.optJSONObject(i);
                if (r == null) continue;
                p.addView(panelRow(subLabel(r), false, new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        loadSubtitle(r);
                    }
                }), new android.widget.LinearLayout.LayoutParams(-1, -2));
            }
        }
        if (subPage > 0) {
            p.addView(panelRow("← 上一页", false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    subPage--;
                    showSubtitleResultsPage();
                }
            }), new android.widget.LinearLayout.LayoutParams(-1, -2));
        }
        if (subPage + 1 < pages) {
            p.addView(panelRow("下一页 →", false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    subPage++;
                    showSubtitleResultsPage();
                }
            }), new android.widget.LinearLayout.LayoutParams(-1, -2));
        }
        p.addView(panelRow("返回", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAudioPanel();
            }
        }), new android.widget.LinearLayout.LayoutParams(-1, -2));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(this, 420), -2,
                Gravity.BOTTOM | Gravity.RIGHT);
        lp.rightMargin = Ui.dp(this, 40);
        lp.bottomMargin = Ui.dp(this, 120);
        ((ViewGroup) overlay).addView(p, lp);
        audioPanel = p;
        focusFirstRow(p);
    }

    private static String subLabel(JSONObject r) {
        StringBuilder lb = new StringBuilder();
        String fn = r.optString("filename");
        lb.append(fn.length() > 0 ? fn : "字幕");
        String fm = r.optString("format");
        if (fm.length() > 0) lb.append(" · ").append(fm);
        String src = r.optString("source");
        if (src.length() > 0) lb.append(" · ").append(src);
        if (r.optBoolean("isExitFile", false)) lb.append(" · 已有文件");
        return lb.toString();
    }

    /** 下载并加载所选字幕：download → 取 url 或 dl/{guid} → 存 filesDir/subs → 解析 → 显示。 */
    private void loadSubtitle(final JSONObject r) {
        closePanel();
        tip.setText("正在下载字幕…");
        final String trimId = r.optString("trim_id", "");
        final boolean exitFile = r.optBoolean("isExitFile", false);
        final int gen = ++subLoadGen;
        new Thread(new Runnable() {
            @Override
            public void run() {
                String err = null;
                java.util.List<Subtitle.Cue> parsed = null;
                String loadedTitle = null;
                try {
                    JSONObject st;
                    if (!exitFile) {
                        st = Api.subtitleDownload(mediaGuid, trimId);
                    } else {
                        st = findSubtitleStream(trimId);
                        if (st == null) throw new Exception("该字幕已存在，但当前片源没有对应字幕流");
                    }
                    if (st == null) throw new Exception("服务端没有返回字幕信息");
                    String t = safeSubName(st.optString("title", "subtitle"), "subtitle", true);
                    String fmt = safeSubName(st.optString("format", "srt"), "srt", false);
                    String guid = st.optString("guid", "");
                    String dir = safeSubName(trimId.length() > 0 ? trimId : (guid.length() > 0 ? guid : "subtitle"), "subtitle", false);
                    java.io.File subsRoot = new java.io.File(getFilesDir(), "subs");
                    java.io.File dirF = new java.io.File(subsRoot, dir);
                    if (!dirF.exists()) dirF.mkdirs();
                    java.io.File f = new java.io.File(dirF, t + "." + fmt);
                    if (!f.getCanonicalFile().getPath().startsWith(subsRoot.getCanonicalFile().getPath() + java.io.File.separator)) {
                        throw new Exception("字幕文件名不合法");
                    }
                    if (!f.exists() || f.length() == 0) {
                        String url = st.optString("url", "");
                        byte[] bytes;
                        if (url != null && url.length() > 0) {
                            bytes = Api.downloadBytes(url, 8 * 1024 * 1024);
                        } else if (guid.length() > 0) {
                            bytes = Api.downloadBytes("/v/api/v1/subtitle/dl/" + guid, 8 * 1024 * 1024);
                        } else {
                            throw new Exception("没有下载地址");
                        }
                        java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
                        try {
                            fos.write(bytes);
                        } finally {
                            fos.close();
                        }
                    }
                    byte[] data = readSubFile(f);
                    parsed = Subtitle.parse(data);
                    if (parsed == null || parsed.isEmpty()) throw new Exception("字幕文件解析为空");
                    loadedTitle = t;
                } catch (Throwable tx) {
                    err = tx.toString();
                }
                final java.util.List<Subtitle.Cue> fp = parsed;
                final String ft = loadedTitle;
                final String fe = err;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (released || gen != subLoadGen) return;
                        if (fe != null) {
                            tip.setText("字幕加载失败：" + fe);
                            showAudioPanel();
                            return;
                        }
                        cues = fp;
                        subTitle = ft;
                        lastSubText = null;
                        ui.removeCallbacks(subTicker);
                        ui.post(subTicker);
                        updateSubtitle(safePosMs());
                        final String msg = "字幕已加载：" + ft;
                        tip.setText(msg);
                        ui.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                if (tip != null && msg.contentEquals(tip.getText())) tip.setText("");
                            }
                        }, 3000);
                        showOverlay();
                    }
                });
            }
        }).start();
    }

    /** 片源自带的字幕流（stream/list 的 subtitle_streams）：外挂字幕等，可直接加载。 */
    private void showSubStreamsPanel() {
        ui.removeCallbacks(hideTask);
        closePanel();
        android.widget.LinearLayout p = new android.widget.LinearLayout(this);
        p.setOrientation(android.widget.LinearLayout.VERTICAL);
        p.setBackground(Ui.round(0xF2101114, Ui.dp(this, 10), Ui.dp(this, 1), 0x40FFFFFF));
        p.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        int total = subtitleStreams == null ? 0 : subtitleStreams.length();
        int pages = total == 0 ? 1 : (total + 5) / 6;
        if (subStreamPage >= pages) subStreamPage = pages - 1;
        if (subStreamPage < 0) subStreamPage = 0;
        p.addView(Ui.text(this, pages > 1 ? ("片源字幕流（" + (subStreamPage + 1) + "/" + pages + "）") : "片源字幕流", 13f, Ui.TEXT, true));
        if (total == 0) {
            p.addView(Ui.text(this, "没有字幕流", 12f, Ui.TEXT3, false));
        } else {
            int from = subStreamPage * 6;
            int to = Math.min(total, from + 6);
            for (int i = from; i < to; i++) {
                final JSONObject s = subtitleStreams.optJSONObject(i);
                if (s == null) continue;
                p.addView(panelRow(subStreamLabel(s), false, new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        loadSubStream(s);
                    }
                }), new android.widget.LinearLayout.LayoutParams(-1, -2));
            }
        }
        if (subStreamPage > 0) {
            p.addView(panelRow("← 上一页", false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    subStreamPage--;
                    showSubStreamsPanel();
                }
            }), new android.widget.LinearLayout.LayoutParams(-1, -2));
        }
        if (subStreamPage + 1 < pages) {
            p.addView(panelRow("下一页 →", false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    subStreamPage++;
                    showSubStreamsPanel();
                }
            }), new android.widget.LinearLayout.LayoutParams(-1, -2));
        }
        p.addView(panelRow("返回", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAudioPanel();
            }
        }), new android.widget.LinearLayout.LayoutParams(-1, -2));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(this, 420), -2,
                Gravity.BOTTOM | Gravity.RIGHT);
        lp.rightMargin = Ui.dp(this, 40);
        lp.bottomMargin = Ui.dp(this, 120);
        ((ViewGroup) overlay).addView(p, lp);
        audioPanel = p;
        focusFirstRow(p);
    }

    private static String subStreamLabel(JSONObject s) {
        StringBuilder lb = new StringBuilder();
        String ln = s.optString("languageName");
        if (ln.length() == 0) ln = langName(s.optString("language"));
        String tt = s.optString("title");
        if (ln.length() > 0) lb.append(ln);
        else if (tt.length() > 0) lb.append(tt);
        else lb.append("字幕");
        if (tt.length() > 0 && ln.length() > 0 && !tt.equals(ln)) lb.append(" · ").append(tt);
        String fm = s.optString("format");
        if (fm.length() > 0) lb.append(" · ").append(fm);
        if (s.optInt("isExternal", 0) == 1) lb.append(" · 外挂");
        else lb.append(" · 内嵌");
        return lb.toString();
    }

    /** 加载片源自带的一条字幕流（有 url 直接下；否则试 subtitle/dl/{guid}）。 */
    private void loadSubStream(final JSONObject s) {
        closePanel();
        tip.setText("正在加载字幕流…");
        final int gen = ++subLoadGen;
        new Thread(new Runnable() {
            @Override
            public void run() {
                String err = null;
                java.util.List<Subtitle.Cue> parsed = null;
                String loadedTitle = null;
                try {
                    String g = s.optString("guid", "");
                    String url = s.optString("url", "");
                    String t = s.optString("title", "");
                    if (t.length() == 0) t = s.optString("languageName", "字幕");
                    byte[] data;
                    if (url != null && url.length() > 0) {
                        data = Api.downloadBytes(url, 8 * 1024 * 1024);
                    } else if (g.length() > 0) {
                        data = Api.downloadBytes("/v/api/v1/subtitle/dl/" + g, 8 * 1024 * 1024);
                    } else {
                        throw new Exception("该字幕流没有可下载地址（内嵌字幕）");
                    }
                    parsed = Subtitle.parse(data);
                    if (parsed == null || parsed.isEmpty()) throw new Exception("字幕文件解析为空（可能是内嵌/位图字幕）");
                    loadedTitle = t;
                } catch (Throwable tx) {
                    err = tx.toString();
                }
                final java.util.List<Subtitle.Cue> fp = parsed;
                final String ft = loadedTitle;
                final String fe = err;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (released || gen != subLoadGen) return;
                        if (fe != null) {
                            tip.setText("字幕流加载失败：" + fe);
                            showSubStreamsPanel();
                            return;
                        }
                        cues = fp;
                        subTitle = ft;
                        lastSubText = null;
                        ui.removeCallbacks(subTicker);
                        ui.post(subTicker);
                        updateSubtitle(safePosMs());
                        final String msg = "字幕已加载：" + ft;
                        tip.setText(msg);
                        ui.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                if (tip != null && msg.contentEquals(tip.getText())) tip.setText("");
                            }
                        }, 3000);
                        showOverlay();
                    }
                });
            }
        }).start();
    }

    private JSONObject findSubtitleStream(String trimId) {
        if (subtitleStreams == null || trimId == null || trimId.length() == 0) return null;
        for (int i = 0; i < subtitleStreams.length(); i++) {
            JSONObject s = subtitleStreams.optJSONObject(i);
            if (s != null && trimId.equals(s.optString("trim_id"))) return s;
        }
        return null;
    }

    private long safePosMs() {
        try {
            return mp == null ? 0 : mp.getCurrentPosition();
        } catch (Throwable t) {
            return 0;
        }
    }

    private static byte[] readSubFile(java.io.File f) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        try {
            byte[] b = new byte[(int) Math.min(f.length(), 8 * 1024 * 1024L)];
            int off = 0;
            while (off < b.length) {
                int n = in.read(b, off, b.length - off);
                if (n < 0) break;
                off += n;
            }
            if (off == b.length) return b;
            byte[] c = new byte[off];
            System.arraycopy(b, 0, c, 0, off);
            return c;
        } finally {
            in.close();
        }
    }

    static String langName(String code) {
        if (code == null) return "";
        String c = code.toLowerCase(java.util.Locale.ROOT);
        if (c.startsWith("chi") || c.startsWith("zho") || c.startsWith("zh")) return "中文";
        if (c.startsWith("eng") || c.startsWith("en")) return "英语";
        if (c.startsWith("jpn") || c.startsWith("ja")) return "日语";
        if (c.startsWith("kor") || c.startsWith("ko")) return "韩语";
        if (c.startsWith("yue") || c.startsWith("can")) return "粤语";
        if (c.startsWith("fra") || c.startsWith("fre") || c.startsWith("fr")) return "法语";
        if (c.startsWith("deu") || c.startsWith("ger") || c.startsWith("de")) return "德语";
        if (c.startsWith("spa") || c.startsWith("es")) return "西语";
        if (c.startsWith("rus") || c.startsWith("ru")) return "俄语";
        if (c.startsWith("tha") || c.startsWith("th")) return "泰语";
        if (c.startsWith("ita") || c.startsWith("it")) return "意语";
        return code;
    }

    private void switchAudio(final String g) {
        if (g == null || g.equals(curAudio)) {
            showOverlay();
            return;
        }
        int ts = startTs;
        if (mp != null && prepared) {
            try {
                ts = mp.getCurrentPosition() / 1000;
            } catch (Throwable ignored) {
            }
        }
        startTs = ts;
        curAudio = g;
        preferAudio = g;   // 写回偏好，详情页/下次起播沿用
        closePanel();
        tip.setText("切换音轨…");
        resolve();
    }

    private void showOverlay() {
        overlay.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideTask);
        ui.postDelayed(hideTask, 5000);   // 5 秒无操作自动隐藏（焦点在选集按钮上也一样）
    }

    private final Runnable hideTask = new Runnable() {
        @Override
        public void run() {
            hideOverlay();
        }
    };

    /** 收起下方控制条并收掉选集按钮焦点（返回键与 5 秒自动隐藏共用）。 */
    private void hideOverlay() {
        ui.removeCallbacks(hideTask);
        if (overlay != null) overlay.setVisibility(View.GONE);
        if (prevBtn != null) prevBtn.clearFocus();
        if (nextBtn != null) nextBtn.clearFocus();
    }

    private void resolve() {
        final int gen = ++playGen;
        if (mp != null) {
            try {
                mp.release();
            } catch (Throwable ignored) {
            }
            mp = null;
            prepared = false;
        }
        if (proxy != null) {
            proxy.stop();
            proxy = null;
        }
        final String g = itemGuid;
        final int ts = startTs;
        new Thread(new Runnable() {
            @Override
            public void run() {
                String err = null;
                String tMedia = "", tVideo = "", tRes = "", tLink = "", tAudio = "";
                JSONArray tAudios = null, tSubs = null;
                LocalProxy tProxy = null;
                int tPort = 0;
                try {
                    JSONObject st = Api.streams(g);
                    if (st == null) throw new Exception("没有流信息");
                    JSONArray files = st.optJSONArray("files");
                    JSONArray videos = st.optJSONArray("video_streams");
                    tAudios = st.optJSONArray("audio_streams");
                    tSubs = st.optJSONArray("subtitle_streams");
                    if (files == null || files.length() == 0) throw new Exception("没有可播放文件");
                    tMedia = files.optJSONObject(0).optString("guid");
                    if (videos != null && videos.length() > 0) {
                        JSONObject v = pickVideo(videos);
                        tVideo = v.optString("guid");
                        tRes = v.optString("resolution_type");
                    }
                    if (preferAudio != null && preferAudio.length() > 0 && hasAudio(tAudios, preferAudio)) {
                        tAudio = preferAudio;
                    } else if (curAudio != null && curAudio.length() > 0) {
                        tAudio = curAudio;
                    } else if (tAudios != null && tAudios.length() > 0) {
                        JSONObject a0 = tAudios.optJSONObject(0);
                        tAudio = a0 == null ? "" : a0.optString("guid");
                    }
                    tLink = Api.play(tMedia, tVideo, tRes, ts, tAudio);
                    if (tLink == null || tLink.length() == 0) throw new Exception("拿不到播放地址");
                    android.util.Log.i("fntv", "play ts=" + ts + " res=" + tRes);
                    if (gen == playGen && !released && tLink.startsWith("/")) {
                        tProxy = new LocalProxy();
                        tPort = tProxy.start(Api.base, Api.token);
                    }
                } catch (Throwable t) {
                    err = t.toString();
                }
                final String fe = err, fm = tMedia, fv = tVideo, fr = tRes, fl = tLink, fau = tAudio;
                final JSONArray fa = tAudios, fs = tSubs;
                final LocalProxy fp = tProxy;
                final int fport = tPort;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != playGen || released) {
                            if (fp != null) fp.stop();
                            return;
                        }
                        if (fe != null) {
                            tip.setText("无法播放：" + fe);
                            return;
                        }
                        audios = fa;
                        subtitleStreams = fs;
                        mediaGuid = fm;
                        videoGuid = fv;
                        res = fr;
                        link = fl;
                        curAudio = fau;
                        localUrl = fp != null ? ("http://127.0.0.1:" + fport + fl) : fl;
                        if (fp != null) proxy = fp;
                        reallyPlay();
                    }
                });
            }
        }).start();
    }

    /** preferAudio 是否在当前片源音轨列表里（换片源后旧偏好可能失效）。 */
    private static boolean hasAudio(JSONArray audios, String guid) {
        if (audios == null || guid == null) return false;
        for (int i = 0; i < audios.length(); i++) {
            JSONObject a = audios.optJSONObject(i);
            if (a != null && guid.equals(a.optString("guid"))) return true;
        }
        return false;
    }

    private JSONObject pickVideo(JSONArray videos) {
        // 优先 1080p，其次第一个
        for (int i = 0; i < videos.length(); i++) {
            JSONObject o = videos.optJSONObject(i);
            if (o != null && "1080p".equals(o.optString("resolution_type"))) return o;
        }
        return videos.optJSONObject(0);
    }

    /** 按片源比例给自己量尺寸，多出来的地方留黑边——就是 VideoView 内部那套做法，只是自己写省一层壳。 */
    static class FitSurface extends SurfaceView {
        private float aspect;

        FitSurface(android.content.Context c) {
            super(c);
        }

        void setAspect(float a) {
            if (a > 0f && Math.abs(a - aspect) > 0.001f) {
                aspect = a;
                requestLayout();
            }
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            int h = MeasureSpec.getSize(hSpec);
            if (aspect <= 0f || w <= 0 || h <= 0) {
                setMeasuredDimension(w, h);
                return;
            }
            int hh = Math.round(w / aspect);
            if (hh <= h) {
                setMeasuredDimension(w, hh);
            } else {
                setMeasuredDimension(Math.round(h * aspect), h);
            }
        }
    }

    private void reallyPlay() {
        if (released) return;
        try {
            mp = new MediaPlayer();
            mp.setDataSource(localUrl);
            try {
                mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT);
            } catch (Throwable ignored) {
            }
            mp.setDisplay(surface.getHolder());
            mp.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
                @Override
                public void onVideoSizeChanged(MediaPlayer p, int w, int h) {
                    surface.setAspect((float) w / (float) h);
                }
            });
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer mediaPlayer) {
                    prepared = true;
                    duration = mediaPlayer.getDuration() / 1000;
                    surface.setAspect((float) mediaPlayer.getVideoWidth() / (float) mediaPlayer.getVideoHeight());
                    tip.setText("");
                    // 续播点超过片尾就当从头播（换了片源/记录脏了，否则一进去就"播完"）
                    int resume = startTs;
                    if (resume > 2 && duration > 0 && resume > duration - 20) resume = 0;
                    android.util.Log.i("fntv", "prepared dur=" + duration + " startTs=" + startTs
                            + " resume=" + resume + " vw=" + mediaPlayer.getVideoWidth() + " vh=" + mediaPlayer.getVideoHeight());
                    switching = false;
                    handling = false;
                    lastTickPos = 0;
                    playStartMs = SystemClock.uptimeMillis();
                    if (resume > 2) mediaPlayer.seekTo(resume * 1000);
                    mediaPlayer.start();
                    showOverlay();
                    tick();
                    refreshNavButtons();
                    ui.removeCallbacks(subTicker);
                    ui.post(subTicker);
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mediaPlayer, int what, int extra) {
                    android.util.Log.e("fntv", "mp error " + what + "/" + extra
                            + " pos=" + safePos() + " lastGood=" + lastGoodPos + " dur=" + duration);
                    recover("解码失败（" + what + "/" + extra + "）");
                    return true;
                }
            });
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer mediaPlayer) {
                    android.util.Log.i("fntv", "mp completed pos=" + safePos() + " lastGood=" + lastGoodPos
                            + " dur=" + duration + " switching=" + switching + " handling=" + handling);
                    if (handling) return;
                    // 4.3 的媒体栈出错后会把 position 直接报成片尾，只看 getCurrentPosition()
                    // 就会把「分片 410」当成「这集播完了」→ 退出播放页（2026-12-02 用户报障）。
                    // 所以用 tick() 里最后一次确认在播的位置来判断。
                    if (duration > 0 && lastGoodPos < duration - 20) {
                        recover("片源中断（" + Ui.mmss(lastGoodPos) + "/" + Ui.mmss(duration) + "）");
                        return;
                    }
                    handling = true;
                    report();
                    playNext();
                }
            });
            mp.prepareAsync();
        } catch (Throwable t) {
            tip.setText("播放器启动失败：" + t);
        }
    }

    /**
     * 出错自救：从最后确认在播的位置重新取一次播放地址（服务端会新建一个转码会话），
     * 而不是把错误当成「这集播完了」直接退出。
     * 2026-12-02：甄嬛传从 37:12 往回倒，旧会话的分片被回收返回 410，
     * 4.3 的媒体栈把 position 报成片尾 → onCompletion → finish()，用户看到的就是「退回媒体库」。
     */
    private void recover(final String why) {
        if (released || handling) return;
        if (retries >= 3) {
            handling = true;
            android.util.Log.e("fntv", "recover give up after " + retries + " tries: " + why);
            tip.setText(why + "，按返回键退出");
            return;
        }
        retries++;
        final int at = lastGoodPos > 0 ? lastGoodPos : Math.max(0, safePos());
        android.util.Log.i("fntv", "recover#" + retries + " at=" + at + "s why=" + why);
        handling = true;
        seekTarget = -1;
        tip.setText("连接中断，重新连接…（" + Ui.mmss(at) + "）");
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                handling = false;
                if (released) return;
                retryAt(at);
            }
        }, 800);
    }

    /** 从指定位置重新播放（换一个新会话）。 */
    private void retryAt(int t) {
        if (t < 0) t = 0;
        startTs = t;
        lastGoodPos = t;
        lastTickPos = t;
        prepared = false;
        if (titleView != null) titleView.setText(title);
        resolve();
    }

    private int safePos() {
        try {
            return mp == null ? 0 : mp.getCurrentPosition() / 1000;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 一集播完：本季有下一集就接着播；本季完了就找下一季；都没有（电影/最后一集）才退出。 */
    private void playNext() {
        if (!PlayQueue.hasNext()) {
            final String ns = PlayQueue.nextSeason();
            if (ns != null && ns.length() > 0) {
                tip.setText("本季播完，正在加载下一季…");
                android.util.Log.i("fntv", "season end, next season " + ns);
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        JSONArray eps = null;
                        try {
                            eps = Api.episodes(ns);
                        } catch (Throwable t) {
                            android.util.Log.e("fntv", "next season load failed " + t);
                        }
                        if (eps == null || eps.length() == 0) {
                            ui.post(new Runnable() {
                                @Override
                                public void run() {
                                    finish();
                                }
                            });
                            return;
                        }
                        final String[] gs = new String[eps.length()];
                        final String[] ts2 = new String[eps.length()];
                        for (int k = 0; k < eps.length(); k++) {
                            JSONObject e = eps.optJSONObject(k);
                            gs[k] = e == null ? "" : e.optString("guid");
                            ts2[k] = e == null ? "" : e.optString("title");
                        }
                        ui.post(new Runnable() {
                            @Override
                            public void run() {
                                if (released) return;
                                PlayQueue.set(gs, ts2, ns);
                                PlayQueue.seek(gs[0]);
                                switchTo(gs[0], ts2[0]);
                            }
                        });
                    }
                }).start();
                return;
            }
            int n = PlayQueue.size();
            int at = PlayQueue.index();
            android.util.Log.i("fntv", "no next episode, finish (size=" + n + " idx=" + at + ")");
            if (n > 0 && at == n - 1) {
                // 明确告诉用户是「本季就这么多集」，不然看着像播放器自己退出了
                tip.setText("本季最后一集，已播完");
                ui.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        finish();
                    }
                }, 1500);
            } else {
                finish();
            }
            return;
        }
        String g = PlayQueue.step(1);
        if (g == null) {
            finish();
            return;
        }
        switchTo(g, PlayQueue.curTitle());
    }

    /** 切到另一集：换 itemGuid、进度归零、重新拿流。 */
    private void switchTo(String g, String t) {
        switching = true;
        subLoadGen++;
        closePanel();
        itemGuid = g;
        if (t != null && t.length() > 0) title = t;
        startTs = 0;
        duration = 0;
        lastReport = 0;
        lastGoodPos = 0;
        lastTickPos = 0;
        retries = 0;
        seekTarget = -1;
        prepared = false;
        mediaGuid = "";
        videoGuid = "";
        res = "";
        link = "";
        localUrl = "";
        subtitleStreams = null;
        clearSubtitle();
        if (titleView != null) titleView.setText(title);
        if (bar != null) bar.setProgress(0);
        if (timeView != null) timeView.setText("");
        if (seekBox != null) seekBox.setVisibility(View.GONE);
        tip.setText(navPrev ? "正在切到上一集…" : "正在切到下一集…");
        navPrev = false;
        overlay.setVisibility(View.GONE);
        // 切集时把按钮焦点收掉，否则换集后「聚焦白底 + refreshNavButtons 重设白字」会叠成空白胶囊
        if (prevBtn != null) prevBtn.clearFocus();
        if (nextBtn != null) nextBtn.clearFocus();
        refreshNavButtons();
        resolve();
    }

    private void tick() {
        ui.removeCallbacks(tickR);
        ui.postDelayed(tickR, 1000);
    }

    private void report() {
        if (mp == null || itemGuid == null) return;
        // 优先用「最后一次确认真的在播」的位置：4.3 的媒体栈在退出/暂停那一瞬间
        // 会把 getCurrentPosition() 直接报成片尾，用它上报就会把「没看完」记成「看完了」，
        // 下次进来 resume > duration-20 被判成已看完，于是一律从头播（2026-12-03 用户反馈）。
        int pos = lastGoodPos;
        if (pos <= 0) {
            try {
                pos = mp.getCurrentPosition() / 1000;
            } catch (Throwable t) {
                return;
            }
        }
        if (duration > 0 && pos > duration - 5 && lastGoodPos > 0 && lastGoodPos < duration - 30) {
            pos = lastGoodPos;
        }
        final int fp = Math.max(0, pos);
        exitGuid = itemGuid;
        exitTs = fp;
        exitDur = duration;
        android.util.Log.i("fntv", "report ts=" + fp + " (lastGood=" + lastGoodPos + " dur=" + duration + ")");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Api.reportProgress(itemGuid, mediaGuid, videoGuid, link, fp, res);
                    HomeActivity.dirtyContinue = true;   // 回首页时刷新「继续观看」
                } catch (Throwable ignored) {
                }
            }
        }).start();
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        // 遥控器功能键（菜单 / 信息 / 设置 / M 键）直接呼出或收起音轨选择，不用再把焦点挪到屏幕按钮上
        if (code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_INFO
                || code == KeyEvent.KEYCODE_SETTINGS || code == KeyEvent.KEYCODE_M) {
            if (audioPanel != null) {
                closePanel();
                showOverlay();
            } else {
                // 控制条可能是自动隐藏的，先把 overlay 亮出来，否则提示和面板都看不见
                showOverlay();
                showAudioPanel();
            }
            return true;
        }
        if (audioPanel != null) {
            if (code == KeyEvent.KEYCODE_BACK) {
                closePanel();
                showOverlay();
                return true;
            }
            return super.onKeyDown(code, e);
        }
        // 焦点在「上一集/下一集」上时：左右始终是快退/快进（不能被按钮抢走）；上下在两个按钮间换焦点
        if ((prevBtn != null && prevBtn.isFocused()) || (nextBtn != null && nextBtn.isFocused())) {
            if (code == KeyEvent.KEYCODE_BACK) {
                hideOverlay();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                toggle();
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                seek(-10);
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                seek(10);
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_UP) {
                focusNav(true);
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                focusNav(false);
                return true;
            }
            return super.onKeyDown(code, e);
        }
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                toggle();
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                seek(-10);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                seek(10);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                // 上/下只呼出菜单并定位到对应选集按钮，按确定才切集（区别于直播页上下直接换台）
                showOverlay();
                focusNav(true);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                showOverlay();
                focusNav(false);
                return true;
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                nextEpisode();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                prevEpisode();
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (overlay != null && overlay.getVisibility() == View.VISIBLE) {
                    hideOverlay();   // 控制条显示时返回键先收起它，再按一次才退出播放
                    return true;
                }
                finish();   // onPause 里统一 report，避免一次退出上报两次
                return true;
            default:
                showOverlay();
                return super.onKeyDown(code, e);
        }
    }

    private TextView navButton(final String label) {
        final TextView b = Ui.text(this, label, 14f, Ui.TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        b.setFocusable(true);
        b.setClickable(true);
        b.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                if (has) {
                    v.setBackground(Ui.round(0xFFFFFFFF, Ui.dp(PlayerActivity.this, 15)));
                    b.setTextColor(0xFF101114);
                    // 焦点进按钮也算一次操作：重新开始 5 秒倒计时
                    ui.removeCallbacks(hideTask);
                    ui.postDelayed(hideTask, 5000);
                } else {
                    v.setBackground(null);
                    b.setTextColor(b.isFocusable() ? Ui.TEXT : Ui.TEXT3);
                    if (overlay != null && overlay.getVisibility() == View.VISIBLE) showOverlay();
                }
            }
        });
        b.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int code, KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                        seek(-10);
                        return true;
                    }
                    if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        seek(10);
                        return true;
                    }
                    if (code == KeyEvent.KEYCODE_DPAD_UP) {
                        focusNav(true);
                        return true;
                    }
                    if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                        focusNav(false);
                        return true;
                    }
                }
                return false;
            }
        });
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (v == prevBtn) prevEpisode(); else nextEpisode();
            }
        });
        return b;
    }

    private TextView firstNavButton() {
        if (prevBtn != null && prevBtn.getVisibility() == View.VISIBLE && prevBtn.isFocusable()) return prevBtn;
        if (nextBtn != null && nextBtn.getVisibility() == View.VISIBLE && nextBtn.isFocusable()) return nextBtn;
        return null;
    }

    /** 呼出菜单后把焦点落到对应选集按钮：up=true → 上一集，false → 下一集；不可用就只亮控制条。 */
    private void focusNav(boolean up) {
        TextView b = up ? prevBtn : nextBtn;
        if (b != null && b.getVisibility() == View.VISIBLE && b.isFocusable()) {
            ui.removeCallbacks(hideTask);
            b.requestFocus();
        } else {
            showOverlay();
        }
    }

    /** 控制条按钮可用性：单集/电影隐藏；第一集上一集置灰；本季最后一集下一集仍可点（走 playNext 跨季）。 */
    private void refreshNavButtons() {
        if (prevBtn == null || nextBtn == null) return;
        int n = PlayQueue.size();
        int i = PlayQueue.index();
        boolean ep = n > 0 && i >= 0;
        prevBtn.setVisibility(ep ? View.VISIBLE : View.GONE);
        nextBtn.setVisibility(ep ? View.VISIBLE : View.GONE);
        if (!ep) return;
        boolean hasPrev = i > 0;
        boolean hasNext = i + 1 < n;
        prevBtn.setFocusable(hasPrev);
        prevBtn.setClickable(hasPrev);
        prevBtn.setTextColor(prevBtn.isFocused() ? 0xFF101114 : (hasPrev ? Ui.TEXT : Ui.TEXT3));
        nextBtn.setFocusable(true);
        nextBtn.setClickable(true);
        nextBtn.setTextColor(nextBtn.isFocused() ? 0xFF101114 : (hasNext ? Ui.TEXT : Ui.TEXT3));
    }

    private void prevEpisode() {
        if (mp == null || !prepared || switching) return;
        if (PlayQueue.index() <= 0) return;
        report();
        String g = PlayQueue.step(-1);
        if (g != null) {
            navPrev = true;
            switchTo(g, PlayQueue.curTitle());
        }
    }

    private void nextEpisode() {
        if (mp == null || !prepared || switching || handling) return;
        report();
        if (PlayQueue.hasNext()) {
            String g = PlayQueue.step(1);
            if (g != null) {
                navPrev = false;
                switchTo(g, PlayQueue.curTitle());
            }
        } else {
            handling = true;
            playNext();
        }
    }

    private void toggle() {
        if (mp == null || !prepared) return;
        try {
            if (mp.isPlaying()) {
                mp.pause();
                showOverlay();
            } else {
                mp.start();
                showOverlay();
            }
        } catch (Throwable ignored) {
        }
    }

    private void seek(int delta) {
        if (mp == null || !prepared) return;
        try {
            int base = seekTarget >= 0 ? seekTarget : (lastGoodPos > 0 ? lastGoodPos : safePos());
            int pos = base + delta;
            if (pos < 0) pos = 0;
            if (duration > 0 && pos > duration - 3) pos = duration - 3;
            seekTarget = pos;
            seekAtMs = SystemClock.uptimeMillis();
            if (duration > 0) bar.setProgress((int) (1000L * pos / duration));
            timeView.setText(Ui.mmss(pos) + " / " + Ui.mmss(duration));
            // 双三角＝快进/快退（单个三角是「正常播放」的符号，按惯例不能混用）
            showSeekHud(Ui.mmss(pos), delta >= 0);
            android.util.Log.i("fntv", "seek " + delta + "s -> " + pos + "s (dur=" + duration + ")");
            mp.seekTo(pos * 1000);
            showOverlay();
        } catch (Throwable t) {
            android.util.Log.e("fntv", "seek failed: " + t);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mp != null && prepared) {
            try {
                mp.pause();
            } catch (Throwable ignored) {
            }
        }
        report();
    }

    @Override
    protected void onDestroy() {
        released = true;
        ui.removeCallbacksAndMessages(null);
        if (mp != null) {
            try {
                mp.stop();
            } catch (Throwable ignored) {
            }
            try {
                mp.release();
            } catch (Throwable ignored) {
            }
            mp = null;
        }
        if (proxy != null) proxy.stop();
        super.onDestroy();
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        if (mp != null && prepared) {
            try {
                mp.setDisplay(holder);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
    }

    /** 字幕文件名清洗：只保留字母数字、下划线、短横线、中文；拒绝路径分隔符与 .. 开头。 */
    private static String safeSubName(String raw, String def, boolean allowDot) {
        if (raw == null) return def;
        String str = raw.trim();
        if (str.length() == 0) return def;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < str.length() && sb.length() < 96; i++) {
            char ch = str.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9')
                    || ch == '_' || ch == '-' || (allowDot && ch == '.') || ch > 127;
            if (ok) sb.append(ch);
            else if (ch == '.' || ch == '/' || ch == '\\' || ch == ' ') sb.append('_');
        }
        String r = sb.toString();
        while (r.startsWith(".")) r = r.substring(1);
        if (r.length() == 0) return def;
        return r;
    }
}
