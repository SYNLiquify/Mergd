package com.gathin.tvhome.m3;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

/**
 * Fires when M3 Home finishes installing an update. Primary delivery is the platform Android Toast
 * when notifications are enabled (POST_NOTIFICATIONS on Android 13+/14). When NotificationService
 * would suppress Toasts, persists the message key so M3Home displays a non-blocking, auto-dismissing
 * in-app banner the next time Home is foregrounded.
 */
public final class M3UpdateReceiver extends BroadcastReceiver {
    private static final String KEY_LAST_UPDATE = "last_update_seen", KEY_PENDING_TOAST = "pending_update_toast";
    static final String KEY_PENDING_BANNER_MSG = "pending_toast_msg";
    static final String UPDATE_MSG = "M3 Home updated \u2014 you can return to Home now!";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) return;
        Context app = context.getApplicationContext();
        SharedPreferences sp = app.getSharedPreferences(M3Data.PREFS, Context.MODE_PRIVATE);
        sp.edit().putBoolean(KEY_PENDING_TOAST, true).apply();
        showPlatformToast(app);
    }

    /** Called by HomeKeyService.onServiceConnected(): detects a fresh APK update and delivers via Toast or in-app banner. */
    public static void checkAndShowUpdateToast(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        try {
            PackageInfo pi = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            long updated = pi.lastUpdateTime;
            SharedPreferences sp = app.getSharedPreferences(M3Data.PREFS, Context.MODE_PRIVATE);
            long seen = sp.getLong(KEY_LAST_UPDATE, 0L);
            boolean pending = sp.getBoolean(KEY_PENDING_TOAST, false);
            if (seen == 0L && !pending) {
                sp.edit().putLong(KEY_LAST_UPDATE, updated).apply();
                return;
            }
            if (updated > seen || pending) {
                sp.edit().putLong(KEY_LAST_UPDATE, updated).putBoolean(KEY_PENDING_TOAST, false).apply();
                new Handler(Looper.getMainLooper()).postDelayed(() -> showPlatformToast(app), 400);
            }
        } catch (Exception ignored) { }
    }

    /** Reads and clears any pending in-app banner message queued when platform Toast was suppressed. */
    static String consumePendingBanner(Context ctx) {
        if (ctx == null) return null;
        SharedPreferences sp = ctx.getSharedPreferences(M3Data.PREFS, Context.MODE_PRIVATE);
        String msg = sp.getString(KEY_PENDING_BANNER_MSG, null);
        if (msg == null || msg.isEmpty()) return null;
        sp.edit().remove(KEY_PENDING_BANNER_MSG).putBoolean(KEY_PENDING_TOAST, false).apply();
        return msg;
    }

    private static void showPlatformToast(Context app) {
        new Handler(Looper.getMainLooper()).post(() -> {
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            if (nm != null && nm.areNotificationsEnabled()) {
                M3Lang.apply(app);
                Toast.makeText(app, M3Lang.t(UPDATE_MSG), Toast.LENGTH_LONG).show();
            } else {
                app.getSharedPreferences(M3Data.PREFS, Context.MODE_PRIVATE).edit()
                        .putString(KEY_PENDING_BANNER_MSG, UPDATE_MSG).apply();
            }
        });
    }
}
