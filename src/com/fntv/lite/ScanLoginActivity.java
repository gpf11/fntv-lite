package com.fntv.lite;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.net.URLEncoder;

/**
 * 扫码登录页。协议逆向自官方 1.4.2：
 *   PUT /v/api/v1/logincode/generate → data.code
 *   二维码内容 = Base64( fn://com.trim.tv/trim.media-center?platform=AndroidTV&osver=..&clientName=飞牛TV&code=..&event=scanLogin&deviceName= )
 *   GET /v/api/v1/logincode/{code} 每秒轮询 → status: Success/Invalid/Expired/Pending
 * Success 且 token 非空 → 写 Prefs.token，进首页；Invalid/Expired → 重新生成 code。
 */
public class ScanLoginActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private ImageView qrView;
    private TextView tip;
    private String server;
    private String code;
    private boolean stopped;
    private boolean busy;
    private long gen = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        server = getIntent().getStringExtra("server");
        if (server == null || server.length() == 0) server = Prefs.server(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Ui.BG);

        root.addView(Ui.text(this, "扫码登录", 30f, Ui.TEXT, true));
        TextView sub = Ui.text(this, "用手机上的飞牛 App 扫一扫", 16f, Ui.TEXT2, false);
        sub.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 20));
        root.addView(sub);

        qrView = new ImageView(this);
        int qsize = Ui.dp(this, 420);
        root.addView(qrView, new LinearLayout.LayoutParams(qsize, qsize));

        tip = Ui.text(this, "正在生成二维码…", 15f, Ui.TEXT3, false);
        tip.setPadding(0, Ui.dp(this, 18), 0, 0);
        root.addView(tip);

        TextView hint = Ui.text(this, "按返回键回到账号密码登录", 13f, Ui.TEXT3, false);
        hint.setPadding(0, Ui.dp(this, 8), 0, 0);
        root.addView(hint);

        setContentView(root);
        startFlow();
    }

    private void startFlow() {
        if (stopped) return;
        final long g = ++gen;
        busy = false;
        code = null;
        tip.setText("正在生成二维码…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String err = null;
                Bitmap bmp = null;
                String c = null;
                try {
                    Api.base = server;
                    c = Api.loginCodeGenerate();
                    if (c == null || c.length() == 0) throw new Exception("没有返回 code");
                    String payload = "fn://com.trim.tv/trim.media-center?platform=AndroidTV"
                            + "&osver=" + Build.VERSION.SDK_INT
                            + "&clientName=飞牛TV&code=" + URLEncoder.encode(c, "UTF-8")
                            + "&event=scanLogin&deviceName=";
                    String b64 = Base64.encodeToString(payload.getBytes("UTF-8"), Base64.NO_WRAP);
                    bmp = QrCode.toBitmap(b64, Ui.dp(ScanLoginActivity.this, 420));
                } catch (Throwable t) {
                    err = t.getMessage() == null ? t.toString() : t.getMessage();
                }
                final Bitmap fb = bmp;
                final String fc = c;
                final String fe = err;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (stopped || g != gen) return;
                        if (fe != null || fb == null) {
                            tip.setText("生成二维码失败：" + (fe == null ? "未知错误" : fe));
                            // 失败不自动死循环，3 秒后重试一次
                            ui.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (!stopped && g == gen) startFlow();
                                }
                            }, 3000);
                            return;
                        }
                        code = fc;
                        qrView.setImageBitmap(fb);
                        tip.setText("请用飞牛 App 扫二维码登录");
                        poll(g);
                    }
                });
            }
        }).start();
    }

    /** 每秒轮询一次，上一次返回后再排下一次（不重叠）。 */
    private void poll(final long g) {
        if (stopped || g != gen || busy) return;
        final String c = code;
        if (c == null || c.length() == 0) return;
        busy = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                JSONObject d = null;
                try {
                    d = Api.loginCodePoll(c);
                } catch (Throwable ignored) {
                }
                final JSONObject fd = d;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (stopped || g != gen) return;
                        busy = false;
                        if (fd != null) {
                            String status = fd.optString("status", "");
                            if ("Success".equals(status)) {
                                String token = fd.optString("token", "");
                                if (token != null && token.length() > 0) {
                                    success(token);
                                    return;
                                }
                            } else if ("Invalid".equals(status) || "Expired".equals(status)) {
                                // 过期或失效：重新 generate 换新 code（官方 Expired 是不动，但体验上重生成更好）
                                startFlow();
                                return;
                            }
                            // Pending / 其他：继续轮询
                            if ("Pending".equals(status)) tip.setText("已扫码？请在手机上确认登录…");
                            else if (status.length() > 0) tip.setText("等待登录（" + status + "）…");
                        }
                        ui.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                poll(g);
                            }
                        }, 1000);
                    }
                });
            }
        }).start();
    }

    private void success(String token) {
        gen++;
        stopped = true;
        Prefs.setServer(this, server);
        Prefs.setToken(this, token);
        Api.base = server;
        Api.token = token;
        // 扫码登录只拿到 token，补查用户名（账号管理页要显示）
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String name = Api.userInfo();
                    if (name != null && name.length() > 0) Prefs.setUser(ScanLoginActivity.this, name);
                } catch (Throwable ignore) {
                }
            }
        }).start();
        tip.setText("登录成功");
        startActivity(new Intent(this, HomeActivity.class));
        finish();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            finish();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        stopped = true;
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
