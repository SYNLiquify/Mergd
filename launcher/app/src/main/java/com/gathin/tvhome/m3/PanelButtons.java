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
 * Settings menu otherwise), which of its buttons/sliders/custom apps show, and in what order.
 */
public final class PanelButtons {
    static final String ON = "quick_panel", ORDER = "panel_order", HIDDEN = "panel_hidden",
            DIMMER = "quick_dimmer", APPS = "panel_apps", THEMED_APPS = "panel_themed_apps",
            ALPHA = "panel_alpha", OUTLINE = "panel_outline", SHADOW = "panel_shadow",
            WIDE = "panel_wide";
    static final String APP_PREFIX = "app:";
    static final int MAX_APPS = 6;
    static final String VOLUME = "volume", DIMMER_ID = "dimmer",
            NETWORK = "network", BLUETOOTH = "bluetooth", PICTURE = "picture", SOUND = "sound",
            CAPTIONS = "captions", TIMER = "timer", SCREENSAVER = "screensaver", OFF = "off",
            MANAGE_APPS = "manage_apps", STORAGE = "storage", INPUTS = "inputs", ACCESSIBILITY = "accessibility";
    static final List<String> ALL = Arrays.asList(
            VOLUME, DIMMER_ID,
            NETWORK, BLUETOOTH, PICTURE, SOUND, CAPTIONS, TIMER, SCREENSAVER, OFF,
            MANAGE_APPS, STORAGE, INPUTS, ACCESSIBILITY);
    /** Extra panels start hidden by default so Quick Settings stays compact until the user enables them. */
    private static final String DEFAULT_HIDDEN = MANAGE_APPS + "," + STORAGE + "," + INPUTS + "," + ACCESSIBILITY;

    private PanelButtons() { }

    static boolean on(Context c) { return M3Data.opt(c, ON, true); }

    static boolean isSlider(String id) { return VOLUME.equals(id) || DIMMER_ID.equals(id); }

    static Set<String> wide(Context c) {
        String saved = M3Data.optString(c, WIDE);
        Set<String> out = new LinkedHashSet<>();
        if (saved == null || saved.isEmpty()) return out;
        for (String id : saved.split(",")) if (isSlider(id)) out.add(id);
        return out;
    }

    static boolean isWide(Context c, String id) { return isSlider(id) && wide(c).contains(id); }

    static void setWide(Context c, String id, boolean on) {
        if (!isSlider(id)) return;
        Set<String> w = wide(c);
        if (on) w.add(id); else w.remove(id);
        M3Data.setOpt(c, WIDE, android.text.TextUtils.join(",", w));
    }

    static boolean isApp(String id) { return id != null && id.startsWith(APP_PREFIX) && id.length() > APP_PREFIX.length(); }

    static String appId(String pkg) { return APP_PREFIX + pkg; }

    static String appPkg(String id) { return isApp(id) ? id.substring(APP_PREFIX.length()) : ""; }

    static boolean dimmerOn(Context c) { return !hidden(c).contains(DIMMER_ID); }

    static boolean themedApps(Context c) { return M3Data.opt(c, THEMED_APPS, true); }

    /** Panel background opacity in percent: 100, 92, 80, 68, 55 (default 92). */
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
        // Keep ORDER synced: drop removed custom apps, append any new ones
        List<String> cur = order(c);
        Set<String> keep = new LinkedHashSet<>();
        for (String p : pkgs) keep.add(appId(p));
        cur.removeIf(id -> isApp(id) && !keep.contains(id));
        for (String p : pkgs) {
            String aid = appId(p);
            if (!cur.contains(aid)) cur.add(aid);
        }
        M3Data.setOpt(c, ORDER, android.text.TextUtils.join(",", cur));
    }

    static void addApp(Context c, String pkg) {
        List<String> pkgs = apps(c);
        if (pkgs.contains(pkg) || pkgs.size() >= MAX_APPS) return;
        pkgs.add(pkg);
        setApps(c, pkgs);
    }

    static void removeApp(Context c, String pkg) {
        List<String> pkgs = apps(c);
        pkgs.remove(pkg);
        setApps(c, pkgs);
    }

    /** What both gears open: the panel, or the Settings menu when the panel is switched off. */
    public static Class<?> screen(Context c) { return on(c) ? M3Panel.class : M3SettingsMenu.class; }

    /** Every button/slider/custom app in the saved order; new built-ins (like Volume/Dimmer on upgrade) stay in place. */
    static List<String> order(String saved, List<String> appPkgs) {
        Set<String> validApps = new LinkedHashSet<>();
        if (appPkgs != null) for (String p : appPkgs) validApps.add(appId(p));
        List<String> parsed = new ArrayList<>();
        boolean hasSliders = false;
        if (saved != null && !saved.isEmpty()) {
            for (String id : saved.split(",")) {
                if (ALL.contains(id) || validApps.contains(id)) {
                    if (!parsed.contains(id)) parsed.add(id);
                    if (VOLUME.equals(id) || DIMMER_ID.equals(id)) hasSliders = true;
                }
            }
        }
        Set<String> out = new LinkedHashSet<>();
        // If upgrading from a saved order that didn't include sliders yet, put Volume & Dimmer at the top.
        if (!parsed.isEmpty() && !hasSliders) {
            out.add(VOLUME);
            out.add(DIMMER_ID);
        }
        out.addAll(parsed);
        out.addAll(ALL);
        out.addAll(validApps);
        return new ArrayList<>(out);
    }

    static List<String> order(String saved) { return order(saved, null); }

    /** order with id moved one place among the items in shown; hidden/absent ones keep their places. */
    static List<String> move(List<String> order, List<String> shown, String id, int by) {
        List<String> out = new ArrayList<>(order);
        int to = shown.indexOf(id) + by;
        if (!shown.contains(id) || to < 0 || to >= shown.size()) return out;
        String other = shown.get(to);
        int a = out.indexOf(id), b = out.indexOf(other);
        if (a < 0 || b < 0) return out;
        out.set(a, other);
        out.set(b, id);
        return out;
    }

    static Set<String> hidden(String saved) {
        Set<String> out = new LinkedHashSet<>(Arrays.asList(saved.split(",")));
        out.retainAll(ALL);
        return out;
    }

    static List<String> order(Context c) { return order(M3Data.optString(c, ORDER), apps(c)); }

    static Set<String> hidden(Context c) {
        android.content.SharedPreferences p = c.getSharedPreferences(M3Data.PREFS, Context.MODE_PRIVATE);
        String saved = p.contains(HIDDEN) ? p.getString(HIDDEN, "") : DEFAULT_HIDDEN;
        Set<String> out = hidden(saved == null ? "" : saved);
        // Honor legacy quick_dimmer=false once if dimmer wasn't explicitly saved yet
        if (p.contains(DIMMER) && !p.getBoolean(DIMMER, true) && !p.getString(ORDER, "").contains(DIMMER_ID)) {
            out.add(DIMMER_ID);
        }
        return out;
    }

    /** The items this TV can have (sliders, built-ins, custom apps), in the person's order, switched off ones too. */
    static List<String> here(Context c) {
        List<String> out = order(c);
        out.removeIf(id -> !possible(c, id));
        return out;
    }

    /** A button whose page this TV doesn't have is left out. Sleep timer and Turn off stay: see needsHelper(). */
    private static boolean possible(Context c, String id) {
        if (isApp(id)) return M3Data.launchIntent(c, appPkg(id)) != null;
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

    static String name(Context c, String id) {
        if (isApp(id)) return M3Data.appLabel(c, appPkg(id));
        return name(id);
    }

    static String name(String id) {
        String raw;
        switch (id) {
            case VOLUME: raw = "Volume"; break;
            case DIMMER_ID: raw = "Dimmer"; break;
            case NETWORK: raw = "Network"; break;
            case BLUETOOTH: raw = "Bluetooth"; break;
            case PICTURE: raw = "Picture"; break;
            case SOUND: raw = "Sound"; break;
            case CAPTIONS: raw = "Captions"; break;
            case TIMER: raw = "Sleep timer"; break;
            case SCREENSAVER: raw = "Screensaver"; break;
            case MANAGE_APPS: raw = "Apps"; break;
            case STORAGE: raw = "Storage"; break;
            case INPUTS: raw = "Inputs"; break;
            case ACCESSIBILITY: raw = "Accessibility"; break;
            default: raw = "Turn off"; break;
        }
        return M3Lang.t(raw);
    }

    static int icon(String id) {
        switch (id) {
            case VOLUME: return R.drawable.m3_ic_volume;
            case DIMMER_ID: return R.drawable.m3_ic_brightness;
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
