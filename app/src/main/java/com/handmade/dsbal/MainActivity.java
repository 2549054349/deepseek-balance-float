package com.handmade.dsbal;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int REQ_OVERLAY = 3001;

    private EditText keyInput;
    private TextView balanceText;
    private TextView detailText;
    private TextView statusText;
    private Button floatBtn;
    private android.widget.CheckBox quietBox;

    private final ExecutorService pool = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        keyInput = findViewById(R.id.key);
        balanceText = findViewById(R.id.balance);
        detailText = findViewById(R.id.detail);
        statusText = findViewById(R.id.status);
        floatBtn = findViewById(R.id.btn_float);
        quietBox = findViewById(R.id.quiet_box);

        quietBox.setChecked(prefs().getBoolean("quiet", true));
        quietBox.setOnCheckedChangeListener((v, checked) -> {
            prefs().edit().putBoolean("quiet", checked).apply();
            if (checked && FloatService.inQuietHours()
                    && prefs().getBoolean("running", false)) {
                toast("现在进入夜间静默：1:00–6:00 不常驻，6:00 自己回来");
                stopService(new Intent(this, FloatService.class));
            }
        });

        ((TextView) findViewById(R.id.ver)).setText(getString(R.string.build_version));

        String saved = prefs().getString("key", "");
        keyInput.setText(saved);

        findViewById(R.id.btn_paste).setOnClickListener(v -> pasteKey());

        findViewById(R.id.btn_save).setOnClickListener(v -> {
            String k = keyInput.getText().toString().trim();
            if (!k.startsWith("sk-")) {
                toast("官方 Key 是 sk- 开头的，检查一下");
                return;
            }
            prefs().edit().putString("key", k).apply();
            toast("已保存到本机");
            query();
        });

        findViewById(R.id.btn_query).setOnClickListener(v -> {
            String k = keyInput.getText().toString().trim();
            if (!k.startsWith("sk-")) {
                toast("先填官方 sk- 开头的 Key");
                return;
            }
            prefs().edit().putString("key", k).apply();
            query();
        });

        floatBtn.setOnClickListener(v -> toggleFloat());

        findViewById(R.id.btn_30s).setOnClickListener(v -> setInterval(30));
        findViewById(R.id.btn_1m).setOnClickListener(v -> setInterval(60));
        findViewById(R.id.btn_5m).setOnClickListener(v -> setInterval(300));

        refreshIntervalButtons();
        refreshFloatButton();
    }

    private android.content.SharedPreferences prefs() {
        return getSharedPreferences(FloatService.PREFS, Context.MODE_PRIVATE);
    }

    // ---------------- 粘贴 ----------------

    /** 把剪贴板最近一条内容读出来，自动挑出里面的 sk- Key */
    private void pasteKey() {
        String best;
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) {
                toast("剪贴板里没有内容");
                return;
            }
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                toast("剪贴板里没有内容");
                return;
            }
            CharSequence cs = clip.getItemAt(0).coerceToText(this);
            String raw = cs == null ? "" : cs.toString().trim();
            if (raw.isEmpty()) {
                toast("剪贴板里没有文字");
                return;
            }
            best = pickKey(raw);
        } catch (Throwable t) {
            toast("读剪贴板失败：" + t.getMessage());
            return;
        }

        keyInput.setText(best);
        keyInput.setSelection(best.length());

        if (best.startsWith("sk-")) {
            prefs().edit().putString("key", best).apply();
            toast("已粘贴并保存，开始查询");
            query();
        } else {
            toast("已粘贴，但不像官方 Key（应该 sk- 开头）");
        }
    }

    /** 从一段文字里挑 Key：优先 sk- 开头的那段，兼容 "Bearer sk-x"、带引号、多行的情况 */
    private String pickKey(String raw) {
        String fallback = "";
        for (String line : raw.split("[\\r\\n]+")) {
            String t = line.replace("Bearer", "").replace("bearer", "")
                    .replace("\"", "").replace("'", "").trim();
            int i = t.indexOf("sk-");
            if (i >= 0) {
                t = t.substring(i);
                int end = t.length();
                for (int k = 0; k < t.length(); k++) {
                    char c = t.charAt(k);
                    if (Character.isWhitespace(c) || c == '"' || c == '\'') {
                        end = k;
                        break;
                    }
                }
                return t.substring(0, end).trim();
            }
            if (fallback.isEmpty() && !t.isEmpty()) fallback = t;
        }
        return fallback;
    }

    // ---------------- 余额查询 ----------------

    private void query() {
        final String k = prefs().getString("key", "");
        if (k.isEmpty()) {
            statusText.setText("还没填 Key");
            return;
        }
        statusText.setText("正在查询官方接口…");
        statusText.setTextColor(0xFF94A3B8);
        pool.execute(() -> {
            try {
                final DeepSeekApi.Balance b = DeepSeekApi.fetch(k);
                runOnUiThread(() -> showBalance(b));
            } catch (final Throwable t) {
                runOnUiThread(() -> {
                    balanceText.setText("¥ --");
                    detailText.setText("查询失败");
                    statusText.setText(String.valueOf(t.getMessage()));
                    statusText.setTextColor(0xFFF87171);
                });
            }
        });
    }

    private void showBalance(DeepSeekApi.Balance b) {
        if (isFinishing()) return;
        balanceText.setText(b.symbol() + b.total);
        detailText.setText("赠金 " + b.symbol() + b.granted
                + " · 充值 " + b.symbol() + b.toppedUp
                + " · " + (b.available ? "可调用" : "余额不足"));
        statusText.setText("更新于 " + new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date()));
        statusText.setTextColor(0xFF34D399);
        prefs().edit().putString("last", b.shortText())
                .putLong("last_time", System.currentTimeMillis()).apply();
    }

    // ---------------- 悬浮窗 ----------------

    private void toggleFloat() {
        boolean running = prefs().getBoolean("running", false);
        if (running) {
            // 先标记「不要了」，服务销毁时就不会再安排自愈重启
            prefs().edit().putBoolean("running", false).apply();
            stopService(new Intent(this, FloatService.class));
            refreshFloatButton();
            return;
        }
        if (TextUtils.isEmpty(prefs().getString("key", ""))) {
            toast("先把 API Key 保存了，不然悬浮窗没数据");
            return;
        }
        if (quietBox.isChecked() && FloatService.inQuietHours()) {
            toast("现在是 1:00–6:00 夜间静默，不做后台常驻，6:00 自动回来");
            prefs().edit().putBoolean("running", true).apply();
            refreshFloatButton();
            startFloatService();
            return;
        }
        if (!canOverlay()) {
            toast("需要「显示在其他应用上层」权限");
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivityForResult(i, REQ_OVERLAY);
            } catch (Exception e) {
                toast("去系统设置里手动打开悬浮窗权限");
            }
            return;
        }
        startFloatService();
    }

    private void startFloatService() {
        Intent i = new Intent(this, FloatService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
        prefs().edit().putBoolean("running", true).apply();
        refreshFloatButton();
        toast("悬浮窗已开启，可以拖到任意位置");
        // 回到桌面方便看效果
        moveTaskToBack(true);
    }

    private boolean canOverlay() {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OVERLAY) {
            if (canOverlay()) startFloatService();
            else toast("没给权限，开不了悬浮窗");
        }
    }

    private void refreshFloatButton() {
        boolean running = prefs().getBoolean("running", false);
        floatBtn.setText(running ? "关闭悬浮窗" : "开启悬浮窗");
    }

    // ---------------- 刷新间隔 ----------------

    private void setInterval(long sec) {
        prefs().edit().putLong("interval", sec).apply();
        refreshIntervalButtons();
        toast("刷新间隔：" + (sec < 60 ? sec + " 秒" : (sec / 60) + " 分钟"));
        if (prefs().getBoolean("running", false)) {
            startService(new Intent(this, FloatService.class).putExtra("refresh", true));
        }
    }

    private void refreshIntervalButtons() {
        long sec = prefs().getLong("interval", 60);
        int on = 0xFF22D3EE;
        int off = 0xFFE2E8F0;
        ((Button) findViewById(R.id.btn_30s)).setTextColor(sec == 30 ? on : off);
        ((Button) findViewById(R.id.btn_1m)).setTextColor(sec == 60 ? on : off);
        ((Button) findViewById(R.id.btn_5m)).setTextColor(sec == 300 ? on : off);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshFloatButton();
        // 白天打开 App 时兜底一次（夜里静默期不拉；没悬浮窗权限也别拉，拉了只会失败反复重启）
        if (prefs().getBoolean("running", false) && !FloatService.inQuietHours() && canOverlay()) {
            try {
                Intent i = new Intent(this, FloatService.class);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
                else startService(i);
            } catch (Throwable ignored) {
            }
        }
        String last = prefs().getString("last", "");
        long t = prefs().getLong("last_time", 0);
        if (!last.isEmpty()) {
            balanceText.setText(last);
            if (t > 0) {
                detailText.setText("上次读到：" + new SimpleDateFormat("HH:mm", Locale.getDefault())
                        .format(new Date(t)));
            }
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        pool.shutdownNow();
    }
}