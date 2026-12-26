package com.gathin.tvhome.m3;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.gathin.tvhome.R;

/**
 * Fires when M3 Home finishes installing an update. Because Android 11+ silently drops background Toasts
 * from BroadcastReceivers, we record the update flag here AND display a crisp Material 3 Expressive
 * floating pill overlay via HomeKeyService (TYPE_ACCESSIBILITY_OVERLAY) so it reliably shows over any app.
 */
public final class M3UpdateReceiver extends BroadcastReceiver {
    private static final String KEY_LAST_UPDATE = "last_update_seen", KEY_PENDING_TOAST = "pending_update_toast";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) return;
        Context app = context.getApplicationContext();
        SharedPreferences sp = app.getSharedPreferences(M3Data.PREFS, Context.MODE_PRIVATE);
        sp.edit().putBoolean(KEY_PENDING_TOAST, true).apply();
        new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(app, M3Lang.t("M3 Home updated \u2014 you can return to Home now!"), Toast.LENGTH_LONG).show());
    }

    /** Called by HomeKeyService.onServiceConnected(): detects a fresh APK update and shows an overlay toast over any app. */
    public static void checkAndShowOverlay(AccessibilityService svc) {
        if (svc == null) return;
        try {
            PackageInfo pi = svc.getPackageManager().getPackageInfo(svc.getPackageName(), 0);
            long updated = pi.lastUpdateTime;
            SharedPreferences sp = svc.getSharedPreferences(M3Data.PREFS, Context.MODE_PRIVATE);
            long seen = sp.getLong(KEY_LAST_UPDATE, 0L);
            boolean pending = sp.getBoolean(KEY_PENDING_TOAST, false);
            if (seen == 0L && !pending) {
                sp.edit().putLong(KEY_LAST_UPDATE, updated).apply();
                return;
            }
            if (updated > seen || pending) {
                sp.edit().putLong(KEY_LAST_UPDATE, updated).putBoolean(KEY_PENDING_TOAST, false).apply();
                new Handler(Looper.getMainLooper()).postDelayed(() -> showOverlayToast(svc), 400);
            }
        } catch (Exception ignored) { }
    }

    private static void showOverlayToast(AccessibilityService svc) {
        try {
            M3Style.init(svc);
            WindowManager wm = svc.getSystemService(WindowManager.class);
            if (wm == null) return;

            LinearLayout pill = new LinearLayout(svc);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            int pH = M3Style.u(16), pV = M3Style.u(10);
            pill.setPadding(pH, pV, pH, pV);
            GradientDrawable bg = M3Style.round(M3Style.withAlpha(M3Style.surfaceContainer, 0.96f), 99);
            bg.setStroke(M3Style.u(1.4f), M3Style.withAlpha(M3Style.primary, 0.85f));
            pill.setBackground(bg);
            pill.setElevation(M3Style.u(14));

            ImageView ic = new ImageView(svc);
            ic.setImageResource(R.drawable.m3_ic_info);
            ic.setImageTintList(android.content.res.ColorStateList.valueOf(M3Style.primary));
            pill.addView(ic, new LinearLayout.LayoutParams(M3Style.u(16), M3Style.u(16)));

            TextView tv = new TextView(svc);
            tv.setText(M3Lang.t("M3 Home updated \u2014 you can return to Home now!"));
            tv.setTextColor(M3Style.onSurface);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Style.u(12));
            tv.setTypeface(M3Style.flex(700, 102));
            tv.setIncludeFontPadding(false);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
            tlp.leftMargin = M3Style.u(10);
            pill.addView(tv, tlp);

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.y = M3Style.u(36);

            pill.setAlpha(0f);
            pill.setTranslationY(M3Style.u(14));
            wm.addView(pill, lp);
            pill.animate().alpha(1f).translationY(0f).setDuration(240).start();

            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                pill.animate().alpha(0f).translationY(M3Style.u(10)).setDuration(260)
                        .withEndAction(() -> {
                            try { wm.removeView(pill); } catch (Exception ignored) { }
                        }).start();
            }, 3800);
        } catch (Exception ignored) { }
    }
}
