package com.fntv.lite;

import android.app.Activity;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 电视直播播放器：MediaPlayer + SurfaceView。
 * 上下键换台；确定键显示/隐藏信息条；菜单键打开频道/线路列表。
 * 官方 1.4.2 的直播线路（live_channels）与 M3U 同名多线路都走同一个 lines 列表。
 */
public class LivePlayerActivity extends Activity implements SurfaceHolder.Callback {
    private static final String TAG = "fntv";
    /** 由 LiveActivity 传入（进程内静态，避免 Intent 传大数组）。 */
    public static List<Live.Channel> channels;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SurfaceView surface;
    private boolean surfaceReady;
    private MediaPlayer mp;
    private LocalProxy proxy;
    private TextView title, sub, tip;
    private ImageView barLogo;
    private View topBar;
    private View chPanel;
    private android.widget.LinearLayout chList;
    private boolean chPanelOpen;
    private final List<View> chRows = new ArrayList<View>();
    private LinearLayout groupCol;
    private android.widget.ScrollView chScroll;
    private final List<String> groupNames = new ArrayList<String>();
    private final List<TextView> groupRows = new ArrayList<TextView>();
    private final List<Live.Channel> chRowChannels = new ArrayList<Live.Channel>();
    private int groupIdx = 0;
    private View linePanel;
    private android.widget.LinearLayout lineList;
    private boolean linePanelOpen;
    private final List<TextView> lineRows = new ArrayList<TextView>();
    private final Runnable hideTopTask = new Runnable() {
        @Override
        public void run() {
            if (topBar != null) topBar.setVisibility(View.GONE);
        }
    };

    /** 线路面板 5 秒无按键自动收起；任何按键都重新计时。 */
    private final Runnable hideLineTask = new Runnable() {
        @Override
        public void run() {
            if (linePanelOpen) hideLinePanel();
        }
    };

    private Live.Channel cur;
    private final List<Live.Channel> groupChannels = new ArrayList<Live.Channel>();
    private final List<String> lines = new ArrayList<String>();
    private final List<String> lineUas = new ArrayList<String>();
    private final List<String> lineRefs = new ArrayList<String>();
    private int lineIdx;
    private String serverGuid = "";
    private boolean released;
    private int retries;
    private boolean playFailed;
    private int channelGen;          // 频道/线路切换代际：过期回调直接丢弃
    private Runnable retryTask;      // onPlayError 的延迟重试（换台/销毁前要移除）
    private boolean errorHandled;    // onError/onCompletion 双触发防重入
    private int lagCount;
    private long lagFirst;
    private long lastLagRetry;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Api.base = Prefs.server(this);
        Api.token = Prefs.token(this);
        String name = getIntent().getStringExtra("name");
        String group = getIntent().getStringExtra("group");
        serverGuid = getIntent().getStringExtra("server");
        if (serverGuid == null) serverGuid = "";
        if (channels == null || channels.isEmpty()) {
            finish();
            return;
        }
        for (int i = 0; i < channels.size(); i++) {
            Live.Channel c = channels.get(i);
            if (name != null && name.equals(c.name)
                    && (group == null || group.equals(c.group) || group.equals(c.srcGroup))) {
                cur = c;
                break;
            }
        }
        if (cur == null) cur = channels.get(0);
        for (int i = 0; i < channels.size(); i++) {
            Live.Channel c = channels.get(i);
            if (sameSource(cur, c) && groupOf(cur).equals(groupOf(c))) groupChannels.add(c);
        }
        build();
    }

    private void build() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);

        surface = new SurfaceView(this);
        root.addView(surface, new FrameLayout.LayoutParams(-1, -1));
        surface.getHolder().addCallback(this);

        topBar = buildTopBar();
        // 频道信息条放屏幕底部（用户要求从最上方挪到下边）
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        root.addView(topBar, tp);

        tip = Ui.text(this, "正在连接…", 15f, 0xFFFFFFFF, false);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(Ui.dp(this, 22), Ui.dp(this, 10), Ui.dp(this, 22), Ui.dp(this, 10));
        tip.setBackground(Ui.round(0xB3000000, Ui.dp(this, 8)));
        FrameLayout.LayoutParams tipLp = new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        tipLp.bottomMargin = Ui.dp(this, 96);   // 给底部频道信息条让位（条高约 54dp）
        root.addView(tip, tipLp);

        chPanel = buildChannelPanel();
        chPanel.setVisibility(View.GONE);
        root.addView(chPanel, new FrameLayout.LayoutParams(Ui.dp(this, 420), -1, Gravity.START));

        linePanel = buildLinePanel();
        linePanel.setVisibility(View.GONE);
        // 靠右、顶部对齐的小面板：和左侧频道列表同底色/同字号/同内边距形成呼应，但不铺满半屏
        root.addView(linePanel, new FrameLayout.LayoutParams(Ui.dp(this, 220), -2, Gravity.RIGHT | Gravity.CENTER_VERTICAL));

        setContentView(root);
        updateInfo();
        showTopBar();
    }

    /** 左侧呼出的频道列表（借鉴峰米电视直播）：左列分组 + 右列「编号 台标 频道名」，选中行蓝色圆角。 */
    private View buildChannelPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setBackgroundColor(0xCC0E1114);

        android.widget.ScrollView gs = new android.widget.ScrollView(this);
        gs.setVerticalScrollBarEnabled(false);
        gs.setFadingEdgeLength(0);
        gs.setFocusable(false);
        gs.setFocusableInTouchMode(false);
        gs.setDescendantFocusability(android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS);
        groupCol = new LinearLayout(this);
        groupCol.setOrientation(LinearLayout.VERTICAL);
        groupCol.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 10));
        gs.addView(groupCol, new FrameLayout.LayoutParams(-1, -2));
        panel.addView(gs, new LinearLayout.LayoutParams(Ui.dp(this, 104), -1));

        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setFadingEdgeLength(0);
        sv.setFocusable(false);
        sv.setFocusableInTouchMode(false);
        sv.setDescendantFocusability(android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS);
        chList = new LinearLayout(this);
        chList.setOrientation(LinearLayout.VERTICAL);
        chList.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        sv.addView(chList, new FrameLayout.LayoutParams(-1, -2));
        panel.addView(sv, new LinearLayout.LayoutParams(0, -1, 1f));
        chScroll = sv;
        return panel;
    }

    /** 同源（migu/IPTV）判断：播放页频道列表只列当前频道所在源的频道，不把两源掺在一起。 */
    private static boolean sameSource(Live.Channel a, Live.Channel b) {
        String sa = a == null ? "" : a.srcGroup;
        String sb = b == null ? "" : b.srcGroup;
        return sa.equals(sb);
    }

    private static String groupOf(Live.Channel c) {
        String g = c == null || c.group == null ? "" : c.group;
        return g.length() == 0 ? "未分组" : g;
    }

    private static String logoUrlOf(String logo, int w) {
        if (logo == null || logo.length() == 0) return null;
        if (logo.startsWith("http://") || logo.startsWith("https://")) return logo;
        return Api.imgUrl(logo, w);
    }

    private void showChannelPanel() {
        if (chPanel == null || channels == null || channels.isEmpty()) return;
        groupNames.clear();
        for (int i = 0; i < channels.size(); i++) {
            Live.Channel c = channels.get(i);
            if (cur != null && !sameSource(c, cur)) continue;   // 只取当前频道所在源（migu 或 IPTV）
            String g = groupOf(c);
            if (!groupNames.contains(g)) groupNames.add(g);
        }
        groupIdx = 0;
        if (cur != null) {
            int k = groupNames.indexOf(groupOf(cur));
            if (k >= 0) groupIdx = k;
        }
        buildGroupColumn();
        fillChannelList(true);
        chPanelOpen = true;
        chPanel.setVisibility(View.VISIBLE);
        showTopBar();
    }

    private void buildGroupColumn() {
        groupCol.removeAllViews();
        groupRows.clear();
        for (int i = 0; i < groupNames.size(); i++) {
            final int gi = i;
            final TextView row = Ui.text(this, groupNames.get(i), 14f, 0xFF8A9098, false);
            row.setFocusable(true);
            row.setFocusableInTouchMode(true);
            row.setClickable(true);
            row.setPadding(Ui.dp(this, 16), Ui.dp(this, 13), Ui.dp(this, 10), Ui.dp(this, 13));
            row.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean has) {
                    if (has && groupIdx != gi) {
                        groupIdx = gi;
                        fillChannelList(false);
                    }
                    repaintGroupRows();
                }
            });
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    groupIdx = gi;
                    fillChannelList(true);
                    repaintGroupRows();
                }
            });
            row.setOnKeyListener(new View.OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (event.getAction() == KeyEvent.ACTION_DOWN) {
                        if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                            moveGroupFocus(keyCode == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
                            return true;
                        }
                        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                            fillChannelList(true);
                            return true;
                        }
                    }
                    return false;
                }
            });
            groupCol.addView(row, new LinearLayout.LayoutParams(-1, -2));
            groupRows.add(row);
        }
        repaintGroupRows();
    }

    private void repaintGroupRows() {
        for (int i = 0; i < groupRows.size(); i++) {
            TextView r = groupRows.get(i);
            boolean sel = i == groupIdx;
            boolean foc = r.isFocused();
            r.setTextColor(sel || foc ? 0xFFFFFFFF : 0xFF8A9098);
            r.setTypeface(null, sel ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            r.setBackground(foc ? Ui.round(0x33FFFFFF, Ui.dp(this, 6)) : null);
        }
    }

    private void moveGroupFocus(int d) {
        if (groupRows.isEmpty()) return;
        View f = getCurrentFocus();
        int i = groupRows.indexOf(f);
        if (i < 0) i = groupIdx;
        i = Math.max(0, Math.min(groupRows.size() - 1, i + d));
        groupRows.get(i).requestFocus();
    }

    private void fillChannelList(boolean focusRow) {
        if (chList == null || groupNames.isEmpty()) return;
        chList.removeAllViews();
        chRows.clear();
        chRowChannels.clear();
        if (chScroll != null) chScroll.scrollTo(0, 0);   // 换分组回到顶部（ScrollView 会保留旧滚动位置）
        String gn = groupNames.get(groupIdx);
        View focusTarget = null;
        int numIdx = 0;
        for (int i = 0; i < channels.size(); i++) {
            final Live.Channel c = channels.get(i);
            if (cur != null && !sameSource(c, cur)) continue;
            numIdx++;
            if (!gn.equals(groupOf(c))) continue;

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setFocusable(true);
            row.setFocusableInTouchMode(true);
            row.setClickable(true);
            row.setPadding(Ui.dp(this, 8), Ui.dp(this, 7), Ui.dp(this, 8), Ui.dp(this, 7));

            final TextView num = Ui.text(this, String.format(java.util.Locale.US, "%03d", numIdx),
                    13f, 0xFF8A9098, false);
            row.addView(num, new LinearLayout.LayoutParams(Ui.dp(this, 40), -2));

            ImageView logo = new ImageView(this);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            row.addView(logo, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 27)));

            final TextView name = Ui.text(this, c.name, 16f, 0xFFE6E6E6, false);
            name.setPadding(Ui.dp(this, 10), 0, 0, 0);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));

            String lu = logoUrlOf(c.logo, Ui.dp(this, 92));
            if (lu != null) ImageLoader.load(lu, logo, Ui.dp(this, 92), 4f);

            row.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean has) {
                    v.setBackground(has ? Ui.round(0xFF2B6CFF, Ui.dp(LivePlayerActivity.this, 8)) : null);
                    name.setTextColor(has ? 0xFFFFFFFF : 0xFFE6E6E6);
                    num.setTextColor(has ? 0xCCFFFFFF : 0xFF8A9098);
                }
            });
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectChannel(c);
                }
            });
            row.setOnKeyListener(new View.OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (event.getAction() == KeyEvent.ACTION_DOWN) {
                        if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                            moveChannelFocus(keyCode == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
                            return true;
                        }
                        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                            if (!groupRows.isEmpty()) {
                                groupRows.get(Math.min(groupIdx, groupRows.size() - 1)).requestFocus();
                            }
                            return true;
                        }
                    }
                    return false;
                }
            });
            chList.addView(row, new LinearLayout.LayoutParams(-1, -2));
            chRows.add(row);
            chRowChannels.add(c);
            if (c == cur) focusTarget = row;
        }
        if (focusTarget == null && !chRows.isEmpty()) focusTarget = chRows.get(0);
        if (focusRow && focusTarget != null) focusTarget.requestFocus();
    }

    private void moveChannelFocus(int d) {
        if (chRows.isEmpty()) return;
        View f = getCurrentFocus();
        int i = -1;
        for (int k = 0; k < chRows.size(); k++) {
            if (chRows.get(k) == f) {
                i = k;
                break;
            }
        }
        if (i < 0) i = 0; else i = Math.max(0, Math.min(chRows.size() - 1, i + d));
        chRows.get(i).requestFocus();
    }

    private void hideChannelPanel() {
        chPanelOpen = false;
        if (chPanel != null) chPanel.setVisibility(View.GONE);
    }

    /** 侧栏选台：跨分组时重算 groupChannels（上下键在新分组内轮换）。 */
    private void selectChannel(Live.Channel c) {
        hideChannelPanel();
        if (c == null || c == cur) return;
        cur = c;
        groupChannels.clear();
        for (int i = 0; i < channels.size(); i++) {
            Live.Channel x = channels.get(i);
            if (sameSource(cur, x) && groupOf(cur).equals(groupOf(x))) groupChannels.add(x);
        }
        lines.clear();
        lineIdx = 0;
        retries = 0;
        channelGen++;
        cancelRetry();
        serverGuid = cur.serverGuid == null ? "" : cur.serverGuid;
        updateInfo();
        start();
    }

    /** 顶栏（频道名/分组/线路）5 秒无操作自动收起；有操作时重新计时。 */
    private void showTopBar() {
        if (topBar == null) return;
        topBar.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideTopTask);
        ui.postDelayed(hideTopTask, 5000);
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(this, 26), Ui.dp(this, 14), Ui.dp(this, 26), Ui.dp(this, 14));
        bar.setBackground(Ui.round(0x99000000, 0));

        barLogo = new ImageView(this);
        barLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 24));
        blp.rightMargin = Ui.dp(this, 10);
        bar.addView(barLogo, blp);

        title = Ui.text(this, cur == null ? "" : cur.name, 20f, 0xFFFFFFFF, true);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

        sub = Ui.text(this, "", 13f, 0xB3FFFFFF, false);
        bar.addView(sub);
        return bar;
    }

    private void updateInfo() {
        if (cur == null) return;
        title.setText(cur.name);
        String lu = logoUrlOf(cur.logo, Ui.dp(this, 88));
        if (lu != null) {
            ImageLoader.load(lu, barLogo, Ui.dp(this, 88), 3f);
        } else {
            barLogo.setTag(null);
            barLogo.setImageDrawable(null);
        }
        String g = cur.group == null ? "" : cur.group;
        String line = lines.size() > 1 ? " · 线路 " + (lineIdx + 1) + "/" + lines.size() : "";
        sub.setText(g + line + " · 上下键换台 · 确定键频道列表 · 菜单键线路");
    }

    private void setTip(String s) {
        tip.setText(s);
        tip.setVisibility(s == null || s.length() == 0 ? View.GONE : View.VISIBLE);
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady = true;
        start();
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        releaseMp();
    }

    /** 首次进入：服务器频道先拉 play/info 的 live_channels，M3U 频道直接用 lines。 */
    private void start() {
        if (released) return;
        if (serverGuid.length() > 0) {
            if (lines.size() > 0) {
                playCurrent();
                return;
            }
            setTip("正在获取播放线路…");
            final int gen = channelGen;
            final String sg = serverGuid;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final List<String> ls = new ArrayList<String>();
                    String err = null;
                    try {
                        JSONObject d = Api.livePlayInfo(sg);
                        JSONArray arr = d == null ? null : d.optJSONArray("live_channels");
                        if (arr != null) {
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject o = arr.optJSONObject(i);
                                if (o == null) continue;
                                String p = o.optString("path");
                                if (p != null && p.length() > 0) ls.add(p);
                            }
                        }
                    } catch (Throwable t) {
                        err = t.toString();
                        Log.e(TAG, "live play/info failed", t);
                    }
                    final String fe = err;
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            if (gen != channelGen || released) return;
                            lines.clear();
                            lineUas.clear();
                            lineRefs.clear();
                            lines.addAll(ls);
                            for (int i = 0; i < ls.size(); i++) {
                                lineUas.add("");
                                lineRefs.add("");
                            }
                            updateInfo();
                            if (lines.isEmpty()) {
                                setTip(fe != null ? "获取线路失败：" + fe : "当前频道暂时无法播放");
                                return;
                            }
                            playCurrent();
                        }
                    });
                }
            }).start();
            return;
        }
        lines.clear();
        lineUas.clear();
        lineRefs.clear();
        for (int i = 0; i < cur.lines.size(); i++) {
            String u = cur.lines.get(i);
            if (u != null && u.length() > 0) {
                lines.add(u);
                lineUas.add(i < cur.lineUas.size() ? cur.lineUas.get(i) : "");
                lineRefs.add(i < cur.lineRefs.size() ? cur.lineRefs.get(i) : "");
            }
        }
        if (lines.isEmpty() && cur.url != null && cur.url.length() > 0) {
            lines.add(cur.url);
            lineUas.add(cur.ua == null ? "" : cur.ua);
            lineRefs.add(cur.referer == null ? "" : cur.referer);
        }
        lineIdx = 0;
        updateInfo();
        if (lines.isEmpty()) {
            setTip("当前频道暂时无法播放");
            return;
        }
        playCurrent();
    }

    private void playCurrent() {
        if (!surfaceReady || released || cur == null || lines.isEmpty()) return;
        errorHandled = false;
        if (lineIdx >= lines.size()) lineIdx = 0;
        releaseMp();
        String url = lines.get(lineIdx);
        String localUrl = url;
        String lua = lineIdx < lineUas.size() ? lineUas.get(lineIdx) : "";
        String lref = lineIdx < lineRefs.size() ? lineRefs.get(lineIdx) : "";
        if (lua.length() == 0 && cur.ua != null) lua = cur.ua;
        if (lref.length() == 0 && cur.referer != null) lref = cur.referer;
        if (lref.length() > 0 || lua.length() > 0) {
            try {
                String base = baseOf(url);
                String path = url.substring(base.length());
                if (path.length() == 0) path = "/";
                releaseProxy();
                proxy = new LocalProxy();
                int port = proxy.start(base, "", lua, lref);
                localUrl = "http://127.0.0.1:" + port + path;
            } catch (Throwable t) {
                Log.e(TAG, "live proxy failed", t);
            }
        }
        updateInfo();
        setTip("正在连接…");
        try {
            mp = new MediaPlayer();
            mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
            mp.setDataSource(localUrl);
            try {
                mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT);
            } catch (Throwable ignored) {
            }
            mp.setDisplay(surface.getHolder());
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer p) {
                    retries = 0;
                    playFailed = false;
                    setTip("");
                    p.start();
                }
            });
            mp.setOnInfoListener(new MediaPlayer.OnInfoListener() {
                @Override
                public boolean onInfo(MediaPlayer p, int what, int extra) {
                    if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) setTip("缓冲中…");
                    else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) setTip("");
                    else if (what == MediaPlayer.MEDIA_INFO_VIDEO_TRACK_LAGGING) {
                        // 画面解码/到达太慢：窗口内连续 3 次就重连当前线路（30 秒最多一次）
                        long now = System.currentTimeMillis();
                        if (now - lagFirst > 15000) { lagFirst = now; lagCount = 0; }
                        lagCount++;
                        if (lagCount >= 3 && now - lastLagRetry > 30000) {
                            lastLagRetry = now;
                            lagCount = 0;
                            setTip("画面卡顿，正在重连…");
                            ui.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (!released) playCurrent();
                                }
                            }, 800);
                        }
                    }
                    return false;
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer p, int what, int extra) {
                    Log.e(TAG, "live mp error " + what + "/" + extra + " line=" + (lineIdx + 1) + "/" + lines.size());
                    onPlayError();
                    return true;
                }
            });
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer p) {
                    // 直播流正常不会结束；结束当断流处理，自动重连
                    onPlayError();
                }
            });
            mp.prepareAsync();
        } catch (Throwable t) {
            Log.e(TAG, "live play failed", t);
            setTip("当前频道暂时无法播放：" + t);
        }
    }

    private void onPlayError() {
        if (released || errorHandled) return;
        errorHandled = true;
        // 有备用线路先换线路，再重试一次
        if (lines.size() > 1 && lineIdx + 1 < lines.size()) {
            lineIdx++;
            setTip("当前线路无法播放，切换线路 " + (lineIdx + 1));
            scheduleRetry(500);
            return;
        }
        if (retries < 2) {
            retries++;
            setTip("连接中断，正在重连…（" + retries + "）");
            scheduleRetry(1500);
            return;
        }
        setTip("当前频道暂时无法播放（确定键重试 / 菜单键换台）");
        playFailed = true;
    }

    private void switchChannel(int delta) {
        if (groupChannels.isEmpty()) return;
        int idx = 0;
        for (int i = 0; i < groupChannels.size(); i++) {
            if (groupChannels.get(i) == cur) {
                idx = i;
                break;
            }
        }
        idx = (idx + delta + groupChannels.size()) % groupChannels.size();
        cur = groupChannels.get(idx);
        lines.clear();
        lineIdx = 0;
        retries = 0;
        channelGen++;
        cancelRetry();
        serverGuid = cur.serverGuid == null ? "" : cur.serverGuid;
        updateInfo();
        start();
    }

    private void cancelRetry() {
        if (retryTask != null) {
            ui.removeCallbacks(retryTask);
            retryTask = null;
        }
        errorHandled = false;
    }

    /** onPlayError 的延迟重试：统一走这里，换台时能 removeCallbacks 取消。 */
    private void scheduleRetry(int delayMs) {
        if (retryTask != null) ui.removeCallbacks(retryTask);
        retryTask = new Runnable() {
            @Override
            public void run() {
                retryTask = null;
                if (!released) playCurrent();
            }
        };
        ui.postDelayed(retryTask, delayMs);
    }

    /** 右侧呼出的「切换线路」面板：与左侧频道列表同宽同底色同字号，左右呼应。 */
    private View buildLinePanel() {
        android.widget.LinearLayout wrap = new android.widget.LinearLayout(this);
        wrap.setOrientation(android.widget.LinearLayout.VERTICAL);
        wrap.setBackground(Ui.round(0xCC0E1114, Ui.dp(this, 10)));
        wrap.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 10));
        TextView h = Ui.text(this, "切换线路", 16f, 0xFFFFFFFF, true);
        wrap.addView(h);
        TextView s2 = Ui.text(this, "上下选线路 · 确定切换 · 返回/菜单键关闭", 11f, 0xFF8A9098, false);
        s2.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 2));
        wrap.addView(s2, new android.widget.LinearLayout.LayoutParams(-1, -2));
        TextView s3 = Ui.text(this, "5 秒无操作自动收起", 11f, 0xFF8A9098, false);
        s3.setPadding(0, 0, 0, Ui.dp(this, 6));
        wrap.addView(s3, new android.widget.LinearLayout.LayoutParams(-1, -2));
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setFadingEdgeLength(0);
        sv.setFocusable(false);
        sv.setFocusableInTouchMode(false);
        sv.setDescendantFocusability(android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS);
        lineList = new android.widget.LinearLayout(this);
        lineList.setOrientation(android.widget.LinearLayout.VERTICAL);
        sv.addView(lineList, new android.widget.FrameLayout.LayoutParams(-1, -2));
        wrap.addView(sv, new android.widget.LinearLayout.LayoutParams(-1, 0, 1f));
        return wrap;
    }

    private void showLines() {
        if (lines.isEmpty()) {
            setTip("线路还没准备好，请稍候");
            return;
        }
        lineList.removeAllViews();
        lineRows.clear();
        TextView curRow = null;
        for (int i = 0; i < lines.size(); i++) {
            final int idx2 = i;
            final boolean isCur = i == lineIdx;
            final TextView row = Ui.text(this, (isCur ? "● " : "   ") + "线路 " + (i + 1), 15f,
                    isCur ? 0xFFFFFFFF : 0xFFCCCCCC, isCur);
            row.setFocusable(true);
            row.setFocusableInTouchMode(true);   // 触屏/点击后系统处于 touch mode，不设这个 requestFocus 会返回 false
            row.setClickable(true);
            row.setPadding(Ui.dp(this, 16), Ui.dp(this, 11), Ui.dp(this, 16), Ui.dp(this, 11));
            row.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean has) {
                    v.setBackground(has ? Ui.round(0xFFFFFFFF, Ui.dp(LivePlayerActivity.this, 6)) : null);
                    row.setTextColor(has ? 0xFF101114 : (isCur ? 0xFFFFFFFF : 0xFFCCCCCC));
                }
            });
            row.setOnKeyListener(new View.OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (event.getAction() == KeyEvent.ACTION_DOWN
                            && (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN)) {
                        moveLineFocus(keyCode == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
                        return true;
                    }
                    return false;
                }
            });
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    hideLinePanel();
                    if (idx2 == lineIdx) return;
                    lineIdx = idx2;
                    retries = 0;
                    playCurrent();
                }
            });
            lineList.addView(row, new android.widget.LinearLayout.LayoutParams(-1, -2));
            lineRows.add(row);
            if (isCur) curRow = row;
        }
        linePanelOpen = true;
        linePanel.setVisibility(View.VISIBLE);
        lineTouch();
        final TextView fc = curRow;
        linePanel.post(new Runnable() {
            @Override
            public void run() {
                if (fc != null) fc.requestFocus();
            }
        });
    }

    private void hideLinePanel() {
        linePanelOpen = false;
        ui.removeCallbacks(hideLineTask);
        if (linePanel != null) linePanel.setVisibility(View.GONE);
    }

    private void lineTouch() {
        ui.removeCallbacks(hideLineTask);
        ui.postDelayed(hideLineTask, 5000);
    }

    private void moveLineFocus(int d) {
        if (lineRows.isEmpty()) return;
        lineTouch();
        View f = getCurrentFocus();
        int i = -1;
        for (int k = 0; k < lineRows.size(); k++) {
            if (lineRows.get(k) == f) {
                i = k;
                break;
            }
        }
        if (i < 0) i = 0; else i = Math.max(0, Math.min(lineRows.size() - 1, i + d));
        lineRows.get(i).requestFocus();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        // 线路面板开着时，任何按键都重新开始 5 秒隐藏计时
        if (linePanelOpen && e.getAction() == KeyEvent.ACTION_DOWN) lineTouch();
        return super.dispatchKeyEvent(e);
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (linePanelOpen) {
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU) {
                hideLinePanel();
                return true;
            }
            lineTouch();
            return super.onKeyDown(code, e);
        }
        if (chPanelOpen) {
            if (code == KeyEvent.KEYCODE_BACK) {
                hideChannelPanel();
                return true;
            }
            // 列表里：上下/确定交给系统焦点导航和行自身点击
            return super.onKeyDown(code, e);
        }
        if (code == KeyEvent.KEYCODE_DPAD_UP) {
            switchChannel(-1);
            showTopBar();
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
            switchChannel(1);
            showTopBar();
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            if (playFailed) {
                playFailed = false;
                retries = 0;
                setTip("正在重试…");
                playCurrent();
                return true;
            }
            showChannelPanel();
            return true;
        }
        if (code == KeyEvent.KEYCODE_MENU) {
            // 菜单键 = 切换线路（换台用上下键 / 确定键左侧频道列表）
            showLines();
            return true;
        }
        return super.onKeyDown(code, e);
    }

    @Override
    protected void onPause() {
        super.onPause();
        releaseMp();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (surfaceReady && mp == null && cur != null) {
            start();
        }
    }

    @Override
    protected void onDestroy() {
        released = true;
        channelGen++;
        cancelRetry();
        ui.removeCallbacksAndMessages(null);
        releaseMp();
        releaseProxy();
        super.onDestroy();
    }

    private void releaseMp() {
        if (mp != null) {
            try { mp.stop(); } catch (Throwable ignored) {}
            try { mp.reset(); } catch (Throwable ignored) {}
            try { mp.release(); } catch (Throwable ignored) {}
            mp = null;
        }
    }

    private void releaseProxy() {
        if (proxy != null) {
            try { proxy.stop(); } catch (Throwable ignored) {}
            proxy = null;
        }
    }

    private static String baseOf(String url) {
        int p = url.indexOf("://");
        if (p < 0) return url;
        int slash = url.indexOf('/', p + 3);
        return slash < 0 ? url : url.substring(0, slash);
    }
}
