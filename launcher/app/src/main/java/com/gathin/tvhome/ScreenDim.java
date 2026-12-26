package com.gathin.tvhome;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;

/**
 * Screen dimmer for M3Panel: draws a translucent black accessibility overlay over every app via
 * HomeKeyService (or InputKeyService), requiring no extra permissions. Survives app switches,
 * standby, and restarts.
 */
public final class ScreenDim {
    private static final String TAG = "ScreenDim";
    public static final String KEY = "screen_dim";
    private static final String LAST_KEY = "screen_dim_last";
    public static final int MAX = 80;
    public static final int STEP = 1;

    private static View overlay;
    private static AccessibilityService owner;

    private ScreenDim() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
    }

    public static int level(Context ctx) {
        try {
            return clamp(prefs(ctx).getInt(KEY, 0));
        } catch (IllegalStateException lockedAtBoot) {
            return 0;
        }
    }

    public static int clamp(int level) {
        int stepped = Math.round(level / (float) STEP) * STEP;
        return Math.max(0, Math.min(MAX, stepped));
    }

    public static AccessibilityService host() {
        if (HomeKeyService.running != null) return HomeKeyService.running;
        return InputKeyService.running;
    }

    public static boolean available() {
        return host() != null;
    }

    public static void set(Context ctx, int level) {
        int kept = clamp(level);
        SharedPreferences.Editor edit = prefs(ctx).edit().putInt(KEY, kept);
        if (kept > 0) edit.putInt(LAST_KEY, kept);
        edit.apply();
        apply(ctx);
    }

    public static void toggle(Context ctx) {
        int current = level(ctx);
        set(ctx, current > 0 ? 0 : Math.max(STEP, clamp(prefs(ctx).getInt(LAST_KEY, 40))));
    }

    public static void apply(Context ctx) {
        AccessibilityService service = host();
        int current = level(ctx);
        if (overlay != null && (service != owner || current == 0)) remove();
        if (service == null || current == 0) return;
        if (overlay == null) {
            View layer = new View(service);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.setTitle("ScreenDim");
            try {
                ((WindowManager) service.getSystemService(Context.WINDOW_SERVICE)).addView(layer, lp);
            } catch (RuntimeException e) {
                Log.w(TAG, "cannot add dim layer", e);
                return;
            }
            overlay = layer;
            owner = service;
        }
        overlay.setBackgroundColor(Color.argb(Math.round(current * 255 / 100f), 0, 0, 0));
    }

    public static void detach(AccessibilityService service, Context ctx) {
        if (owner != service) return;
        remove();
        apply(ctx);
    }

    private static void remove() {
        if (overlay == null || owner == null) return;
        try {
            ((WindowManager) owner.getSystemService(Context.WINDOW_SERVICE)).removeView(overlay);
        } catch (RuntimeException ignored) {
        }
        overlay = null;
        owner = null;
    }
}
