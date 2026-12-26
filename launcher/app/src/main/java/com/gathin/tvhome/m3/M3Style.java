package com.gathin.tvhome.m3;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewOutlineProvider;

import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

/**
 * Material 3 Expressive tokens for the TV home: a tonal palette seeded from one hue (re-seeded from the
 * hero artwork), the expressive shape library (cookie, clover, burst, pill), heavy display type and
 * spring motion. Everything is sized in "units" of a 960-wide canvas so it scales to any TV.
 */
public final class M3Style {
    private M3Style() {}

    public static float unit = 2f;              // px per canvas unit, set from the screen width
    public static int u(float v) { return Math.round(v * unit); }

    // Tonal palette (dark scheme). Replaced by seed(...) or applySavedTheme(c).
    public static int surface, surfaceContainer, surfaceHigh, surfaceHighest, onSurface, onSurfaceVar, outline;
    public static int primary, onPrimary, primaryContainer, onPrimaryContainer;
    public static int secondaryContainer, onSecondaryContainer, tertiary, tertiaryContainer;
    public static float seedHue = 268f;
    /** Launcher setting: the page behind everything is pure black instead of a dark tint of the artwork's hue. */
    public static boolean pureBlack;

    public static final String KEY_THEME = "theme_id", KEY_CUST_P = "cust_primary_h",
            KEY_CUST_S = "cust_secondary_h", KEY_CUST_T = "cust_tertiary_h",
            KEY_CUST_CHROMA = "cust_chroma", KEY_CUST_TINT = "cust_tint",
            KEY_CUST_HARMONY = "cust_harmony", KEY_SAVED_THEMES = "saved_themes",
            KEY_SAVED_NAME = "saved_theme_name";

    public static final class SavedTheme {
        public String name;
        public int p, s, t, harm, chroma, tint;
        public boolean pureBlack;
    }

    public static java.util.List<SavedTheme> savedThemes(Context c) {
        java.util.List<SavedTheme> out = new java.util.ArrayList<>();
        String raw = M3Data.optString(c, KEY_SAVED_THEMES);
        if (raw == null || raw.isEmpty()) return out;
        try {
            org.json.JSONArray arr = new org.json.JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String n = o.optString("name", "").trim();
                if (n.isEmpty()) continue;
                SavedTheme st = new SavedTheme();
                st.name = n;
                st.p = o.optInt("p", 268);
                st.s = o.optInt("s", -1);
                st.t = o.optInt("t", -1);
                st.harm = o.optInt("harm", 1);
                st.chroma = o.optInt("chroma", 2);
                st.tint = o.optInt("tint", 1);
                st.pureBlack = o.optBoolean("pb", false);
                out.add(st);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static void writeSavedThemes(Context c, java.util.List<SavedTheme> list) {
        org.json.JSONArray arr = new org.json.JSONArray();
        try {
            for (SavedTheme st : list) {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("name", st.name).put("p", st.p).put("s", st.s).put("t", st.t)
                        .put("harm", st.harm).put("chroma", st.chroma).put("tint", st.tint)
                        .put("pb", st.pureBlack);
                arr.put(o);
            }
        } catch (Exception ignored) { }
        M3Data.setOpt(c, KEY_SAVED_THEMES, arr.toString());
    }

    public static void saveCurrentTheme(Context c, String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) return;
        java.util.List<SavedTheme> list = savedThemes(c);
        list.removeIf(x -> x.name.equalsIgnoreCase(clean));
        SavedTheme st = new SavedTheme();
        st.name = clean;
        st.p = M3Data.optInt(c, KEY_CUST_P, 268);
        st.s = M3Data.optInt(c, KEY_CUST_S, -1);
        st.t = M3Data.optInt(c, KEY_CUST_T, -1);
        st.harm = M3Data.optInt(c, KEY_CUST_HARMONY, 1);
        st.chroma = M3Data.optInt(c, KEY_CUST_CHROMA, 2);
        st.tint = M3Data.optInt(c, KEY_CUST_TINT, 1);
        st.pureBlack = M3Data.opt(c, "pure_black", false);
        list.add(st);
        writeSavedThemes(c, list);
        M3Data.setOpt(c, KEY_THEME, THEME_CUSTOM);
        M3Data.setOpt(c, KEY_SAVED_NAME, clean);
        applySavedTheme(c);
    }

    public static void deleteSavedTheme(Context c, String name) {
        java.util.List<SavedTheme> list = savedThemes(c);
        list.removeIf(x -> x.name.equalsIgnoreCase(name));
        writeSavedThemes(c, list);
        if (name != null && name.equalsIgnoreCase(M3Data.optString(c, KEY_SAVED_NAME))) {
            M3Data.setOpt(c, KEY_SAVED_NAME, "");
        }
    }

    public static void applyNamedTheme(Context c, SavedTheme st) {
        M3Data.setOpt(c, KEY_THEME, THEME_CUSTOM);
        M3Data.setOpt(c, KEY_SAVED_NAME, st.name);
        M3Data.setOpt(c, KEY_CUST_P, st.p);
        M3Data.setOpt(c, KEY_CUST_S, st.s);
        M3Data.setOpt(c, KEY_CUST_T, st.t);
        M3Data.setOpt(c, KEY_CUST_HARMONY, st.harm);
        M3Data.setOpt(c, KEY_CUST_CHROMA, st.chroma);
        M3Data.setOpt(c, KEY_CUST_TINT, st.tint);
        M3Data.setOpt(c, "pure_black", st.pureBlack);
        applySavedTheme(c);
    }
    public static final int THEME_DYNAMIC = 0, THEME_CUSTOM = 9;

    /** Curated multi-color Material 3 Expressive themes: {name, primaryH, secondaryH, tertiaryH, chroma%, surfTint%}. */
    public static final String[][] THEMES = {
            {"Dynamic (From artwork)", "-1", "-1", "-1", "112", "100"},
            {"Expressive Violet", "268", "230", "16", "116", "105"},
            {"Oceanic Breeze", "178", "216", "38", "116", "105"},
            {"Crimson Ember", "352", "320", "44", "115", "100"},
            {"Emerald Forest", "148", "184", "276", "112", "100"},
            {"Sunset Terracotta", "22", "348", "228", "115", "100"},
            {"Cyber Pulse", "192", "234", "316", "126", "110"},
            {"Rose Quartz", "336", "294", "36", "114", "100"},
            {"Nordic Frost", "208", "242", "156", "108", "100"},
            {"Custom Material theme", "-2", "-2", "-2", "115", "100"}
    };

    /** 24-step hue wheel for the Custom Material Theme builder. */
    public static final String[] HUE_NAMES = {
            "Red (0\u00b0)", "Vermilion (15\u00b0)", "Orange (30\u00b0)", "Amber (45\u00b0)",
            "Gold (60\u00b0)", "Lime (75\u00b0)", "Chartreuse (90\u00b0)", "Leaf (105\u00b0)",
            "Green (120\u00b0)", "Mint (135\u00b0)", "Emerald (150\u00b0)", "Jade (165\u00b0)",
            "Teal (180\u00b0)", "Cyan (195\u00b0)", "Sky (210\u00b0)", "Cobalt (225\u00b0)",
            "Indigo (240\u00b0)", "Royal (255\u00b0)", "Violet (270\u00b0)", "Purple (285\u00b0)",
            "Orchid (300\u00b0)", "Magenta (315\u00b0)", "Rose (330\u00b0)", "Crimson (345\u00b0)"
    };

    static { seed(268f, 230f, 16f, 1.16f, 1.05f); }

    public static void init(Context c) {
        unit = c.getResources().getDisplayMetrics().widthPixels / 960f;
        assets = c.getApplicationContext().getAssets();
        M3Lang.apply(c);
        setFont(M3Data.optInt(c, M3Font.KEY, 1));
        pureBlack = M3Data.opt(c, "pure_black", false);
        applySavedTheme(c);
    }

    /** Applies the saved Material 3 theme; returns true when a fixed/custom theme is active (not artwork dynamic). */
    public static boolean applySavedTheme(Context c) {
        pureBlack = M3Data.opt(c, "pure_black", false);
        int tid = M3Data.optInt(c, KEY_THEME, -99);
        if (tid == -99) {
            // Migrate legacy single-hue accent if set
            int legacy = M3Data.optInt(c, "accent", -1);
            if (legacy >= 0) {
                seed(legacy);
                return true;
            }
            tid = THEME_DYNAMIC;
        }
        tid = Math.max(0, Math.min(THEMES.length - 1, tid));
        if (tid == THEME_DYNAMIC) return false;
        if (tid == THEME_CUSTOM) {
            float p = M3Data.optInt(c, KEY_CUST_P, 268);
            int harm = M3Data.optInt(c, KEY_CUST_HARMONY, 1); // 0 Analogous, 1 Triadic, 2 Complementary, 3 Split-Comp, 4 Mono
            float autoSOff = harm == 0 ? 28f : harm == 1 ? 36f : harm == 2 ? 20f : harm == 3 ? 150f : 0f;
            float autoTOff = harm == 0 ? 58f : harm == 1 ? 132f : harm == 2 ? 180f : harm == 3 ? 210f : 12f;
            int sRaw = M3Data.optInt(c, KEY_CUST_S, -1);
            int tRaw = M3Data.optInt(c, KEY_CUST_T, -1);
            float s = sRaw < 0 ? (p + autoSOff) % 360f : sRaw;
            float t = tRaw < 0 ? (p + autoTOff) % 360f : tRaw;
            int chIdx = M3Data.optInt(c, KEY_CUST_CHROMA, 2);
            float chroma = chIdx == 0 ? 0.78f : chIdx == 1 ? 1.0f : chIdx == 3 ? 1.36f : 1.18f;
            int tiIdx = M3Data.optInt(c, KEY_CUST_TINT, 1);
            float tint = tiIdx == 0 ? 0.25f : tiIdx == 2 ? 1.65f : 1.0f;
            seed(p, s, t, chroma, tint);
            return true;
        }
        String[] th = THEMES[tid];
        seed(Float.parseFloat(th[1]), Float.parseFloat(th[2]), Float.parseFloat(th[3]),
                Float.parseFloat(th[4]) / 100f, Float.parseFloat(th[5]) / 100f);
        return true;
    }

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    private static int hsl(float h, float s, float l) {
        float hh = ((h % 360f) + 360f) % 360f;
        float a = s * Math.min(l, 1 - l);
        return Color.rgb(Math.round(255 * f(0, hh, a, l)), Math.round(255 * f(8, hh, a, l)), Math.round(255 * f(4, hh, a, l)));
    }

    private static float f(int n, float h, float a, float l) {
        float k = (n + h / 30f) % 12;
        return l - a * Math.max(-1, Math.min(Math.min(k - 3, 9 - k), 1));
    }

    /** Dynamic multi-color M3 Expressive palette seeded from one artwork hue with analogous secondary + triadic tertiary. */
    public static void seed(float h) {
        seed(h, (h + 34f) % 360f, (h + 132f) % 360f, 1.12f, 1.0f);
    }

    /** Full multi-color Material 3 Expressive tonal scheme with distinct primary, secondary, tertiary, and surface tint. */
    public static void seed(float p, float s, float t, float chroma, float surfTint) {
        seedHue = ((p % 360f) + 360f) % 360f;
        float c = clamp(chroma, 0.55f, 1.45f);
        float st = clamp(surfTint, 0f, 2f);
        primary = hsl(p, clamp(.86f * c, .35f, .98f), .80f);
        onPrimary = hsl(p, clamp(.62f * c, .25f, .85f), .19f);
        primaryContainer = hsl(p, clamp(.46f * c, .20f, .72f), .31f);
        onPrimaryContainer = hsl(p, clamp(.88f * c, .40f, .96f), .92f);
        secondaryContainer = hsl(s, clamp(.34f * c, .14f, .60f), .26f);
        onSecondaryContainer = hsl(s, clamp(.72f * c, .30f, .94f), .92f);
        tertiary = hsl(t, clamp(.88f * c, .35f, .98f), .78f);
        tertiaryContainer = hsl(t, clamp(.52f * c, .22f, .76f), .29f);
        surface = pureBlack ? Color.BLACK : hsl(p, clamp(.14f * st, 0f, .28f), .06f);
        surfaceContainer = hsl(p, clamp(.13f * st, 0f, .26f), .105f);
        surfaceHigh = hsl(s, clamp(.12f * st, 0f, .24f), .15f);
        surfaceHighest = hsl(s, clamp(.11f * st, 0f, .22f), .20f);
        onSurface = hsl(p, clamp(.18f * st, 0f, .32f), .93f);
        onSurfaceVar = hsl(s, clamp(.14f * st, 0f, .28f), .78f);
        outline = hsl(s, clamp(.12f * st, 0f, .26f), .56f);
    }

    /** Average hue of a picture, skipping near-grey pixels; -1 when the picture is too grey to seed from. */
    public static float hueOf(Bitmap b) {
        Bitmap s = Bitmap.createScaledBitmap(b, 12, 7, true);
        double x = 0, y = 0, w = 0;
        float[] hsv = new float[3];
        for (int i = 0; i < 12; i++)
            for (int j = 0; j < 7; j++) {
                Color.colorToHSV(s.getPixel(i, j), hsv);
                double weight = hsv[1] * hsv[2];
                if (weight < .08) continue;
                x += Math.cos(Math.toRadians(hsv[0])) * weight;
                y += Math.sin(Math.toRadians(hsv[0])) * weight;
                w += weight;
            }
        if (s != b) s.recycle();
        if (w < .4) return -1;
        return (float) ((Math.toDegrees(Math.atan2(y, x)) + 360) % 360);
    }

    // ---------- type ----------
    private static android.content.res.AssetManager assets;
    private static final java.util.concurrent.ConcurrentHashMap<Integer, Typeface> flexCache = new java.util.concurrent.ConcurrentHashMap<>();

    private static volatile int font;

    static void setFont(int i) {
        i = i < 0 || i >= M3Font.ALL.length ? 0 : i;
        if (i == font) return;
        font = i;
        flexCache.clear();
    }

    static int font() { return font; }

    /**
     * The launcher's type at a weight (400-1000) and width (75-151): Roboto Flex, the M3 Expressive type, or the font
     * picked in Launcher settings. The files in assets are trimmed to Latin, and all have Roboto Flex's line height, so
     * nothing moves when the font changes. Android draws a letter they lack in its own font. Falls back to the system
     * sans if a file can't be read.
     */
    public static Typeface flex(int weight, int width) {
        int f = M3Font.at(font, weight, width);
        int key = (f * 10_000 + weight) * 1000 + width;
        Typeface t = flexCache.get(key);
        if (t != null) return t;
        try {
            Typeface.Builder b = new Typeface.Builder(assets, "fonts/" + M3Font.ALL[f][1] + "-m3.ttf");
            if (f <= M3Font.LAST_TEXT) b.setFontVariationSettings("'wght' " + weight + ", 'wdth' " + (f == 0 ? width : Math.max(100, Math.min(width, 130))));
            t = b.build();
        } catch (RuntimeException e) {
            t = null;
        }
        if (t == null) t = Build.VERSION.SDK_INT >= 28 ? Typeface.create(Typeface.SANS_SERIF, Math.min(weight, 1000), false)
                : Typeface.DEFAULT_BOLD;
        flexCache.put(key, t);
        return t;
    }

    // ---------- shapes ----------
    public static GradientDrawable round(int color, float radiusUnits) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(u(radiusUnits));
        return g;
    }

    /** A view clipped to a rounded rectangle whose radius can be animated (the focus shape morph). */
    public static final class RoundOutline extends ViewOutlineProvider {
        public float radius;
        public RoundOutline(float radiusPx) { radius = radiusPx; }
        @Override public void getOutline(View v, Outline o) {
            o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
        }
    }

    /**
     * An app's icon as a circle. Adaptive icons fill it, as Android's own launchers mask them; so do plain pictures
     * that reach the circle's edge. Others (a logo with empty space round it, a wide banner) sit inside it whole.
     */
    static Bitmap circleIcon(Drawable icon, int size) {
        Bitmap flat = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(flat);
        if (icon instanceof android.graphics.drawable.AdaptiveIconDrawable) {
            android.graphics.drawable.AdaptiveIconDrawable a = (android.graphics.drawable.AdaptiveIconDrawable) icon;
            int over = size / 4;                      // layers are 108 wide, of which the middle 72 show
            for (Drawable layer : new Drawable[]{a.getBackground(), a.getForeground()}) {
                if (layer == null) continue;
                layer.setBounds(-over, -over, size + over, size + over);
                layer.draw(c);
            }
        } else if (icon != null) {
            int iw = Math.max(1, icon.getIntrinsicWidth()), ih = Math.max(1, icon.getIntrinsicHeight());
            boolean wide = iw > ih * 1.2f || ih > iw * 1.2f;
            if (!wide) {
                icon.setBounds(0, 0, size, size);
                icon.draw(c);
            }
            if (wide || !reachesEdge(flat)) {
                flat.eraseColor(Color.TRANSPARENT);
                float s = size * (wide ? .84f : .66f) / Math.max(iw, ih);
                int w = Math.round(iw * s), h = Math.round(ih * s);
                icon.setBounds((size - w) / 2, (size - h) / 2, (size + w) / 2, (size + h) / 2);
                icon.draw(c);
                int corner = flat.getPixel((size - w) / 2 + 1, (size - h) / 2 + 1);
                if (Color.alpha(corner) == 255) {     // a banner on its own colour: carry the colour on
                    c.drawColor(corner);
                    icon.draw(c);
                }
            }
        }
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        p.setShader(new android.graphics.BitmapShader(flat, android.graphics.Shader.TileMode.CLAMP,
                android.graphics.Shader.TileMode.CLAMP));
        new Canvas(out).drawCircle(size / 2f, size / 2f, size / 2f, p);
        flat.recycle();
        return out;
    }

    /** Whether the picture is solid all round, just inside the circle's edge. */
    private static boolean reachesEdge(Bitmap b) {
        float mid = b.getWidth() / 2f, r = mid * .94f;
        for (int i = 0; i < 24; i++) {
            double a = Math.PI * 2 * i / 24;
            if (Color.alpha(b.getPixel((int) (mid + Math.cos(a) * r), (int) (mid + Math.sin(a) * r))) < 200) return false;
        }
        return true;
    }

    /** M3 Expressive polar shapes: lobes=9 amp=.06 cookie, lobes=4 amp=.16 clover, lobes=12 amp=.05 burst. */
    public static final class PolarShape extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final int lobes;
        private final float amp;
        public float rotation;

        public PolarShape(int color, int lobes, float amp) {
            paint.setColor(color);
            this.lobes = lobes;
            this.amp = amp;
        }

        public void setColor(int c) { paint.setColor(c); invalidateSelf(); }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float cx = b.exactCenterX(), cy = b.exactCenterY(), r = Math.min(b.width(), b.height()) / 2f;
            path.reset();
            for (int i = 0; i <= 180; i++) {
                double t = i / 180.0 * Math.PI * 2;
                double rr = r * (1 - amp + amp * Math.cos(lobes * (t + Math.toRadians(rotation))));
                float x = (float) (cx + rr * Math.cos(t)), y = (float) (cy + rr * Math.sin(t));
                if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
            }
            path.close();
            c.drawPath(path, paint);
        }

        @Override public void setAlpha(int a) { paint.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * A picture painted straight into a rounded rectangle with a BitmapShader (centre-cropped).
     * Replaces clipToOutline on cards: one draw call, no clip, and the radius can still morph.
     */
    public static final class RoundImage extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect = new android.graphics.RectF();
        private final android.graphics.Matrix matrix = new android.graphics.Matrix();
        /** Square bottom corners: the picture sits flush on top of a card's info area. */
        public boolean squareBottom;
        /** Square top corners: an info strip sitting flush under a picture. */
        public boolean squareTop;
        private Bitmap bitmap;
        private android.graphics.BitmapShader shader;
        public float radius;

        public RoundImage(float radius) { this.radius = radius; }

        public void setFill(int color) { fill.setColor(color); invalidateSelf(); }
        public void setRadius(float r) { radius = r; invalidateSelf(); }

        public void setBitmap(Bitmap b) {
            bitmap = b;
            shader = b == null ? null : new android.graphics.BitmapShader(b, android.graphics.Shader.TileMode.CLAMP,
                    android.graphics.Shader.TileMode.CLAMP);
            paint.setShader(shader);
            fit();
            invalidateSelf();
        }

        @Override protected void onBoundsChange(Rect b) {
            rect.set(b);
            fit();
        }

        private void fit() {
            if (shader == null || rect.isEmpty()) return;
            float s = Math.max(rect.width() / bitmap.getWidth(), rect.height() / bitmap.getHeight());
            matrix.setScale(s, s);
            matrix.postTranslate(rect.left + (rect.width() - bitmap.getWidth() * s) / 2, rect.top + (rect.height() - bitmap.getHeight() * s) / 2);
            shader.setLocalMatrix(matrix);
        }

        @Override public void draw(Canvas c) {
            Paint p = shader != null ? paint : fill;
            c.drawRoundRect(rect, radius, radius, p);
            if (squareBottom) c.drawRect(rect.left, rect.centerY(), rect.right, rect.bottom, p);
            if (squareTop) c.drawRect(rect.left, rect.top, rect.right, rect.centerY(), p);
        }

        @Override public void setAlpha(int a) { paint.setAlpha(a); fill.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * An expressive polar shape (cookie, clover, burst...) filled with a picture, or a tonal colour until the
     * picture arrives. Rotation and lobe depth animate on focus: the shape-morph of the mockup's tiles.
     */
    public static final class ShapeImage extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final android.graphics.Matrix matrix = new android.graphics.Matrix();
        private final int lobes;
        private android.graphics.BitmapShader shader;
        private Bitmap bitmap;
        public float amp, rotation;

        /** Draws the cached shape; carries the colour, so a palette change needs no new cache. */
        private final Paint out = new Paint(Paint.FILTER_BITMAP_FLAG);
        private int color;

        public ShapeImage(int lobes, float amp, int color) {
            this.lobes = lobes;
            this.amp = amp;
            fill.setColor(Color.WHITE);
            this.color = color;
            tone();
        }

        /*
         * The colour is applied when the cached shape is drawn, as a colour filter the GPU applies for free: the
         * tonal wash over a picture (SRC_ATOP, the same as painting the wash over it), or the plain fill (SRC_IN on a
         * white shape). Baked into the cache, a new palette redrew every tile's outline in software, ~4 ms each.
         */
        private void tone() {
            out.setColorFilter(new android.graphics.PorterDuffColorFilter(shader != null ? withAlpha(color, .15f) : color,
                    shader != null ? android.graphics.PorterDuff.Mode.SRC_ATOP : android.graphics.PorterDuff.Mode.SRC_IN));
        }

        public void setColor(int c) {
            if (c == color) return;
            color = c;
            tone();
            super.invalidateSelf();
        }

        public void setBitmap(Bitmap b) {
            bitmap = b;
            shader = b == null ? null : new android.graphics.BitmapShader(b, android.graphics.Shader.TileMode.CLAMP,
                    android.graphics.Shader.TileMode.CLAMP);
            paint.setShader(shader);
            fit();
            tone();
            invalidateSelf();
        }

        public void set(float amp, float rotation) { this.amp = amp; this.rotation = rotation; invalidateSelf(); }

        @Override protected void onBoundsChange(Rect b) { fit(); dirty = true; }

        private void fit() {
            Rect b = getBounds();
            if (shader == null || b.isEmpty()) return;
            float s = Math.max(b.width() / (float) bitmap.getWidth(), b.height() / (float) bitmap.getHeight());
            matrix.setScale(s, s);
            matrix.postTranslate(b.left + (b.width() - bitmap.getWidth() * s) / 2, b.top + (b.height() - bitmap.getHeight() * s) / 2);
            shader.setLocalMatrix(matrix);
        }

        /*
         * Drawn through a cached picture: an antialiased curved outline is re-rasterised by the TV's GPU every
         * frame, which with a row of tiles cost several ms. The cache is redrawn only when something changes.
         */
        private Bitmap cache;
        private boolean dirty = true;

        @Override public void invalidateSelf() { dirty = true; super.invalidateSelf(); }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            if (cache == null || cache.getWidth() != b.width() || cache.getHeight() != b.height()) {
                if (cache != null && !cache.isRecycled()) cache.recycle();
                cache = Bitmap.createBitmap(b.width(), b.height(), Bitmap.Config.ARGB_8888);
                dirty = true;
            }
            if (dirty) {
                cache.eraseColor(0);
                Canvas cc = new Canvas(cache);
                cc.translate(-b.left, -b.top);
                drawShape(cc);
                dirty = false;
            }
            c.drawBitmap(cache, b.left, b.top, out);
        }

        private void drawShape(Canvas c) {
            Rect b = getBounds();
            float cx = b.exactCenterX(), cy = b.exactCenterY(), r = Math.min(b.width(), b.height()) / 2f;
            path.reset();
            for (int i = 0; i <= 120; i++) {
                double t = i / 120.0 * Math.PI * 2;
                double rr = r * (1 - amp + amp * Math.cos(lobes * (t + Math.toRadians(rotation))));
                float x = (float) (cx + rr * Math.cos(t)), y = (float) (cy + rr * Math.sin(t));
                if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
            }
            path.close();
            c.drawPath(path, shader != null ? paint : fill);   // the colour is added in draw(), see tone()
        }

        @Override public void setAlpha(int a) { paint.setAlpha(a); fill.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // ---------- motion ----------
    /** Expressive spatial spring: a little overshoot, settles fast. */
    public static void springScale(View v, float to) {
        spring(v, DynamicAnimation.SCALE_X, to);
        spring(v, DynamicAnimation.SCALE_Y, to);
    }

    /** One spring per view and property, retargeted: two springs started back to back would fight. */
    private static void spring(View v, DynamicAnimation.ViewProperty p, float to) {
        int key = p == DynamicAnimation.SCALE_X ? 0x7f0d3e01 : 0x7f0d3e02;
        springTo(v, p, to, key, SpringForce.STIFFNESS_MEDIUM * 0.8f, 0.55f);
    }

    /** Expressive spatial spring for moving whole regions: a slight overshoot (damping 0.8), quick. */
    public static void slide(View v, float toY) {
        springTo(v, DynamicAnimation.TRANSLATION_Y, toY, 0x7f0d3e03, 420f, 0.8f);
    }

    private static void springTo(View v, DynamicAnimation.ViewProperty p, float to, int key, float stiffness, float damping) {
        SpringAnimation a = (SpringAnimation) v.getTag(key);
        if (a == null) {
            a = new SpringAnimation(v, p);
            a.setSpring(new SpringForce().setStiffness(stiffness).setDampingRatio(damping));
            v.setTag(key, a);
        }
        a.animateToFinalPosition(to);
    }

    /**
     * A focus ring drawn outside its view, like the mockup's outline with an offset: a stroked rounded rect
     * (cheap on the TV's GPU, unlike a path). The parent must not clip children.
     */
    public static final class Ring extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();
        public float radius, offset;
        public boolean on;

        public Ring(float offset) {
            this.offset = offset;
            paint.setStyle(Paint.Style.STROKE);
        }

        public void set(boolean on, int color, float width) {
            this.on = on;
            paint.setColor(color);
            paint.setStrokeWidth(width);
            invalidateSelf();
        }

        @Override public void draw(Canvas c) {
            if (!on) return;
            float o = offset + paint.getStrokeWidth() / 2f;
            r.set(getBounds());
            r.inset(-o, -o);
            c.drawRoundRect(r, radius + o, radius + o, paint);
        }

        @Override public void setAlpha(int a) { paint.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    public static int withAlpha(int color, float a) {
        return Color.argb(Math.round(a * 255), Color.red(color), Color.green(color), Color.blue(color));
    }

    /** Material 3 duotone monochrome filter: preserves app icon detail/contrast while tinting cleanly to theme color. */
    public static ColorFilter themedAppFilter(int tintColor) {
        float r = Color.red(tintColor) / 255f;
        float g = Color.green(tintColor) / 255f;
        float b = Color.blue(tintColor) / 255f;
        float lr = 0.299f, lg = 0.587f, lb = 0.114f;
        float[] m = {
                lr * r * 1.18f, lg * r * 1.18f, lb * r * 1.18f, 0, r * 24f,
                lr * g * 1.18f, lg * g * 1.18f, lb * g * 1.18f, 0, g * 24f,
                lr * b * 1.18f, lg * b * 1.18f, lb * b * 1.18f, 0, b * 24f,
                0, 0, 0, 1, 0
        };
        return new android.graphics.ColorMatrixColorFilter(m);
    }
}
