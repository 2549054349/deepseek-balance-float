package com.handmade.dsbal;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * 兜底：被系统清掉后把悬浮窗拉回来。
 * 本应用有「显示在其他应用上层」权限，Android 12+ 对后台启动前台服务的限制对它豁免。
 */
public class RestartReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (ctx == null) return;
        boolean running = ctx.getSharedPreferences(FloatService.PREFS, Context.MODE_PRIVATE)
                .getBoolean("running", false);
        if (!running) return;
        try {
            Intent i = new Intent(ctx, FloatService.class);
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
            else ctx.startService(i);
        } catch (Throwable ignored) {
            // 系统不给就算了，用户下次打开 App 会重新拉起
        }
    }
}