package com.handmade.dsbal;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 悬浮窗本体：一个很小的余额条，可上下左右拖，松手记住位置，点一下立刻刷新。
 */
public class FloatService extends Service {

    public static final String PREFS = "dsbal";
    private static final int NOTI_ID = 101;
    private static final String CHANNEL = "bal";

    private WindowManager wm;
    private View view;
    private TextView text;
    private View dot;
    private WindowManager.LayoutParams lp;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private Runnable ticker;

    /** 夜间静默：凌晨 1 点到 6 点不常驻，到点自己退出、6 点自己回来 */
    public static final int QUIET_FROM = 1;
    public static final int QUIET_TO = 6;

    public static boolean inQuietHours() {
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return h >= QUIET_FROM && h < QUIET_TO;
    }

    private void wakeAtSix() {
        try {
            java.util.Calendar c = java.util.Calendar.getInstance();
            java.util.Calendar t = (java.util.Calendar) c.clone();
            t.set(java.util.Calendar.HOUR_OF_DAY, QUIET_TO);
            t.set(java.util.Calendar.MINUTE, 0);
            t.set(java.util.Calendar.SECOND, 10);
            t.set(java.util.Calendar.MILLISECOND, 0);
            if (!t.after(c)) t.add(java.util.Calendar.DAY_OF_MONTH, 1);
            android.app.AlarmManager am = (android.app.AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent i = new Intent(this, RestartReceiver.class);
            int flags = Build.VERSION.SDK_INT >= 23
                    ? android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE
                    : android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            android.app.PendingIntent pi = android.app.PendingIntent.getBroadcast(this, 8, i, flags);
            // 系统在深睡里可能推迟几分钟，这里只要求「6 点后尽快」，不追求秒级
            am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, t.getTimeInMillis(), pi);
        } catch (Throwable ignored) {
        }
    }

    private boolean quietOn() {
        return sp.getBoolean("quiet", true);
    }

    private SharedPreferences sp;
    private boolean busy;
    private int touchSlop;
    /** 本次 onCreate 是否真的起来了（夜间静默、启动失败都为 false） */
    private boolean startOk;
    /** onTimeout 已经排过重启，onDestroy 不要再用 90 秒覆盖它 */
    private boolean restartPending;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sp = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        touchSlop = Math.round(6 * getResources().getDisplayMetrics().density);
        if (quietOn() && inQuietHours()) {
            // 夜间不做后台常驻：排好 6:00 的闹钟就退出，running 保持 true
            sp.edit().putBoolean("running", true).apply();
            wakeAtSix();
            stopSelf();
            return;
        }
        if (!startAsForeground()) {
            failAndStop();
            return;
        }
        if (!buildOverlay()) {
            failAndStop();
            return;
        }
        startOk = true;
        startTicker();
    }

    /**
     * 起不来就把「运行中」标记撤回再退出：否则 onDestroy 会看到 running 仍是 true，
     * 再排一次 90 秒重启，失败又重启，永远循环（权限被撤、通知被禁时最典型）。
     */
    private void failAndStop() {
        startOk = false;
        if (sp != null) sp.edit().putBoolean("running", false).apply();
        stopSelf();
    }

    private boolean startAsForeground() {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                    NotificationChannel ch = new NotificationChannel(CHANNEL, "余额悬浮",
                            NotificationManager.IMPORTANCE_MIN);
                    ch.setShowBadge(false);
                    nm.createNotificationChannel(ch);
                }
            }
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, CHANNEL)
                    : new Notification.Builder(this);
            Notification n = b.setContentTitle("余额悬浮运行中")
                    .setContentText("点悬浮条可立即刷新")
                    .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                    .setOngoing(true)
                    .build();
            startForeground(NOTI_ID, n);
            return true;
        } catch (Throwable t) {
            // 起不来前台服务就别硬撑，否则 5 秒后系统会判 ANR
            return false;
        }
    }

    private boolean buildOverlay() {
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return false;

        view = LayoutInflater.from(this).inflate(R.layout.float_view, null);
        text = view.findViewById(R.id.ftext);
        dot = view.findViewById(R.id.fdot);

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = sp.getInt("x", 24);
        lp.y = sp.getInt("y", 260);

        view.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int startX, startY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startX = lp.x;
                        startY = lp.y;
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int dx = Math.round(e.getRawX() - downRawX);
                        int dy = Math.round(e.getRawY() - downRawY);
                        if (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop) moved = true;
                        moveTo(startX + dx, startY + dy);
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        if (moved) {
                            sp.edit().putInt("x", lp.x).putInt("y", lp.y).apply();
                        } else {
                            refreshNow();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        try {
            wm.addView(view, lp);
        } catch (Throwable t) {
            // 多半是没有「显示在其他应用上层」权限，返回 false 交给 onCreate 收尾
            return false;
        }
        return true;
    }

    /** 拖动时顺便挡住越界，别拖出屏幕找不回来 */
    private void moveTo(int x, int y) {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int w = view.getWidth() > 0 ? view.getWidth() : Math.round(90 * getResources().getDisplayMetrics().density);
        int h = view.getHeight() > 0 ? view.getHeight() : Math.round(36 * getResources().getDisplayMetrics().density);
        if (x < 0) x = 0;
        if (y < 0) y = 0;
        if (x > screenW - w) x = Math.max(0, screenW - w);
        if (y > screenH - h) y = Math.max(0, screenH - h);
        lp.x = x;
        lp.y = y;
        try {
            wm.updateViewLayout(view, lp);
        } catch (Throwable ignored) {
        }
    }

    private void startTicker() {
        ticker = new Runnable() {
            @Override
            public void run() {
                if (quietOn() && inQuietHours()) {
                    wakeAtSix();
                    stopSelf();
                    return;
                }
                refreshNow();
                handler.postDelayed(this, intervalMs());
            }
        };
        handler.post(ticker);
    }

    private long intervalMs() {
        long sec = sp.getLong("interval", 60);
        if (sec < 15) sec = 60;
        return sec * 1000L;
    }

    private void refreshNow() {
        if (busy) return;
        final String key = sp.getString("key", "");
        if (key.isEmpty()) {
            applyState("未填 Key", 0xFFFB923C);
            return;
        }
        busy = true;
        applyState("…", 0xFF64748B);
        pool.execute(() -> {
            try {
                final DeepSeekApi.Balance b = DeepSeekApi.fetch(key);
                handler.post(() -> {
                    busy = false;
                    String s = b.shortText();
                    if (!b.available) s = s + " 用完";
                    text.setText(s);
                    dot.setBackgroundColor(b.available ? 0xFF22D3EE : 0xFFF87171);
                    sp.edit().putString("last", s)
                            .putLong("last_time", System.currentTimeMillis()).apply();
                });
            } catch (final Throwable t) {
                handler.post(() -> {
                    busy = false;
                    // 刷新失败不清空余额：有旧值就继续显示旧值，只把状态点变橙，点一下可手动重试
                    String old = sp.getString("last", "");
                    if (!old.isEmpty()) {
                        text.setText(old);
                        dot.setBackgroundColor(0xFFFFA94D);
                    } else {
                        dot.setBackgroundColor(0xFFF87171);
                        text.setText("查询失败");
                    }
                });
            }
        });
    }

    private void applyState(String s, int color) {
        if (text != null) text.setText(s);
        if (dot != null) dot.setBackgroundColor(color);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // 夜间静默或启动失败时 onCreate 已经 stopSelf，这里不能再去抢前台，
        // 否则会白闪一条通知、还会把 running 又写回 true 造成反复重启
        if (!startOk) return START_NOT_STICKY;
        // 被兜底闹钟再次拉起时，保证仍处于前台状态
        startAsForeground();
        sp.edit().putBoolean("running", true).apply();
        if (intent != null && intent.getBooleanExtra("refresh", false)) {
            handler.post(this::refreshNow);
        }
        return START_STICKY;
    }

    /** Android 15 起前台服务有最长运行时间，超时前主动结束，交给兜底闹钟重新拉起 */
    @Override
    public void onTimeout(int startId) {
        restartPending = true;
        scheduleRestart(20 * 1000L);
        stopSelf();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // 从最近任务划掉也继续挂
        scheduleRestart(60 * 1000L);
    }

    /** 排一次兜底重启，被清掉后一两分钟内把悬浮条拉回来 */
    private void scheduleRestart(long delayMs) {
        try {
            android.app.AlarmManager am = (android.app.AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent i = new Intent(this, RestartReceiver.class);
            int flags = Build.VERSION.SDK_INT >= 23
                    ? android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE
                    : android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            android.app.PendingIntent pi = android.app.PendingIntent.getBroadcast(this, 7, i, flags);
            am.set(android.app.AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + delayMs, pi);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        pool.shutdownNow();
        if (wm != null && view != null) {
            try {
                wm.removeView(view);
            } catch (Throwable ignored) {
            }
        }
        // 用户主动关时 MainActivity 已把 running 置 false，这里就不再拉起
        if (sp.getBoolean("running", false)) {
            if (quietOn() && inQuietHours()) {
                wakeAtSix();
            } else if (!restartPending) {
                scheduleRestart(90 * 1000L);
            }
        }
        super.onDestroy();
    }
}