package com.gathin.tvhome.m3;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.gathin.tvhome.R;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Launcher settings, from the gear's menu on Home: how Home looks, which For you rows show, Live TV, the sources and
 * setup. Every change is saved at once; Home rebuilds itself when it comes back to the front (M3Data.settingsRev).
 * Choices change with OK or Left/Right; Back leaves a sub-page, then the settings.
 */
public class M3Settings extends Activity {

    private static final int MAIN = 0, LIVE_APPS = 1, XPERIENCE = 2, TOP_LEFT = 3, ASSISTANT = 4, UPDATE = 5,
            HOME_APPS = 6, WEATHER = 7, PANEL_APPS = 9, SEARCH_PAGE = 10, THEME_EDITOR = 11, LANG_PAGE = 12, LANG_STORAGE = 13;
    private static final int CAT_HOME = 0, CAT_LOOK = 1, CAT_APPS = 2, CAT_WEATHER = 3, CAT_SCREENSAVER = 4,
            CAT_QUICK = 5, CAT_SOURCES = 6, CAT_STORAGE = 7, CAT_SYSTEM = 8;
    private static final String[] CAT_NAMES = {"Home", "Look", "Apps", "Clock & Weather", "Screensaver", "Quick settings", "Sources & Live TV", "Storage", "System"};
    private static final int[] CAT_ICONS = {
            R.drawable.m3_ic_open, R.drawable.m3_ic_tune, R.drawable.m3_ic_apps, R.drawable.m3_wx_partly,
            R.drawable.m3_ic_picture, R.drawable.m3_ic_quick, R.drawable.m3_ic_live, R.drawable.m3_ic_delete, R.drawable.m3_ic_settings};
    /** Opens at the top left button's choices (holding OK on it). */
    static final String EXTRA_TOP_LEFT = "top_left";
    /** Opens at the apps in For you's row; Back then returns to Home. */
    static final String EXTRA_HOME_APPS = "home_apps";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private TextView title, help, status, paneTitle;
    private FrameLayout previewSlot;
    private LinearLayout list, sidebar;
    private final List<LinearLayout> navPills = new ArrayList<>();
    private ScrollView scroll;
    private int page = MAIN;
    private int activeCat = CAT_HOME;
    /** The main page's focused row, to return to from a sub-page. */
    private int mainFocus;
    private int editorPresetIdx;
    private boolean busy;
    private boolean rebuilding;
    private Runnable pendingThemeRefresh;
    private int pendingThemeFocus = -1;
    /** Hears from Android's installer about an update. */
    private android.content.BroadcastReceiver installing;
    private M3Rows rows;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        M3Style.init(this);
        build();
        if (b == null && getIntent().getBooleanExtra(EXTRA_TOP_LEFT, false)) showTopLeft();
        else if (b == null && getIntent().getBooleanExtra(EXTRA_HOME_APPS, false)) showHomeApps();
        else {
            selectCategory(CAT_HOME, false);
            if (!navPills.isEmpty()) navPills.get(0).requestFocus();
        }
        maybeAskNotificationPermission();
    }

    /** Lazily asks for POST_NOTIFICATIONS once when entering Settings on API 33+ so platform Toasts are not suppressed. */
    private void maybeAskNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return;
        if (M3Data.opt(this, "notif_perm_asked", false)) return;
        M3Data.setOpt(this, "notif_perm_asked", true);
        requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 52);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (page == MAIN && list != null) selectCategory(activeCat, false);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        stopListening();
    }

    @Override
    public void onBackPressed() {
        if (busy) return;
        if (page == HOME_APPS && getIntent().getBooleanExtra(EXTRA_HOME_APPS, false)) { finish(); return; }
        if (page == TOP_LEFT && getIntent().getBooleanExtra(EXTRA_TOP_LEFT, false)) { finish(); return; }
        if (page == MAIN && qsMovingId != null) {
            qsMovingId = null;
            renderQuickPreview(qsSelectedId);
            lockRightPaneFocus();
            status.setText(M3Lang.t("Placed."));
            return;
        }
        if (page != MAIN) {
            selectCategory(activeCat, true);
            return;
        }
        // If focus is inside the right pane, Back returns focus to the active sidebar pill; from sidebar, exit Settings.
        View f = getCurrentFocus();
        if (f != null && !navPills.contains(f) && activeCat >= 0 && activeCat < navPills.size()) {
            navPills.get(activeCat).requestFocus();
            return;
        }
        super.onBackPressed();
    }

    // ------------------------------------------------------------------ layout (RELaunch two-pane sidebar in M3 Expressive)

    private int u(float v) { return M3Style.u(v); }

    private TextView text(float size, android.graphics.Typeface tf, int color) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, u(size));
        t.setTypeface(tf);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        return t;
    }

    private void build() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(M3Style.surface);
        root.setClipChildren(false);
        setContentView(root);

        // Left sidebar: Settings title + persistent category pills + contextual help
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setClipChildren(false);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(u(252), -1, Gravity.TOP | Gravity.START);
        lp.leftMargin = u(44);
        lp.topMargin = u(24);
        lp.bottomMargin = u(16);
        root.addView(left, lp);

        TextView chip = text(8.5f, M3Style.flex(650, 100), M3Style.onSurface);
        chip.setText("Mergd");
        chip.setLetterSpacing(.04f);
        chip.setPadding(u(8), u(3), u(8), u(3));
        chip.setBackground(M3Style.round(M3Style.tertiaryContainer, 6));
        left.addView(chip, new LinearLayout.LayoutParams(-2, -2));

        title = text(26, M3Style.flex(900, 120), M3Style.onSurface);
        title.setText(M3Lang.t("Settings"));
        title.setLetterSpacing(-.02f);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = u(8);
        left.addView(title, tp);

        sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setClipChildren(false);
        sidebar.setClipToPadding(false);
        LinearLayout.LayoutParams sbp = new LinearLayout.LayoutParams(-1, -2);
        sbp.topMargin = u(12);
        left.addView(sidebar, sbp);

        // Search pill at top of sidebar (RELaunch-style)
        LinearLayout searchPill = new LinearLayout(this);
        searchPill.setId(View.generateViewId());
        searchPill.setOrientation(LinearLayout.HORIZONTAL);
        searchPill.setGravity(Gravity.CENTER_VERTICAL);
        searchPill.setPadding(u(14), u(8), u(14), u(8));
        searchPill.setFocusable(true);
        ImageView sic = new ImageView(this);
        sic.setImageResource(R.drawable.m3_ic_search);
        searchPill.addView(sic, new LinearLayout.LayoutParams(u(15), u(15)));
        TextView slbl = text(11.5f, M3Style.flex(600, 100), M3Style.onSurfaceVar);
        slbl.setText(M3Lang.t("Search settings"));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, -2, 1);
        slp.leftMargin = u(10);
        searchPill.addView(slbl, slp);
        Runnable paintSearch = () -> {
            boolean f = searchPill.isFocused();
            boolean on = page == SEARCH_PAGE;
            int bg = f ? M3Style.primary : on ? M3Style.secondaryContainer : M3Style.surfaceHigh;
            int fg = f ? M3Style.onPrimary : on ? M3Style.onSecondaryContainer : M3Style.onSurfaceVar;
            android.graphics.drawable.GradientDrawable gd = M3Style.round(bg, 99);
            if (!f) gd.setStroke(u(1), M3Style.withAlpha(M3Style.outline, .45f));
            searchPill.setBackground(gd);
            sic.setImageTintList(android.content.res.ColorStateList.valueOf(fg));
            slbl.setTextColor(fg);
        };
        paintSearch.run();
        searchPill.setOnFocusChangeListener((v, has) -> {
            M3Style.springScale(v, has ? 1.04f : 1f);
            if (has && help != null && help.getTag() instanceof String) help.setText((String) help.getTag());
            paintSearch.run();
        });
        searchPill.setOnClickListener(v -> showSearch());
        searchPill.setOnKeyListener((v, code, e) -> {
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                if (code == KeyEvent.KEYCODE_DPAD_UP) return true;
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) { showSearch(); return true; }
            }
            return false;
        });
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(-1, -2);
        spLp.bottomMargin = u(8);
        sidebar.addView(searchPill, spLp);

        navPills.clear();
        for (int i = 0; i < CAT_NAMES.length; i++) {
            final int idx = i;
            LinearLayout pill = new LinearLayout(this);
            pill.setId(View.generateViewId());
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            pill.setPadding(u(14), u(8), u(14), u(8));
            pill.setFocusable(true);
            ImageView ic = new ImageView(this);
            ic.setImageResource(CAT_ICONS[i]);
            pill.addView(ic, new LinearLayout.LayoutParams(u(15), u(15)));
            TextView lbl = text(11.5f, M3Style.flex(700, 102), M3Style.onSurface);
            lbl.setText(M3Lang.t(CAT_NAMES[i]));
            lbl.setMaxLines(1);
            LinearLayout.LayoutParams lblp = new LinearLayout.LayoutParams(0, -2, 1);
            lblp.leftMargin = u(10);
            pill.addView(lbl, lblp);
            pill.setOnFocusChangeListener((v, has) -> {
                M3Style.springScale(v, has ? 1.04f : 1f);
                if (!rebuilding && has) {
                    if (page != MAIN || activeCat != idx) selectCategory(idx, false);
                    else if (help != null && help.getTag() instanceof String) help.setText((String) help.getTag());
                }
                paintNavPills();
                paintSearch.run();
            });
            pill.setOnClickListener(v -> selectCategory(idx, true));
            pill.setOnKeyListener((v, code, e) -> {
                if (e.getAction() == KeyEvent.ACTION_DOWN) {
                    if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        focusRightPane();
                        return true;
                    }
                    if (code == KeyEvent.KEYCODE_DPAD_DOWN && idx == CAT_NAMES.length - 1) return true;
                }
                return false;
            });
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) pp.topMargin = u(4);
            sidebar.addView(pill, pp);
            navPills.add(pill);
        }

        help = text(10f, M3Style.flex(420, 100), M3Style.onSurfaceVar);
        help.setLineSpacing(u(2f), 1);
        help.setMaxLines(2);
        help.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, 0, 1f);
        hp.topMargin = u(10);
        left.addView(help, hp);

        status = text(10f, M3Style.flex(600, 100), M3Style.primary);
        status.setMaxLines(2);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = u(4);
        left.addView(status, sp);

        // Right pane: scrollable category title + optional live preview + rows (extra horizontal room so scaled focus outlines never clip)
        rows = new M3Rows(this);
        scroll = rows.scroll;
        list = rows.list;
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        list.setClipChildren(false);
        list.setClipToPadding(false);
        list.setPadding(u(10), list.getPaddingTop(), u(10), list.getPaddingBottom());
        FrameLayout.LayoutParams rp = new FrameLayout.LayoutParams(u(588), -1, Gravity.END);
        rp.rightMargin = u(34);
        root.addView(scroll, rp);

        paintNavPills();
    }

    private void paintNavPills() {
        for (int i = 0; i < navPills.size(); i++) {
            LinearLayout pill = navPills.get(i);
            boolean focused = pill.isFocused();
            boolean selected = i == activeCat;
            int bg = focused ? M3Style.primary : selected ? M3Style.secondaryContainer : M3Style.surfaceHigh;
            int fg = focused ? M3Style.onPrimary : selected ? M3Style.onSecondaryContainer : M3Style.onSurface;
            android.graphics.drawable.GradientDrawable gd = M3Style.round(bg, 99);
            if (selected && !focused) gd.setStroke(u(1.2f), M3Style.withAlpha(M3Style.primary, .6f));
            pill.setBackground(gd);
            ImageView ic = (ImageView) pill.getChildAt(0);
            TextView lbl = (TextView) pill.getChildAt(1);
            ic.setImageTintList(android.content.res.ColorStateList.valueOf(fg));
            lbl.setTextColor(fg);
        }
    }

    private void focusRightPane() {
        View first = firstFocusable(list);
        if (first != null) first.requestFocus();
    }

    private View firstFocusable(View root) {
        if (root.getVisibility() != View.VISIBLE) return null;
        if (root.isFocusable()) return root;
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup vg = (android.view.ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View hit = firstFocusable(vg.getChildAt(i));
                if (hit != null) return hit;
            }
        }
        return null;
    }

    /** Traps UP at the top row, DOWN at the bottom row, and routes LEFT cleanly to the active sidebar pill. */
    private void lockRightPaneFocus() {
        List<View> all = new ArrayList<>();
        collectFocusables(list, all);
        if (all.isEmpty()) return;
        for (View v : all) if (v.getId() == View.NO_ID) v.setId(View.generateViewId());
        View first = all.get(0);
        View last = all.get(all.size() - 1);
        first.setNextFocusUpId(first.getId());
        last.setNextFocusDownId(last.getId());
        int activeNavId = activeCat >= 0 && activeCat < navPills.size() ? navPills.get(activeCat).getId() : View.NO_ID;
        if (activeNavId != View.NO_ID) {
            for (View v : all) {
                if (v.getNextFocusLeftId() == View.NO_ID) v.setNextFocusLeftId(activeNavId);
            }
        }
    }

    private void collectFocusables(View root, List<View> out) {
        if (root.getVisibility() != View.VISIBLE) return;
        if (root.isFocusable()) { out.add(root); return; }
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup vg = (android.view.ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) collectFocusables(vg.getChildAt(i), out);
        }
    }

    private void clear(int p, String t, String h) {
        page = p;
        help.setText(M3Lang.t(h));
        help.setTag(M3Lang.t(h));
        status.setText(null);
        rows.clear();
        paneTitle = text(22, M3Style.flex(860, 115), M3Style.onSurface);
        paneTitle.setText(M3Lang.t(t.replace("\n", " ")));
        paneTitle.setLetterSpacing(-.02f);
        LinearLayout.LayoutParams ptp = new LinearLayout.LayoutParams(-1, -2);
        ptp.bottomMargin = u(6);
        list.addView(paneTitle, ptp);
        previewSlot = new FrameLayout(this);
        previewSlot.setVisibility(View.GONE);
        previewSlot.setClipChildren(false);
        previewSlot.setClipToPadding(false);
        LinearLayout.LayoutParams pvp = new LinearLayout.LayoutParams(-1, -2);
        pvp.topMargin = u(6);
        pvp.bottomMargin = u(10);
        list.addView(previewSlot, pvp);
        paintNavPills();
    }

    private void section(String name) { rows.section(name); }

    /**
     * One settings row: icon, name, the current value on the right. OK runs onOk; Left/Right run onSide (for choices).
     * The page's help text shows the row's own help while it has focus. Rows under one heading form a Material 3
     * Expressive group: one card cut into segments, where the focused segment becomes a pill.
     */
    private LinearLayout row(int icon, String name, String value, String rowHelp, Runnable onOk, java.util.function.IntConsumer onSide) {
        return row(icon, name, value, null, rowHelp, onOk, onSide);
    }

    private LinearLayout row(int icon, String name, String value, M3Switch sw, String rowHelp, Runnable onOk, java.util.function.IntConsumer onSide) {
        return rows.row(icon, null, name, value, sw, () -> help.setText(rowHelp != null ? M3Lang.t(rowHelp) : (String) help.getTag()),
                () -> { if (!busy && onOk != null) onOk.run(); }, onSide);
    }

    /** A row that cycles through choices with OK, Left and Right. */
    private void choice(int icon, String name, String rowHelp, String[] labels, int current, java.util.function.IntConsumer save) {
        choice(icon, name, rowHelp, labels, null, current, save);
    }

    /** Choice row where entries marked raw[i]==true (e.g. user-saved theme names) are rendered verbatim without M3Lang.t(). */
    private void choice(int icon, String name, String rowHelp, String[] labels, boolean[] raw, int current, java.util.function.IntConsumer save) {
        int[] at = {Math.max(0, current)};
        View[] r = new View[1];
        java.util.function.IntConsumer applyLabel = idx -> {
            String lbl = raw != null && idx < raw.length && raw[idx] ? labels[idx] : M3Lang.t(labels[idx]);
            M3Rows.setValueRaw(r[0], "\u2039  " + lbl + "  \u203a");
        };
        java.util.function.IntConsumer step = d -> {
            at[0] = (at[0] + d + labels.length) % labels.length;
            applyLabel.accept(at[0]);
            save.accept(at[0]);
        };
        r[0] = row(icon, name, "", rowHelp, () -> step.accept(1), step);
        applyLabel.accept(at[0]);
    }

    private void toggle(int icon, String name, String rowHelp, String key, boolean def) {
        boolean[] on = {M3Data.opt(this, key, def)};
        M3Switch sw = new M3Switch(this, on[0]);
        row(icon, name, null, sw, rowHelp, () -> {
            on[0] = !on[0];
            M3Data.setOpt(this, key, on[0]);
            sw.set(on[0]);
        }, null);
    }

    private int focusedIndex() {
        View f = getCurrentFocus();
        return f == null ? 0 : Math.max(0, list.indexOfChild(f));
    }

    private void focusRow(int index) { rows.done(index); }

    // ------------------------------------------------------------------ category switcher

    private void selectCategory(int cat, boolean focusRight) {
        activeCat = cat;
        scroll.scrollTo(0, 0);
        switch (cat) {
            case CAT_HOME: showCatHome(focusRight); break;
            case CAT_LOOK: showCatLook(focusRight); break;
            case CAT_APPS: showCatApps(focusRight); break;
            case CAT_WEATHER: showCatWeatherHero(focusRight); break;
            case CAT_SCREENSAVER: showCatScreensaver(focusRight); break;
            case CAT_QUICK: showPanel(null, focusRight); break;
            case CAT_SOURCES: showCatSources(focusRight); break;
            case CAT_STORAGE: showCatStorage(focusRight); break;
            default: showCatSystem(focusRight); break;
        }
        paintNavPills();
    }

    private void showMain(int focus) {
        selectCategory(activeCat, false);
        if (activeCat >= 0 && activeCat < navPills.size()) navPills.get(activeCat).requestFocus();
    }

    private void showCatHome(boolean focusRight) {
        clear(MAIN, "Home", "Your apps row, Continue watching, rotating suggestions, and For you rows.");
        section("Hero & Suggestions");
        toggle(R.drawable.m3_ic_movie, "Rotating suggestions", "Popular movies and shows from Cinemeta rotate at the top of For you.",
                "hero_suggestions", true);
        int rotMins = M3Data.suggestRotationMinutes(this);
        choice(R.drawable.m3_ic_timer, "Rotate suggestion pool", "How often Home picks a fresh set of suggested movies and shows.",
                M3Data.SUGGEST_ROTATION_LABELS, M3Data.suggestRotationIndex(rotMins),
                i -> M3Data.setOpt(this, M3Data.KEY_SUGGEST_ROTATION, M3Data.SUGGEST_ROTATION_MINUTES[i]));
        row(R.drawable.m3_ic_next, "Refresh suggestions now", null,
                "Picks a fresh set of rotating suggestions immediately (also works when set to Never).", () -> {
            M3Data.clearSuggestionsPool(this);
            status.setText(M3Lang.t("Suggestions will refresh when you return to Home."));
        }, null);
        int adv = M3Data.optInt(this, "hero_advance", 10);
        choice(R.drawable.m3_ic_next, "Turn pages automatically", "How often the hero advances to the next suggestion.",
                new String[]{"Every 10 s", "Every 20 s", "Off"},
                adv == 10 ? 0 : adv == 20 ? 1 : 2, i -> M3Data.setOpt(this, "hero_advance", i == 0 ? 10 : i == 1 ? 20 : 0));
        toggle(R.drawable.m3_ic_play, "Now Playing", "Music, podcasts and live channels show at the top of For you.",
                "now_playing", true);

        section("Apps & Continue watching");
        int home = M3Data.homeApps(this).size();
        row(R.drawable.m3_ic_apps, "Your apps", home == 0 ? M3Lang.t("no apps") : home == 1 ? M3Lang.t("1 app") : M3Lang.t("{0} apps", home), "Pick the apps in the first row of For you.",
                this::showHomeApps, null);
        toggle(R.drawable.m3_ic_play, "Continue watching row", "Compact 16:9 row directly underneath Your apps.",
                "row_continue", true);
        toggle(R.drawable.m3_ic_tune, "Adaptive tile colors", "Hovering a Continue watching card shifts the ring, wave and palette to its thumbnail color.",
                "cw_adaptive", true);
        row(R.drawable.m3_ic_move, "Reset app order", null, "Restores default app ordering on Home and Apps.", () -> {
            M3Data.resetAppOrder(this);
            status.setText(M3Lang.t("App order reset."));
        }, null);

        section("For you rows");
        for (String[] r : M3Data.FOR_YOU_ROWS)
            toggle(0, r[1], r[0].equals("row_youtube") ? "Videos from your YouTube subscriptions."
                    : "Movies and shows from your Xperience add-on.", r[0], true);

        section("Movies & Shows");
        choice(R.drawable.m3_ic_movie, "Row order", "Mergd's picks first, or your add-on's own order.",
                new String[]{"Mergd's picks first", "Add-on's order"},
                M3Data.opt(this, "addon_order", false) ? 1 : 0, i -> M3Data.setOpt(this, "addon_order", i == 1));
        rows.round();
        lockRightPaneFocus();
        if (focusRight) focusRightPane();
    }

    private void showCatLook(boolean focusRight) {
        clear(MAIN, "Look", "Live preview of Home's layout, multi-color Material 3 theme, font, and icon style.");
        renderHomePreview();

        section("Home Layout");
        boolean relaunch = M3Data.opt(this, "home_relaunch", false);
        choice(R.drawable.m3_ic_tv, "Home screen layout", "M3 Expressive (tabbed For you / Movies / Shows / Live) or RELaunch (big clock header + dock + Continue watching + app grid).",
                new String[]{"M3 Expressive", "RELaunch (Refreshed)"}, relaunch ? 1 : 0, i -> {
                    M3Data.setOpt(this, "home_relaunch", i == 1);
                    selectCategory(CAT_LOOK, true);
                });
        if (relaunch) {
            section("RELaunch Layout Options");
            int dockCols = Math.max(4, Math.min(7, M3Data.optInt(this, "rl_dock_cols", 4)));
            choice(R.drawable.m3_ic_apps, "Dock columns", "How many pinned apps fit across the RELaunch dock row without scrolling.",
                    new String[]{"4 apps", "5 apps", "6 apps", "7 apps"}, dockCols - 4, i -> {
                        M3Data.setOpt(this, "rl_dock_cols", i + 4);
                        renderHomePreview();
                    });
            int dockSize = Math.max(0, Math.min(2, M3Data.optInt(this, "rl_dock_size", 1)));
            choice(R.drawable.m3_ic_tune, "Dock size", "Width and height scale of the floating RELaunch bottom dock.",
                    new String[]{"Compact", "Normal", "Wide"}, dockSize, i -> {
                        M3Data.setOpt(this, "rl_dock_size", i);
                        renderHomePreview();
                    });
            int gridCols = Math.max(4, Math.min(6, M3Data.optInt(this, "rl_grid_cols", 5)));
            choice(R.drawable.m3_ic_apps, "App grid columns", "How many apps per row in the All apps grid below Continue watching.",
                    new String[]{"4 per row", "5 per row", "6 per row"}, gridCols - 4, i -> {
                        M3Data.setOpt(this, "rl_grid_cols", i + 4);
                        renderHomePreview();
                    });
            int gridRows = Math.max(0, Math.min(4, M3Data.optInt(this, "rl_grid_rows", 0)));
            choice(R.drawable.m3_ic_move, "App grid rows", "Limit how many rows show in the All apps grid, or show all installed apps.",
                    new String[]{"All rows", "1 row", "2 rows", "3 rows", "4 rows"}, gridRows, i -> {
                        M3Data.setOpt(this, "rl_grid_rows", i);
                        renderHomePreview();
                    });
            boolean[] rlHero = {M3Data.opt(this, "rl_hero", true)};
            M3Switch rlHeroSw = new M3Switch(this, rlHero[0]);
            row(R.drawable.m3_ic_movie, "Rotating suggestions above dock", null, rlHeroSw,
                    "Shows rotating Cinemeta/Nuvio suggestions in the upper area above the dock.", () -> {
                rlHero[0] = !rlHero[0];
                M3Data.setOpt(this, "rl_hero", rlHero[0]);
                rlHeroSw.set(rlHero[0]);
                renderHomePreview();
            }, null);
        } else {
            boolean fullDef = getResources().getBoolean(R.bool.m3_hero_full_bleed);
            choice(R.drawable.m3_ic_movie, "Top of Home", "Full-screen backdrop or rounded card.",
                    new String[]{"Full-screen backdrop", "Card"}, M3Data.opt(this, "hero_full", fullDef) ? 0 : 1,
                    i -> { M3Data.setOpt(this, "hero_full", i == 0); renderHomePreview(); });
        }
        int hqDef = M3Data.opt(this, "hero_sharp", true) ? 0 : 1;
        int hq = Math.max(0, Math.min(2, M3Data.optInt(this, "hero_quality", hqDef)));
        choice(R.drawable.m3_ic_play, "Backdrop quality", "Sharp uses full HD; Balanced uses 780p; Data saver fetches compact 480p backdrops to save storage.",
                new String[]{"Sharp", "Balanced", "Data saver"}, hq, i -> {
                    M3Data.setOpt(this, "hero_quality", i);
                    M3Data.setOpt(this, "hero_sharp", i == 0);
                    M3Images.evictOversizedBackdrops(this, i);
                    renderHomePreview();
                });

        section("Material 3 Theme");
        List<M3Style.SavedTheme> savedThemes = M3Style.savedThemes(this);
        int builtInCount = M3Style.THEMES.length - 1; // 0..8 (Dynamic + 8 presets); Custom is last
        String[] themeNames = new String[builtInCount + savedThemes.size() + 1];
        boolean[] themeRaw = new boolean[themeNames.length];
        for (int i = 0; i < builtInCount; i++) themeNames[i] = M3Style.THEMES[i][0];
        for (int i = 0; i < savedThemes.size(); i++) {
            themeNames[builtInCount + i] = "\u2605 " + savedThemes.get(i).name;
            themeRaw[builtInCount + i] = true; // user-named custom theme: never translate
        }
        themeNames[builtInCount + savedThemes.size()] = M3Style.THEMES[M3Style.THEME_CUSTOM][0];

        int themeIdx = Math.max(0, Math.min(M3Style.THEMES.length - 1, M3Data.optInt(this, M3Style.KEY_THEME, M3Style.THEME_DYNAMIC)));
        int selectedPresetIdx = themeIdx < builtInCount ? themeIdx : builtInCount + savedThemes.size();
        if (themeIdx == M3Style.THEME_CUSTOM) {
            String activeSaved = M3Data.optString(this, M3Style.KEY_SAVED_NAME);
            if (activeSaved != null && !activeSaved.isEmpty()) {
                for (int i = 0; i < savedThemes.size(); i++) {
                    if (savedThemes.get(i).name.equalsIgnoreCase(activeSaved)) {
                        selectedPresetIdx = builtInCount + i;
                        break;
                    }
                }
            }
        }
        choice(R.drawable.m3_ic_tune, "Theme preset", "Curated multi-color Material 3 palettes, your saved custom themes (\u2605), or Dynamic from artwork.",
                themeNames, themeRaw, selectedPresetIdx, i -> {
                    if (i < builtInCount) {
                        M3Data.setOpt(this, M3Style.KEY_THEME, i);
                        M3Data.setOpt(this, M3Style.KEY_SAVED_NAME, "");
                        if (i == M3Style.THEME_DYNAMIC) M3Style.seed(M3Style.seedHue);
                        else M3Style.applySavedTheme(this);
                    } else if (i < builtInCount + savedThemes.size()) {
                        M3Style.applyNamedTheme(this, savedThemes.get(i - builtInCount));
                    } else {
                        M3Data.setOpt(this, M3Style.KEY_THEME, M3Style.THEME_CUSTOM);
                        M3Data.setOpt(this, M3Style.KEY_SAVED_NAME, "");
                        M3Style.applySavedTheme(this);
                    }
                    refreshThemeLive(false);
                });
        row(R.drawable.m3_ic_tune, "Custom Material 3 theme editor",
                themeIdx == M3Style.THEME_CUSTOM ? "Active \u203a" : "Open \u203a",
                "Open the full Material 3 theme studio with live Home + Quick Settings preview, color harmony, and custom saved themes.",
                this::showThemeEditor, null);

        boolean[] pb = {M3Data.opt(this, "pure_black", false)};
        M3Switch pbSw = new M3Switch(this, pb[0]);
        row(R.drawable.m3_ic_tune, "Pure black background", null, pbSw, "True OLED black behind rows instead of a tinted dark surface.", () -> {
            pb[0] = !pb[0]; M3Data.setOpt(this, "pure_black", pb[0]); pbSw.set(pb[0]);
            M3Style.applySavedTheme(this);
            refreshThemeLive(false);
        }, null);

        section("Typography & Artwork");
        String[] fonts = new String[M3Font.ALL.length];
        for (int i = 0; i < fonts.length; i++) fonts[i] = M3Font.ALL[i][0];
        choice(R.drawable.m3_ic_font, "Font", M3Font.ALL[M3Style.font()][2] + " Updates live.",
                fonts, M3Style.font(), i -> {
                    M3Data.setOpt(this, M3Font.KEY, i);
                    M3Style.setFont(i);
                    int at = focusedIndex(), y = scroll.getScrollY();
                    list.post(() -> {
                        if (isDestroyed()) return;
                        build();
                        selectCategory(CAT_LOOK, false);
                        focusRow(at);
                        scroll.post(() -> scroll.scrollTo(0, y));
                    });
                });
        toggle(R.drawable.m3_ic_movie, "Title logos", "Show transparent title logos in the hero when available.", "hero_logos", true);
        toggle(R.drawable.m3_ic_movie, "Show artwork", "Use the show's own artwork for Continue watching.", "show_art", true);

        section("Top Bar & Icons");
        choice(R.drawable.m3_ic_apps, "App icons on For you", "Wide banners or round icons.", new String[]{"Banners", "Circles"},
                M3Data.opt(this, "circle_apps", false) ? 1 : 0, i -> { M3Data.setOpt(this, "circle_apps", i == 1); renderHomePreview(); });
        String tl = M3Data.topLeft(this);
        row(topLeftIcon(tl), "Top left button", M3Data.topLeftName(this, tl), "Inputs, quick actions, an app, or hidden.",
                this::showTopLeft, null);
        rows.round();
        lockRightPaneFocus();
        if (focusRight) focusRightPane();
    }

    private void showCatApps(boolean focusRight) {
        clear(MAIN, "Apps", "Manage your Home apps row, app icon style, Quick Settings shortcuts, and Android TV apps.");
        section("Home Row");
        int home = M3Data.homeApps(this).size();
        row(R.drawable.m3_ic_apps, "Your apps on For you", home == 0 ? M3Lang.t("no apps") : home == 1 ? M3Lang.t("1 app") : M3Lang.t("{0} apps", home),
                "Pick which apps appear in the top row of For you.", this::showHomeApps, null);
        choice(R.drawable.m3_ic_tune, "App icon style", "Wide banners or round icons on For you. The Apps tab keeps banners.",
                new String[]{"Banners", "Circles"}, M3Data.opt(this, "circle_apps", false) ? 1 : 0,
                i -> M3Data.setOpt(this, "circle_apps", i == 1));
        row(R.drawable.m3_ic_move, "Reset app order", null,
                "Restores default app ordering across Home and the Apps tab.", () -> {
            M3Data.resetAppOrder(this);
            status.setText(M3Lang.t("App order reset."));
        }, null);

        section("Custom Quick Settings Apps");
        List<String> pinned = PanelButtons.apps(this);
        row(R.drawable.m3_ic_quick, "Pinned Quick Settings apps", pinned.isEmpty() ? M3Lang.t("None") : M3Lang.t("{0} of {1}", pinned.size(), PanelButtons.MAX_APPS),
                M3Lang.t("Choose up to {0} apps to launch directly from Quick Settings.", PanelButtons.MAX_APPS),
                this::showPanelApps, null);
        toggle(R.drawable.m3_ic_tune, "Themed & rounded app icons",
                "Rounds pinned app icons and tints them to match your active Material 3 theme colour.",
                PanelButtons.THEMED_APPS, true);

        section("Android TV");
        row(R.drawable.m3_ic_settings, "Manage all installed apps", null,
                "Opens Android TV's Apps screen to force stop, clear data, or uninstall any app.", () -> {
            try { startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
            catch (Exception ignored) { }
        }, null);
        rows.round();
        lockRightPaneFocus();
        if (focusRight) focusRightPane();
    }

    private void showCatWeatherHero(boolean focusRight) {
        clear(MAIN, "Clock & Weather", "Clock format, live weather next to the clock, temperature units, and city selection.");
        section("Clock");
        android.content.SharedPreferences sys = getSharedPreferences("tvhome_settings", MODE_PRIVATE);
        String fmt = sys.getString("clock_format", "system");
        int fmtIdx = "12".equals(fmt) ? 1 : "24".equals(fmt) ? 2 : 0;
        choice(R.drawable.m3_ic_timer, "Clock format", "Applies to Home and the Clock screensaver.",
                new String[]{"System default", "12-hour", "24-hour"}, fmtIdx, i -> {
                    sys.edit().putString("clock_format", i == 1 ? "12" : i == 2 ? "24" : "system").apply();
                    M3Data.bumpSettings(this);
                });
        section("Weather");
        boolean wxOff = !M3Weather.on(this);
        String wxPlace = M3Weather.place(this);
        View wxRow = row(R.drawable.m3_wx_partly, "Location",
                wxOff ? "Off" : wxPlace.isEmpty() ? "Automatic (by IP)" : "",
                "Search for a town or switch between automatic IP location and Off.", () -> showWeather(null), null);
        if (!wxOff && !wxPlace.isEmpty()) M3Rows.setValueRaw(wxRow, wxPlace);
        choice(R.drawable.m3_ic_tune, "Units", "Temperature scale shown next to the clock and on the screensaver.",
                new String[]{"Celsius (\u00b0C)", "Fahrenheit (\u00b0F)"}, M3Weather.fahrenheit(this) ? 1 : 0,
                i -> M3Data.setOpt(this, "weather_f", i == 1));
        row(R.drawable.m3_wx_partly, "Use automatic location (by IP)", null,
                "Detects your city automatically using your public IP.", () -> {
            getSharedPreferences(M3Data.PREFS, MODE_PRIVATE).edit()
                    .putBoolean("weather_off", false)
                    .remove("weather_place").remove("weather_at")
                    .remove("weather_auto_time").remove("weather_time").apply();
            M3Data.bumpSettings(this);
            selectCategory(CAT_WEATHER, true);
            status.setText(M3Lang.t("Weather set to Automatic."));
        }, null);
        rows.round();
        lockRightPaneFocus();
        if (focusRight) focusRightPane();
    }

    private void showCatScreensaver(boolean focusRight) {
        clear(MAIN, "Screensaver", "Material 3 Expressive Clock screensaver with Google Sans Flex, live weather, and ambient glow.");
        renderScreensaverPreview();

        String activeComp = android.provider.Settings.Secure.getString(getContentResolver(), "screensaver_components");
        boolean isClockActive = activeComp != null && activeComp.contains("ClockDream");
        boolean dreamEnabled = android.provider.Settings.Secure.getInt(getContentResolver(), "screensaver_enabled", 1) == 1;

        section("Clock & Layout");
        String[] posNames = {"Drifting", "Top-left", "Top-center", "Top-right", "Middle-left", "Center", "Middle-right", "Bottom-left", "Bottom-center", "Bottom-right"};
        int pos = Math.max(0, Math.min(9, M3Data.optInt(this, "ss_pos", 0)));
        choice(R.drawable.m3_ic_move, "Clock position", "Drifting moves every minute to prevent burn-in, or pin it to one of nine spots.",
                posNames, pos, i -> { M3Data.setOpt(this, "ss_pos", i); renderScreensaverPreview(); });

        String[] szNames = {"Small", "Medium", "Large", "Extra large"};
        int sz = Math.max(0, Math.min(3, M3Data.optInt(this, "ss_size", 1)));
        choice(R.drawable.m3_ic_font, "Clock size", "How large the clock draws on the screensaver.",
                szNames, sz, i -> { M3Data.setOpt(this, "ss_size", i); renderScreensaverPreview(); });

        boolean[] dtOn = {M3Data.opt(this, "ss_date", true)};
        M3Switch dtSw = new M3Switch(this, dtOn[0]);
        row(R.drawable.m3_wx_partly, "Date & weather", null, dtSw, "Shows today's date and live temperature under the clock.", () -> {
            dtOn[0] = !dtOn[0];
            M3Data.setOpt(this, "ss_date", dtOn[0]);
            dtSw.set(dtOn[0]);
            renderScreensaverPreview();
        }, null);

        int gl = Math.max(0, Math.min(2, M3Data.optInt(this, "ss_glow", 0)));
        choice(R.drawable.m3_ic_tune, "Ambient glow", "Cycling shifts smoothly between colours. Match accent uses Home's colour. Off is pure black.",
                new String[]{"Cycling colours", "Match accent", "Off (pure black)"}, gl,
                i -> { M3Data.setOpt(this, "ss_glow", i); renderScreensaverPreview(); });

        section("Actions");
        row(R.drawable.m3_ic_play, "Preview screensaver now", null,
                "Starts the M3 Expressive Clock screensaver full screen right now. Press any key to exit.", () -> {
            try { startActivity(new Intent(this, com.gathin.tvhome.ClockActivity.class)); }
            catch (Exception ignored) { }
        }, null);
        row(R.drawable.m3_ic_picture, "Use Clock as TV screensaver", isClockActive && dreamEnabled ? "Active" : "Not active",
                "Sets Mergd's Clock as Android TV's system screensaver.", () -> {
            try {
                android.provider.Settings.Secure.putString(getContentResolver(), "screensaver_components",
                        getPackageName() + "/.ClockDream");
                android.provider.Settings.Secure.putInt(getContentResolver(), "screensaver_enabled", 1);
                selectCategory(CAT_SCREENSAVER, true);
                status.setText(M3Lang.t("Clock screensaver activated."));
            } catch (SecurityException e) {
                try { startActivity(new Intent(android.provider.Settings.ACTION_DREAM_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
                catch (Exception ignored) { }
            }
        }, null);
        row(R.drawable.m3_ic_settings, "Android TV screensaver settings", null,
                "Choose idle timeout (when the screensaver starts) or switch screensavers.", () -> {
            try { startActivity(new Intent(android.provider.Settings.ACTION_DREAM_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
            catch (Exception ignored) {
                try { startActivity(com.gathin.tvhome.InputNamesBridge.systemSettings(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
                catch (Exception ignored2) { }
            }
        }, null);
        rows.round();
        lockRightPaneFocus();
        if (focusRight) focusRightPane();
    }

    // ------------------------------------------------------------------ Settings Search (ported from RELaunch)

    private static final String[][] SEARCH_INDEX = {
            {"Rotating suggestions", "hero cinemeta nuvio movies shows", "0"},
            {"Rotate suggestion pool", "suggestions interval frequency refresh never hours minutes", "0"},
            {"Turn pages automatically", "hero timer rotation interval", "0"},
            {"Now Playing", "music spotify podcasts media hero", "0"},
            {"Continue watching row", "nuvio watch next progress bar", "0"},
            {"Adaptive tile colors", "continue watching thumbnail color", "0"},
            {"Home screen layout", "relaunch dock columns size app grid rows", "1"},
            {"Top of Home", "full screen backdrop card hero", "1"},
            {"Backdrop quality", "sharp balanced performance speed", "1"},
            {"Custom Material 3 theme editor", "theme studio saved themes preset palette harmony", "1"},
            {"Colours", "accent theme palette artwork", "1"},
            {"Font", "google sans flex roboto typography", "1"},
            {"Pure black background", "oled dark theme", "1"},
            {"Top left button", "inputs quick actions hidden", "1"},
            {"Your apps on For you", "home row apps dock", "2"},
            {"App icon style", "banners circles", "2"},
            {"Themed & rounded app icons", "quick settings tint theme custom apps", "2"},
            {"Manage all installed apps", "uninstall force stop android tv apps", "2"},
            {"Reset app order", "apps sort default", "2"},
            {"Clock format", "12 hour 24 hour time", "3"},
            {"Weather location & units", "temperature celsius fahrenheit city ip", "3"},
            {"Screensaver position & size", "clock dream drifting glow oled", "4"},
            {"Quick settings panel & Dimmer", "brightness overlay slider tiles reorder hidden", "5"},
            {"Panel transparency", "panel outline drop shadow opacity border", "5"},
            {"Add / pin app shortcuts", "quick settings apps favorite custom", "5"},
            {"Xperience add-on", "catalog manifest stremio", "6"},
            {"Nuvio", "player continue watching", "6"},
            {"Live TV apps & channels", "tivimate sparkle iptv sports", "6"},
            {"Storage & Cache cleaner", "free space mb clear image catalog cache", "7"},
            {"Language", "translate locale pack japanese english", "8"},
            {"Home button & Updates", "setup wizard github version android tv settings", "8"}
    };

    private void showSearch() {
        clear(SEARCH_PAGE, "Search settings", "Type any keyword (e.g. dimmer, font, weather, cache, screensaver) to jump right to it.");
        EditText box = field("Search settings\u2026", InputType.TYPE_CLASS_TEXT);
        LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        results.setClipChildren(false);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = u(10);
        list.addView(results, rlp);
        Runnable filter = () -> {
            results.removeAllViews();
            String q = box.getText().toString().trim().toLowerCase(java.util.Locale.getDefault());
            int hits = 0;
            for (String[] entry : SEARCH_INDEX) {
                int cat = Integer.parseInt(entry[2]);
                String hay = (entry[0] + " " + entry[1] + " " + CAT_NAMES[cat] + " "
                        + M3Lang.t(entry[0]) + " " + M3Lang.t(entry[1]) + " " + M3Lang.t(CAT_NAMES[cat]))
                        .toLowerCase(java.util.Locale.getDefault());
                if (q.isEmpty() || hay.contains(q)) {
                    LinearLayout item = rows.row(CAT_ICONS[cat], null, entry[0], CAT_NAMES[cat], null,
                            () -> help.setText(M3Lang.t("In") + " " + M3Lang.t(CAT_NAMES[cat])), () -> {
                                ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(box.getWindowToken(), 0);
                                selectCategory(cat, true);
                            }, null);
                    list.removeView(item);
                    results.addView(item);
                    if (++hits >= 12) break;
                }
            }
            if (hits == 0) status.setText(M3Lang.t("No matching settings."));
            else status.setText(null);
            lockRightPaneFocus();
        };
        box.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(android.text.Editable s) { filter.run(); }
        });
        onDone(box, filter);
        filter.run();
        box.requestFocus();
    }

    private void showCatSources(boolean focusRight) {
        clear(MAIN, "Sources & Live TV", "Connect Xperience, choose your Nuvio build, and configure Live TV.");
        section("Catalogs & Player");
        row(R.drawable.m3_ic_search, "Xperience", M3Data.hasXperience(this) ? "Connected" : "Not connected",
                "Your Xperience add-on picks the For you rows, Movies/Shows tabs, and search.",
                this::showXperience, null);
        String nuvio = M3Data.nuvio(this);
        List<android.content.ComponentName> nuvios = M3Data.nuvios(this);
        if (nuvios.size() > 1) {
            String[] names = new String[nuvios.size()];
            int at = 0;
            for (int i = 0; i < names.length; i++) {
                names[i] = M3Data.nuvioName(this, nuvios.get(i).getPackageName());
                if (nuvios.get(i).getPackageName().equals(nuvio)) at = i;
            }
            choice(R.drawable.m3_ic_movie, "Nuvio to use", "Continue watching, title pages and playback come from the one you pick.",
                    names, at, i -> M3Data.setNuvio(this, nuvios.get(i).getPackageName()));
        }
        row(R.drawable.m3_ic_movie, nuvios.size() > 1 ? "Open Nuvio" : "Nuvio", nuvios.size() > 1 ? null
                        : nuvio != null ? "Installed" : "Not installed",
                "Continue watching, title pages and playback come from Nuvio." + (nuvio != null ? " OK opens it." : ""),
                () -> {
                    String p = M3Data.nuvio(this);
                    Intent i = p == null ? null : M3Data.launchIntent(this, p);
                    if (i != null) startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                }, null);

        section("Live TV");
        List<String> live = M3Data.liveApps(this);
        row(R.drawable.m3_ic_live, "Live TV apps", live.isEmpty() ? M3Lang.t("no apps") : live.size() == 1
                        ? M3Data.appLabel(this, live.get(0)) : M3Lang.t("{0} apps", live.size()),
                "The apps on the Live tab.", this::showLiveApps, null);
        toggle(R.drawable.m3_ic_live, "Recent channels", "Channels you watched last, on the Live tab.", M3Live.KEYS[M3Live.RECENT], true);
        toggle(R.drawable.m3_ic_live, "Favourite channels", "Your favourites and what's on them now.", M3Live.KEYS[M3Live.FAVOURITES], true);
        toggle(R.drawable.m3_ic_live, "Live sports", "Games on now that your channels are showing.", M3Live.KEYS[M3Live.SPORTS], true);

        if (M3Assistant.available(this)) {
            section("Voice");
            row(R.drawable.m3_ic_mic, "Google Assistant", M3Assistant.on(this) ? "On" : "Off",
                    "Shows the Assistant's answers on screen.", () -> showAssistant(null, false), null);
        }
        rows.round();
        lockRightPaneFocus();
        if (focusRight) focusRightPane();
    }

    private void showCatStorage(boolean focusRight) {
        clear(MAIN, "Storage", "Breakdown of what Mergd stores on your TV, plus one-click cache clean-up.");

        // RELaunch-style segmented storage breakdown card in previewSlot
        previewSlot.removeAllViews();
        previewSlot.setVisibility(View.VISIBLE);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(u(16), u(14), u(16), u(14));
        android.graphics.drawable.GradientDrawable bg = M3Style.round(M3Style.surfaceContainer, 20);
        bg.setStroke(u(1.2f), M3Style.withAlpha(M3Style.outline, .4f));
        card.setBackground(bg);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView hTitle = text(13, M3Style.flex(750, 104), M3Style.onSurface);
        hTitle.setText("Mergd");
        header.addView(hTitle, new LinearLayout.LayoutParams(0, -2, 1));
        TextView totalTv = text(12, M3Style.flex(700, 100), M3Style.primary);
        totalTv.setText(M3Lang.t("Calculating\u2026"));
        header.addView(totalTv);
        card.addView(header, new LinearLayout.LayoutParams(-1, -2));

        TextView tvFreeTv = text(9.5f, M3Style.flex(500, 100), M3Style.onSurfaceVar);
        android.os.StatFs stat = new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
        long freeB = stat.getAvailableBytes(), totalB = stat.getTotalBytes();
        tvFreeTv.setText(M3Lang.t("TV storage: {0} free of {1}", formatBytes(freeB), formatBytes(totalB)));
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(-1, -2);
        fLp.topMargin = u(3);
        card.addView(tvFreeTv, fLp);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(M3Style.round(M3Style.surfaceHighest, 99));
        bar.setClipToOutline(true);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-1, u(10));
        bLp.topMargin = u(12);
        card.addView(bar, bLp);

        LinearLayout legend = new LinearLayout(this);
        legend.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(-1, -2);
        lLp.topMargin = u(10);
        card.addView(legend, lLp);

        previewSlot.addView(card, new FrameLayout.LayoutParams(-1, -2));

        section("Clean up");
        View imgRow = row(R.drawable.m3_ic_picture, "Clear image cache", "\u2026",
                "Deletes cached posters and backdrops. They reload automatically as you browse.", () -> {
            busy = true;
            status.setText(M3Lang.t("Clearing image cache\u2026"));
            io.execute(() -> {
                M3Images.clearImageCache(getApplicationContext());
                main.post(() -> {
                    busy = false;
                    if (isFinishing() || isDestroyed()) return;
                    selectCategory(CAT_STORAGE, true);
                    status.setText(M3Lang.t("Image cache cleared."));
                });
            });
        }, null);
        View catRow = row(R.drawable.m3_ic_movie, "Clear catalogs & suggestions", "\u2026",
                "Deletes cached Xperience/Cinemeta lists and picks fresh rotating suggestions.", () -> {
            busy = true;
            status.setText(M3Lang.t("Clearing catalogs & suggestions\u2026"));
            io.execute(() -> {
                M3Images.clearCatalogCache(getApplicationContext());
                M3Data.clearSuggestionsPool(getApplicationContext());
                main.post(() -> {
                    busy = false;
                    if (isFinishing() || isDestroyed()) return;
                    selectCategory(CAT_STORAGE, true);
                    status.setText(M3Lang.t("Catalogs and suggestions refreshed."));
                });
            });
        }, null);
        row(R.drawable.m3_ic_delete, "Clear all launcher caches", null,
                "Frees all cached images, catalogs, and suggestions at once.", () -> {
            busy = true;
            status.setText(M3Lang.t("Clearing all caches\u2026"));
            io.execute(() -> {
                M3Images.clearCache(getApplicationContext());
                M3Data.clearSuggestionsPool(getApplicationContext());
                main.post(() -> {
                    busy = false;
                    if (isFinishing() || isDestroyed()) return;
                    selectCategory(CAT_STORAGE, true);
                    status.setText(M3Lang.t("All caches cleared."));
                });
            });
        }, null);

        section("Languages");
        int langCount = 1 + M3Lang.installedTags(this).size();
        row(R.drawable.m3_ic_font, "Downloaded languages", langCount == 1 ? M3Lang.t("1 language") : M3Lang.t("{0} languages", langCount),
                "View or delete downloaded language packs to free storage.", this::showInstalledLanguages, null);

        section("TV Storage");
        row(R.drawable.m3_ic_settings, "Android TV storage settings", null,
                "Opens the TV's system storage screen for all installed apps.", () -> {
            try { startActivity(new Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
            catch (Exception ignored) {
                try { startActivity(com.gathin.tvhome.InputNamesBridge.systemSettings(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
                catch (Exception ignored2) { }
            }
        }, null);

        rows.round();
        lockRightPaneFocus();
        if (focusRight) focusRightPane();

        // Compute exact per-category sizes off the main thread
        io.execute(() -> {
            long apk = new java.io.File(getPackageCodePath()).length();
            long imgs = M3Images.dirBytes(new java.io.File(getCacheDir(), "http"))
                + M3Images.dirBytes(new java.io.File(getCacheDir(), "logos"));
            long cats = M3Images.dirBytes(new java.io.File(getCacheDir(), "xp"))
                    + M3Images.dirBytes(new java.io.File(getCacheDir(), "cinemeta"));
            long dataAll = M3Images.dirBytes(getDataDir());
            long other = Math.max(0, dataAll - imgs - cats);
            long total = apk + dataAll;
            long[] parts = {apk, imgs, cats, other};
            String[] labels = {"App", "Image cache", "Catalogs & suggestions", "Settings & runtime"};
            int[] colors = {M3Style.primary, 0xFF4FC3F7, 0xFF81C784, 0xFFFFB74D};
            main.post(() -> {
                if (isDestroyed() || page != MAIN || activeCat != CAT_STORAGE) return;
                totalTv.setText(formatBytes(total));
                M3Rows.setValue(imgRow, formatBytes(imgs));
                M3Rows.setValue(catRow, formatBytes(cats));
                bar.removeAllViews();
                legend.removeAllViews();
                long sum = Math.max(1, total);
                for (int i = 0; i < parts.length; i++) {
                    if (parts[i] <= 0) continue;
                    View seg = new View(this);
                    seg.setBackgroundColor(colors[i]);
                    bar.addView(seg, new LinearLayout.LayoutParams(0, -1, Math.max(0.03f, (float) parts[i] / sum)));
                    LinearLayout rowL = new LinearLayout(this);
                    rowL.setGravity(Gravity.CENTER_VERTICAL);
                    View dot = new View(this);
                    dot.setBackground(M3Style.round(colors[i], 99));
                    rowL.addView(dot, new LinearLayout.LayoutParams(u(7), u(7)));
                    TextView nm = text(9.5f, M3Style.flex(550, 100), M3Style.onSurface);
                    nm.setText(M3Lang.t(labels[i]));
                    LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, -2, 1);
                    nlp.leftMargin = u(8);
                    rowL.addView(nm, nlp);
                    TextView szTv = text(9.5f, M3Style.flex(600, 100), M3Style.onSurfaceVar);
                    szTv.setText(formatBytes(parts[i]));
                    rowL.addView(szTv);
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                    if (legend.getChildCount() > 0) rlp.topMargin = u(4);
                    legend.addView(rowL, rlp);
                }
            });
        });
    }

    private static String formatBytes(long b) {
        if (b >= 1024L * 1024L * 1024L) return String.format(java.util.Locale.US, "%.1f GB", b / (1024.0 * 1024.0 * 1024.0));
        if (b >= 1024L * 1024L) return String.format(java.util.Locale.US, "%.1f MB", b / (1024.0 * 1024.0));
        if (b >= 1024L) return String.format(java.util.Locale.US, "%.0f KB", b / 1024.0);
        return b + " B";
    }

    private void showCatSystem(boolean focusRight) {
        clear(MAIN, "System", "Language, setup, Android TV system settings, and launcher updates.");
        section("Language");
        row(R.drawable.m3_ic_font, "Language", M3Lang.displayName(M3Lang.savedTag(this)),
                "Switch launcher language, download new language packs on demand, or hold OK on a pack to delete it.",
                this::showLanguages, null);

        section("Setup & TV");
        row(R.drawable.m3_ic_settings, "Home button", null, "How the remote's Home button reaches Mergd.",
                () -> startActivity(new Intent(this, M3Setup.class).putExtra(M3Setup.EXTRA_STEP, M3Setup.STEP_HOME)), null);
        row(R.drawable.m3_ic_play, "Run setup again", null, "The first-run setup: Nuvio, Live TV apps, Xperience and the Home button.",
                () -> startActivity(new Intent(this, M3Setup.class)), null);
        row(R.drawable.m3_ic_settings, "Android TV system settings", null, "Opens the TV's own Settings app.", () -> {
            try { startActivity(com.gathin.tvhome.InputNamesBridge.systemSettings(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
            catch (Exception ignored) { }
        }, null);

        section("Updates");
        updateRow("Check for updates", M3Lang.t("Version {0}", M3Update.installed(this)));
        toggle(R.drawable.m3_ic_info, "Check automatically", "Checks GitHub once a day while Home is on screen.", "update_auto", true);
        rows.round();
        lockRightPaneFocus();
        if (focusRight) focusRightPane();
    }

    // ------------------------------------------------------------------ Live Previews (left pane)

    private String qsSelectedId, qsMovingId;
    private LinearLayout qsActionsBar;

    private void renderQuickPreview() { renderQuickPreview(null); }

    private void renderQuickPreview(String focusTag) {
        if (previewSlot == null) return;
        previewSlot.removeAllViews();
        previewSlot.setVisibility(View.VISIBLE);

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setClipChildren(false);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClipChildren(false);
        card.setPadding(u(14), u(12), u(14), u(14));
        float bgAlpha = Math.max(0.45f, Math.min(1f, PanelButtons.alpha(this) / 100f));
        android.graphics.drawable.GradientDrawable bg = M3Style.round(M3Style.withAlpha(M3Style.surfaceContainer, bgAlpha), 22);
        int ol = PanelButtons.outline(this);
        if (ol == 1) bg.setStroke(u(1.2f), M3Style.withAlpha(M3Style.outline, .55f));
        else if (ol == 2) bg.setStroke(u(1.8f), M3Style.withAlpha(M3Style.primary, .85f));
        else if (ol == 3) bg.setStroke(u(2f), M3Style.withAlpha(M3Style.onSurface, .85f));
        card.setBackground(bg);
        int sh = PanelButtons.shadow(this);
        if (sh > 0) {
            card.setElevation(u(sh == 1 ? 6 : sh == 2 ? 14 : 24));
            card.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v, android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), u(22));
                }
            });
        }

        // Header clock
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.BOTTOM);
        TextView clk = text(16, M3Style.flex(900, 120), M3Style.onSurface);
        clk.setText(android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date()));
        head.addView(clk, new LinearLayout.LayoutParams(0, -2, 1));
        TextView tag = text(8, M3Style.flex(650, 100), M3Style.primary);
        tag.setText(M3Lang.t(qsMovingId != null ? "ARROWS MOVE \u00b7 OK TO PLACE" : PanelButtons.on(this) ? "OK: EDIT \u00b7 HOLD OK: MOVE" : "PANEL OFF"));
        head.addView(tag);
        card.addView(head, new LinearLayout.LayoutParams(-1, -2));

        // Unified 2-column grid: Volume, Dimmer, built-in tiles, AND custom apps in exact saved order!
        List<View> miniTiles = new ArrayList<>();
        Set<String> hidden = PanelButtons.hidden(this);
        List<String> here = PanelButtons.here(this);
        boolean themedApps = PanelButtons.themedApps(this);
        List<String> shownIds = new ArrayList<>();
        for (String id : here) {
            if (PanelButtons.needsHelper(id) || hidden.contains(id)) continue;
            shownIds.add(id);
            boolean sel = id.equals(qsSelectedId);
            boolean moving = id.equals(qsMovingId);
            boolean isApp = PanelButtons.isApp(id);
            boolean isSlider = PanelButtons.isSlider(id);
            String label = PanelButtons.name(this, id);
            android.graphics.drawable.Drawable appDr = isApp ? M3Data.appIcon(this, PanelButtons.appPkg(id)) : null;
            float sliderFrac = PanelButtons.VOLUME.equals(id) ? 0.68f
                    : PanelButtons.DIMMER_ID.equals(id) ? Math.max(0.25f, com.gathin.tvhome.ScreenDim.level(this) / 80f) : 0f;
            View tv = miniTile(PanelButtons.icon(id), appDr, isApp && themedApps, label, true, sel, moving, isSlider ? sliderFrac : 0f, ol);
            tv.setTag(id);
            tv.setOnClickListener(v -> {
                if (id.equals(qsMovingId)) {
                    qsMovingId = null;
                    renderQuickPreview(id);
                    lockRightPaneFocus();
                    status.setText(M3Lang.t("Placed {0}.", label));
                    return;
                }
                qsSelectedId = id;
                qsMovingId = null;
                renderQuickPreview("__actions__");
                lockRightPaneFocus();
            });
            tv.setOnLongClickListener(v -> {
                qsSelectedId = id;
                qsMovingId = id;
                renderQuickPreview(id);
                lockRightPaneFocus();
                status.setText(M3Lang.t("Moving {0} \u2014 use arrows, OK or Back to place.", label));
                return true;
            });
            if (moving) {
                tv.setOnKeyListener((v, code, e) -> {
                    if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
                    int delta = code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1
                            : code == KeyEvent.KEYCODE_DPAD_UP ? -2 : code == KeyEvent.KEYCODE_DPAD_DOWN ? 2 : 0;
                    if (delta == 0) return false;
                    List<String> before = PanelButtons.order(this);
                    List<String> after = PanelButtons.move(before, shownIds, id, delta);
                    if (!after.equals(before)) {
                        M3Data.setOpt(this, PanelButtons.ORDER, String.join(",", after));
                        renderQuickPreview(id);
                        lockRightPaneFocus();
                    }
                    return true;
                });
            }
            miniTiles.add(tv);
        }

        View toFocus = null;
        int idx = 0, rowIdx = 0;
        while (idx < miniTiles.size()) {
            LinearLayout r = new LinearLayout(this);
            r.setClipChildren(false);
            View leftTile = miniTiles.get(idx);
            String leftId = (String) leftTile.getTag();
            boolean leftWide = PanelButtons.isWide(this, leftId);
            leftTile.setId(View.generateViewId());
            if (focusTag != null && focusTag.equals(leftId)) toFocus = leftTile;
            LinearLayout.LayoutParams lp0 = new LinearLayout.LayoutParams(0, u(38), 1);
            r.addView(leftTile, lp0);
            boolean pair = !leftWide && (idx + 1 < miniTiles.size())
                    && !PanelButtons.isWide(this, (String) miniTiles.get(idx + 1).getTag());
            if (pair) {
                View rightTile = miniTiles.get(idx + 1);
                rightTile.setId(View.generateViewId());
                if (focusTag != null && focusTag.equals(rightTile.getTag())) toFocus = rightTile;
                rightTile.setNextFocusLeftId(leftTile.getId());
                leftTile.setNextFocusRightId(rightTile.getId());
                LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, u(38), 1);
                lp1.leftMargin = u(7);
                r.addView(rightTile, lp1);
                idx += 2;
            } else {
                idx += 1;
            }
            card.addView(r, miniLp(rowIdx == 0 ? 8 : 6));
            rowIdx++;
        }

        // Footer pills
        LinearLayout foot = new LinearLayout(this);
        LinearLayout.LayoutParams fa = new LinearLayout.LayoutParams(0, u(28), 1), fb = new LinearLayout.LayoutParams(0, u(28), 1);
        fb.leftMargin = u(7);
        foot.addView(miniPill("TV settings"), fa);
        foot.addView(miniPill("Launcher"), fb);
        card.addView(foot, miniLp(10));
        wrap.addView(card, new LinearLayout.LayoutParams(u(430), -2));

        // Inline action bar for the selected preview tile (works uniformly for sliders, built-ins, and custom apps)
        qsActionsBar = new LinearLayout(this);
        qsActionsBar.setOrientation(LinearLayout.HORIZONTAL);
        qsActionsBar.setClipChildren(false);
        if (qsSelectedId != null) {
            String id = qsSelectedId;
            boolean isApp = PanelButtons.isApp(id);
            String label = PanelButtons.name(this, id);
            qsActionsBar.addView(qsActionChip("Hide " + label, () -> {
                if (isApp) {
                    PanelButtons.removeApp(this, PanelButtons.appPkg(id));
                    qsSelectedId = null;
                    qsMovingId = null;
                    showPanel(null, true);
                    status.setText(M3Lang.t("Removed {0} ({1}/{2} custom apps).", label, PanelButtons.apps(this).size(), PanelButtons.MAX_APPS));
                } else {
                    Set<String> h = PanelButtons.hidden(this);
                    h.add(id);
                    M3Data.setOpt(this, PanelButtons.HIDDEN, String.join(",", h));
                    qsSelectedId = null;
                    qsMovingId = null;
                    showPanel(null, true);
                    status.setText(M3Lang.t("{0} moved to Hidden & available panels.", label));
                }
            }), qsChipLp(false));
            qsActionsBar.addView(qsActionChip("Move with arrows", () -> {
                qsMovingId = id;
                renderQuickPreview(id);
                lockRightPaneFocus();
                status.setText(M3Lang.t("Moving {0} \u2014 use arrows, OK or Back to place.", label));
            }), qsChipLp(true));
            if (PanelButtons.isSlider(id)) {
                boolean isW = PanelButtons.isWide(this, id);
                qsActionsBar.addView(qsActionChip(isW ? "Compact" : "Maximize", () -> {
                    PanelButtons.setWide(this, id, !isW);
                    renderQuickPreview(id);
                    lockRightPaneFocus();
                    status.setText(M3Lang.t(!isW ? "{0} maximized (full-width)." : "{0} set to compact tile size.", label));
                }), qsChipLp(true));
            }
            qsActionsBar.addView(qsActionChip("Done", () -> {
                qsSelectedId = null;
                qsMovingId = null;
                renderQuickPreview(id);
                lockRightPaneFocus();
            }), qsChipLp(true));
            // Wire Left/Right inside action bar so Left doesn't jump to sidebar from 2nd/3rd button
            for (int k = 0; k < qsActionsBar.getChildCount(); k++) qsActionsBar.getChildAt(k).setId(View.generateViewId());
            for (int k = 1; k < qsActionsBar.getChildCount(); k++) {
                qsActionsBar.getChildAt(k).setNextFocusLeftId(qsActionsBar.getChildAt(k - 1).getId());
                qsActionsBar.getChildAt(k - 1).setNextFocusRightId(qsActionsBar.getChildAt(k).getId());
            }
            LinearLayout.LayoutParams abp = new LinearLayout.LayoutParams(-2, -2);
            abp.topMargin = u(8);
            wrap.addView(qsActionsBar, abp);
        }

        previewSlot.addView(wrap, new FrameLayout.LayoutParams(-1, -2));
        if ("__actions__".equals(focusTag) && qsActionsBar != null && qsActionsBar.getChildCount() > 0) {
            View firstAction = qsActionsBar.getChildAt(0);
            firstAction.post(firstAction::requestFocus);
        } else if (toFocus != null) {
            View target = toFocus;
            target.post(target::requestFocus);
        }
    }

    private LinearLayout.LayoutParams qsChipLp(boolean margin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        if (margin) lp.leftMargin = u(6);
        return lp;
    }

    private TextView qsActionChip(String label, Runnable action) {
        TextView tv = text(10, M3Style.flex(700, 102), M3Style.onSecondaryContainer);
        tv.setText(M3Lang.t(label));
        tv.setPadding(u(12), u(7), u(12), u(7));
        tv.setFocusable(true);
        Runnable paint = () -> {
            boolean f = tv.isFocused();
            tv.setBackground(M3Style.round(f ? M3Style.primary : M3Style.secondaryContainer, 99));
            tv.setTextColor(f ? M3Style.onPrimary : M3Style.onSecondaryContainer);
        };
        paint.run();
        tv.setOnFocusChangeListener((v, has) -> { M3Style.springScale(v, has ? 1.06f : 1f); paint.run(); });
        tv.setOnClickListener(v -> action.run());
        return tv;
    }

    private LinearLayout.LayoutParams miniLp(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = u(top);
        return lp;
    }

    private View miniTile(int icRes, android.graphics.drawable.Drawable appDrawable, boolean themedApp,
                          String label, boolean visible, boolean selected, boolean moving, float sliderFrac, int olMode) {
        FrameLayout box = new FrameLayout(this);
        box.setAlpha(visible ? 1f : 0.38f);
        box.setClipToOutline(true);
        box.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), u(19));
            }
        });

        // Optional slider progress fill behind the content so Volume/Dimmer look like regular-sized sliders
        if (sliderFrac > 0f && !moving) {
            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            View fill = new View(this);
            fill.setBackgroundColor(M3Style.withAlpha(M3Style.primary, 0.28f));
            float clamped = Math.max(0.15f, Math.min(1f, sliderFrac));
            bar.addView(fill, new LinearLayout.LayoutParams(0, -1, clamped));
            if (clamped < 1f) bar.addView(new View(this), new LinearLayout.LayoutParams(0, -1, 1f - clamped));
            box.addView(bar, new FrameLayout.LayoutParams(-1, -1));
        }

        LinearLayout t = new LinearLayout(this);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(u(8), 0, u(10), 0);
        ImageView ic = new ImageView(this);
        if (appDrawable != null) {
            ic.setImageDrawable(appDrawable.mutate());
            ic.setPadding(0, 0, 0, 0);
            ic.setScaleType(ImageView.ScaleType.CENTER_CROP);
            ic.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v, android.graphics.Outline o) {
                    o.setOval(0, 0, v.getWidth(), v.getHeight());
                }
            });
            ic.setClipToOutline(true);
            if (themedApp) ic.setColorFilter(M3Style.themedAppFilter(moving ? M3Style.onPrimary : M3Style.primary));
        } else {
            ic.setImageResource(icRes);
            ic.setPadding(u(5), u(5), u(5), u(5));
            ic.setImageTintList(android.content.res.ColorStateList.valueOf(moving ? M3Style.primary : M3Style.onSecondaryContainer));
        }
        ic.setBackground(M3Style.round(moving ? M3Style.onPrimary : M3Style.secondaryContainer, 99));
        t.addView(ic, new LinearLayout.LayoutParams(u(24), u(24)));
        TextView tv = text(10, M3Style.flex(680, 100), moving ? M3Style.onPrimary : M3Style.onSurface);
        tv.setText(moving ? "\u2194 " + label : sliderFrac > 0f ? M3Lang.t("{0} \u00b7 Slider", label) : label);
        tv.setMaxLines(1);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.leftMargin = u(8);
        t.addView(tv, lp);
        box.addView(t, new FrameLayout.LayoutParams(-1, -1));

        // Crisp inset border drawn on foreground so it matches M3Panel and never clips
        Runnable paintTile = () -> {
            boolean has = box.isFocused();
            int fill = moving ? M3Style.primary : has ? M3Style.secondaryContainer : selected ? M3Style.secondaryContainer : M3Style.surfaceHighest;
            box.setBackground(M3Style.round(fill, 19));
            android.graphics.drawable.GradientDrawable fg = new android.graphics.drawable.GradientDrawable();
            fg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
            fg.setCornerRadius(u(19));
            fg.setColor(0x00000000);
            if (has) fg.setStroke(u(2f), M3Style.onSurface);
            else if (selected || moving) fg.setStroke(u(1.6f), M3Style.primary);
            else if (olMode == 1) fg.setStroke(u(0.9f), M3Style.withAlpha(M3Style.outline, .35f));
            else if (olMode == 2) fg.setStroke(u(1.1f), M3Style.withAlpha(M3Style.primary, .45f));
            else if (olMode == 3) fg.setStroke(u(1.1f), M3Style.withAlpha(M3Style.onSurface, .45f));
            box.setForeground(fg);
        };
        paintTile.run();
        box.setFocusable(true);
        box.setDefaultFocusHighlightEnabled(false);
        box.setOnFocusChangeListener((v, has) -> {
            paintTile.run();
            M3Style.springScale(v, has ? 1.03f : 1f);
            if (has) help.setText(moving ? M3Lang.t("Use arrow keys to move {0}. Press OK or Back to place.", label)
                    : M3Lang.t("OK: Hide or move {0}. Hold OK: drag with arrows right away.", label));
        });
        return box;
    }

    private TextView miniPill(String label) {
        TextView tv = text(7.5f, M3Style.flex(650, 100), M3Style.onSecondaryContainer);
        tv.setText(M3Lang.t(label));
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(M3Style.round(M3Style.secondaryContainer, 10));
        return tv;
    }

    private void renderScreensaverPreview() {
        if (previewSlot == null) return;
        previewSlot.removeAllViews();
        previewSlot.setVisibility(View.VISIBLE);

        int pw = u(360), ph = u(202);
        FrameLayout box = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable frame = M3Style.round(0xFF000000, 18);
        frame.setStroke(u(1.5f), M3Style.withAlpha(M3Style.outline, .5f));
        box.setBackground(frame);
        box.setClipToOutline(true);

        int glowMode = M3Data.optInt(this, "ss_glow", 0);
        int pos = Math.max(0, Math.min(9, M3Data.optInt(this, "ss_pos", 0)));
        int sz = Math.max(0, Math.min(3, M3Data.optInt(this, "ss_size", 1)));
        boolean showDate = M3Data.opt(this, "ss_date", true);

        int grav;
        float gx = 0.5f, gy = 0.5f;
        switch (pos) {
            case 1: grav = Gravity.TOP | Gravity.START; gx = 0.25f; gy = 0.25f; break;
            case 2: grav = Gravity.TOP | Gravity.CENTER_HORIZONTAL; gx = 0.5f; gy = 0.25f; break;
            case 3: grav = Gravity.TOP | Gravity.END; gx = 0.75f; gy = 0.25f; break;
            case 4: grav = Gravity.CENTER_VERTICAL | Gravity.START; gx = 0.25f; gy = 0.5f; break;
            case 5: grav = Gravity.CENTER; break;
            case 6: grav = Gravity.CENTER_VERTICAL | Gravity.END; gx = 0.75f; gy = 0.5f; break;
            case 7: grav = Gravity.BOTTOM | Gravity.START; gx = 0.25f; gy = 0.75f; break;
            case 8: grav = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL; gx = 0.5f; gy = 0.75f; break;
            case 9: grav = Gravity.BOTTOM | Gravity.END; gx = 0.75f; gy = 0.75f; break;
            default: grav = Gravity.CENTER; gx = 0.58f; gy = 0.44f; break;
        }

        if (glowMode != 2) {
            View glowView = new View(this);
            android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
            gd.setGradientType(android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT);
            gd.setGradientRadius(pw * 0.55f);
            gd.setGradientCenter(gx, gy);
            int c = (glowMode == 1 ? M3Style.primary : 0xFF8A3FFC) & 0x00FFFFFF;
            gd.setColors(new int[]{0x55000000 | c, 0x1A000000 | c, 0x00000000 | c});
            glowView.setBackground(gd);
            box.addView(glowView, new FrameLayout.LayoutParams(-1, -1));
        }

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        float cSize = sz == 0 ? 18f : sz == 2 ? 24f : sz == 3 ? 28f : 21f;
        TextView clk = text(cSize, M3Style.flex(850, 118), 0xF5FFFFFF);
        clk.setSingleLine(true);
        clk.setMaxWidth(pw - u(36));
        clk.setAutoSizeTextTypeUniformWithConfiguration(
                Math.max(1, u(10f)), Math.max(2, u(cSize)), 1, TypedValue.COMPLEX_UNIT_PX);
        clk.setText(android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date()));
        col.addView(clk);
        if (showDate) {
            TextView dt = text(8.5f, M3Style.flex(500, 100), 0xB3FFFFFF);
            String wx = M3Weather.label(this);
            String dStr = android.text.format.DateFormat.format("EEE, MMM d", new java.util.Date()).toString();
            dt.setText(wx != null ? dStr + "  \u00b7  " + wx : dStr);
            LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(-2, -2);
            dp.topMargin = u(3);
            col.addView(dt, dp);
        }
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-2, -2, grav);
        cp.setMargins(u(18), u(16), u(18), u(16));
        box.addView(col, cp);

        previewSlot.addView(box, new FrameLayout.LayoutParams(pw, ph));
    }

    private void renderHomePreview() {
        if (previewSlot == null) return;
        previewSlot.removeAllViews();
        previewSlot.setVisibility(View.VISIBLE);

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);

        int pw = u(360), ph = u(202);
        boolean pureBlack = M3Data.opt(this, "pure_black", false);
        boolean fullHero = M3Data.opt(this, "hero_full", getResources().getBoolean(R.bool.m3_hero_full_bleed));
        boolean circles = M3Data.opt(this, "circle_apps", false);
        boolean showCw = M3Data.opt(this, "row_continue", true);
        boolean relaunch = M3Data.opt(this, "home_relaunch", false);

        FrameLayout box = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable bg = M3Style.round(pureBlack ? 0xFF000000 : M3Style.surface, 18);
        bg.setStroke(u(1.5f), M3Style.withAlpha(M3Style.outline, .5f));
        box.setBackground(bg);
        box.setClipToOutline(true);

        // Mini hero backdrop using multi-color Primary + Tertiary gradient
        View hero = new View(this);
        android.graphics.drawable.GradientDrawable hg = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                new int[]{M3Style.withAlpha(M3Style.primary, .42f), M3Style.withAlpha(M3Style.tertiary, .28f), 0x00000000});
        if (!fullHero && !relaunch) hg.setCornerRadius(u(10));
        hero.setBackground(hg);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(fullHero || relaunch ? -1 : pw - u(20), u(88), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        if (!fullHero && !relaunch) hp.topMargin = u(16);
        box.addView(hero, hp);

        if (relaunch) {
            // RELaunch-style big clock + date/weather header on left, M3 pills on right
            LinearLayout top = new LinearLayout(this);
            top.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout clkCol = new LinearLayout(this);
            clkCol.setOrientation(LinearLayout.VERTICAL);
            TextView gr = text(5.5f, M3Style.flex(600, 100), M3Style.onSurfaceVar);
            gr.setText(M3Lang.t("GOOD EVENING"));
            clkCol.addView(gr);
            TextView bigClk = text(16, M3Style.flex(850, 110), M3Style.onSurface);
            bigClk.setText(android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date()));
            clkCol.addView(bigClk);
            top.addView(clkCol);
            top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
            TextView setPill = text(6.5f, M3Style.flex(700, 100), M3Style.onSecondaryContainer);
            setPill.setText(M3Lang.t("Settings"));
            setPill.setPadding(u(7), u(3), u(7), u(3));
            setPill.setBackground(M3Style.round(M3Style.secondaryContainer, 99));
            top.addView(setPill);
            FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
            tp.setMargins(u(14), u(10), u(14), 0);
            box.addView(top, tp);

            // Dock band
            LinearLayout dock = new LinearLayout(this);
            dock.setPadding(u(6), u(5), u(6), u(5));
            dock.setBackground(M3Style.round(M3Style.withAlpha(M3Style.surfaceContainer, .85f), 10));
            for (int i = 0; i < 5; i++) {
                View a = new View(this);
                a.setBackground(M3Style.round(i == 0 ? M3Style.primary : M3Style.surfaceHighest, circles ? 99 : 6));
                LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(0, u(22), 1);
                if (i > 0) ap.leftMargin = u(5);
                dock.addView(a, ap);
            }
            FrameLayout.LayoutParams dp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
            dp.setMargins(u(14), u(68), u(14), 0);
            box.addView(dock, dp);
        } else {
            // M3 Expressive top tabs + clock
            LinearLayout top = new LinearLayout(this);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView tabPill = text(7, M3Style.flex(700, 100), M3Style.onPrimary);
            tabPill.setText(M3Lang.t("For you"));
            tabPill.setPadding(u(7), u(2), u(7), u(2));
            tabPill.setBackground(M3Style.round(M3Style.primary, 99));
            top.addView(tabPill);
            TextView badge = text(6.5f, M3Style.flex(700, 100), M3Style.tertiaryContainer);
            badge.setText(M3Lang.t("Movies"));
            badge.setPadding(u(6), u(2), u(6), u(2));
            badge.setBackground(M3Style.round(M3Style.tertiary, 99));
            LinearLayout.LayoutParams bp2 = new LinearLayout.LayoutParams(-2, -2);
            bp2.leftMargin = u(5);
            top.addView(badge, bp2);
            top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
            TextView wxClk = text(7.5f, M3Style.flex(700, 100), M3Style.onSurface);
            String wx = M3Weather.label(this);
            wxClk.setText((wx != null ? wx + "  " : "") + android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date()));
            top.addView(wxClk);
            FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
            tp.setMargins(u(12), u(8), u(12), 0);
            box.addView(top, tp);

            TextView sampleTitle = text(13, M3Style.flex(900, 120), M3Style.onSurface);
            sampleTitle.setText(M3Lang.t("Featured Title"));
            FrameLayout.LayoutParams stp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
            stp.setMargins(u(14), u(38), 0, 0);
            box.addView(sampleTitle, stp);

            LinearLayout appsRow = new LinearLayout(this);
            for (int i = 0; i < 5; i++) {
                View a = new View(this);
                a.setBackground(M3Style.round(i == 0 ? M3Style.primary : M3Style.surfaceHighest, circles ? 99 : 6));
                LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(circles ? u(22) : u(44), circles ? u(22) : u(24));
                if (i > 0) ap.leftMargin = u(6);
                appsRow.addView(a, ap);
            }
            FrameLayout.LayoutParams arp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
            arp.setMargins(u(14), u(76), u(14), 0);
            box.addView(appsRow, arp);
        }

        // Mini Continue watching row
        if (showCw) {
            LinearLayout cwRow = new LinearLayout(this);
            for (int i = 0; i < 3; i++) {
                FrameLayout cCard = new FrameLayout(this);
                android.graphics.drawable.GradientDrawable cg = M3Style.round(M3Style.surfaceHigh, 7);
                if (i == 0) cg.setStroke(u(1.2f), M3Style.primary);
                cCard.setBackground(cg);
                View bar = new View(this);
                bar.setBackground(M3Style.round(i == 0 ? M3Style.primary : M3Style.tertiary, 99));
                FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(u(34), u(2.5f), Gravity.BOTTOM | Gravity.START);
                bp.setMargins(u(5), 0, 0, u(4));
                cCard.addView(bar, bp);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(u(76), u(42));
                if (i > 0) cp.leftMargin = u(7);
                cwRow.addView(cCard, cp);
            }
            FrameLayout.LayoutParams cwp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
            cwp.setMargins(u(14), 0, u(14), u(10));
            box.addView(cwRow, cwp);
        }
        wrap.addView(box, new LinearLayout.LayoutParams(pw, ph));

        // Live 4-color Material 3 palette swatch strip right under preview
        LinearLayout swatches = new LinearLayout(this);
        swatches.setOrientation(LinearLayout.HORIZONTAL);
        String[] labels = {"Primary", "Secondary", "Tertiary", "Surface"};
        int[] fills = {M3Style.primary, M3Style.secondaryContainer, M3Style.tertiary, M3Style.surfaceContainer};
        int[] fgs = {M3Style.onPrimary, M3Style.onSecondaryContainer, M3Style.tertiaryContainer, M3Style.onSurface};
        for (int i = 0; i < 4; i++) {
            TextView sw = text(8.5f, M3Style.flex(700, 100), fgs[i]);
            sw.setText(M3Lang.t(labels[i]));
            sw.setGravity(Gravity.CENTER);
            android.graphics.drawable.GradientDrawable sg = M3Style.round(fills[i], 99);
            if (i == 3) sg.setStroke(u(1f), M3Style.outline);
            sw.setBackground(sg);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, u(22), 1);
            if (i > 0) slp.leftMargin = u(6);
            swatches.addView(sw, slp);
        }
        LinearLayout.LayoutParams swp = new LinearLayout.LayoutParams(pw, -2);
        swp.topMargin = u(8);
        wrap.addView(swatches, swp);

        previewSlot.addView(wrap, new FrameLayout.LayoutParams(-2, -2));
    }


    private void refreshThemeLive(boolean inEditor) {
        refreshThemeLive(inEditor, null);
    }

    /** Rebuilds Settings immediately with new Material 3 theme colors while preserving exact focus & scroll. */
    private void refreshThemeLive(boolean inEditor, String statusMsg) {
        View f = getCurrentFocus();
        int cur = f != null && list != null ? list.indexOfChild(f) : -1;
        if (cur >= 0) pendingThemeFocus = cur;
        int y = scroll != null ? scroll.getScrollY() : 0;
        if (pendingThemeRefresh != null) main.removeCallbacks(pendingThemeRefresh);
        pendingThemeRefresh = () -> {
            pendingThemeRefresh = null;
            int at = pendingThemeFocus;
            pendingThemeFocus = -1;
            if (isFinishing() || isDestroyed()) return;
            rebuilding = true;
            try {
                build();
                if (inEditor) {
                    showThemeEditor(at >= 0 ? at : 0);
                } else {
                    selectCategory(activeCat, false);
                    if (at >= 0) focusRow(at);
                }
                if (statusMsg != null && status != null) status.setText(statusMsg);
            } finally {
                rebuilding = false;
            }
            if (scroll != null) scroll.post(() -> scroll.scrollTo(0, y));
        };
        main.post(pendingThemeRefresh);
    }

    /** Rebuilds the entire Settings UI (left rail + search pill + right pane) immediately after a language change. */
    private void refreshLanguageLive(boolean stayOnLanguages, String statusMsg) {
        M3Data.bumpSettings(this);
        View f = getCurrentFocus();
        int cur = f != null && list != null ? list.indexOfChild(f) : -1;
        int y = scroll != null ? scroll.getScrollY() : 0;
        main.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            rebuilding = true;
            try {
                build();
                if (stayOnLanguages) {
                    showLanguages();
                    if (cur >= 0) focusRow(cur);
                } else {
                    selectCategory(activeCat, false);
                    if (cur >= 0) focusRow(cur);
                }
                if (statusMsg != null && status != null) status.setText(statusMsg);
            } finally {
                rebuilding = false;
            }
            if (scroll != null) scroll.post(() -> scroll.scrollTo(0, y));
        });
    }

    private void showLanguages() {
        clear(LANG_PAGE, "Language", "Installed languages appear at the top for quick switching. Click any language below to download it; hold OK on a downloaded language to delete it.");
        String cur = M3Lang.savedTag(this);
        List<String[]> installedList = new ArrayList<>();
        List<String[]> availList = new ArrayList<>();
        for (int idx = 1; idx < M3Lang.LANGUAGES.length; idx++) {
            String[] entry = M3Lang.LANGUAGES[idx];
            if (M3Lang.installed(this, entry[0])) installedList.add(entry);
            else availList.add(entry);
        }

        section("Installed (" + (1 + installedList.size()) + ")");
        row(R.drawable.m3_ic_font, "System default", cur.isEmpty() ? "\u2713" : null,
                "Follows your TV's system language (when installed), else English.", () -> {
            M3Lang.setSavedTag(this, "");
            refreshLanguageLive(true, M3Lang.t("Language set to System default."));
        }, null);
        row(R.drawable.m3_ic_font, "English", "en".equalsIgnoreCase(cur) ? "\u2713 Active" : "Built-in",
                "Always built into the launcher.", () -> {
            M3Lang.setSavedTag(this, "en");
            refreshLanguageLive(true, M3Lang.t("Language set to English."));
        }, null);
        for (String[] entry : installedList) {
            String tag = entry[0], nativeName = entry[1];
            boolean active = tag.equalsIgnoreCase(cur);
            String val = active ? "\u2713 Active" : formatBytes(M3Lang.size(this, tag));
            View r = row(R.drawable.m3_ic_font, nativeName, val,
                    M3Lang.t("OK: switch to {0}. Hold OK: delete downloaded pack.", nativeName), () -> {
                M3Lang.setSavedTag(this, tag);
                refreshLanguageLive(true, M3Lang.t("Language switched to {0}.", nativeName));
            }, null);
            r.setOnLongClickListener(v -> {
                M3Lang.delete(this, tag);
                refreshLanguageLive(true, M3Lang.t("Deleted {0} pack.", nativeName));
                return true;
            });
        }

        if (!availList.isEmpty()) {
            section("Downloadable languages (" + availList.size() + ")");
            for (String[] entry : availList) {
                String tag = entry[0], nativeName = entry[1];
                row(R.drawable.m3_ic_font, nativeName, "Download",
                        M3Lang.t("Press OK to download {0} language pack from GitHub.", nativeName), () -> {
                    status.setText(M3Lang.t("Downloading {0}\u2026", nativeName));
                    M3Lang.install(this, tag, ok -> {
                        if (isDestroyed()) return;
                        if (ok) {
                            M3Lang.setSavedTag(this, tag);
                            refreshLanguageLive(true, M3Lang.t("Downloaded & activated {0}.", nativeName));
                        } else {
                            String err = M3Lang.lastInstallError();
                            status.setText(err != null ? M3Lang.t(err)
                                    : M3Lang.t("Could not download {0}. Check internet connection.", nativeName));
                        }
                    });
                }, null);
            }
        }
        rows.round();
        lockRightPaneFocus();
        focusRow(0);
    }

    private void showInstalledLanguages() {
        clear(LANG_STORAGE, "Downloaded languages", "English is built in. Click any downloaded language pack below to delete it and free storage.");
        section("Built-in");
        row(R.drawable.m3_ic_font, "English", "Built-in", "Always included in Mergd.", () -> { }, null);
        Set<String> have = M3Lang.installedTags(this);
        if (!have.isEmpty()) {
            section("Downloaded (" + have.size() + ")");
            for (String tag : have) {
                String nm = M3Lang.displayName(tag);
                row(R.drawable.m3_ic_delete, nm, M3Lang.t("{0}  \u00b7  Delete", formatBytes(M3Lang.size(this, tag))),
                        M3Lang.t("Press OK to delete the {0} language pack.", nm), () -> {
                    M3Lang.delete(this, tag);
                    showInstalledLanguages();
                    status.setText(M3Lang.t("Deleted {0}.", nm));
                }, null);
            }
        } else {
            section("Downloaded (0)");
            row(R.drawable.m3_ic_info, "No downloaded language packs", null,
                    "Go to System \u2192 Language to download additional languages.", this::showLanguages, null);
        }
        rows.round();
        lockRightPaneFocus();
        focusRow(0);
    }

    private void promptSaveTheme() {
        List<M3Style.SavedTheme> existing = M3Style.savedThemes(this);
        String defName = M3Data.optString(this, M3Style.KEY_SAVED_NAME);
        if (defName == null || defName.isEmpty()) defName = "My Theme " + (existing.size() + 1);
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert);
        b.setTitle(M3Lang.t("Save custom theme"));
        android.widget.EditText input = new android.widget.EditText(this);
        input.setText(defName);
        input.setSelection(defName.length());
        input.setSingleLine(true);
        input.setHint(M3Lang.t("Theme name"));
        b.setView(input);
        b.setPositiveButton("Save", (d, w) -> {
            String n = input.getText().toString().trim();
            if (!n.isEmpty()) {
                M3Style.saveCurrentTheme(this, n);
                refreshThemeLive(true, M3Lang.t("Saved theme \"{0}\".", n));
            }
        });
        b.setNegativeButton("Cancel", null);
        b.show();
    }

    private void showThemeEditor() {
        int curP = M3Data.optInt(this, M3Style.KEY_CUST_P, 268);
        int curS = M3Data.optInt(this, M3Style.KEY_CUST_S, -1);
        int curT = M3Data.optInt(this, M3Style.KEY_CUST_T, -1);
        for (int i = 1; i < M3Style.THEMES.length - 1; i++) {
            String[] th = M3Style.THEMES[i];
            if (curP == Integer.parseInt(th[1]) && curS == Integer.parseInt(th[2]) && curT == Integer.parseInt(th[3])) {
                editorPresetIdx = i - 1;
                break;
            }
        }
        showThemeEditor(0);
    }

    private void showThemeEditor(int focusAt) {
        M3Data.setOpt(this, M3Style.KEY_THEME, M3Style.THEME_CUSTOM);
        M3Style.applySavedTheme(this);
        clear(THEME_EDITOR, "Material 3 Theme Studio", "Customize Primary, Secondary, Tertiary, Harmony, Vibrancy, and Surface tint, then save & name your theme so it appears in Theme presets.");
        renderThemeEditorPreview();

        section("Save & Quick Start");
        row(R.drawable.m3_ic_open, "Save & name this theme", "Save",
                "Give this custom theme a name so you can pick it anytime from Look \u2192 Theme preset.",
                this::promptSaveTheme, null);
        String[] presetCopy = new String[M3Style.THEMES.length - 2];
        for (int i = 1; i < M3Style.THEMES.length - 1; i++) presetCopy[i - 1] = M3Style.THEMES[i][0];
        editorPresetIdx = Math.max(0, Math.min(presetCopy.length - 1, editorPresetIdx));
        choice(R.drawable.m3_ic_tune, "Copy from preset", "Copies a curated multi-color Material 3 theme into your custom slots so you can tweak it.",
                presetCopy, editorPresetIdx, i -> {
                    editorPresetIdx = i;
                    String[] th = M3Style.THEMES[i + 1];
                    M3Data.setOpt(this, M3Style.KEY_THEME, M3Style.THEME_CUSTOM);
                    M3Data.setOpt(this, M3Style.KEY_SAVED_NAME, "");
                    M3Data.setOpt(this, M3Style.KEY_CUST_P, Integer.parseInt(th[1]));
                    M3Data.setOpt(this, M3Style.KEY_CUST_S, Integer.parseInt(th[2]));
                    M3Data.setOpt(this, M3Style.KEY_CUST_T, Integer.parseInt(th[3]));
                    int chPct = Integer.parseInt(th[4]);
                    int tiPct = Integer.parseInt(th[5]);
                    M3Data.setOpt(this, M3Style.KEY_CUST_CHROMA, chPct >= 124 ? 3 : chPct >= 110 ? 2 : chPct >= 90 ? 1 : 0);
                    M3Data.setOpt(this, M3Style.KEY_CUST_TINT, tiPct >= 110 ? 2 : tiPct <= 50 ? 0 : 1);
                    M3Style.applySavedTheme(this);
                    refreshThemeLive(true, M3Lang.t("Copied {0} into Custom theme.", M3Lang.t(th[0])));
                });
        row(R.drawable.m3_ic_quick, "Randomize harmonious theme", "Generate",
                "Creates a fresh balanced 3-color Material 3 Expressive palette automatically.", () -> {
            java.util.Random rng = new java.util.Random();
            int p = rng.nextInt(24) * 15;
            int harm = rng.nextInt(4);
            M3Data.setOpt(this, M3Style.KEY_THEME, M3Style.THEME_CUSTOM);
            M3Data.setOpt(this, M3Style.KEY_SAVED_NAME, "");
            M3Data.setOpt(this, M3Style.KEY_CUST_P, p);
            M3Data.setOpt(this, M3Style.KEY_CUST_S, -1);
            M3Data.setOpt(this, M3Style.KEY_CUST_T, -1);
            M3Data.setOpt(this, M3Style.KEY_CUST_HARMONY, harm);
            M3Style.applySavedTheme(this);
            refreshThemeLive(true, M3Lang.t("Generated a new harmonious Material 3 theme."));
        }, null);

        List<M3Style.SavedTheme> myThemes = M3Style.savedThemes(this);
        if (!myThemes.isEmpty()) {
            section("Saved Themes (" + myThemes.size() + ")");
            for (M3Style.SavedTheme st : myThemes) {
                View r = row(R.drawable.m3_ic_tune, "", "Load  \u00b7  Hold OK: delete",
                        M3Lang.t("OK loads \"{0}\" into the editor. Hold OK deletes it.", st.name), () -> {
                    M3Style.applyNamedTheme(this, st);
                    refreshThemeLive(true, M3Lang.t("Loaded \"{0}\".", st.name));
                }, null);
                M3Rows.setNameRaw(r, "\u2605 " + st.name); // user-typed custom theme name: never translate
                r.setOnLongClickListener(v -> {
                    M3Style.deleteSavedTheme(this, st.name);
                    refreshThemeLive(true, M3Lang.t("Deleted theme \"{0}\".", st.name));
                    return true;
                });
            }
        }

        section("Color Roles");
        int curP = M3Data.optInt(this, M3Style.KEY_CUST_P, 268);
        int pIdx = Math.max(0, Math.min(23, Math.round(curP / 15f) % 24));
        choice(R.drawable.m3_ic_tune, "Primary color", "Signature accent for active pills, hero play button, and focus highlights.",
                M3Style.HUE_NAMES, pIdx, i -> {
                    M3Data.setOpt(this, M3Style.KEY_THEME, M3Style.THEME_CUSTOM);
                    M3Data.setOpt(this, M3Style.KEY_CUST_P, i * 15);
                    M3Style.applySavedTheme(this);
                    refreshThemeLive(true);
                });

        int harmIdx = Math.max(0, Math.min(4, M3Data.optInt(this, M3Style.KEY_CUST_HARMONY, 1)));
        choice(R.drawable.m3_ic_tune, "Color harmony", "Auto-pairing rule for Secondary and Tertiary when set to Auto.",
                new String[]{"Analogous", "Triadic", "Complementary", "Split-Complementary", "Monochrome"}, harmIdx, i -> {
                    M3Data.setOpt(this, M3Style.KEY_THEME, M3Style.THEME_CUSTOM);
                    M3Data.setOpt(this, M3Style.KEY_CUST_HARMONY, i);
                    M3Style.applySavedTheme(this);
                    refreshThemeLive(true);
                });

        String[] optHues = new String[25];
        optHues[0] = "Auto (Harmony)";
        System.arraycopy(M3Style.HUE_NAMES, 0, optHues, 1, 24);
        int curS = M3Data.optInt(this, M3Style.KEY_CUST_S, -1);
        int sIdx = curS < 0 ? 0 : Math.max(1, Math.min(24, (Math.round(curS / 15f) % 24) + 1));
        choice(R.drawable.m3_ic_tune, "Secondary color", "Companion hue for containers, buttons, and subtle card borders.",
                optHues, sIdx, i -> {
                    M3Data.setOpt(this, M3Style.KEY_THEME, M3Style.THEME_CUSTOM);
                    M3Data.setOpt(this, M3Style.KEY_CUST_S, i == 0 ? -1 : (i - 1) * 15);
                    M3Style.applySavedTheme(this);
                    refreshThemeLive(true);
                });

        int curT = M3Data.optInt(this, M3Style.KEY_CUST_T, -1);
        int tIdx = curT < 0 ? 0 : Math.max(1, Math.min(24, (Math.round(curT / 15f) % 24) + 1));
        choice(R.drawable.m3_ic_tune, "Tertiary accent", "Pop accent color for badges, media cards, and special highlights.",
                optHues, tIdx, i -> {
                    M3Data.setOpt(this, M3Style.KEY_THEME, M3Style.THEME_CUSTOM);
                    M3Data.setOpt(this, M3Style.KEY_CUST_T, i == 0 ? -1 : (i - 1) * 15);
                    M3Style.applySavedTheme(this);
                    refreshThemeLive(true);
                });

        section("Tone & Surfaces");
        int chIdx = Math.max(0, Math.min(3, M3Data.optInt(this, M3Style.KEY_CUST_CHROMA, 2)));
        choice(R.drawable.m3_ic_tune, "Color vibrancy", "Controls saturation across all Material 3 roles.",
                new String[]{"Muted", "Balanced", "Vibrant", "Expressive"}, chIdx, i -> {
                    M3Data.setOpt(this, M3Style.KEY_THEME, M3Style.THEME_CUSTOM);
                    M3Data.setOpt(this, M3Style.KEY_CUST_CHROMA, i);
                    M3Style.applySavedTheme(this);
                    refreshThemeLive(true);
                });

        int tiIdx = Math.max(0, Math.min(2, M3Data.optInt(this, M3Style.KEY_CUST_TINT, 1)));
        choice(R.drawable.m3_ic_tune, "Surface tint", "How strongly your theme color tints dark cards and panels.",
                new String[]{"Neutral", "Tinted", "Rich"}, tiIdx, i -> {
                    M3Data.setOpt(this, M3Style.KEY_THEME, M3Style.THEME_CUSTOM);
                    M3Data.setOpt(this, M3Style.KEY_CUST_TINT, i);
                    M3Style.applySavedTheme(this);
                    refreshThemeLive(true);
                });

        boolean[] pb = {M3Data.opt(this, "pure_black", false)};
        M3Switch pbSw = new M3Switch(this, pb[0]);
        row(R.drawable.m3_ic_tune, "Pure OLED black background", null, pbSw,
                "Pure #000000 backdrop behind cards instead of a tinted dark surface.", () -> {
            pb[0] = !pb[0];
            M3Data.setOpt(this, "pure_black", pb[0]);
            pbSw.set(pb[0]);
            M3Style.applySavedTheme(this);
            refreshThemeLive(true);
        }, null);

        rows.round();
        lockRightPaneFocus();
        focusRow(focusAt);
    }

    private void renderThemeEditorPreview() {
        if (previewSlot == null) return;
        previewSlot.removeAllViews();
        previewSlot.setVisibility(View.VISIBLE);

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);

        // Side-by-side live preview: Mini Home card (left) + Mini Quick Settings card (right)
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        // Left: Mini Home
        FrameLayout homeBox = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable hbg = M3Style.round(M3Style.pureBlack ? 0xFF000000 : M3Style.surface, 16);
        hbg.setStroke(u(1.4f), M3Style.withAlpha(M3Style.outline, .55f));
        homeBox.setBackground(hbg);
        homeBox.setClipToOutline(true);
        View hGrad = new View(this);
        hGrad.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                new int[]{M3Style.withAlpha(M3Style.primary, .44f), M3Style.withAlpha(M3Style.tertiary, .28f), 0x00000000}));
        homeBox.addView(hGrad, new FrameLayout.LayoutParams(-1, u(76)));

        LinearLayout hTop = new LinearLayout(this);
        TextView pPill = text(7, M3Style.flex(700, 100), M3Style.onPrimary);
        pPill.setText(M3Lang.t("For you"));
        pPill.setPadding(u(7), u(2), u(7), u(2));
        pPill.setBackground(M3Style.round(M3Style.primary, 99));
        hTop.addView(pPill);
        TextView tPill = text(7, M3Style.flex(700, 100), M3Style.tertiaryContainer);
        tPill.setText(M3Lang.t("Suggested"));
        tPill.setPadding(u(7), u(2), u(7), u(2));
        tPill.setBackground(M3Style.round(M3Style.tertiary, 99));
        LinearLayout.LayoutParams tp2 = new LinearLayout.LayoutParams(-2, -2);
        tp2.leftMargin = u(5);
        hTop.addView(tPill, tp2);
        FrameLayout.LayoutParams htp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        htp.setMargins(u(10), u(10), u(10), 0);
        homeBox.addView(hTop, htp);

        TextView hTitle = text(13, M3Style.flex(900, 118), M3Style.onSurface);
        hTitle.setText(M3Lang.t("Home Preview"));
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        hlp.setMargins(u(12), u(38), 0, 0);
        homeBox.addView(hTitle, hlp);

        LinearLayout hCards = new LinearLayout(this);
        for (int i = 0; i < 3; i++) {
            View c = new View(this);
            android.graphics.drawable.GradientDrawable cg = M3Style.round(i == 0 ? M3Style.primaryContainer : M3Style.surfaceHigh, 8);
            if (i == 0) cg.setStroke(u(1.2f), M3Style.primary);
            c.setBackground(cg);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, u(38), 1);
            if (i > 0) clp.leftMargin = u(6);
            hCards.addView(c, clp);
        }
        FrameLayout.LayoutParams hcp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        hcp.setMargins(u(10), 0, u(10), u(10));
        homeBox.addView(hCards, hcp);
        row.addView(homeBox, new LinearLayout.LayoutParams(u(230), u(132)));

        // Right: Mini Quick Settings panel
        LinearLayout qsBox = new LinearLayout(this);
        qsBox.setOrientation(LinearLayout.VERTICAL);
        qsBox.setPadding(u(10), u(10), u(10), u(10));
        android.graphics.drawable.GradientDrawable qbg = M3Style.round(M3Style.surfaceContainer, 16);
        qbg.setStroke(u(1.4f), M3Style.withAlpha(M3Style.outline, .55f));
        qsBox.setBackground(qbg);

        TextView qHead = text(10, M3Style.flex(850, 110), M3Style.onSurface);
        qHead.setText(M3Lang.t("Quick Settings"));
        qsBox.addView(qHead);

        LinearLayout qRow1 = new LinearLayout(this);
        TextView qVol = text(7.5f, M3Style.flex(700, 100), M3Style.onPrimary);
        qVol.setText(M3Lang.t("Volume"));
        qVol.setGravity(Gravity.CENTER);
        qVol.setBackground(M3Style.round(M3Style.primary, 99));
        TextView qDim = text(7.5f, M3Style.flex(700, 100), M3Style.onSecondaryContainer);
        qDim.setText(M3Lang.t("Dimmer"));
        qDim.setGravity(Gravity.CENTER);
        qDim.setBackground(M3Style.round(M3Style.secondaryContainer, 99));
        qRow1.addView(qVol, new LinearLayout.LayoutParams(0, u(24), 1));
        LinearLayout.LayoutParams q2 = new LinearLayout.LayoutParams(0, u(24), 1);
        q2.leftMargin = u(5);
        qRow1.addView(qDim, q2);
        LinearLayout.LayoutParams qr1 = new LinearLayout.LayoutParams(-1, -2);
        qr1.topMargin = u(8);
        qsBox.addView(qRow1, qr1);

        LinearLayout qRow2 = new LinearLayout(this);
        TextView qNet = text(7.5f, M3Style.flex(650, 100), M3Style.onSurface);
        qNet.setText(M3Lang.t("Wi-Fi"));
        qNet.setGravity(Gravity.CENTER);
        qNet.setBackground(M3Style.round(M3Style.surfaceHighest, 99));
        TextView qAcc = text(7.5f, M3Style.flex(700, 100), M3Style.tertiaryContainer);
        qAcc.setText(M3Lang.t("Accent"));
        qAcc.setGravity(Gravity.CENTER);
        qAcc.setBackground(M3Style.round(M3Style.tertiary, 99));
        qRow2.addView(qNet, new LinearLayout.LayoutParams(0, u(24), 1));
        LinearLayout.LayoutParams q4 = new LinearLayout.LayoutParams(0, u(24), 1);
        q4.leftMargin = u(5);
        qRow2.addView(qAcc, q4);
        LinearLayout.LayoutParams qr2 = new LinearLayout.LayoutParams(-1, -2);
        qr2.topMargin = u(6);
        qsBox.addView(qRow2, qr2);

        TextView qFoot = text(7.5f, M3Style.flex(700, 100), M3Style.onSecondaryContainer);
        qFoot.setText(M3Lang.t("Launcher"));
        qFoot.setGravity(Gravity.CENTER);
        qFoot.setBackground(M3Style.round(M3Style.secondaryContainer, 99));
        LinearLayout.LayoutParams qfp = new LinearLayout.LayoutParams(-1, u(22));
        qfp.topMargin = u(10);
        qsBox.addView(qFoot, qfp);

        LinearLayout.LayoutParams qbp = new LinearLayout.LayoutParams(u(182), u(132));
        qbp.leftMargin = u(10);
        row.addView(qsBox, qbp);
        wrap.addView(row);

        // Live 4-color Material 3 swatch strip with live hex codes
        LinearLayout swatches = new LinearLayout(this);
        swatches.setOrientation(LinearLayout.HORIZONTAL);
        String[] labels = {"Primary", "Secondary", "Tertiary", "Surface"};
        int[] fills = {M3Style.primary, M3Style.secondaryContainer, M3Style.tertiary, M3Style.surfaceContainer};
        int[] fgs = {M3Style.onPrimary, M3Style.onSecondaryContainer, M3Style.tertiaryContainer, M3Style.onSurface};
        for (int i = 0; i < 4; i++) {
            String hex = String.format(java.util.Locale.ROOT, "#%06X", fills[i] & 0xFFFFFF);
            TextView sw = text(8, M3Style.flex(700, 100), fgs[i]);
            sw.setText(M3Lang.t(labels[i]) + "  " + hex);
            sw.setGravity(Gravity.CENTER);
            android.graphics.drawable.GradientDrawable sg = M3Style.round(fills[i], 99);
            if (i == 3) sg.setStroke(u(1f), M3Style.outline);
            sw.setBackground(sg);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, u(24), 1);
            if (i > 0) slp.leftMargin = u(6);
            swatches.addView(sw, slp);
        }
        LinearLayout.LayoutParams swp = new LinearLayout.LayoutParams(u(422), -2);
        swp.topMargin = u(8);
        wrap.addView(swatches, swp);

        previewSlot.addView(wrap, new FrameLayout.LayoutParams(-2, -2));
    }

    private void updateRow(String name, String value) {
        row(R.drawable.m3_ic_info, name, value, "Looks on GitHub for a newer Mergd, and offers to install it.",
                () -> { mainFocus = focusedIndex(); showUpdate("Checking\u2026", null); checkUpdate(); }, null);
    }

    // ------------------------------------------------------------------ Top left button

    private static int topLeftIcon(String what) {
        return what.equals(M3Data.TL_INPUTS) ? R.drawable.m3_ic_input : what.equals(M3Data.TL_QUICK) ? R.drawable.m3_ic_quick
                : what.equals(M3Data.TL_NONE) ? R.drawable.m3_ic_stop : R.drawable.m3_ic_apps;
    }

    private void showTopLeft() {
        clear(TOP_LEFT, "Top left\nbutton", "Pick what the button at the top left of Home does. Back returns without "
                + "changing it.");
        boolean inputs = M3Data.hasInputs(this);
        String pick = M3Data.topLeftPick(this);
        section("Button");
        topLeftRow("", R.drawable.m3_ic_tune, "Automatic", "Inputs on a TV. Quick actions on a stick or box, which has "
                + "no inputs.", pick);
        if (inputs) topLeftRow(M3Data.TL_INPUTS, R.drawable.m3_ic_input, "Inputs", "The TV's HDMI inputs, with the names "
                + "of what is plugged in.", pick);
        topLeftRow(M3Data.TL_QUICK, R.drawable.m3_ic_quick, "Quick actions", "Sleep, Screensaver, Bluetooth and Wi-Fi. "
                + "Sleep shows when Mergd's button helper is on in Accessibility.", pick);
        topLeftRow(M3Data.TL_NONE, R.drawable.m3_ic_stop, "Hidden", "No button: the tabs move to the left.", pick);
        section("Open an app");
        Set<String> apps = new LinkedHashSet<>();
        for (ResolveInfo ri : getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0))
            if (!ri.activityInfo.packageName.equals(getPackageName())) apps.add(ri.activityInfo.packageName);
        List<String> sorted = new ArrayList<>(apps);
        sorted.sort((a, b) -> M3Data.appLabel(this, a).compareToIgnoreCase(M3Data.appLabel(this, b)));
        for (String p : sorted) topLeftRow(M3Data.TL_APP + p, 0, M3Data.appLabel(this, p), null, pick);
        focusRow(0);
    }

    private void topLeftRow(String what, int icon, String name, String rowHelp, String pick) {
        android.graphics.drawable.Drawable app = what.startsWith(M3Data.TL_APP)
                ? M3Data.appIcon(this, what.substring(M3Data.TL_APP.length())) : null;
        rows.row(icon, app, name, what.equals(pick) ? "\u2713" : null, null,
                () -> help.setText(rowHelp != null ? rowHelp : (String) help.getTag()), () -> {
            M3Data.setOpt(this, "top_left", what);
            showMain(mainFocus);
        }, null);
    }

    // ------------------------------------------------------------------ Quick settings buttons

    /** focus: the button to focus, or null for the first. */
    private void showPanel(String focus, boolean focusRight) {
        qsSelectedId = null;
        clear(MAIN, "Quick settings", "Navigate onto any tile, slider, or custom app in the preview to hide or move it anywhere.");
        renderQuickPreview(focus);
        // Hidden & available panels collection: disabled panels (including sliders) move here + Add custom app!
        Set<String> hidden = PanelButtons.hidden(this);
        List<String> avail = new ArrayList<>();
        for (String id : PanelButtons.here(this)) {
            if (!PanelButtons.isApp(id) && !PanelButtons.needsHelper(id) && hidden.contains(id)) avail.add(id);
        }
        List<String> pinned = PanelButtons.apps(this);
        int availCount = avail.size() + (pinned.size() < PanelButtons.MAX_APPS ? 1 : 0);
        section("Hidden & available panels (" + availCount + ")");
        row(R.drawable.m3_ic_apps, "Add custom app",
                pinned.size() >= PanelButtons.MAX_APPS ? "Full (" + pinned.size() + "/" + PanelButtons.MAX_APPS + ")"
                        : "+ Add (" + pinned.size() + "/" + PanelButtons.MAX_APPS + ")",
                M3Lang.t("Add up to {0} custom app tiles to Quick settings. Hiding a custom app frees its slot back up.", PanelButtons.MAX_APPS),
                this::showPanelApps, null);
        for (String id : avail) {
            row(PanelButtons.icon(id), PanelButtons.name(id), "+ Add",
                    M3Lang.t("Press OK to add {0} back into your Quick settings panel.", PanelButtons.name(id)), () -> {
                Set<String> h = PanelButtons.hidden(this);
                h.remove(id);
                M3Data.setOpt(this, PanelButtons.HIDDEN, String.join(",", h));
                showPanel(id, true);
                status.setText(M3Lang.t("{0} added to Quick settings.", PanelButtons.name(id)));
            }, null);
        }

        section("Appearance");
        int[] alphaVals = {100, 92, 80, 68, 55};
        int curAlpha = PanelButtons.alpha(this), alphaIdx = 1;
        for (int i = 0; i < alphaVals.length; i++) if (alphaVals[i] == curAlpha) alphaIdx = i;
        choice(R.drawable.m3_ic_tune, "Panel transparency", "How see-through the Quick settings panel background is.",
                new String[]{"Solid (100%)", "92%", "80%", "68%", "Glass (55%)"}, alphaIdx, i -> {
                    M3Data.setOpt(this, PanelButtons.ALPHA, alphaVals[i]);
                    renderQuickPreview();
                    lockRightPaneFocus();
                });
        int olIdx = Math.max(0, Math.min(3, PanelButtons.outline(this)));
        choice(R.drawable.m3_ic_tune, "Panel outline", "Border style around the Quick settings panel.",
                new String[]{"Off", "Subtle", "Accent", "Bright"}, olIdx, i -> {
                    M3Data.setOpt(this, PanelButtons.OUTLINE, i);
                    renderQuickPreview();
                    lockRightPaneFocus();
                });
        int shIdx = Math.max(0, Math.min(3, PanelButtons.shadow(this)));
        choice(R.drawable.m3_ic_tune, "Drop shadow", "Depth of the shadow cast behind the Quick settings panel.",
                new String[]{"Off", "Soft", "Medium", "Deep"}, shIdx, i -> {
                    M3Data.setOpt(this, PanelButtons.SHADOW, i);
                    renderQuickPreview();
                    lockRightPaneFocus();
                });

        section("Options");
        boolean[] panelOn = {PanelButtons.on(this)};
        M3Switch panelSw = new M3Switch(this, panelOn[0]);
        row(R.drawable.m3_ic_settings, "Quick settings panel", null, panelSw, "Off opens a simple two-row menu with TV settings and Launcher settings.", () -> {
            panelOn[0] = !panelOn[0];
            M3Data.setOpt(this, PanelButtons.ON, panelOn[0]);
            panelSw.set(panelOn[0]);
            renderQuickPreview();
            lockRightPaneFocus();
        }, null);
        boolean[] thOn = {PanelButtons.themedApps(this)};
        M3Switch thSw = new M3Switch(this, thOn[0]);
        row(R.drawable.m3_ic_tune, "Themed & rounded app icons", null, thSw,
                "Rounds custom app icons and tints them to match the current Material 3 theme colour.", () -> {
            thOn[0] = !thOn[0];
            M3Data.setOpt(this, PanelButtons.THEMED_APPS, thOn[0]);
            thSw.set(thOn[0]);
            renderQuickPreview();
            lockRightPaneFocus();
        }, null);
        row(R.drawable.m3_ic_move, "Reset layout", null, "Restores default panels & sliders, keeps extra panels in Available, restores transparency, outline, shadow, and clears custom apps.", () -> {
            getSharedPreferences(M3Data.PREFS, MODE_PRIVATE).edit().remove(PanelButtons.HIDDEN).apply();
            M3Data.setOpt(this, PanelButtons.ORDER, "");
            M3Data.setOpt(this, PanelButtons.DIMMER, true);
            M3Data.setOpt(this, PanelButtons.THEMED_APPS, true);
            M3Data.setOpt(this, PanelButtons.ALPHA, 92);
            M3Data.setOpt(this, PanelButtons.OUTLINE, 1);
            M3Data.setOpt(this, PanelButtons.SHADOW, 2);
            M3Data.setOpt(this, PanelButtons.WIDE, "");
            PanelButtons.setApps(this, new ArrayList<>());
            qsSelectedId = null;
            qsMovingId = null;
            showPanel(null, true);
            status.setText(M3Lang.t("Quick settings reset."));
        }, null);
        rows.round();
        lockRightPaneFocus();
        if (focusRight) focusRightPane();
    }

    private void showPanelApps() {
        clear(PANEL_APPS, "Quick settings\napps", M3Lang.t("Pick up to {0} apps. They appear live in the preview below.", PanelButtons.MAX_APPS));
        renderQuickPreview();
        List<String> chosen = new ArrayList<>(PanelButtons.apps(this));
        Set<String> installed = new LinkedHashSet<>();
        for (ResolveInfo ri : getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0))
            if (!ri.activityInfo.packageName.equals(getPackageName())) installed.add(ri.activityInfo.packageName);
        List<String> sorted = new ArrayList<>(installed);
        sorted.sort((a, b) -> {
            boolean ca = chosen.contains(a), cb = chosen.contains(b);
            if (ca != cb) return ca ? -1 : 1;
            return M3Data.appLabel(this, a).compareToIgnoreCase(M3Data.appLabel(this, b));
        });
        section("Apps (" + chosen.size() + " / " + PanelButtons.MAX_APPS + ")");
        for (String p : sorted) {
            boolean[] on = {chosen.contains(p)};
            M3Switch sw = new M3Switch(this, on[0]);
            rows.row(0, M3Data.appIcon(this, p), M3Data.appLabel(this, p), null, sw,
                    () -> help.setText((String) help.getTag()), () -> {
                if (on[0]) {
                    chosen.remove(p);
                    on[0] = false;
                } else {
                    if (chosen.size() >= PanelButtons.MAX_APPS) {
                        status.setText(M3Lang.t("Up to {0} apps can be pinned.", PanelButtons.MAX_APPS));
                        return;
                    }
                    chosen.add(p);
                    on[0] = true;
                }
                sw.set(on[0]);
                PanelButtons.setApps(this, chosen);
                renderQuickPreview();
                status.setText(M3Lang.t("{0} of {1} pinned.", chosen.size(), PanelButtons.MAX_APPS));
            }, null);
        }
        focusRow(0);
    }

    // ------------------------------------------------------------------ Google Assistant

    /** debugging: offer to turn USB debugging off, once a switch here has used it. */
    private void showAssistant(String message, boolean debugging) {
        boolean on = M3Assistant.on(this);
        clear(ASSISTANT, "Google\nAssistant", "On: answers such as weather and time show on screen. This keeps Google's own "
                + "launcher running, and its home may flash when you press Home.\n\n" + M3Assistant.memoryNote(this)
                + "\n\nOff: Google's launcher is turned off. The microphone button leaves Home, as answers wouldn't show.");
        status.setText(message);
        section("Answers");
        M3Switch sw = new M3Switch(this, on);
        row(R.drawable.m3_ic_mic, "Show answers on screen", null, sw, null, () -> switchAssistant(!on), null);
        if (debugging && android.provider.Settings.Global.getInt(getContentResolver(),
                android.provider.Settings.Global.ADB_ENABLED, 0) == 1)
            row(R.drawable.m3_ic_settings, "Turn USB debugging off", null, "The switch is done with it. Leaving debugging "
                    + "on lets anything on your network ask to control the TV.", this::debuggingOff, null);
        focusRow(0);
    }

    private void switchAssistant(boolean on) {
        overAdb(adb -> {
            if (on) M3Assistant.turnOn(this, adb); else M3Assistant.turnOff(this, adb);
            return on ? "On. Press the microphone and ask for the weather." : "Off. Google's launcher is turned off.";
        }, true);
    }

    private void debuggingOff() {
        overAdb(adb -> {
            adb.shell("settings put global adb_wifi_enabled 0");
            try { adb.shell("settings put global adb_enabled 0"); } catch (java.io.IOException closes) { /* expected */ }
            return "USB debugging is off.";
        }, false);
    }

    private interface AdbWork { String run(LocalAdb adb) throws Exception; }

    /** Runs work over the TV's own debugging, off the main thread, then shows the page again with what came of it. */
    private void overAdb(AdbWork work, boolean offerDebuggingOff) {
        busy = true;
        status.setText(M3Lang.t("Connecting to this TV\u2026"));
        io.execute(() -> {
            String said;
            boolean connected = false;
            try (LocalAdb adb = new LocalAdb()) {
                adb.connect(this, 5555, () -> main.post(() -> status.setText(
                        M3Lang.t("On the TV: choose Allow (tick \u201cAlways allow from this computer\u201d)."))));
                connected = true;
                main.post(() -> status.setText(M3Lang.t("Working\u2026")));
                said = work.run(adb);
            } catch (M3Assistant.Refused e) {
                said = e.getMessage();
            } catch (LocalAdb.TlsOnly e) {
                said = "This TV only offers Wireless debugging with a pairing code, which Mergd can't use.";
            } catch (java.net.ConnectException e) {
                said = "This needs USB debugging. Turn on Developer options (Settings \u203a System \u203a About \u203a press Build "
                        + "seven times), then USB debugging, and try again.";
            } catch (Exception e) {
                said = "That didn't work: debugging wasn't allowed, or the TV stopped answering. Try again.";
            }
            String message = said;
            boolean offer = connected && offerDebuggingOff;
            main.post(() -> {
                busy = false;
                if (!isFinishing() && !isDestroyed()) showAssistant(message, offer);
            });
        });
    }

    // ------------------------------------------------------------------ updates

    /** release: a newer one that can be installed from here, or null. */
    private void showUpdate(String message, M3Update.Release release) {
        clear(UPDATE, "Updates", M3Lang.t("You have Mergd {0}. Updates come from its releases on GitHub. Your settings stay.", M3Update.installed(this)));
        status.setText(M3Lang.t(message));
        section("Mergd");
        if (release != null) row(R.drawable.m3_ic_open, M3Lang.t("Install version {0}", release.version), null, "Downloads it, then "
                + "Android asks you to confirm. The first time, it may ask you to allow Mergd to install apps. If the "
                + "Home button stops working afterwards, turn on \u201cMergd button\u201d in Accessibility.",
                () -> installUpdate(release), null);
        row(R.drawable.m3_ic_search, "Check again", null, null, () -> { status.setText(M3Lang.t("Checking\u2026")); checkUpdate(); }, null);
        focusRow(0);
    }

    private void checkUpdate() {
        busy = true;
        io.execute(() -> {
            String said;
            M3Update.Release found = null;
            try {
                M3Update.Release r = M3Update.latest();
                M3Update.remember(this, r);
                if (!M3Update.newer(r.version, M3Update.installed(this))) {
                    said = "You have the latest version.";
                } else if (!getResources().getBoolean(R.bool.m3_setup_wizard)) {
                    // A build made for one TV holds its remote's buttons; the public APK would replace them.
                    said = M3Lang.t("Version {0} is out. This copy was built for this TV's remote, so update it from the computer you installed it with.", r.version);
                } else if (r.url.isEmpty()) {
                    said = M3Lang.t("Version {0} is out, but it can't be downloaded from here.", r.version);
                } else {
                    said = M3Lang.t("Version {0} is out.", r.version);
                    found = r;
                }
            } catch (Exception e) {
                said = "Couldn't reach GitHub. Check the TV's internet and try again.";
            }
            String message = said;
            M3Update.Release release = found;
            main.post(() -> updateSaid(message, release));
        });
    }

    private void installUpdate(M3Update.Release release) {
        busy = true;
        status.setText(M3Lang.t("Downloading\u2026"));
        io.execute(() -> {
            try {
                java.io.File apk = M3Update.download(this, release,
                        p -> main.post(() -> status.setText(M3Lang.t("Downloading\u2026 {0}%", p))));
                main.post(() -> {
                    if (isFinishing() || isDestroyed()) { apk.delete(); return; }
                    status.setText(M3Lang.t("Opening Android's installer\u2026"));
                    busy = false;
                    stopListening();
                    try {
                        installing = M3Update.install(this, apk, m -> updateSaid(m, release));
                    } catch (java.io.IOException | RuntimeException e) {
                        updateSaid("Android couldn't install the update.", release);
                    }
                });
            } catch (M3Update.Failed e) {
                main.post(() -> updateSaid(e.getMessage(), release));
            } catch (Exception e) {
                main.post(() -> updateSaid("The download stopped. Try again.", release));
            }
        });
    }

    private void updateSaid(String message, M3Update.Release release) {
        busy = false;
        if (!isFinishing() && !isDestroyed()) showUpdate(message, release);
    }

    private void stopListening() {
        if (installing != null) {
            try { getApplicationContext().unregisterReceiver(installing); } catch (IllegalArgumentException ignored) { }
        }
        installing = null;
    }

    // ------------------------------------------------------------------ Live TV apps

    private void showLiveApps() {
        clear(LIVE_APPS, "Live TV\napps", "Each app you pick gets a card on the Live tab. Back saves and returns.");
        Set<String> chosen = new LinkedHashSet<>(M3Data.liveApps(this));
        PackageManager pm = getPackageManager();
        List<String> suggested = new ArrayList<>(), others = new ArrayList<>();
        Set<String> tvInputApps = new LinkedHashSet<>();
        for (ResolveInfo ri : pm.queryIntentServices(new Intent("android.media.tv.TvInputService"), 0))
            tvInputApps.add(ri.serviceInfo.packageName);
        for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)) {
            String p = ri.activityInfo.packageName;
            if (p.equals(getPackageName()) || suggested.contains(p) || others.contains(p)) continue;
            if (M3Data.KNOWN_LIVE.contains(p) || tvInputApps.contains(p) || chosen.contains(p)) suggested.add(p);
            else others.add(p);
        }
        others.sort((a, b) -> M3Data.appLabel(this, a).compareToIgnoreCase(M3Data.appLabel(this, b)));
        Runnable save = () -> {
            List<String> keep = new ArrayList<>();
            for (String p : suggested) if (chosen.contains(p)) keep.add(p);
            for (String p : others) if (chosen.contains(p)) keep.add(p);
            M3Data.setLiveApps(this, keep);
            M3Data.bumpSettings(this);
        };
        if (!suggested.isEmpty()) section("Suggested");
        for (String p : suggested) appRow(p, chosen, save);
        if (!others.isEmpty()) section("Other apps");
        for (String p : others) appRow(p, chosen, save);
        focusRow(0);
    }

    private void appRow(String pkg, Set<String> chosen, Runnable save) {
        M3Switch sw = new M3Switch(this, chosen.contains(pkg));
        rows.row(0, M3Data.appIcon(this, pkg), M3Data.appLabel(this, pkg), null, sw, null, () -> {
            if (!chosen.remove(pkg)) chosen.add(pkg);
            sw.set(chosen.contains(pkg));
            save.run();
        }, null);
    }

    // ------------------------------------------------------------------ Your apps

    private void showHomeApps() {
        clear(HOME_APPS, "Your apps", "Switch on the apps you want in the first row of For you. New ones go to the end of "
                + "the row.\n\nTo change their order, hold OK on an app on For you and choose Move. Every app stays on the "
                + "Apps tab.");
        List<String> chosen = M3Data.homeApps(this);
        List<String> others = new ArrayList<>(new LinkedHashSet<>(M3Data.appPackages(this)));
        others.removeAll(chosen);
        others.sort((a, b) -> M3Data.appLabel(this, a).compareToIgnoreCase(M3Data.appLabel(this, b)));
        Set<String> on = new LinkedHashSet<>(chosen);
        Runnable save = () -> {
            M3Data.setHomeApps(this, new ArrayList<>(on));
            M3Data.bumpSettings(this);
        };
        if (!chosen.isEmpty()) section("On For you, in order");
        for (String p : chosen) appRow(p, on, save);
        if (!others.isEmpty()) section("Other apps");
        for (String p : others) appRow(p, on, save);
        focusRow(0);
    }

    // ------------------------------------------------------------------ Weather

    /** found: towns to pick from after a search, or null. */
    private void showWeather(List<M3Weather.Place> found) {
        boolean on = M3Weather.on(this);
        clear(WEATHER, "Weather", (on ? M3Lang.t("Showing the weather for {0}.", M3Weather.place(this)) + "\n\n" : "")
                + M3Lang.t("Type your town, then pick it from the list. Your town goes to Open-Meteo.com, a free weather service, which Mergd asks about once an hour while Home is on screen. Nothing else is sent."));
        EditText field = field(on ? "Another town" : "Your town", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        Runnable search = () -> {
            String q = field.getText().toString().trim();
            if (q.length() < 2) { status.setText(M3Lang.t("Type your town first.")); return; }
            busy = true;
            status.setText(M3Lang.t("Looking for {0}\u2026", q));
            io.execute(() -> {
                List<M3Weather.Place> got = M3Weather.search(q);
                main.post(() -> {
                    busy = false;
                    if (isFinishing() || isDestroyed()) return;
                    if (got == null) { status.setText(M3Lang.t("Couldn't reach Open-Meteo. Check the TV's internet and try again.")); return; }
                    if (got.isEmpty()) { status.setText(M3Lang.t("No town called {0}. Check the spelling, or try a bigger one nearby.", q)); return; }
                    showWeather(got);
                });
            });
        };
        onDone(field, search);
        row(R.drawable.m3_ic_search, "Search", null, null, search, null);
        int first = -1;
        if (found != null) {
            section("Pick your town");
            first = list.getChildCount();
            for (M3Weather.Place p : found) {
                View pr = row(0, "", "", null, () -> {
                    M3Weather.set(this, p);
                    showMain(mainFocus);
                }, null);
                M3Rows.setNameRaw(pr, p.name);
                M3Rows.setValueRaw(pr, p.where);
            }
        }
        section("Display");
        row(R.drawable.m3_wx_partly, "Automatic (by IP)", null, "Detects your city automatically using your public IP.", () -> {
            getSharedPreferences(M3Data.PREFS, MODE_PRIVATE).edit()
                    .putBoolean("weather_off", false)
                    .remove("weather_place").remove("weather_at")
                    .remove("weather_auto_time").remove("weather_time").apply();
            M3Data.bumpSettings(this);
            showMain(mainFocus);
        }, null);
        choice(R.drawable.m3_ic_tune, "Units", null, new String[]{"Celsius", "Fahrenheit"}, M3Weather.fahrenheit(this) ? 1 : 0,
                i -> M3Data.setOpt(this, "weather_f", i == 1));
        if (on) row(R.drawable.m3_ic_delete, "Turn off", null, "Takes the weather off Home and forgets your town.", () -> {
            M3Weather.clear(this);
            showMain(mainFocus);
        }, null);
        if (first >= 0) focusRow(first);
        else { rows.round(); field.requestFocus(); }
    }

    // ------------------------------------------------------------------ text fields

    /** A pill-shaped text field at the end of the page. */
    private EditText field(String hint, int type) {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setHint(M3Lang.t(hint));
        field.setHintTextColor(M3Style.onSurfaceVar);
        field.setTextColor(M3Style.onSurface);
        field.setTextSize(TypedValue.COMPLEX_UNIT_PX, u(11));
        field.setTypeface(M3Style.flex(500, 100));
        field.setInputType(type);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setPadding(u(16), 0, u(16), 0);
        Runnable paint = () -> {
            android.graphics.drawable.GradientDrawable g = M3Style.round(M3Style.surfaceHighest, 99);
            if (field.isFocused()) g.setStroke(u(2), M3Style.primary);
            field.setBackground(g);
        };
        field.setOnFocusChangeListener((v, f) -> {
            paint.run();
            if (f && help != null && help.getTag() instanceof String) help.setText((String) help.getTag());
        });
        paint.run();
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, u(38));
        fp.topMargin = u(4);
        list.addView(field, fp);
        return field;
    }

    /** The keyboard's Done key: puts the keyboard away and runs the page's action. */
    private void onDone(EditText field, Runnable action) {
        field.setOnEditorActionListener((v, id, e) -> {
            if (id == EditorInfo.IME_ACTION_DONE || (e != null && e.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(field.getWindowToken(), 0);
                action.run();
                return true;
            }
            return false;
        });
    }

    // ------------------------------------------------------------------ Xperience

    private void showXperience() {
        boolean has = M3Data.hasXperience(this);
        clear(XPERIENCE, "Xperience", M3Lang.t("Paste your add-on's link: it ends in /manifest.json. The Google TV app on your phone has a keyboard, so you can paste it from there.")
                + (has ? " " + M3Lang.t("Your current link stays until a new one is checked.") : ""));
        EditText field = field(has ? "A new link, https://\u2026/manifest.json" : "https://\u2026/manifest.json",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        Runnable connect = () -> {
            String url = field.getText().toString().trim();
            if (!url.startsWith("https://") || !url.endsWith("/manifest.json")) {
                status.setText(M3Lang.t("That doesn't look like an add-on link: it starts with https:// and ends in /manifest.json."));
                return;
            }
            busy = true;
            status.setText(M3Lang.t("Checking the link\u2026"));
            io.execute(() -> {
                boolean ok = M3Setup.looksLikeAddon(url);        // never logs the link: it's the person's own
                main.post(() -> {
                    busy = false;
                    if (isFinishing()) return;
                    if (!ok) { status.setText(M3Lang.t("That link didn't answer as an add-on. Check it and try again.")); return; }
                    M3Data.setXperience(this, url);
                    Toast.makeText(this, M3Lang.t("Xperience connected"), Toast.LENGTH_SHORT).show();
                    showMain(mainFocus);
                });
            });
        };
        onDone(field, connect);
        row(R.drawable.m3_ic_next, "Connect", null, null, connect, null);
        if (has) row(R.drawable.m3_ic_delete, "Remove link", null, "Takes Xperience off this TV. For you then "
                + "shows Continue watching, your apps and YouTube only.", () -> {
            M3Data.clearXperience(this);
            Toast.makeText(this, M3Lang.t("Xperience removed"), Toast.LENGTH_SHORT).show();
            showMain(mainFocus);
        }, null);
        rows.round();
        field.requestFocus();
    }
}
