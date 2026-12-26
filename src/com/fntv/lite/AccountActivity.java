package com.fntv.lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 账号管理页：照官方飞牛TV 1.4.2 AccountManagerActivity 的排布做（手搓版单账号）。
 * 入口：HomeActivity 顶栏人像图标（Icons.USER）。
 */
public class AccountActivity extends Activity {
    private View accountCard;
    private TextView accountButton;
    private TextView accountName, accountType;
    private String user;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Api.base = Prefs.server(this);
        Api.token = Prefs.token(this);
        user = Prefs.user(this);
        if (user == null || user.length() == 0) user = "已登录账号";

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);   // 官方用上一页截图模糊做背景，纯色即可

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 48), Ui.dp(this, 40), Ui.dp(this, 48), Ui.dp(this, 24));
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));

        // 1) 标题行：账号管理 + 右上「切换服务器」
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(Ui.text(this, "账号管理", 28f, Ui.TEXT, true),
                new LinearLayout.LayoutParams(0, -2, 1f));
        View switchServer = pill("切换服务器");
        switchServer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(AccountActivity.this, LoginActivity.class)
                        .putExtra("switchServer", true));
            }
        });
        titleRow.addView(switchServer);
        col.addView(titleRow);

        // 2) 服务器名 + 服务器地址（官方 tvServerName / tvServerIp）
        LinearLayout serverRow = new LinearLayout(this);
        serverRow.setOrientation(LinearLayout.HORIZONTAL);
        serverRow.setGravity(Gravity.CENTER_VERTICAL);
        serverRow.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 22));
        serverRow.addView(Ui.text(this, "飞牛影视", 20f, Ui.TEXT, true));
        serverRow.addView(Ui.text(this, "  " + hostOf(Prefs.server(this)), 16f, Ui.TEXT2, false));
        col.addView(serverRow);

        // 3) 卡片行：当前账号卡 + 添加用户卡
        LinearLayout cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.HORIZONTAL);
        cards.addView(buildAccountCard(),
                new LinearLayout.LayoutParams(Ui.dp(this, 170), Ui.dp(this, 230)));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(Ui.dp(this, 170), Ui.dp(this, 230));
        alp.leftMargin = Ui.dp(this, 16);
        cards.addView(buildAddCard(), alp);
        col.addView(cards);

        // 4) 底部提示
        TextView hint = Ui.text(this, "长按【OK 键】移除账号", 14f, Ui.TEXT3, false);
        hint.setPadding(0, Ui.dp(this, 16), 0, 0);
        col.addView(hint);

        setContentView(root);
        accountCard.requestFocus();   // 官方 rlUserList.requestFocus()
    }

    private View buildAccountCard() {
        final LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setFocusable(true);
        card.setClickable(true);
        card.setPadding(Ui.dp(this, 8), Ui.dp(this, 24), Ui.dp(this, 8), Ui.dp(this, 12));
        card.setBackground(Ui.round(Ui.CARD, Ui.dp(this, 12), Ui.dp(this, 1), Ui.LINE));

        final ImageView avatar = new ImageView(this);
        avatar.setImageDrawable(Icons.icon(this, Icons.USER, Ui.dp(this, 34), Ui.TEXT2));
        avatar.setBackground(Ui.round(0x14FFFFFF, Ui.dp(this, 22)));
        card.addView(avatar, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));

        accountName = Ui.text(this, user, 17f, Ui.TEXT, true);
        accountName.setGravity(Gravity.CENTER);
        accountName.setSingleLine(true);
        accountName.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
        nlp.topMargin = Ui.dp(this, 10);
        card.addView(accountName, nlp);

        accountType = Ui.text(this, "当前账号", 13f, Ui.TEXT2, false);
        accountType.setGravity(Gravity.CENTER);   // 竖直 LinearLayout 默认子 View 宽 MATCH_PARENT，不设会靠左
        card.addView(accountType);

        accountButton = Ui.text(this, "退出登录", 14f, 0xFF101114, true);
        accountButton.setGravity(Gravity.CENTER);
        accountButton.setBackground(Ui.round(0xFFFFFFFF, Ui.dp(this, 17)));
        accountButton.setVisibility(View.INVISIBLE);   // 官方：获焦才显示
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 34));
        blp.topMargin = Ui.dp(this, 10);
        card.addView(accountButton, blp);

        card.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                int fg = has ? 0xFF101114 : Ui.TEXT;
                accountName.setTextColor(fg);
                accountType.setTextColor(has ? 0xFF101114 : Ui.TEXT2);
                accountButton.setVisibility(has ? View.VISIBLE : View.INVISIBLE);
                // 获焦白底时头像图标改深色，否则白底白图标看不见
                avatar.setImageDrawable(Icons.icon(AccountActivity.this, Icons.USER, Ui.dp(AccountActivity.this, 34), has ? 0xFF101114 : Ui.TEXT2));
                avatar.setBackground(Ui.round(has ? 0x14101114 : 0x14FFFFFF, Ui.dp(AccountActivity.this, 22)));
                v.setBackground(has ? Ui.round(0xFFFFFFFF, Ui.dp(AccountActivity.this, 12))
                        : Ui.round(Ui.CARD, Ui.dp(AccountActivity.this, 12), Ui.dp(AccountActivity.this, 1), Ui.LINE));
            }
        });
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmLogout();
            }
        });
        card.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                confirmLogout();
                return true;
            }
        });
        accountCard = card;
        return card;
    }

    private View buildAddCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setFocusable(true);
        card.setClickable(true);
        card.setBackground(Ui.round(Ui.CARD, Ui.dp(this, 12), Ui.dp(this, 1), Ui.LINE));

        final TextView plus = Ui.text(this, "+", 34f, Ui.TEXT2, false);
        plus.setGravity(Gravity.CENTER);
        card.addView(plus, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        final TextView label = Ui.text(this, "添加用户", 16f, Ui.TEXT, true);
        label.setGravity(Gravity.CENTER);
        card.addView(label);

        card.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                plus.setTextColor(has ? 0xFF101114 : Ui.TEXT2);
                label.setTextColor(has ? 0xFF101114 : Ui.TEXT);
                v.setBackground(has ? Ui.round(0xFFFFFFFF, Ui.dp(AccountActivity.this, 12))
                        : Ui.round(Ui.CARD, Ui.dp(AccountActivity.this, 12), Ui.dp(AccountActivity.this, 1), Ui.LINE));
            }
        });
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // 官方「添加用户」→ 用当前服务器打开 LoginActivity；手搓版等价于「切换账号」
                startActivity(new Intent(AccountActivity.this, LoginActivity.class)
                        .putExtra("switch", true));
            }
        });
        return card;
    }

    private void confirmLogout() {
        // 官方弹窗：标题「移除账号」、正文「确定移除 %s 账号？」、按钮「移除」（默认焦点）/「取消」
        new AlertDialog.Builder(this)
                .setTitle("移除账号")
                .setMessage("确定移除 " + user + " 账号？")
                .setPositiveButton("移除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        doLogout();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void doLogout() {
        // 先通知服务器注销（POST /v/api/v1/user/logout，失败不影响本地退出）
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Api.logout();
                } catch (Throwable ignore) {
                }
            }
        }).start();
        // 官方：移除该账号 + 保留服务器；列表空了回登录页（手搓版单账号 == 清 token/user/pass，保留 server）
        Prefs.clearToken(this);
        Prefs.setUser(this, "");
        Prefs.clearPass(this);
        Api.token = "";
        startActivity(new Intent(this, LoginActivity.class));
        finish();
    }

    private TextView pill(String s) {
        TextView t = Ui.text(this, s, 15f, Ui.TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setFocusable(true);
        t.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), 0);
        t.setMinHeight(Ui.dp(this, 36));
        t.setBackground(Ui.round(0xCC2F3035, Ui.dp(this, 18)));
        t.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean has) {
                ((TextView) v).setTextColor(has ? 0xFF101114 : Ui.TEXT);
                v.setBackground(Ui.round(has ? 0xFFFFFFFF : 0xCC2F3035, Ui.dp(AccountActivity.this, 18)));
            }
        });
        return t;
    }

    private static String hostOf(String url) {
        try {
            Uri u = Uri.parse(url);
            if (u.getHost() != null) {
                return u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "");
            }
        } catch (Throwable ignore) {
        }
        return url == null ? "" : url;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            finish();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
