package com.gathin.tvhome.m3;

import android.content.Context;
import android.content.Intent;

import com.gathin.tvhome.InputNamesBridge;
import com.gathin.tvhome.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Quick settings as the person set it up in Launcher settings: whether the gears open it at all (the two-row
 * Settings menu otherwise), which of its buttons show, and in what order.
 */
public final class PanelButtons {
    static final String ON = "quick_panel", ORDER = "panel_order", HIDDEN = "panel_hidden",
            DIMMER = "quick_dimmer", APPS = "panel_apps", THEMED_APPS = "panel_themed_apps",
            ALPHA = "panel_alpha", OUTLINE = "panel_outline", SHADOW = "panel_shadow";
    static final int MAX_APPS = 6;
    static final String NETWORK = "network", BLUETOOTH = "bluetooth", PICTURE = "picture", SOUND = "sound",
            CAPTIONS = "captions", TIMER = "timer", SCREENSAVER = "screensaver", OFF = "off",
            MANAGE_APPS = "manage_apps", STORAGE = "storage", INPUTS = "inputs", ACCESSIBILITY = "accessibility";
    static final List<String> ALL = Arrays.asList(
            NETWORK, BLUETOOTH, PICTURE, SOUND, CAPTIONS, TIMER, SCREENSAVER, OFF,
            MANAGE_APPS, STORAGE, INPUTS, ACCESSIBILITY);
    /** Extra panels start hidden by default so Quick Settings stays compact until the user enables them. */
    private static final String DEFAULT_HIDDEN = MANAGE_APPS + "," + STORAGE + "," + INPUTS + "," + ACCESSIBILITY;

    private PanelButtons() { }

    static boolean on(Context c) { return M3Data.opt(c, ON, true); }

    static boolean dimmerOn(Context c) { return M3Data.opt(c, DIMMER, true); }

    static boolean themedApps(Context c) { return M3Data.opt(c, THEMED_APPS, true); }

    /** Panel background opacity in percent: 100, 88, 74, 60 (default 92). */
    static int alpha(Context c) { return M3Data.optInt(c, ALPHA, 92); }

    /** Panel border style: 0 Off, 1 Subtle, 2 Accent, 3 Bright (default 1). */
    static int outline(Context c) { return M3Data.optInt(c, OUTLINE, 1); }

    /** Panel drop shadow depth: 0 Off, 1 Soft, 2 Medium, 3 Deep (default 2). */
    static int shadow(Context c) { return M3Data.optInt(c, SHADOW, 2); }

    static List<String> apps(Context c) {
        String saved = M3Data.optString(c, APPS);
        List<String> out = new ArrayList<>();
        if (saved == null || saved.isEmpty()) return out;
        for (String p : saved.split(",")) if (!p.isEmpty() && !out.contains(p)) out.add(p);
        return out;
    }

    static void setApps(Context c, List<String> pkgs) {
        M3Data.setOpt(c, APPS, android.text.TextUtils.join(",", pkgs));
    }

    /** What both gears open: the panel, or the Settings menu when the panel is switched off. */
    public static Class<?> screen(Context c) { return on(c) ? M3Panel.class : M3SettingsMenu.class; }

    /** Every button in the saved order; ones it doesn't name (new in an update) come after, in their usual order. */
    static List<String> order(String saved) {
        Set<String> out = new LinkedHashSet<>();
        for (String id : saved.split(",")) if (ALL.contains(id)) out.add(id);
        out.addAll(ALL);
        return new ArrayList<>(out);
    }

    /** order with id moved one place among the buttons in shown; the ones this TV doesn't have keep their places. */
    static List<String> move(List<String> order, List<String> shown, String id, int by) {
        List<String> out = new ArrayList<>(order);
        int to = shown.indexOf(id) + by;
        if (!shown.contains(id) || to < 0 || to >= shown.size()) return out;
        String other = shown.get(to);
        int a = out.indexOf(id), b = out.indexOf(other);
        out.set(a, other);
        out.set(b, id);
        return out;
    }

    static Set<String> hidden(String saved) {
        Set<String> out = new LinkedHashSet<>(Arrays.asList(saved.split(",")));
        out.retainAll(ALL);
        return out;
    }

    static List<String> order(Context c) { return order(M3Data.optString(c, ORDER)); }

    static Set<String> hidden(Context c) {
        android.content.SharedPreferences p = c.getSharedPreferences(M3Data.PREFS, Context.MODE_PRIVATE);
        String saved = p.contains(HIDDEN) ? p.getString(HIDDEN, "") : DEFAULT_HIDDEN;
        return hidden(saved == null ? "" : saved);
    }

    /** The buttons this TV can have, in the person's order, switched off ones too. */
    static List<String> here(Context c) {
        List<String> out = order(c);
        out.removeIf(id -> !possible(c, id));
        return out;
    }

    /** A button whose page this TV doesn't have is left out. Sleep timer and Turn off stay: see needsHelper(). */
    private static boolean possible(Context c, String id) {
        switch (id) {
            case BLUETOOTH: case PICTURE: case SOUND: return page(c, id) != null;
            case TIMER: case OFF: return android.os.Build.VERSION.SDK_INT >= 28;
            default: return true;
        }
    }

    /** These work through the launcher's accessibility helper, and wait for it to be on. */
    static boolean needsHelper(String id) {
        return (id.equals(TIMER) || id.equals(OFF)) && !InputNamesBridge.canSleep();
    }

    /** The TV's page behind a button. Network always has one: TV settings, where the TV has no page for it alone. */
    static Intent page(Context c, String id) {
        switch (id) {
            case NETWORK: return InputNamesBridge.networkSettings(c);
            case BLUETOOTH: return M3Home.bluetoothPage(c);
            case PICTURE: return InputNamesBridge.pictureSettings(c);
            case SOUND: return InputNamesBridge.soundSettings(c);
            default: return null;
        }
    }

    static String name(String id) {
        switch (id) {
            case NETWORK: return "Network";
            case BLUETOOTH: return "Bluetooth";
            case PICTURE: return "Picture";
            case SOUND: return "Sound";
            case CAPTIONS: return "Captions";
            case TIMER: return "Sleep timer";
            case SCREENSAVER: return "Screensaver";
            case MANAGE_APPS: return "Apps";
            case STORAGE: return "Storage";
            case INPUTS: return "Inputs";
            case ACCESSIBILITY: return "Accessibility";
            default: return "Turn off";
        }
    }

    static int icon(String id) {
        switch (id) {
            case NETWORK: return R.drawable.m3_ic_wifi;
            case BLUETOOTH: return R.drawable.m3_ic_bluetooth;
            case PICTURE: return R.drawable.m3_ic_tv;
            case SOUND: return R.drawable.m3_ic_volume;
            case CAPTIONS: return R.drawable.m3_ic_captions;
            case TIMER: return R.drawable.m3_ic_timer;
            case SCREENSAVER: return R.drawable.m3_ic_picture;
            case MANAGE_APPS: return R.drawable.m3_ic_apps;
            case STORAGE: return R.drawable.m3_ic_delete;
            case INPUTS: return R.drawable.m3_ic_input;
            case ACCESSIBILITY: return R.drawable.m3_ic_person;
            default: return R.drawable.m3_ic_power;
        }
    }
}
