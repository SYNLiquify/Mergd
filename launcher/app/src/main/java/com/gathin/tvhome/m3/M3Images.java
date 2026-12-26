package com.gathin.tvhome.m3;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.net.http.HttpResponseCache;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * A small poster loader with no library: three low-priority threads, a 16 MB memory cache that is emptied
 * whenever Home leaves the screen, and the platform HTTP cache on disk so posters come back without
 * re-downloading. Pictures are decoded at the size they are shown, in RGB_565.
 */
public final class M3Images {
    private M3Images() {}

    private static final class AndroidRuntime {
        static final Handler MAIN = new Handler(Looper.getMainLooper());
        static final int MEM_BYTES = (int) Math.min(24L, Math.max(16L, Runtime.getRuntime().maxMemory() / (1024L * 1024L * 8L))) * 1024 * 1024;
        static final LruCache<String, Bitmap> MEM = new LruCache<String, Bitmap>(MEM_BYTES) {
            @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
        };
    }

    private static Handler mainHandler() { return AndroidRuntime.MAIN; }
    private static LruCache<String, Bitmap> mem() { return AndroidRuntime.MEM; }
    private static final long HTTP_CACHE_BYTES = 12L * 1024 * 1024;
    private static final long HTTP_SOFT_CAP_BYTES = 10L * 1024 * 1024;
    private static final long HTTP_SWEEP_TRIGGER_BYTES = 10L * 1024 * 1024; // ~83% of 12 MB hard cap
    private static final long LOGO_CACHE_BYTES = 2L * 1024 * 1024;
    private static final long LARGE_ENTRY_BYTES = 100L * 1024;
    private static final long SWEEP_INTERVAL_MS = 60L * 60 * 1000L;         // 1h normal cadence
    private static final long HIGH_WATER_COOLDOWN_MS = 5L * 60 * 1000L;     // 5m cooldown when >=83% full
    private static final long ORPHAN_GRACE_MS = 6L * 60 * 60 * 1000L;
    private static final long LARGE_ORPHAN_GRACE_MS = 15L * 60 * 1000L;
    private static final long XP_STALE_MS = 7L * 24 * 60 * 60 * 1000L;
    private static final long TEMP_STALE_MS = 60L * 60 * 1000L;
    private static final String KEY_SWEEP_AT = "cache_sweep_at";
    private static final java.util.concurrent.ConcurrentHashMap<String, Object> IN_FLIGHT = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.regex.Pattern TMDB_PATH = java.util.regex.Pattern.compile("image\\.tmdb\\.org/t/p/[a-z0-9]+(/[^?#]+)");
    private static final java.util.regex.Pattern METAHUB_PATH = java.util.regex.Pattern.compile("(?:images|live)\\.metahub\\.space/(background|logo|poster)/(?:small|medium|large)(/[^?#]+)");
    private static final java.util.regex.Pattern YT_ID = java.util.regex.Pattern.compile("^https?://i\\.ytimg\\.com/vi(?:_webp)?/([A-Za-z0-9_-]{6,20})/");
    private static Context app;

    public static void init(Context c) {
        app = c.getApplicationContext();
        if (HttpResponseCache.getInstalled() == null) {
            try {
                HttpResponseCache.install(new File(app.getCacheDir(), "http"), HTTP_CACHE_BYTES);
            } catch (Exception ignored) {
            }
        }
        try {
            sweepIfDue(app);
        } catch (Throwable ignored) {
        }
    }

    /** Frees every decoded picture; called when Home leaves the screen so apps get the memory. */
    public static void trim() {
        mem().evictAll();
        lastFull = null;
        lastFullKey = null;
    }

    public static long dirBytes(File f) {
        return dirSize(f);
    }

    public static void clearImageCache(Context c) {
        trim();
        try {
            HttpResponseCache hc = HttpResponseCache.getInstalled();
            if (hc != null) hc.delete();
        } catch (Exception ignored) { }
        deleteDir(new File(c.getCacheDir(), "http"));
        deleteDir(new File(c.getCacheDir(), "logos"));
        init(c);
    }

    public static void clearCatalogCache(Context c) {
        deleteDir(new File(c.getCacheDir(), "cinemeta"));
        deleteDir(new File(c.getCacheDir(), "xp"));
    }

    /** Clears memory and disk caches (HTTP images, Cinemeta, Xperience). */
    public static void clearCache(Context c) {
        clearImageCache(c);
        clearCatalogCache(c);
    }

    /** Deletes RAM and disk-cached images (including sized TMDB & YouTube variants) for removed/rotated URLs. */
    public static void evictUrls(Context c, java.util.Set<String> urls) {
        if (urls == null || urls.isEmpty()) return;
        UrlMatcher matcher = UrlMatcher.of(urls);
        java.util.Map<String, Bitmap> snap = mem().snapshot();
        for (String key : snap.keySet()) {
            if (matcher.matchesCacheKey(key)) mem().remove(key);
        }
        String fk = lastFullKey;
        if (fk != null && matcher.matchesCacheKey(fk)) {
            lastFull = null;
            lastFullKey = null;
        }
        Context appCtx = c.getApplicationContext();
        M3Work.run(M3Work.IMAGES, () -> {
            evictDiskUrls(new File(appCtx.getCacheDir(), "http"), matcher);
            evictLogoFiles(new File(appCtx.getCacheDir(), "logos"), urls);
            HttpResponseCache hc = HttpResponseCache.getInstalled();
            if (hc != null) {
                try { hc.flush(); } catch (Exception ignored) { }
            }
        });
    }

    /** Reads the first line of f and closes the stream before returning (required before delete on Windows). */
    private static String readFirstLine(File f) {
        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(f))) {
            return br.readLine();
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Removes matching .0/.1 HttpResponseCache entries from httpDir. Package-private for unit testing. */
    static int evictDiskUrls(File httpDir, UrlMatcher matcher) {
        if (httpDir == null || matcher == null) return 0;
        File[] files = httpDir.listFiles();
        if (files == null) return 0;
        int deleted = 0;
        for (File f : files) {
            String name = f.getName();
            if (!name.endsWith(".0")) continue;
            String line = readFirstLine(f);
            if (line != null && matcher.matchesUrl(line.trim())) {
                String base = name.substring(0, name.length() - 2);
                // Skip if DiskLruCache has an active dirty .tmp editor for this key
                if (new File(httpDir, base + ".0.tmp").exists() || new File(httpDir, base + ".1.tmp").exists()) continue;
                if (f.delete()) deleted++;
                //noinspection ResultOfMethodCallIgnored
                new File(httpDir, base + ".1").delete();
            }
        }
        return deleted;
    }

    /**
     * Evicts oversized backdrop entries from cache/http/ when the user lowers hero_quality
     * ("replace, not accumulate"):
     * - quality == 2 (Data saver): deletes cached Metahub /background/medium/ (~475 KB) and TMDB w1280/original.
     * - quality == 1 (Balanced): deletes cached TMDB w1280/original.
     * - quality == 0 (Sharp): clears in-memory hero cache so sharp backdrop loads cleanly (keeps small card thumbs).
     */
    public static void evictOversizedBackdrops(Context c, int quality) {
        lastFull = null;
        lastFullKey = null;
        if (quality <= 0) return;
        Context appCtx = c.getApplicationContext();
        M3Work.run(M3Work.IMAGES, () -> {
            evictOversizedBackdropsDisk(new File(appCtx.getCacheDir(), "http"), quality);
            HttpResponseCache hc = HttpResponseCache.getInstalled();
            if (hc != null) {
                try { hc.flush(); } catch (Exception ignored) { }
            }
        });
    }

    /** Package-private for unit testing. */
    static int evictOversizedBackdropsDisk(File httpDir, int quality) {
        if (httpDir == null || quality <= 0) return 0;
        File[] files = httpDir.listFiles();
        if (files == null) return 0;
        int deleted = 0;
        for (File f : files) {
            String name = f.getName();
            if (!name.endsWith(".0")) continue;
            String base = name.substring(0, name.length() - 2);
            if (new File(httpDir, base + ".0.tmp").exists() || new File(httpDir, base + ".1.tmp").exists()) continue;
            String line = readFirstLine(f);
            String url = line == null ? null : line.trim();
            if (url == null || IN_FLIGHT.containsKey(url)) continue;
            boolean oversized = url.contains("/t/p/w1280/") || url.contains("/t/p/original/")
                    || (quality >= 2 && (url.contains("images.metahub.space/background/medium/")
                    || url.contains("live.metahub.space/background/medium/")));
            if (oversized) {
                if (f.delete()) deleted++;
                //noinspection ResultOfMethodCallIgnored
                new File(httpDir, base + ".1").delete();
            }
        }
        return deleted;
    }

    /**
     * Bounded startup & high-water orphan sweep (off the main thread):
     * - Normal cadence: once per hour (SWEEP_INTERVAL_MS).
     * - High-water trigger: if cache/http/ >= 10 MB (~83% of 12 MB cap), bypasses the 1h cadence
     *   (subject only to a 5m cooldown) so the 15m large-orphan grace and cap cooperate instead of fighting.
     */
    public static void sweepIfDue(Context c) {
        Context appCtx = c.getApplicationContext();
        M3Work.run(M3Work.IMAGES, () -> {
            try {
                android.content.SharedPreferences prefs = appCtx.getSharedPreferences(M3Data.SUGGEST_PREFS, Context.MODE_PRIVATE);
                long now = System.currentTimeMillis();
                long last = prefs.getLong(KEY_SWEEP_AT, 0L);
                long elapsed = last > 0 ? Math.abs(now - last) : Long.MAX_VALUE;
                File cacheDir = appCtx.getCacheDir();
                boolean highWater = cacheDir != null && dirSize(new File(cacheDir, "http")) >= HTTP_SWEEP_TRIGGER_BYTES;
                long cooldown = highWater ? HIGH_WATER_COOLDOWN_MS : SWEEP_INTERVAL_MS;
                if (elapsed < cooldown) return;
                prefs.edit().putLong(KEY_SWEEP_AT, now).apply();
                sweepOrphansNow(appCtx, now);
            } catch (Throwable ignored) { }
        });
    }

    private static void sweepOrphansNow(Context c, long now) {
        File cacheDir = c.getCacheDir();
        if (cacheDir != null) {
            // 1. Orphaned update APK left behind by a crash/kill before install finished
            File apk = new File(cacheDir, "update.apk");
            if (apk.isFile() && Math.abs(now - apk.lastModified()) > TEMP_STALE_MS) {
                //noinspection ResultOfMethodCallIgnored
                apk.delete();
            }
            // 3. Stale Xperience catalog JSONs (>7 days) and leftover temp files (>1 hour)
            File xpDir = new File(cacheDir, "xp");
            File[] xpFiles = xpDir.listFiles();
            if (xpFiles != null) {
                for (File f : xpFiles) {
                    String n = f.getName();
                    long age = Math.abs(now - f.lastModified());
                    if ((n.startsWith("part") && age > TEMP_STALE_MS)
                            || (n.endsWith(".json") && !"manifest.json".equals(n) && age > XP_STALE_MS)) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
            }
            // 3b. Stale Cinemeta temp files (>1h), orphan files, and unused catalogs when suggestions are disabled
            sweepCinemetaDir(new File(cacheDir, "cinemeta"), M3Data.opt(c, "hero_suggestions", true), now);
            // 4. Orphaned HTTP thumbnail cache files (only after HttpResponseCache is installed)
            if (HttpResponseCache.getInstalled() != null) {
                File httpDir = new File(cacheDir, "http");
                java.util.Set<String> active = M3Data.activeCachedUrls(c);
                sweepHttpOrphans(httpDir, active, now, ORPHAN_GRACE_MS);
                enforceHttpTieredCap(httpDir, active, HTTP_SOFT_CAP_BYTES);
                sweepLogoDir(new File(cacheDir, "logos"), active, now, ORPHAN_GRACE_MS, LOGO_CACHE_BYTES);
            }
        }
        // 2. Orphaned .json.tmp language download files
        File filesDir = c.getFilesDir();
        if (filesDir != null) {
            File langDir = new File(filesDir, "languages");
            File[] langFiles = langDir.listFiles();
            if (langFiles != null) {
                for (File f : langFiles) {
                    if (f.getName().endsWith(".json.tmp") && Math.abs(now - f.lastModified()) > TEMP_STALE_MS) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
            }
        }
    }

    /**
     * Deletes unreferenced .0/.1 HTTP cache pairs using size-aware grace periods:
     * - Non-image leftovers (.json, open-meteo weather, raw.githubusercontent.com): purged immediately (0 grace).
     * - Large unreferenced entries (>=100 KB, e.g. 475 KB Metahub backgrounds): short grace (min(maxAgeMs, 15 min)).
     * - Small unreferenced entries (<100 KB, e.g. 18 KB thumbnails): full maxAgeMs grace (6h).
     */
    static int sweepHttpOrphans(File httpDir, java.util.Set<String> activeUrls, long nowMs, long maxAgeMs) {
        if (httpDir == null) return 0;
        File[] files = httpDir.listFiles();
        if (files == null) return 0;
        UrlMatcher active = UrlMatcher.of(activeUrls);
        long largeGraceMs = Math.min(maxAgeMs, LARGE_ORPHAN_GRACE_MS);
        int deleted = 0;
        for (File f : files) {
            String name = f.getName();
            if (!name.endsWith(".0")) continue;
            String base = name.substring(0, name.length() - 2);
            File body = new File(httpDir, base + ".1");
            // Never touch an entry while DiskLruCache has a dirty .tmp write open for it
            if (new File(httpDir, base + ".0.tmp").exists() || new File(httpDir, base + ".1.tmp").exists()) continue;
            String line = readFirstLine(f);
            String url = line == null ? null : line.trim();
            if (url != null && IN_FLIGHT.containsKey(url)) continue;
            // Never delete the backdrop currently displayed in the hero
            String fk = lastFullKey;
            if (fk != null && url != null && UrlMatcher.of(java.util.Collections.singleton(url)).matchesCacheKey(fk)) continue;
            // Purge non-image leftovers AND legacy Metahub logo PNGs in cache/http/ (logos now live in cache/logos/ WebP)
            boolean legacyOrNonImage = url != null && (url.endsWith(".json")
                    || url.contains("api.open-meteo.com")
                    || url.contains("raw.githubusercontent.com/")
                    || url.contains("metahub.space/logo/"));
            if (!legacyOrNonImage) {
                long grace = body.length() >= LARGE_ENTRY_BYTES ? largeGraceMs : maxAgeMs;
                if (Math.abs(nowMs - f.lastModified()) < grace) continue;
                if (body.exists() && Math.abs(nowMs - body.lastModified()) < grace) continue;
            }
            if (legacyOrNonImage || url == null || !active.matchesUrl(url)) {
                if (f.delete()) deleted++;
                //noinspection ResultOfMethodCallIgnored
                body.delete();
            }
        }
        return deleted;
    }

    /**
     * Size-tiered soft-cap eviction: when cache/http exceeds maxBytes, evicts cheap unreferenced thumbnails
     * (<100 KB, oldest first) BEFORE expensive backgrounds (>=100 KB, oldest first) so large backdrops don't churn.
     */
    static int enforceHttpTieredCap(File httpDir, java.util.Set<String> activeUrls, long maxBytes) {
        if (httpDir == null || maxBytes <= 0) return 0;
        long total = dirSize(httpDir);
        if (total <= maxBytes) return 0;
        File[] files = httpDir.listFiles();
        if (files == null) return 0;
        UrlMatcher active = UrlMatcher.of(activeUrls);
        java.util.List<File[]> candidates = new java.util.ArrayList<>();
        for (File f : files) {
            String name = f.getName();
            if (!name.endsWith(".0")) continue;
            String base = name.substring(0, name.length() - 2);
            if (new File(httpDir, base + ".0.tmp").exists() || new File(httpDir, base + ".1.tmp").exists()) continue;
            String line = readFirstLine(f);
            String url = line == null ? null : line.trim();
            if (url != null && (IN_FLIGHT.containsKey(url) || active.matchesUrl(url))) continue;
            candidates.add(new File[]{f, new File(httpDir, base + ".1")});
        }
        // Tier 0: small thumbnails (<100 KB) first; Tier 1: large backgrounds (>=100 KB) second; LRU (oldest mtime) within tier
        candidates.sort((a, b) -> {
            int ta = a[1].length() < LARGE_ENTRY_BYTES ? 0 : 1;
            int tb = b[1].length() < LARGE_ENTRY_BYTES ? 0 : 1;
            if (ta != tb) return Integer.compare(ta, tb);
            return Long.compare(a[0].lastModified(), b[0].lastModified());
        });
        int deleted = 0;
        for (File[] pair : candidates) {
            if (total <= maxBytes) break;
            long bytes = pair[0].length() + pair[1].length();
            if (pair[0].delete()) {
                deleted++;
                //noinspection ResultOfMethodCallIgnored
                pair[1].delete();
                total -= bytes;
            }
        }
        return deleted;
    }

    /** Cleans cache/cinemeta/: deletes stale part* temps (>1h), unexpected orphans, and catalogs when suggestions are off. */
    static int sweepCinemetaDir(File cinemetaDir, boolean suggestionsEnabled, long nowMs) {
        if (cinemetaDir == null) return 0;
        File[] files = cinemetaDir.listFiles();
        if (files == null) return 0;
        int deleted = 0;
        for (File f : files) {
            if (!f.isFile()) continue;
            String n = f.getName();
            long age = Math.abs(nowMs - f.lastModified());
            boolean expected = "movie_top.json".equals(n) || "series_top.json".equals(n);
            if (!suggestionsEnabled || (!expected && age > TEMP_STALE_MS) || (n.startsWith("part") && age > TEMP_STALE_MS)) {
                if (f.delete()) deleted++;
            }
        }
        return deleted;
    }

    /** Matches raw URLs and RAM cache keys across TMDB, Metahub size variants, and YouTube thumbnail fallbacks. */
    static final class UrlMatcher {
        private final java.util.Set<String> exact = new java.util.HashSet<>();
        private final java.util.Set<String> tmdbPaths = new java.util.HashSet<>();
        private final java.util.Set<String> metahubPaths = new java.util.HashSet<>();
        private final java.util.Set<String> ytIds = new java.util.HashSet<>();

        static UrlMatcher of(java.util.Collection<String> urls) {
            UrlMatcher m = new UrlMatcher();
            if (urls == null) return m;
            for (String u : urls) {
                if (u == null || u.isEmpty()) continue;
                m.exact.add(u);
                String tp = tmdbPath(u);
                if (tp != null) m.tmdbPaths.add(tp);
                String mh = metahubPath(u);
                if (mh != null) m.metahubPaths.add(mh);
                String yt = ytId(u);
                if (yt != null) m.ytIds.add(yt);
            }
            return m;
        }

        boolean matchesUrl(String url) {
            if (url == null || url.isEmpty()) return false;
            if (exact.contains(url)) return true;
            String tp = tmdbPath(url);
            if (tp != null && tmdbPaths.contains(tp)) return true;
            String mh = metahubPath(url);
            if (mh != null && metahubPaths.contains(mh)) return true;
            String yt = ytId(url);
            return yt != null && ytIds.contains(yt);
        }

        boolean matchesCacheKey(String key) {
            if (key == null) return false;
            String raw = key;
            if (raw.startsWith("herologo|")) raw = raw.substring("herologo|".length());
            else if (raw.startsWith("logoraw|")) raw = raw.substring("logoraw|".length());
            else if (raw.startsWith("logo|")) raw = raw.substring("logo|".length());
            int at = raw.lastIndexOf('@');
            if (at > 0 && raw.indexOf('x', at) > at) raw = raw.substring(0, at);
            return matchesUrl(raw);
        }

        private static String tmdbPath(String url) {
            java.util.regex.Matcher m = TMDB_PATH.matcher(url);
            return m.find() ? m.group(1) : null;
        }

        private static String metahubPath(String url) {
            java.util.regex.Matcher m = METAHUB_PATH.matcher(url);
            return m.find() ? m.group(1) + m.group(2) : null;
        }

        private static String ytId(String url) {
            java.util.regex.Matcher m = YT_ID.matcher(url);
            return m.find() ? m.group(1) : null;
        }
    }

    private static long dirSize(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        File[] kids = f.listFiles();
        long sum = 0;
        if (kids != null) for (File k : kids) sum += dirSize(k);
        return sum;
    }

    private static void deleteDir(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteDir(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    /** Writes the HTTP cache's index to disk, off the main thread. */
    public static void flush() {
        M3Work.run(M3Work.IMAGES, () -> {
            HttpResponseCache c = HttpResponseCache.getInstalled();
            if (c != null) c.flush();
        });
    }

    /**
     * Picks the smallest CDN image size that matches the display canvas without visible loss,
     * aligned with M3Home's 3-level hero_quality ("Backdrop quality") setting:
     * - TMDB: w185 (<=200px), w300 (<=360px, 344x194 CW/landscape cards), w780 (<=800px, Balanced/Data saver hero),
     *   w1280 (>800px, Sharp hero; never 2-5 MB originals).
     * - Metahub (images.metahub.space & live.metahub.space): /background/small/ (480x270, ~21 KB) for <=500px
     *   (all cards + Data saver hero) vs /background/medium/ (1920x1080, ~475 KB avg) for >500px (Balanced/Sharp hero).
     */
    public static String sized(String url, int px) {
        if (url == null) return null;
        if (url.contains("image.tmdb.org/t/p/")) {
            String w = px <= 200 ? "w185" : px <= 360 ? "w300" : px <= 800 ? "w780" : "w1280";
            return url.replaceFirst("/t/p/[a-z0-9]+/", "/t/p/" + w + "/");
        }
        if (px <= 500 && (url.contains("images.metahub.space/background/medium/")
                || url.contains("live.metahub.space/background/medium/"))) {
            return url.replace("/background/medium/", "/background/small/");
        }
        return url;
    }

    /** wanted is asked again when a thread gets to it: a card that has scrolled away needs no picture. */
    public static void load(String url, int w, int h, BooleanSupplier wanted, Consumer<Bitmap> done) {
        String key = url + "@" + w + "x" + h;
        Bitmap hit = mem().get(key);
        if (hit != null) { done.accept(hit); return; }
        M3Work.run(M3Work.IMAGES, () -> {
            if (!wanted.getAsBoolean()) return;
            Bitmap b = decode(url, w, h, Bitmap.Config.RGB_565);
            if (b == null) return;
            mem().put(key, b);
            mainHandler().post(() -> done.accept(b));
        });
    }

    /** Fetches url into the HTTP cache in the background, without decoding it. */
    public static void prefetch(String url) {
        M3Work.run(M3Work.IMAGES, () -> {
            try {
                bytes(url);
            } catch (Throwable ignored) {
            }
        });
    }

    /**
     * A big picture in full colour (ARGB_8888, no 16-bit banding), for the hero backdrop. Too big for the memory
     * cache: the HTTP cache keeps the download, and only the last one is held.
     * alt: another picture to show when url has none, or null.
     */
    public static void loadFull(String url, String alt, int w, int h, Consumer<Bitmap> done) {
        String key = url + "@" + w + "x" + h;
        if (key.equals(lastFullKey) && lastFull != null) { done.accept(lastFull); return; }
        M3Work.run(M3Work.IMAGES, () -> {
            Bitmap b = decode(url, w, h, Bitmap.Config.ARGB_8888);
            if (b == null && url.contains("/t/p/original/"))      // an original too big to fetch: the 1280 one
                b = decode(url.replace("/t/p/original/", "/t/p/w1280/"), w, h, Bitmap.Config.ARGB_8888);
            if (b == null && alt != null) b = decode(alt, w, h, Bitmap.Config.ARGB_8888);
            if (b == null) return;
            Bitmap got = b;
            mainHandler().post(() -> {
                lastFullKey = key;
                lastFull = got;
                done.accept(got);
            });
        });
    }

    private static volatile String lastFullKey;
    private static volatile Bitmap lastFull;

    /** Like load(), but answers with null when there is no picture or it fails. */
    public static void loadOrNull(String url, int w, int h, BooleanSupplier wanted, Consumer<Bitmap> done) {
        if (url == null || url.isEmpty()) { done.accept(null); return; }
        String key = url + "@" + w + "x" + h;
        Bitmap hit = mem().get(key);
        if (hit != null) { done.accept(hit); return; }
        M3Work.run(M3Work.IMAGES, () -> {
            if (!wanted.getAsBoolean()) return;
            Bitmap b = decode(url, w, h, Bitmap.Config.RGB_565);
            if (b != null) mem().put(key, b);
            mainHandler().post(() -> done.accept(b));
        });
    }

    /**
     * A channel logo on a w x h tile, fitted, never cropped, with its transparency kept. The tile is light for a dark
     * logo and dark for a light one, so white logos and black ones both read.
     */
    public static void logo(String url, int w, int h, Consumer<Bitmap> done) {
        if (url == null || url.isEmpty()) { done.accept(null); return; }
        String key = "logo|" + url + "@" + w + "x" + h;
        Bitmap hit = mem().get(key);
        if (hit != null) { done.accept(hit); return; }
        M3Work.run(M3Work.IMAGES, () -> {
            Bitmap raw = decode(url, w, h, Bitmap.Config.ARGB_8888);
            Bitmap b = raw == null ? null : logoTile(raw, w, h, .72f, .6f);
            if (raw != null && raw != b) raw.recycle();
            if (b != null) mem().put(key, b);
            mainHandler().post(() -> done.accept(b));
        });
    }

    /** The logo itself, transparency kept, for the hero to lay out. */
    public static void logoRaw(String url, int w, int h, Consumer<Bitmap> done) {
        if (url == null || url.isEmpty()) { done.accept(null); return; }
        String key = "logoraw|" + url + "@" + w + "x" + h;
        Bitmap hit = mem().get(key);
        if (hit != null) { done.accept(hit); return; }
        M3Work.run(M3Work.IMAGES, () -> {
            Bitmap b = decode(url, w, h, Bitmap.Config.ARGB_8888);
            if (b != null) mem().put(key, b);
            mainHandler().post(() -> done.accept(b));
        });
    }

    /** Fills w x h with the colour that suits the logo and draws it fitted into fw x fh of the space, centred. */
    static Bitmap logoTile(Bitmap logo, int w, int h, float fw, float fh) {
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(out);
        c.drawColor(logoLight(logo) ? 0xFF24262B : 0xFFEDEEF2);
        drawFitted(c, logo, w / 2f, h / 2f, w * fw, h * fh);
        return out;
    }

    static void drawFitted(android.graphics.Canvas c, Bitmap logo, float cx, float cy, float bw, float bh) {
        float s = Math.min(bw / logo.getWidth(), bh / logo.getHeight());
        float lw = logo.getWidth() * s, lh = logo.getHeight() * s;
        c.drawBitmap(logo, null, new android.graphics.RectF(cx - lw / 2, cy - lh / 2, cx + lw / 2, cy + lh / 2),
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.FILTER_BITMAP_FLAG));
    }

    static boolean logoLight(Bitmap b) { return luminance(b) > 150; }

    /** Logos that turned out missing or unreadable on a dark card: not asked for again until the launcher restarts. */
    private static final java.util.Set<String> NO_LOGO = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Deterministic filename in cacheDir/logos/ for a logo URL.
     * Metahub logos (images/live.metahub.space/logo/small|medium|large/<imdb>/img) share one canonical
     * file "logo_<imdb>.webp" so host/size variants never duplicate on disk.
     */
    static String logoCacheFileName(String url) {
        if (url == null || url.isEmpty()) return null;
        String mh = UrlMatcher.metahubPath(url);
        if (mh != null && mh.startsWith("logo/")) {
            String rest = mh.substring("logo/".length());
            int slash = rest.indexOf('/');
            String id = slash > 0 ? rest.substring(0, slash) : rest;
            String clean = id.replaceAll("[^A-Za-z0-9_-]", "");
            if (!clean.isEmpty()) return "logo_" + clean + ".webp";
        }
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest(url.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(28);
            sb.append("u_");
            for (int i = 0; i < 10; i++) sb.append(String.format(java.util.Locale.ROOT, "%02x", dig[i]));
            sb.append(".webp");
            return sb.toString();
        } catch (Exception e) {
            return "u_" + Integer.toHexString(url.hashCode()) + ".webp";
        }
    }

    /** Deletes cached scaled WebP logos matching any URL in urls. Package-private for testing. */
    static int evictLogoFiles(File logoDir, java.util.Collection<String> urls) {
        if (logoDir == null || urls == null || urls.isEmpty()) return 0;
        int deleted = 0;
        for (String u : urls) {
            String fn = logoCacheFileName(u);
            if (fn == null) continue;
            File f = new File(logoDir, fn);
            if (f.isFile() && f.delete()) deleted++;
        }
        return deleted;
    }

    /** Sweeps stale/unreferenced scaled WebP logos and enforces the 2 MB LRU cap on cacheDir/logos/. */
    static int sweepLogoDir(File logoDir, java.util.Set<String> activeUrls, long nowMs, long graceMs, long maxBytes) {
        if (logoDir == null) return 0;
        File[] files = logoDir.listFiles();
        if (files == null) return 0;
        java.util.Set<String> activeNames = new java.util.HashSet<>();
        if (activeUrls != null) {
            for (String u : activeUrls) {
                String fn = logoCacheFileName(u);
                if (fn != null) activeNames.add(fn);
            }
        }
        int deleted = 0;
        java.util.List<File> kept = new java.util.ArrayList<>();
        long total = 0;
        for (File f : files) {
            if (!f.isFile()) continue;
            String n = f.getName();
            long age = Math.abs(nowMs - f.lastModified());
            if (n.endsWith(".tmp") && age > TEMP_STALE_MS) {
                if (f.delete()) deleted++;
                continue;
            }
            if (!activeNames.contains(n) && age >= graceMs) {
                if (f.delete()) deleted++;
                continue;
            }
            kept.add(f);
            total += f.length();
        }
        if (total > maxBytes) {
            kept.sort((a, b) -> Long.compare(a.lastModified(), b.lastModified()));
            for (File f : kept) {
                if (total <= maxBytes) break;
                if (activeNames.contains(f.getName())) continue;
                long sz = f.length();
                if (f.delete()) { deleted++; total -= sz; }
            }
        }
        return deleted;
    }

    private static Bitmap readCachedLogo(String url) {
        if (app == null) return null;
        String fn = logoCacheFileName(url);
        if (fn == null) return null;
        File f = new File(new File(app.getCacheDir(), "logos"), fn);
        if (!f.isFile()) return null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
            if (b != null) //noinspection ResultOfMethodCallIgnored
                f.setLastModified(System.currentTimeMillis());
            return b;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static void writeCachedLogo(String url, Bitmap b) {
        if (app == null || b == null) return;
        String fn = logoCacheFileName(url);
        if (fn == null) return;
        File dir = new File(app.getCacheDir(), "logos");
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) return;
        File target = new File(dir, fn);
        File tmp = new File(dir, fn + ".tmp");
        try {
            Bitmap.CompressFormat fmt = android.os.Build.VERSION.SDK_INT >= 30
                    ? Bitmap.CompressFormat.WEBP_LOSSY : Bitmap.CompressFormat.WEBP;
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                b.compress(fmt, 90, out);
            }
            if (tmp.renameTo(target)) tmp = null;
        } catch (Throwable ignored) {
        } finally {
            if (tmp != null) //noinspection ResultOfMethodCallIgnored
                tmp.delete();
        }
    }

    private static Bitmap fitWithin(Bitmap b, int maxW, int maxH) {
        if (b == null || maxW <= 0 || maxH <= 0) return b;
        int bw = b.getWidth(), bh = b.getHeight();
        if (bw <= maxW && bh <= maxH) return b;
        float s = Math.min((float) maxW / bw, (float) maxH / bh);
        int nw = Math.max(1, Math.round(bw * s)), nh = Math.max(1, Math.round(bh * s));
        Bitmap scaled = Bitmap.createScaledBitmap(b, nw, nh, true);
        if (scaled != b) b.recycle();
        return scaled;
    }

    /**
     * A title's logo for the hero, its empty margins trimmed so it lines up with the text. Null when there is
     * none, or when it is too dark to read on the card: the hero then writes the title.
     * Cached locally as a downscaled WebP-with-alpha in cacheDir/logos/ (~15-25 KB vs ~194 KB raw PNG)
     * and fetched bypassing HttpResponseCache so oversized PNGs never bloat cacheDir/http/.
     */
    static void heroLogo(String url, int w, int h, Consumer<Bitmap> done) {
        if (url == null || NO_LOGO.contains(url)) { done.accept(null); return; }
        String key = "herologo|" + url;
        Bitmap hit = mem().get(key);
        if (hit != null) { done.accept(hit); return; }
        M3Work.run(M3Work.IMAGES, () -> {
            Bitmap b = readCachedLogo(url);
            if (b == null) {
                try {
                    byte[] data = bytesNoCache(url);
                    if (data == null) NO_LOGO.add(url);
                    else {
                        Bitmap decoded = decodeBytes(data, w, h, Bitmap.Config.ARGB_8888);
                        b = trimmed(decoded);
                        if (decoded != null && decoded != b) decoded.recycle();
                        b = fitWithin(b, w, h);
                        if (b == null || logoDark(b)) { NO_LOGO.add(url); b = null; }
                        else writeCachedLogo(url, b);
                    }
                } catch (Throwable t) {
                    b = null;                         // no network just now: worth another try later
                }
            }
            if (b != null) mem().put(key, b);
            Bitmap got = b;
            mainHandler().post(() -> done.accept(got));
        });
    }

    /** b without its fully transparent margins; null when nothing is drawn in it. */
    private static Bitmap trimmed(Bitmap b) {
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight(), l = w, t = h, r = -1, bt = -1;
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                if ((row[x] >>> 24) < 24) continue;
                if (x < l) l = x;
                if (x > r) r = x;
                if (y < t) t = y;
                bt = y;
            }
        }
        return r < l ? null : Bitmap.createBitmap(b, l, t, r - l + 1, bt - t + 1);
    }

    /** Black or near-black: would vanish on a dark background. */
    static boolean logoDark(Bitmap b) { return luminance(b) < 60; }

    /** Average luminance of the logo's visible pixels, 0-255; 128 when it has none. */
    static double luminance(Bitmap b) {
        Bitmap s = Bitmap.createScaledBitmap(b, 24, Math.max(1, 24 * b.getHeight() / Math.max(1, b.getWidth())), true);
        double lum = 0, weight = 0;
        for (int y = 0; y < s.getHeight(); y++) for (int x = 0; x < s.getWidth(); x++) {
            int p = s.getPixel(x, y), a = p >>> 24;
            if (a < 40) continue;
            lum += a * (.299 * ((p >> 16) & 255) + .587 * ((p >> 8) & 255) + .114 * (p & 255));
            weight += a;
        }
        if (s != b) s.recycle();
        return weight > 0 ? lum / weight : 128;
    }

    private static Bitmap decode(String url, int w, int h, Bitmap.Config colours) {
        try {
            return decodeBytes(bytes(url), w, h, colours);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap decodeBytes(byte[] data, int w, int h, Bitmap.Config colours) {
        try {
            if (data == null) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            int sample = 1;
            while (o.outWidth / (sample * 2) >= w && o.outHeight / (sample * 2) >= h) sample *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            o.inPreferredConfig = colours;
            return BitmapFactory.decodeByteArray(data, 0, data.length, o);
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] bytes(String url) throws Exception {
        if (url == null) return null;
        if (url.startsWith("http")) {
            Object lock = IN_FLIGHT.computeIfAbsent(url, k -> new Object());
            try {
                synchronized (lock) {
                    int[] status = new int[1];
                    byte[] data = http(url, status);
                    return status[0] == 404 && url.startsWith("https://i.ytimg.com/vi") ? youtubeFallback(url) : data;
                }
            } finally {
                IN_FLIGHT.remove(url, lock);
            }
        }
        if (app == null) return null;
        // Another app chose this address: only what an app may share, never a path to a file of our own.
        Uri u = Uri.parse(url);
        if (!"content".equals(u.getScheme()) && !"android.resource".equals(u.getScheme())) return null;
        try (InputStream in = app.getContentResolver().openInputStream(u)) {
            return in == null ? null : readAll(in);
        }
    }

    private static byte[] bytesNoCache(String url) throws Exception {
        if (url == null) return null;
        if (url.startsWith("http")) {
            Object lock = IN_FLIGHT.computeIfAbsent(url, k -> new Object());
            try {
                synchronized (lock) {
                    int[] status = new int[1];
                    return http(url, status, false);
                }
            } finally {
                IN_FLIGHT.remove(url, lock);
            }
        }
        return bytes(url);
    }

    private static byte[] http(String url, int[] status) throws Exception {
        return http(url, status, true);
    }

    private static byte[] http(String url, int[] status, boolean useCache) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (!useCache) c.setUseCaches(false);
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        try {
            status[0] = c.getResponseCode();
            return status[0] == 200 ? readAll(c.getInputStream()) : null;
        } finally {
            c.disconnect();
        }
    }

    /**
     * YouTube sometimes publishes a thumbnail size the video doesn't have (404). Every video has the standard
     * 16:9 ones: try 720p, then 320x180, then the 4:3 one every video has.
     */
    private static byte[] youtubeFallback(String url) throws Exception {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^https://i\\.ytimg\\.com/vi(?:_webp)?/([A-Za-z0-9_-]{6,20})/").matcher(url);
        if (!m.find()) return null;
        for (String name : new String[]{"hq720.jpg", "mqdefault.jpg", "hqdefault.jpg"}) {
            String alt = "https://i.ytimg.com/vi/" + m.group(1) + "/" + name;
            if (alt.equals(url)) continue;
            byte[] data = http(alt, new int[1]);
            if (data != null) return data;
        }
        return null;
    }

    static byte[] readAll(InputStream in) throws Exception {
        try (InputStream s = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = s.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > 6 * 1024 * 1024) return null;   // refuse anything absurd
            }
            return out.toByteArray();
        }
    }
}
