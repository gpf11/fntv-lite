package com.fntv.lite;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 登录页（代码布局，不依赖资源）。 */
public class LoginActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private EditText server, user, pass;
    private TextView tip;
    private Button go;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(Ui.dp(this, 60), Ui.dp(this, 24), Ui.dp(this, 60), Ui.dp(this, 24));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        root.addView(Ui.text(this, "飞牛TV Lite", 32f, Ui.TEXT, true));
        root.addView(col, new LinearLayout.LayoutParams(Ui.dp(this, 520), -2));
        TextView sub = Ui.text(this, "连接你的 fnOS 影视服务器", 16f, Ui.TEXT3, false);
        sub.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 24));
        col.addView(sub);

        server = field(col, "服务器地址", "http://192.168.1.100:8005", InputType.TYPE_CLASS_TEXT);
        user = field(col, "账号", "", InputType.TYPE_CLASS_TEXT);
        pass = field(col, "密码", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

        go = new Button(this);
        go.setText("\u767b\u5f55");
        go.setTextSize(18f);
        go.setTextColor(Ui.TEXT);
        go.setBackground(Ui.round(Ui.CARD2, Ui.dp(this, 8), Ui.dp(this, 1), Ui.LINE));
        go.setFocusable(true);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(Ui.dp(this, 520), Ui.dp(this, 56));
        glp.topMargin = Ui.dp(this, 18);
        col.addView(go, glp);

        Button scan = new Button(this);
        scan.setText("扫码登录");
        scan.setTextSize(18f);
        scan.setTextColor(Ui.TEXT);
        scan.setBackground(Ui.round(Ui.CARD2, Ui.dp(this, 8), Ui.dp(this, 1), Ui.LINE));
        scan.setFocusable(true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(Ui.dp(this, 520), Ui.dp(this, 56));
        slp.topMargin = Ui.dp(this, 10);
        col.addView(scan, slp);
        scan.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String s = normServer(server.getText().toString().trim());
                if (s.length() == 0) {
                    tip.setText("先填服务器地址再扫码");
                    return;
                }
                server.setText(s);
                Api.base = s;
                startActivity(new Intent(LoginActivity.this, ScanLoginActivity.class).putExtra("server", s));
            }
        });

        tip = Ui.text(this, "", 14f, Ui.TEXT3, false);
        tip.setPadding(0, Ui.dp(this, 12), 0, 0);
        col.addView(tip);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        sv.addView(root);
        setContentView(sv);
        boolean sw = getIntent().getBooleanExtra("switch", false);
        boolean swServer = getIntent().getBooleanExtra("switchServer", false);
        server.setText(Prefs.server(this));
        user.setText(sw || swServer ? "" : Prefs.user(this));
        pass.setText("");
        Prefs.clearPass(this);
        if (swServer || Prefs.server(this).length() == 0) {
            // 全新安装：光标直接落在服务器地址输入框
            server.requestFocus();
            if (swServer) server.selectAll();
        } else if (sw) {
            user.requestFocus();
        } else {
            go.requestFocus();
        }
        go.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doLogin();
            }
        });
    }

    private EditText field(LinearLayout parent, String label, String hint, int type) {
        TextView l = Ui.text(this, label, 15f, Ui.TEXT2, false);
        l.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6));
        parent.addView(l);
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(17f);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.TEXT3);
        e.setInputType(type);
        e.setSingleLine(true);
        e.setBackground(Ui.round(Ui.CARD, Ui.dp(this, 8), Ui.dp(this, 1), Ui.LINE));
        e.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 12));
        parent.addView(e, new LinearLayout.LayoutParams(-1, -2));
        return e;
    }

    /** 容错：只填「192.168.1.100」自动补成 http://192.168.1.100:8005；带末尾斜杠自动去掉。 */
    private static String normServer(String s) {
        s = s.trim();
        if (s.length() == 0) return "";
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://" + s;
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (s.startsWith("http://")) {
            int sl = s.indexOf("://");
            int colon = s.indexOf(':', sl + 3);
            int slash = s.indexOf('/', sl + 3);
            if (colon < 0 || (slash >= 0 && colon > slash)) {
                if (slash >= 0) s = s.substring(0, slash) + ":8005" + s.substring(slash);
                else s += ":8005";
            }
        }
        return s;
    }

    private void doLogin() {
        final String s = normServer(server.getText().toString().trim());
        if (s.length() > 0) server.setText(s);
        final String u = user.getText().toString().trim();
        final String p = pass.getText().toString();
        if (s.length() == 0 || u.length() == 0) {
            tip.setText("服务器和账号不能为空");
            return;
        }
        go.setEnabled(false);
        tip.setText("登录中…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String err = null;
                String token = null;
                try {
                    Api.base = s;
                    token = Api.login(u, p);
                } catch (Throwable t) {
                    err = t.getMessage() == null ? t.toString() : t.getMessage();
                }
                final String fe = err;
                final String ft = token;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        go.setEnabled(true);
                        if (ft != null && ft.length() > 0) {
                            Prefs.setServer(LoginActivity.this, s);
                            Prefs.setUser(LoginActivity.this, u);
                            Prefs.setToken(LoginActivity.this, ft);
                            startActivity(new Intent(LoginActivity.this, HomeActivity.class));
                            finish();
                        } else {
                            tip.setText("登录失败：" + (fe == null ? "没有返回 token" : fe));
                        }
                    }
                });
            }
        }).start();
    }
}
