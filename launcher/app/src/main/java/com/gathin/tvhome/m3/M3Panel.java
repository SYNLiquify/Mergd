package com.gathin.tvhome.m3;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.session.PlaybackState;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.CaptioningManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.gathin.tvhome.InputNamesBridge;
import com.gathin.tvhome.R;
import com.gathin.tvhome.ScreenDim;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Quick settings: what the gear on Home and the remote's Settings button open, on the right over whatever is on
 * screen. Volume, what's playing, captions and the sleep timer change right here; picture, sound, network and
 * Bluetooth open the TV's own pages, which an app can't change. Translucent and in a task of its own, so Back returns
 * to the app behind it. Pressing Settings again closes it.
 */
public final class M3Panel extends Activity {
    private static final String CAPTIONS = "accessibility_captioning_enabled";
    private static final int ASK_BLUETOOTH = 41;

    private final Handler main = new Handler(Looper.getMainLooper());
    private AudioManager audio;
    /** Volume steps, off the main thread and in order: Android can take a while over each with a soundbar. */
    private final java.util.concurrent.ExecutorService steps = java.util.concurrent.Executors.newSingleThreadExecutor();
    private NowPlaying now;
    private View scrim;
    private LinearLayout panel, body, media;
    private android.widget.ScrollView bodyScroll;
    private FrameLayout art;
    private TextView clock, date, mediaTitle, mediaBy;
    private M3Style.RoundImage mediaArt;
    private M3Home.WaveProgress mediaBar;
    private RoundButton playPause, skip;
    private Volume volume;
    private Dimmer dimmer;
    private final List<View> gridItems = new ArrayList<>();
    private final List<Boolean> gridWide = new ArrayList<>();
    private final List<Tile> tiles = new ArrayList<>();
    private View firstFooter;
    private int panelOutlineMode;
    private boolean asking, closing;
    private long dated;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            main.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        M3Style.init(this);
        audio = getSystemService(AudioManager.class);

        FrameLayout root = new FrameLayout(this);
        root.setClipChildren(false);
        scrim = new View(this);
        scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0x33000000, 0xB3000000}));
        scrim.setOnClickListener(v -> close());
        scrim.setFocusable(false);
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(u(14), u(12), u(14), u(12));
        panel.setClipChildren(false);
        panel.setClipToPadding(false);
        float bgAlpha = Math.max(0.45f, Math.min(1f, PanelButtons.alpha(this) / 100f));
        GradientDrawable panelBg = M3Style.round(M3Style.withAlpha(M3Style.surfaceContainer, bgAlpha), 26);
        int ol = PanelButtons.outline(this);
        panelOutlineMode = ol;
        if (ol == 1) panelBg.setStroke(u(1.2f), M3Style.withAlpha(M3Style.outline, .5f));
        else if (ol == 2) panelBg.setStroke(u(1.6f), M3Style.withAlpha(M3Style.primary, .85f));
        else if (ol == 3) panelBg.setStroke(u(1.8f), M3Style.withAlpha(M3Style.onSurface, .85f));
        panel.setBackground(panelBg);
        int sh = PanelButtons.shadow(this);
        if (sh > 0) {
            panel.setElevation(u(sh == 1 ? 8 : sh == 2 ? 16 : 26));
            panel.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v, android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), u(26));
                }
            });
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                panel.setOutlineAmbientShadowColor(0xCC000000);
                panel.setOutlineSpotShadowColor(0xEE000000);
            }
        }
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(u(322), -2, Gravity.TOP | Gravity.RIGHT);
        pp.setMargins(0, u(14), u(16), u(14));
        root.addView(panel, pp);

        header();

        bodyScroll = new android.widget.ScrollView(this) {
            @Override protected void onMeasure(int wSpec, int hSpec) {
                int maxH = Math.round(getResources().getDisplayMetrics().heightPixels * 0.58f);
                super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
            }
        };
        bodyScroll.setVerticalScrollBarEnabled(false);
        bodyScroll.setClipChildren(true);
        bodyScroll.setClipToPadding(true);
        bodyScroll.setOutlineProvider(android.view.ViewOutlineProvider.BOUNDS);
        bodyScroll.setClipToOutline(true);
        bodyScroll.setVerticalFadingEdgeEnabled(true);
        bodyScroll.setFadingEdgeLength(u(14));
        bodyScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        body.setPadding(u(5), u(5), u(5), u(8));
        bodyScroll.addView(body, new android.widget.FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams bsp = new LinearLayout.LayoutParams(-1, -2);
        bsp.topMargin = u(4);
        panel.addView(bodyScroll, bsp);

        mediaCard();
        tileGrid();
        footer();
        setContentView(root);

        now = new NowPlaying(this, main, np -> paintMedia());
        refresh();
        View first = firstStop();
        if (first != null) {
            first.requestFocus();
            panel.post(() -> { if (getCurrentFocus() == null) first.requestFocus(); });
        }

        scrim.setAlpha(0);
        scrim.animate().alpha(1).setDuration(220);
        panel.setTranslationX(u(380));
        panel.animate().translationX(0).setDuration(380).setInterpolator(new OvershootInterpolator(.6f));
    }

    @Override
    protected void onResume() {
        super.onResume();
        asking = false;
        now.start();
        paintMedia();
        main.removeCallbacks(tick);
        main.post(tick);
    }

    /** Settings pressed again while the panel is up. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        close();
    }

    /** The same press when no helper took it first. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (!InputNamesBridge.isSettingsKey(this, e.getKeyCode())) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) close();
        return true;
    }

    /** Anything else taking the screen (Home, an app, a screensaver) closes the panel; Android's question doesn't. */
    @Override
    @SuppressWarnings("deprecation")
    protected void onPause() {
        super.onPause();
        main.removeCallbacks(tick);
        now.stop();
        if (asking) return;
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    @SuppressWarnings("deprecation")
    @SuppressLint("GestureBackNavigation")
    public void onBackPressed() {
        if (volume != null && volume.adjusting) { volume.setAdjusting(false); return; }
        if (dimmer != null && dimmer.adjusting) { dimmer.setAdjusting(false); return; }
        close();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (volume != null) main.removeCallbacks(volume.settle);  // only that: Turn off and Screensaver run just after closing
        steps.shutdown();                                         // the presses already made still count
    }

    private void close() {
        if (closing) return;
        closing = true;
        scrim.animate().alpha(0).setDuration(160);
        panel.animate().translationX(u(380)).setDuration(180).setInterpolator(new DecelerateInterpolator())
                .withEndAction(this::finish);
    }

    // ------------------------------------------------------------------ the parts

    private void header() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.BOTTOM);
        clock = text(23, M3Style.flex(900, 120));
        clock.setLetterSpacing(-.02f);
        row.addView(clock, new LinearLayout.LayoutParams(0, -2, 1));
        date = text(10, M3Style.flex(600, 100));
        date.setTextColor(M3Style.onSurfaceVar);
        date.setPadding(0, 0, 0, u(2));
        row.addView(date);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(u(4), 0, u(4), 0);
        panel.addView(row, lp);
    }

    private void mediaCard() {
        media = new LinearLayout(this);
        media.setGravity(Gravity.CENTER_VERTICAL);
        media.setClipChildren(false);
        media.setClipToPadding(false);
        media.setPadding(u(8), 0, u(10), 0);
        media.setBackground(M3Style.round(M3Style.tertiaryContainer, 24));
        art = new FrameLayout(this);                  // the cover, with a button in its corner: opens the app
        art.setClipChildren(false);
        mediaArt = new M3Style.RoundImage(u(16));
        mediaArt.setFill(M3Style.surfaceHighest);
        art.setBackground(mediaArt);
        ImageView go = new ImageView(this);
        go.setImageResource(R.drawable.m3_ic_open);
        go.setPadding(u(4), u(4), u(4), u(4));
        go.setBackground(M3Style.round(M3Style.tertiary, 99));
        go.setImageTintList(ColorStateList.valueOf(M3Style.tertiaryContainer));
        FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(u(18), u(18), Gravity.BOTTOM | Gravity.RIGHT);
        gp.setMargins(0, 0, u(3), u(3));
        art.addView(go, gp);
        ring(art, 16, 1.06f);
        art.setOnClickListener(v -> {
            if (!now.open(this)) Toast.makeText(this, M3Lang.t("Couldn't open {0}", now.appLabel), Toast.LENGTH_SHORT).show();
        });
        media.addView(art, new LinearLayout.LayoutParams(u(48), u(48)));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        mediaTitle = line(12.5f, M3Style.flex(740, 104));
        words.addView(mediaTitle);
        mediaBy = line(9.5f, M3Style.flex(520, 100));
        mediaBy.setTextColor(M3Style.onSurfaceVar);
        mediaBy.setPadding(0, u(3), 0, u(5));
        words.addView(mediaBy);
        mediaBar = new M3Home.WaveProgress(this);
        words.addView(mediaBar, new LinearLayout.LayoutParams(-1, u(7)));
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(0, -2, 1);
        wp.setMargins(u(11), 0, u(12), 0);
        media.addView(words, wp);
        playPause = new RoundButton(this, R.drawable.m3_ic_pause, true);
        playPause.setOnClickListener(v -> {
            if (now.controller == null) return;
            if (now.playing) now.controller.getTransportControls().pause();
            else now.controller.getTransportControls().play();
        });
        media.addView(playPause, new LinearLayout.LayoutParams(u(38), u(38)));
        skip = new RoundButton(this, R.drawable.m3_ic_next, false);
        skip.setContentDescription(M3Lang.t("Next"));
        skip.setOnClickListener(v -> { if (now.controller != null) now.controller.getTransportControls().skipToNext(); });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(u(32), u(38));
        sp.leftMargin = u(8);
        media.addView(skip, sp);
        media.setVisibility(View.GONE);
        add(media, 64, 12);
    }

    private void tileGrid() {
        java.util.Set<String> hidden = PanelButtons.hidden(this);
        boolean themed = PanelButtons.themedApps(this);
        for (String id : PanelButtons.here(this)) {
            if (hidden.contains(id) || PanelButtons.needsHelper(id)) continue;
            if (PanelButtons.VOLUME.equals(id)) {
                boolean w = PanelButtons.isWide(this, id);
                volume = new Volume(this, w);
                gridItems.add(volume);
                gridWide.add(w);
            } else if (PanelButtons.DIMMER_ID.equals(id)) {
                boolean w = PanelButtons.isWide(this, id);
                dimmer = new Dimmer(this, w);
                gridItems.add(dimmer);
                gridWide.add(w);
            } else if (PanelButtons.isApp(id)) {
                String pkg = PanelButtons.appPkg(id);
                Intent launch = M3Data.launchIntent(this, pkg);
                if (launch == null) continue;
                Drawable appIc = M3Data.appIcon(this, pkg);
                Tile t = new Tile(this, R.drawable.m3_ic_apps, appIc, themed, M3Data.appLabel(this, pkg), () -> "App", () -> false);
                t.setOnClickListener(v -> { open(launch); finish(); });
                tiles.add(t);
                gridItems.add(t);
                gridWide.add(false);
            } else {
                button(id);
            }
        }

        int tileH = 42;
        int i = 0, rowIdx = 0;
        while (i < gridItems.size()) {
            LinearLayout row = new LinearLayout(this);
            row.setClipChildren(false);
            boolean firstWide = gridWide.get(i);
            boolean pair = !firstWide && (i + 1 < gridItems.size()) && !gridWide.get(i + 1);
            row.addView(gridItems.get(i), new LinearLayout.LayoutParams(0, -1, 1));
            if (pair) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
                lp.leftMargin = u(6);
                row.addView(gridItems.get(i + 1), lp);
                i += 2;
            } else {
                i += 1;
            }
            add(row, tileH, rowIdx == 0 ? 4 : 6);
            rowIdx++;
        }
    }

    private void button(String id) {
        int icon = PanelButtons.icon(id);
        String name = PanelButtons.name(id);
        Intent page = PanelButtons.page(this, id);
        CaptioningManager cc = getSystemService(CaptioningManager.class);
        switch (id) {
            case PanelButtons.NETWORK: tile(icon, name, this::network, () -> false, () -> open(page)); break;
            case PanelButtons.BLUETOOTH: tile(icon, name, () -> M3Lang.t("Remotes and more"), () -> false, () -> openBluetooth(page)); break;
            case PanelButtons.PICTURE: tile(icon, name, () -> M3Lang.t("Modes and brightness"), () -> false, () -> open(page)); break;
            case PanelButtons.SOUND: tile(icon, name, () -> M3Lang.t("Modes and speakers"), () -> false, () -> open(page)); break;
            case PanelButtons.CAPTIONS: tile(icon, name, () -> M3Lang.t(cc != null && cc.isEnabled() ? "On" : "Off"), () -> cc != null && cc.isEnabled(), this::captions); break;
            case PanelButtons.TIMER: tile(icon, name, () -> M3Lang.t(SleepTimer.status()), SleepTimer::on, () -> SleepTimer.step(this)); break;
            case PanelButtons.SCREENSAVER: tile(icon, name, () -> M3Lang.t("Start now"), () -> false, () -> leaveThen("screensaver")); break;
            case PanelButtons.MANAGE_APPS: tile(icon, name, () -> M3Lang.t("Manage apps"), () -> false, () -> open(new Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS))); break;
            case PanelButtons.STORAGE: tile(icon, name, () -> M3Lang.t("Free space"), () -> false, () -> open(new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))); break;
            case PanelButtons.INPUTS: tile(icon, name, () -> M3Lang.t("HDMI & sources"), () -> false, () -> open(new Intent(this, M3Home.class).setAction(M3Home.ACTION_INPUTS))); break;
            case PanelButtons.ACCESSIBILITY: tile(icon, name, () -> M3Lang.t("Services"), () -> false, () -> open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))); break;
            default: tile(icon, name, () -> M3Lang.t("Standby"), () -> false, () -> leaveThen("sleep"));
        }
    }

    /** Where the panel's focus starts: its first grid item, or the footer when every item is hidden. */
    private View firstStop() { return !gridItems.isEmpty() ? gridItems.get(0) : firstFooter; }

    private void tile(int icon, String name, java.util.function.Supplier<String> status,
                      java.util.function.BooleanSupplier on, Runnable action) {
        Tile t = new Tile(this, icon, name, status, on);
        t.setOnClickListener(v -> { action.run(); t.refresh(true); });
        tiles.add(t);
        gridItems.add(t);
        gridWide.add(false);
    }

    private void footer() {
        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.setPadding(u(3), u(2), u(3), u(2));
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, -1, 1), b = new LinearLayout.LayoutParams(0, -1, 1);
        b.leftMargin = u(8);
        Pill tvBtn = new Pill(this, R.drawable.m3_ic_settings, M3Lang.t("TV settings"), false,
                () -> open(InputNamesBridge.systemSettings(this)));
        firstFooter = tvBtn;
        row.addView(tvBtn, a);
        boolean update = M3Update.available(this) != null;
        row.addView(new Pill(this, R.drawable.m3_ic_tune, M3Lang.t(update ? "Update available" : "Launcher"), update,
                () -> open(new Intent(this, M3Settings.class))), b);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, u(42));
        flp.topMargin = u(6);
        panel.addView(row, flp);
    }

    private void add(View v, int height, int above) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, u(height));
        lp.topMargin = u(above);
        body.addView(v, lp);
    }

    // ------------------------------------------------------------------ what they show and do

    private void refresh() {
        Date d = new Date();
        clock.setText(DateFormat.getTimeFormat(this).format(d));
        long minute = d.getTime() / 60_000;
        if (minute != dated) {                        // working out the date's pattern is slow, and this runs every second
            dated = minute;
            date.setText(DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEdMMM"), d));
        }
        for (Tile t : tiles) t.refresh(false);
        if (volume != null) volume.refresh();
        if (dimmer != null) dimmer.refresh();
        paintProgress();
    }

    private void paintMedia() {
        boolean there = now.active();
        if (!there && media.hasFocus()) firstStop().requestFocus();
        media.setVisibility(there ? View.VISIBLE : View.GONE);
        if (!there) return;
        mediaTitle.setText(now.title);
        mediaBy.setText(now.artist == null ? now.appLabel : now.artist + " · " + now.appLabel);
        mediaArt.setBitmap(now.art);
        art.setContentDescription(M3Lang.t("Open {0}", now.appLabel));
        playPause.icon(now.playing ? R.drawable.m3_ic_pause : R.drawable.m3_ic_play);
        playPause.setContentDescription(M3Lang.t(now.playing ? "Pause" : "Play"));
        PlaybackState s = now.controller == null ? null : now.controller.getPlaybackState();
        boolean next = s != null && (s.getActions() & PlaybackState.ACTION_SKIP_TO_NEXT) != 0;
        if (!next && skip.isFocused()) playPause.requestFocus();
        skip.setVisibility(next ? View.VISIBLE : View.GONE);
        paintProgress();
    }

    private void paintProgress() {
        float at = now.active() ? now.progress() : -1;
        mediaBar.setVisibility(at < 0 ? View.GONE : View.VISIBLE);
        mediaBar.progress = Math.max(0, at);
        mediaBar.invalidate();
    }

    private String network() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        if (cm == null) return M3Lang.t("Not connected");
        NetworkCapabilities c = cm.getNetworkCapabilities(cm.getActiveNetwork());
        if (c == null) return M3Lang.t("Not connected");
        String how = c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? M3Lang.t("Ethernet")
                : c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? M3Lang.t("Wi-Fi") : M3Lang.t("Connected");
        return c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ? how : how + ", " + M3Lang.t("no internet");
    }

    /** Android's own captions switch, which apps read. Changing it needs a permission the installer grants over adb. */
    private void captions() {
        CaptioningManager cc = getSystemService(CaptioningManager.class);
        if (cc == null) { open(new Intent(Settings.ACTION_CAPTIONING_SETTINGS)); return; }
        boolean on = cc.isEnabled();
        try {
            Settings.Secure.putInt(getContentResolver(), CAPTIONS, on ? 0 : 1);
        } catch (SecurityException e) {
            open(new Intent(Settings.ACTION_CAPTIONING_SETTINGS));
        }
    }

    /** Closes first, so the screensaver or standby doesn't start over the panel. */
    private void leaveThen(String word) {
        Context app = getApplicationContext();
        finish();
        main.postDelayed(() -> InputNamesBridge.action(app, word), 250);
    }

    private void open(Intent i) {
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException e) {
            try {                                     // a page this TV names but won't open: its Settings instead
                startActivity(InputNamesBridge.systemSettings(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (ActivityNotFoundException | SecurityException none) {
                Toast.makeText(this, M3Lang.t("Couldn't open that"), Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void openBluetooth(Intent page) {
        String need = page.getStringExtra(M3Home.NEEDS);
        if (need == null || checkSelfPermission(need) == PackageManager.PERMISSION_GRANTED) {
            open(new Intent(page).replaceExtras((Bundle) null));
        } else {
            asking = true;
            requestPermissions(new String[]{need}, ASK_BLUETOOTH);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] asked, int[] results) {
        super.onRequestPermissionsResult(code, asked, results);
        if (code != ASK_BLUETOOTH || results.length == 0) return;
        Intent page = M3Home.bluetoothPage(this);
        open(results[0] == PackageManager.PERMISSION_GRANTED && page != null ? page.replaceExtras((Bundle) null)
                : InputNamesBridge.systemSettings(this));
    }

    // ------------------------------------------------------------------ pieces

    private static int u(float v) { return M3Style.u(v); }

    private TextView text(float size, Typeface tf) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, u(size));
        t.setTypeface(tf);
        t.setTextColor(M3Style.onSurface);
        t.setIncludeFontPadding(false);
        return t;
    }

    private TextView line(float size, Typeface tf) {
        TextView t = text(size, tf);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    /** Crisp inset focus & resting outline drawn inside the view's exact rounded bounds so it never clips. */
    private static final class PanelRing extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        float radius;
        boolean on;
        int restColor;
        float restWidth;

        PanelRing(float radius) {
            this.radius = radius;
            paint.setStyle(Paint.Style.STROKE);
        }

        void setRest(int color, float width) {
            restColor = color;
            restWidth = width;
            invalidateSelf();
        }

        void set(boolean on, int color, float width) {
            this.on = on;
            paint.setColor(color);
            paint.setStrokeWidth(width);
            invalidateSelf();
        }

        @Override public void draw(Canvas c) {
            if (on) {
                float sw = paint.getStrokeWidth();
                r.set(getBounds());
                r.inset(sw / 2f, sw / 2f);
                float rad = Math.max(0, Math.min(radius, Math.min(r.width(), r.height()) / 2f));
                c.drawRoundRect(r, rad, rad, paint);
            } else if (restWidth > 0 && restColor != 0) {
                int savedColor = paint.getColor();
                float savedW = paint.getStrokeWidth();
                paint.setColor(restColor);
                paint.setStrokeWidth(restWidth);
                r.set(getBounds());
                r.inset(restWidth / 2f, restWidth / 2f);
                float rad = Math.max(0, Math.min(radius, Math.min(r.width(), r.height()) / 2f));
                c.drawRoundRect(r, rad, rad, paint);
                paint.setColor(savedColor);
                paint.setStrokeWidth(savedW);
            }
        }

        @Override public void setAlpha(int a) { paint.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { paint.setColorFilter(f); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private int restingOutlineColor() {
        if (panelOutlineMode == 1) return M3Style.withAlpha(M3Style.outline, .32f);
        if (panelOutlineMode == 2) return M3Style.withAlpha(M3Style.primary, .42f);
        if (panelOutlineMode == 3) return M3Style.withAlpha(M3Style.onSurface, .42f);
        return 0;
    }

    private float restingOutlineWidth() {
        return panelOutlineMode == 0 ? 0f : u(panelOutlineMode == 1 ? 0.9f : 1.1f);
    }

    /** Crisp inset focus ring + subtle spring. */
    private PanelRing ring(View v, float radius, float grow) {
        PanelRing ring = new PanelRing(u(radius));
        ring.setRest(restingOutlineColor(), restingOutlineWidth());
        v.setForeground(ring);
        v.setFocusable(true);
        v.setDefaultFocusHighlightEnabled(false);
        v.setOnFocusChangeListener((x, has) -> {
            ring.set(has, M3Style.onSurface, u(2f));
            M3Style.springScale(v, has ? grow : 1f);
        });
        return ring;
    }

    /** A setting: a pill while off; when on it fills with the page's colour, squares up, and its icon sits on a cookie. */
    private final class Tile extends LinearLayout {
        private final java.util.function.Supplier<String> status;
        private final java.util.function.BooleanSupplier state;
        private final GradientDrawable back = M3Style.round(M3Style.surfaceHighest, 21);
        private final Blob blob = new Blob();
        private final PanelRing ring;
        private final ImageView icon;
        private final TextView name, note;
        private boolean on;
        private float at;
        private ValueAnimator anim;

        private final boolean customIcon, themedCustom;

        Tile(Context c, int res, String label, java.util.function.Supplier<String> status,
             java.util.function.BooleanSupplier state) {
            this(c, res, null, false, label, status, state);
        }

        Tile(Context c, int res, Drawable appDrawable, boolean themed, String label, java.util.function.Supplier<String> status,
             java.util.function.BooleanSupplier state) {
            super(c);
            this.status = status;
            this.state = state;
            this.customIcon = appDrawable != null;
            this.themedCustom = customIcon && themed;
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(u(7), 0, u(8), 0);
            setBackground(back);
            icon = new ImageView(c);
            if (customIcon) {
                Drawable d = appDrawable.mutate();
                icon.setImageDrawable(d);
                icon.setPadding(0, 0, 0, 0);
                icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
                icon.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override public void getOutline(View v, android.graphics.Outline o) {
                        o.setOval(0, 0, v.getWidth(), v.getHeight());
                    }
                });
                icon.setClipToOutline(true);
            } else {
                icon.setImageResource(res);
                icon.setPadding(u(7), u(7), u(7), u(7));
            }
            icon.setBackground(blob);
            addView(icon, new LayoutParams(u(28), u(28)));
            LinearLayout words = new LinearLayout(c);
            words.setOrientation(VERTICAL);
            name = line(10.8f, M3Style.flex(700, 102));
            name.setText(label);
            words.addView(name);
            note = line(8.5f, M3Style.flex(520, 100));
            note.setPadding(0, u(1.5f), 0, 0);
            words.addView(note);
            LayoutParams wp = new LayoutParams(0, -2, 1);
            wp.leftMargin = u(7);
            addView(words, wp);
            ring = ring(this, 21, 1.03f);
            on = state.getAsBoolean();
            at = on ? 1 : 0;
            paint();
        }

        @Override protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (anim != null) anim.cancel();
        }

        void refresh(boolean animate) {
            String s = status.get();
            if (!TextUtils.equals(note.getText(), s)) note.setText(s);
            boolean v = state.getAsBoolean();
            if (v == on) return;
            on = v;
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(at, on ? 1 : 0);
            anim.setDuration(animate ? 420 : 0);
            anim.setInterpolator(new OvershootInterpolator(1.6f));
            anim.addUpdateListener(a -> { at = (float) a.getAnimatedValue(); paint(); });
            anim.start();
        }

        private void paint() {
            float t = Math.max(0, Math.min(1, at)), radius = u(21 - 7 * at);
            back.setCornerRadius(radius);
            back.setColor(mix(M3Style.surfaceHighest, M3Style.primary, t));
            ring.radius = radius;
            ring.invalidateSelf();
            blob.set(mix(M3Style.secondaryContainer, M3Style.onPrimary, t), .08f * at, 90 * at);
            if (!customIcon || themedCustom) {
                int tint = mix(M3Style.primary, M3Style.onPrimary, t);
                if (themedCustom) {
                    icon.setColorFilter(M3Style.themedAppFilter(tint));
                } else {
                    icon.setImageTintList(ColorStateList.valueOf(mix(M3Style.onSecondaryContainer, M3Style.primary, t)));
                }
            }
            name.setTextColor(mix(M3Style.onSurface, M3Style.onPrimary, t));
            note.setTextColor(mix(M3Style.onSurfaceVar, M3Style.onPrimary, t));
        }
    }

    private static int mix(int a, int b, float t) { return androidx.core.graphics.ColorUtils.blendARGB(a, b, t); }

    /** A circle that grows the cookie's nine bumps. */
    private static final class Blob extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float bumps, turn;

        void set(int color, float bumps, float turn) {
            p.setColor(color);
            this.bumps = bumps;
            this.turn = turn;
            invalidateSelf();
        }

        @Override public void draw(Canvas c) {
            float x = getBounds().exactCenterX(), y = getBounds().exactCenterY(), r = getBounds().width() / 2f;
            path.rewind();
            for (int i = 0; i < 180; i++) {
                double a = i / 180.0 * Math.PI * 2;
                double d = r * (1 - Math.abs(bumps) + bumps * Math.cos(9 * (a + Math.toRadians(turn))));
                if (i == 0) path.moveTo((float) (x + d), y); else path.lineTo((float) (x + d * Math.cos(a)), (float) (y + d * Math.sin(a)));
            }
            path.close();
            c.drawPath(path, p);
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { p.setColorFilter(f); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private final class RoundButton extends ImageView {
        RoundButton(Context c, int res, boolean filled) {
            super(c);
            setImageResource(res);
            setScaleType(ScaleType.CENTER_INSIDE);
            setPadding(u(filled ? 10 : 8), u(8), u(filled ? 10 : 8), u(8));
            setBackground(M3Style.round(filled ? M3Style.tertiary : M3Style.withAlpha(M3Style.tertiary, .18f), filled ? 13 : 16));
            setImageTintList(ColorStateList.valueOf(filled ? M3Style.tertiaryContainer : M3Style.tertiary));
            ring(this, filled ? 13 : 16, 1.08f);
        }

        void icon(int res) { setImageResource(res); }
    }

    private final class Pill extends LinearLayout {
        private final GradientDrawable bg = M3Style.round(M3Style.surfaceHighest, 19);
        private final GradientDrawable badgeBg = M3Style.round(M3Style.secondaryContainer, 99);
        private final ImageView icon;
        private final TextView labelView;
        private final PanelRing ring = new PanelRing(u(19));
        private final boolean strong;

        Pill(Context c, int res, String label, boolean strong, Runnable action) {
            super(c);
            this.strong = strong;
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(u(7), 0, u(10), 0);
            setBackground(bg);
            ring.setRest(restingOutlineColor(), restingOutlineWidth());
            setForeground(ring);
            setFocusable(true);
            setDefaultFocusHighlightEnabled(false);

            icon = new ImageView(c);
            icon.setImageResource(res);
            icon.setPadding(u(5), u(5), u(5), u(5));
            icon.setBackground(badgeBg);
            addView(icon, new LayoutParams(u(24), u(24)));

            labelView = line(10.8f, M3Style.flex(720, 102));
            labelView.setText(label);
            LayoutParams tlp = new LayoutParams(0, -2, 1);
            tlp.leftMargin = u(7);
            addView(labelView, tlp);

            setOnFocusChangeListener((v, has) -> {
                paint(has);
                ring.set(has, M3Style.onSurface, u(2f));
                M3Style.springScale(v, has ? 1.03f : 1f);
            });
            setOnClickListener(v -> action.run());
            paint(false);
        }

        private void paint(boolean focused) {
            if (focused) {
                int fill = strong ? M3Style.tertiary : M3Style.primary;
                int fg = strong ? M3Style.tertiaryContainer : M3Style.onPrimary;
                bg.setColor(fill);
                badgeBg.setColor(M3Style.withAlpha(fg, 0.18f));
                icon.setImageTintList(ColorStateList.valueOf(fg));
                labelView.setTextColor(fg);
            } else {
                bg.setColor(strong ? M3Style.tertiaryContainer : M3Style.surfaceHighest);
                badgeBg.setColor(strong ? M3Style.tertiary : M3Style.secondaryContainer);
                icon.setImageTintList(ColorStateList.valueOf(strong ? M3Style.tertiaryContainer : M3Style.onSecondaryContainer));
                labelView.setTextColor(strong ? M3Style.tertiary : M3Style.onSurface);
            }
        }
    }

    /**
     * Compact regular-tile-sized slider for Volume.
     * Matches Tile height/radius/outline; press OK to enter Adjust Mode (Left/Right slides, Back/OK exits),
     * hold OK to toggle mute.
     */
    private final class Volume extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Path clip = new Path();
        private final Drawable loud = getDrawable(R.drawable.m3_ic_volume).mutate(),
                mute = getDrawable(R.drawable.m3_ic_volume_off).mutate();
        private final PanelRing ring = new PanelRing(u(21));
        private final boolean wide;
        private float shown = -1;
        private int level;
        private boolean muted, outside, external, follows;
        private int want = -1, from, reported = -1;
        private long pressedAt, changedAt;
        boolean adjusting;

        Volume(Context c, boolean wide) {
            super(c);
            this.wide = wide;
            setContentDescription(M3Lang.t("Volume"));
            setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_NONE);
            setFocusable(true);
            setDefaultFocusHighlightEnabled(false);
            ring.setRest(restingOutlineColor(), restingOutlineWidth());
            setForeground(ring);
            setOnFocusChangeListener((v, has) -> {
                if (!has && adjusting) adjusting = false;
                updateRing(has);
                M3Style.springScale(v, has ? (wide ? 1.02f : 1.03f) : 1f);
                invalidate();
            });
            setOnClickListener(v -> {
                if (audio == null) return;
                if (wide) {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0);
                    refresh();
                } else {
                    setAdjusting(!adjusting);
                }
            });
            setOnLongClickListener(v -> {
                if (audio == null) return true;
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0);
                refresh();
                return true;
            });
        }

        void setAdjusting(boolean on) {
            adjusting = on;
            updateRing(isFocused());
            invalidate();
        }

        private void updateRing(boolean focused) {
            if (adjusting) ring.set(true, M3Style.primary, u(2.2f));
            else ring.set(focused, M3Style.onSurface, u(2f));
        }

        void refresh() {
            if (audio == null) return;
            int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            int now = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            boolean m = audio.isStreamMute(AudioManager.STREAM_MUSIC);
            if (now != reported) {
                if (reported >= 0) { follows = true; outside = false; }
                reported = now;
                changedAt = SystemClock.uptimeMillis();
            }
            int v = Math.round(100f * (want >= 0 ? want : now) / max);
            if (shown < 0) shown = v;
            if (v != level || m != muted) invalidate();
            level = v;
            muted = m;
        }

        private final Runnable settle = new Runnable() {
            @Override public void run() {
                refresh();
                if (want < 0) return;
                if (SystemClock.uptimeMillis() - Math.max(changedAt, pressedAt) < (!external ? 200 : follows ? 900 : 1500)) {
                    main.postDelayed(this, 100);
                    return;
                }
                outside = external && !follows && !muted && want != from && reported == from;
                want = -1;
                refresh();
                invalidate();
            }
        };

        private boolean external() {
            if (audio == null) return false;
            for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                int t = d.getType();
                if (t == AudioDeviceInfo.TYPE_HDMI_ARC || t == 29) return true;
            }
            return false;
        }

        @Override public boolean onKeyDown(int code, KeyEvent e) {
            if (!wide && !adjusting) return super.onKeyDown(code, e);
            if (!wide && (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN)) {
                setAdjusting(false);
                return super.onKeyDown(code, e);
            }
            if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return super.onKeyDown(code, e);
            if (audio == null) return true;
            int d = code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
            long at = SystemClock.uptimeMillis();
            if (e.getRepeatCount() == 0) external = external();
            else if (external && at - pressedAt < 100) return true;
            pressedAt = at;
            if (want < 0) want = from = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            want = Math.max(0, Math.min(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), want + d));
            steps.execute(() -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, d, 0));
            main.removeCallbacks(settle);
            main.postDelayed(settle, 100);
            refresh();
            return true;
        }

        @Override protected void onDraw(Canvas c) {
            if (Math.abs(level - shown) > .1f) {
                shown += (level - shown) * .35f;
                postInvalidateOnAnimation();
            } else shown = level;
            float frac = outside ? 0.5f : Math.max(0f, Math.min(1f, shown / 100f));
            String val = muted ? M3Lang.t("Muted") : outside ? M3Lang.t("TV Audio") : level + "%";
            boolean live = adjusting || (wide && isFocused());
            drawSliderTile(c, getWidth(), getHeight(), r, clip, p, muted ? mute : loud, M3Lang.t("Volume"),
                    live ? "\u2039 " + val + " \u203a" : val,
                    frac, !muted, live);
        }
    }

    /**
     * Compact regular-tile-sized slider for Screen Dimmer.
     * Press OK to enter Adjust Mode (Left/Right slides, Back/OK exits), hold OK to toggle Off/On.
     */
    private final class Dimmer extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Path clip = new Path();
        private final Drawable icon = getDrawable(R.drawable.m3_ic_brightness).mutate();
        private final PanelRing ring = new PanelRing(u(21));
        private final boolean wide;
        private float shown = -1;
        private int level;
        private boolean available;
        boolean adjusting;

        Dimmer(Context c, boolean wide) {
            super(c);
            this.wide = wide;
            setContentDescription(M3Lang.t("Dim screen"));
            setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_NONE);
            setFocusable(true);
            setDefaultFocusHighlightEnabled(false);
            ring.setRest(restingOutlineColor(), restingOutlineWidth());
            setForeground(ring);
            setOnFocusChangeListener((v, has) -> {
                if (!has && adjusting) adjusting = false;
                updateRing(has);
                M3Style.springScale(v, has ? (wide ? 1.02f : 1.03f) : 1f);
                invalidate();
            });
            setOnClickListener(v -> {
                if (!ScreenDim.available()) {
                    Toast.makeText(getContext(), M3Lang.t("Enable M3 Home button accessibility service"), Toast.LENGTH_SHORT).show();
                    return;
                }
                if (wide) {
                    ScreenDim.toggle(getContext());
                    refresh();
                } else {
                    setAdjusting(!adjusting);
                }
            });
            setOnLongClickListener(v -> {
                if (!ScreenDim.available()) return true;
                ScreenDim.toggle(getContext());
                refresh();
                return true;
            });
        }

        void setAdjusting(boolean on) {
            adjusting = on;
            updateRing(isFocused());
            invalidate();
        }

        private void updateRing(boolean focused) {
            if (adjusting) ring.set(true, M3Style.primary, u(2.2f));
            else ring.set(focused, M3Style.onSurface, u(2f));
        }

        void refresh() {
            boolean avail = ScreenDim.available();
            int v = ScreenDim.level(getContext());
            if (shown < 0) shown = v;
            if (v != level || avail != available) invalidate();
            level = v;
            available = avail;
        }

        @Override public boolean onKeyDown(int code, KeyEvent e) {
            if (!wide && !adjusting) return super.onKeyDown(code, e);
            if (!wide && (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN)) {
                setAdjusting(false);
                return super.onKeyDown(code, e);
            }
            if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return super.onKeyDown(code, e);
            if (!ScreenDim.available()) return true;
            int d = code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
            int repeats = e.getRepeatCount();
            int step = repeats < 6 ? 2 : repeats < 14 ? 4 : 5;
            ScreenDim.set(getContext(), ScreenDim.level(getContext()) + d * step);
            refresh();
            return true;
        }

        @Override protected void onDraw(Canvas c) {
            if (Math.abs(level - shown) > .1f) {
                shown += (level - shown) * .35f;
                postInvalidateOnAnimation();
            } else shown = level;
            float frac = Math.max(0f, Math.min(1f, shown / (float) ScreenDim.MAX));
            boolean active = available && level > 0;
            String val = !available ? M3Lang.t("Helper off") : level == 0 ? M3Lang.t("Off") : level + "%";
            boolean live = adjusting || (wide && isFocused());
            drawSliderTile(c, getWidth(), getHeight(), r, clip, p, icon, M3Lang.t("Dimmer"),
                    live ? "\u2039 " + val + " \u203a" : val,
                    frac, active, live);
        }
    }

    /** Shared renderer for regular-sized M3E slider tiles so Volume and Dimmer match Tile geometry cleanly. */
    private void drawSliderTile(Canvas c, float w, float h, RectF r, Path clip, Paint p, Drawable ic,
                                String title, String sub, float frac, boolean active, boolean adjusting) {
        if (w <= 0 || h <= 0) return;
        float rad = h / 2f;
        r.set(0, 0, w, h);
        clip.rewind();
        clip.addRoundRect(r, rad, rad, Path.Direction.CW);

        int save = c.save();
        c.clipPath(clip);
        // Base pill
        p.setStyle(Paint.Style.FILL);
        p.setColor(M3Style.surfaceHighest);
        c.drawRect(0, 0, w, h, p);

        // Filled progress portion
        float fillW = Math.max(0f, Math.min(w, w * frac));
        if (fillW > u(2)) {
            int fillColor = active
                    ? M3Style.withAlpha(M3Style.primary, adjusting ? 0.50f : 0.30f)
                    : M3Style.withAlpha(M3Style.outline, adjusting ? 0.35f : 0.18f);
            p.setColor(fillColor);
            c.drawRect(0, 0, fillW, h, p);
            // Crisp vertical slider bar at fill edge
            if (fillW < w - u(4)) {
                p.setColor(active ? M3Style.primary : M3Style.outline);
                float barW = u(adjusting ? 2.6f : 1.8f);
                c.drawRoundRect(fillW - barW, u(9), fillW, h - u(9), barW, barW, p);
            }
        }
        c.restoreToCount(save);

        // Circular icon badge on left (matches Tile 28u badge at 7u padding)
        float cx = u(7) + u(14), cy = h / 2f;
        p.setColor(adjusting ? M3Style.primary : M3Style.secondaryContainer);
        c.drawCircle(cx, cy, u(14), p);
        ic.setTint(adjusting ? M3Style.onPrimary : M3Style.onSecondaryContainer);
        int isz = u(14);
        ic.setBounds(Math.round(cx - isz / 2f), Math.round(cy - isz / 2f),
                Math.round(cx + isz / 2f), Math.round(cy + isz / 2f));
        ic.draw(c);

        // Title + value text (matches Tile 10.8u / 8.5u alignment)
        float tx = u(7) + u(28) + u(7);
        p.setTypeface(M3Style.flex(700, 102));
        p.setTextSize(u(10.8f));
        p.setColor(M3Style.onSurface);
        c.drawText(title, tx, cy - u(1.2f), p);

        p.setTypeface(M3Style.flex(adjusting ? 720 : 520, 100));
        p.setTextSize(u(8.5f));
        p.setColor(adjusting ? M3Style.primary : M3Style.onSurfaceVar);
        c.drawText(sub, tx, cy + u(9.2f), p);
    }

}
