package com.gathin.tvhome.m3;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Downloadable language packs for M3 Home + RELaunch merged launcher.
 * English is built in; all 31 additional languages from RELaunch are downloaded on demand from
 * https://github.com/SYNLiquify/m3-home into files/languages/<tag>.json and can be deleted anytime.
 */
public final class M3Lang {
    private static final String TAG = "M3Lang";
    public static final String KEY_LANG = "launcher_lang";
    public static final String KEY_AUTO_INIT_DONE = "lang_auto_init_done";
    public static final String KEY_AUTO_ATTEMPT_MS = "lang_auto_attempt_ms";
    static final long AUTO_RETRY_MS = 24L * 60L * 60L * 1000L;
    private static final String BASE =
            "https://raw.githubusercontent.com/SYNLiquify/m3-home/main/launcher/app/src/main/lang/";
    private static final int TIMEOUT_MS = 15000;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean AUTO_INIT_IN_FLIGHT = new AtomicBoolean(false);
    private static volatile boolean autoInitAttemptedThisSession = false;
    private static final Map<String, Map<String, String>> CACHE = new HashMap<>();
    private static volatile Map<String, String> activeMap = null;
    private static volatile String activeTag = "en";

    /** All 32 languages supported (matching RELaunch), each in its own native name. */
    public static final String[][] LANGUAGES = {
            {"en", "English"}, {"es", "Espa\u00f1ol"}, {"ja", "\u65e5\u672c\u8a9e"},
            {"ar", "\u0627\u0644\u0639\u0631\u0628\u064a\u0629"}, {"ast", "Asturianu"}, {"id", "Bahasa Indonesia"},
            {"bn", "\u09ac\u09be\u0982\u09b2\u09be"}, {"ca", "Catal\u00e0"}, {"cs", "\u010ce\u0161tina"},
            {"da", "Dansk"}, {"de", "Deutsch"}, {"es-419", "Espa\u00f1ol (Latinoam\u00e9rica)"},
            {"fr", "Fran\u00e7ais"}, {"it", "Italiano"}, {"ko", "\ud55c\uad6d\uc5b4"}, {"nl", "Nederlands"},
            {"nb", "Norsk bokm\u00e5l"}, {"uz", "O\u02bbzbekcha"}, {"pl", "Polski"},
            {"pt-BR", "Portugu\u00eas (Brasil)"}, {"pt-PT", "Portugu\u00eas (Portugal)"},
            {"ru", "\u0420\u0443\u0441\u0441\u043a\u0438\u0439"}, {"sr-Latn", "Srpski (latinica)"},
            {"fi", "Suomi"}, {"sv", "Svenska"}, {"vi", "Ti\u1ebfng Vi\u1ec7t"}, {"tr", "T\u00fcrk\u00e7e"},
            {"uk", "\u0423\u043a\u0440\u0430\u0457\u043d\u0441\u044c\u043a\u0430"}, {"he", "\u05e2\u05d1\u05e8\u05d9\u05ea"},
            {"th", "\u0e44\u0e17\u0e22"}, {"zh-CN", "\u7b80\u4f53\u4e2d\u6587"}, {"zh-TW", "\u7e41\u9ad4\u4e2d\u6587"}
    };

    private M3Lang() { }

    public static boolean builtIn(String tag) {
        return tag == null || tag.isEmpty() || "en".equalsIgnoreCase(tag);
    }

    private static final String ASSET_DIR = "lang";

    private static File dir(Context c) {
        return new File(c.getFilesDir(), "languages");
    }

    private static File file(Context c, String tag) {
        return new File(dir(c), tag + ".json");
    }

    private static boolean hasAsset(Context c, String tag) {
        if (builtIn(tag)) return false;
        try {
            String[] list = c.getAssets().list(ASSET_DIR);
            if (list == null) return false;
            String want = tag + ".json";
            for (String n : list) if (want.equals(n)) return true;
        } catch (IOException ignored) { }
        return false;
    }

    public static boolean installed(Context c, String tag) {
        return builtIn(tag) || file(c, tag).isFile() || hasAsset(c, tag);
    }

    public static Set<String> installedTags(Context c) {
        Set<String> out = new LinkedHashSet<>();
        try {
            String[] bundled = c.getAssets().list(ASSET_DIR);
            if (bundled != null) {
                for (String n : bundled) {
                    if (n.endsWith(".json")) out.add(n.substring(0, n.length() - 5));
                }
            }
        } catch (IOException ignored) { }
        File[] files = dir(c).listFiles();
        if (files != null) {
            for (File f : files) {
                String n = f.getName();
                if (n.endsWith(".json")) out.add(n.substring(0, n.length() - 5));
            }
        }
        return out;
    }

    public static long size(Context c, String tag) {
        return builtIn(tag) ? 0L : file(c, tag).length();
    }

    public static String savedTag(Context c) {
        String s = M3Data.optString(c, KEY_LANG);
        return s == null ? "" : s.trim();
    }

    public static void setSavedTag(Context c, String tag) {
        String clean = tag == null ? "" : tag.trim();
        M3Data.setOpt(c, KEY_LANG, clean);
        // Auto-pick temperature unit (°F for US/English, °C for metric locales); user can still override in Clock & Weather
        boolean useFahrenheit;
        if (clean.isEmpty()) {
            Locale sys = android.content.res.Resources.getSystem().getConfiguration().getLocales().get(0);
            String cc = sys == null ? "" : sys.getCountry();
            useFahrenheit = "US".equalsIgnoreCase(cc) || "LR".equalsIgnoreCase(cc) || "MM".equalsIgnoreCase(cc);
        } else {
            useFahrenheit = "en".equalsIgnoreCase(clean) || "en-US".equalsIgnoreCase(clean);
        }
        M3Data.setOpt(c, "weather_f", useFahrenheit);
        apply(c);
    }

    public static String displayName(String tag) {
        if (tag == null || tag.trim().isEmpty()) return t("System default");
        for (String[] l : LANGUAGES) if (l[0].equalsIgnoreCase(tag.trim())) return l[1];
        return tag;
    }

    public static String activeTag() {
        return activeTag;
    }

    /** Loads the chosen (or system) language pack and updates Locale.setDefault so clock & dates match. */
    public static void apply(Context c) {
        String saved = savedTag(c);
        Locale target;
        String resolvedTag = "en";
        if (saved.isEmpty()) {
            Locale sys = android.content.res.Resources.getSystem().getConfiguration().getLocales().get(0);
            String best = bestTag(installedTags(c), sys);
            if (best != null) {
                resolvedTag = best;
                target = Locale.forLanguageTag(best);
            } else {
                target = sys != null ? sys : Locale.ENGLISH;
            }
        } else if ("en".equalsIgnoreCase(saved) || !installed(c, saved)) {
            target = Locale.ENGLISH;
        } else {
            resolvedTag = saved;
            target = Locale.forLanguageTag(saved);
        }
        if (target != null && !target.equals(Locale.getDefault())) Locale.setDefault(target);
        activeTag = resolvedTag;
        activeMap = builtIn(resolvedTag) ? null : load(c, resolvedTag);
    }

    /** Translates an English UI label using the active downloaded language pack, with smart handling for dynamic wrappers. */
    public static String t(String english) {
        if (english == null || english.isEmpty()) return english;
        Map<String, String> m = activeMap;
        if (m == null) return english;
        String hit = m.get(english);
        if (hit != null && !hit.isEmpty()) return hit;
        // Choice value wrapper: "‹ Option ›"
        if (english.startsWith("\u2039 ") && english.endsWith(" \u203a") && english.length() > 4) {
            String inner = english.substring(2, english.length() - 2);
            String tr = m.get(inner);
            if (tr != null && !tr.isEmpty()) return "\u2039 " + tr + " \u203a";
        }
        // Trailing arrow: "Open ›", "Active ›"
        if (english.endsWith(" \u203a") && english.length() > 2) {
            String inner = english.substring(0, english.length() - 2);
            String tr = m.get(inner);
            if (tr != null && !tr.isEmpty()) return tr + " \u203a";
        }
        // Section header with count: "Installed (2)", "Hidden & available panels (3)"
        int lp = english.lastIndexOf(" (");
        if (lp > 0 && english.endsWith(")")) {
            String base = english.substring(0, lp);
            String tr = m.get(base);
            if (tr != null && !tr.isEmpty()) return tr + english.substring(lp);
        }
        // Action prefix: "Hide X", "Replace X", "Remove X"
        for (String pref : new String[]{"Hide ", "Replace ", "Remove "}) {
            if (english.startsWith(pref)) {
                String verb = pref.trim();
                String trV = m.get(verb);
                String rest = english.substring(pref.length());
                String trR = m.get(rest);
                if (trV != null && !trV.isEmpty()) return trV + " " + (trR != null ? trR : rest);
            }
        }
        return english;
    }

    /** Translates a template string and substitutes {0}, {1}, ... placeholders cleanly without String.format pitfalls. */
    public static String t(String template, Object... args) {
        String out = t(template);
        if (out == null || args == null) return out;
        for (int i = 0; i < args.length; i++) {
            out = out.replace("{" + i + "}", String.valueOf(args[i]));
        }
        return out;
    }

    public static boolean delete(Context c, String tag) {
        if (builtIn(tag)) return false;
        synchronized (CACHE) { CACHE.remove(tag); }
        boolean ok = file(c, tag).delete();
        if (tag.equalsIgnoreCase(savedTag(c))) setSavedTag(c, "en");
        else apply(c);
        return ok;
    }

    /** Downloads a language pack from SYNLiquify/m3-home on GitHub and saves it to files/languages/<tag>.json. */
    public static void install(Context context, String tag, Consumer<Boolean> done) {
        if (builtIn(tag)) {
            if (done != null) done.accept(true);
            return;
        }
        Context ctx = context.getApplicationContext();
        lastInstallError = null;
        WORKER.execute(() -> {
            boolean ok = false;
            try {
                String json = fetch(BASE + tag + ".json");
                if (json == null || json.isEmpty()) throw new IOException("Pack not found: " + tag);
                JSONObject obj = new JSONObject(json);
                if (obj.length() == 0) throw new IOException("Empty pack: " + tag);
                int remoteVer = packVersion(obj);
                int bundledVer = hasAsset(ctx, tag) ? readAssetVersion(ctx, tag) : 0;
                if (bundledVer >= MIN_PACK_VERSION && remoteVer <= bundledVer) {
                    // Bundled pack is already equal or newer than remote (prevents stale remote from overwriting clean bundled pack)
                    synchronized (CACHE) { CACHE.remove(tag); }
                    if (load(ctx, tag) != null) ok = true;
                } else if (!isSupportedPackVersion(remoteVer)) {
                    // Reject stale v1 remote packs instead of silently accepting a half-English UI
                    lastInstallError = MSG_OUTDATED_PACK;
                    Log.w(TAG, "install " + tag + ": rejected outdated remote pack v" + remoteVer + " (< v" + MIN_PACK_VERSION + ")");
                } else {
                    File d = dir(ctx);
                    if (!d.isDirectory() && !d.mkdirs()) throw new IOException("Cannot create " + d);
                    File tmp = new File(d, tag + ".json.tmp");
                    try {
                        try (FileOutputStream out = new FileOutputStream(tmp)) {
                            out.write(json.getBytes(StandardCharsets.UTF_8));
                        }
                        if (!tmp.renameTo(file(ctx, tag))) throw new IOException("Cannot save " + tag);
                        tmp = null;
                    } finally {
                        if (tmp != null) //noinspection ResultOfMethodCallIgnored
                            tmp.delete();
                    }
                    synchronized (CACHE) { CACHE.remove(tag); }
                    load(ctx, tag);
                    ok = true;
                }
            } catch (Exception e) {
                Log.w(TAG, "install " + tag + ": " + e);
                if (hasAsset(ctx, tag) && load(ctx, tag) != null) ok = true;
            }
            boolean res = ok;
            if (done != null) new Handler(Looper.getMainLooper()).post(() -> done.accept(res));
        });
    }

    private static final String KEY_PACK_VERSION = "_pack_version";
    static final int MIN_PACK_VERSION = 2;
    public static final String MSG_OUTDATED_PACK =
            "This language pack is outdated on the server. Update M3 Home or try again later.";
    private static volatile String lastInstallError = null;

    /** Last install failure message key (pass through M3Lang.t()), or null if the last install succeeded. */
    public static String lastInstallError() {
        return lastInstallError;
    }

    /** True if a pack's _pack_version meets this launcher's minimum required schema/keyset version. */
    static boolean isSupportedPackVersion(int version) {
        return version >= MIN_PACK_VERSION;
    }

    static int packVersion(JSONObject obj) {
        if (obj == null) return 0;
        String raw = obj.optString(KEY_PACK_VERSION, "");
        if (raw.isEmpty()) return 1; // legacy unversioned pack
        try {
            return Math.max(1, Integer.parseInt(raw.trim()));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private static int readAssetVersion(Context c, String tag) {
        try (InputStream in = c.getAssets().open(ASSET_DIR + "/" + tag + ".json")) {
            return packVersion(new JSONObject(readUtf8(in)));
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static String readUtf8(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) baos.write(buf, 0, n);
        return baos.toString("UTF-8");
    }

    static Map<String, String> parseTranslations(JSONObject obj) {
        Map<String, String> map = new HashMap<>();
        for (Iterator<String> it = obj.keys(); it.hasNext(); ) {
            String k = it.next();
            if (k.startsWith("_")) continue; // strip metadata markers like _pack_version
            String v = obj.optString(k, "");
            if (!v.isEmpty()) map.put(k, v);
        }
        return map;
    }

    private static Map<String, String> load(Context c, String tag) {
        synchronized (CACHE) {
            Map<String, String> hit = CACHE.get(tag);
            if (hit != null) return hit;
        }
        JSONObject fileObj = null;
        File f = file(c, tag);
        if (f.isFile()) {
            try (InputStream in = new FileInputStream(f)) {
                fileObj = new JSONObject(readUtf8(in));
            } catch (Exception e) {
                Log.w(TAG, "load file " + tag + ": " + e);
            }
        }
        JSONObject assetObj = null;
        if (hasAsset(c, tag)) {
            try (InputStream in = c.getAssets().open(ASSET_DIR + "/" + tag + ".json")) {
                assetObj = new JSONObject(readUtf8(in));
            } catch (Exception e) {
                Log.w(TAG, "load asset " + tag + ": " + e);
            }
        }
        JSONObject chosen;
        if (fileObj != null && assetObj != null) {
            // Higher _pack_version wins; on tie, bundled asset wins so stale remote/on-disk v1 never shadows v2
            chosen = packVersion(fileObj) > packVersion(assetObj) ? fileObj : assetObj;
        } else {
            chosen = fileObj != null ? fileObj : assetObj;
        }
        if (chosen == null) return null;
        Map<String, String> map = parseTranslations(chosen);
        synchronized (CACHE) { CACHE.put(tag, map); }
        return map;
    }

    private static String fetch(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setUseCaches(false);
        conn.setConnectTimeout(TIMEOUT_MS);
        conn.setReadTimeout(TIMEOUT_MS);
        try {
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int total = 0;
                for (int n; (n = in.read(buf)) > 0; ) {
                    total += n;
                    if (total > 512 * 1024) throw new IOException("too large");
                    out.write(buf, 0, n);
                }
                return out.toString("UTF-8");
            }
        } finally {
            conn.disconnect();
        }
    }

    private static Locale systemLocale() {
        return android.content.res.Resources.getSystem().getConfiguration().getLocales().get(0);
    }

    /** All downloadable (non-built-in) language pack tags listed in {@link #LANGUAGES}. */
    static List<String> downloadableTags() {
        List<String> tags = new ArrayList<>(LANGUAGES.length - 1);
        for (String[] entry : LANGUAGES) {
            if (!builtIn(entry[0])) tags.add(entry[0]);
        }
        return tags;
    }

    /** Maps a device locale to a downloadable pack tag, or null for English / unsupported locales. */
    public static String resolveDownloadableTag(Locale locale) {
        return bestTag(downloadableTags(), locale);
    }

    /** Pure tag resolution matching {@link #apply(Context)} for a given saved preference and installed packs. */
    static String resolveTag(String saved, Locale sys, Iterable<String> installedTags) {
        String clean = saved == null ? "" : saved.trim();
        if (clean.isEmpty()) {
            String best = bestTag(installedTags, sys);
            return best != null ? best : "en";
        }
        if ("en".equalsIgnoreCase(clean)) return "en";
        for (String tag : installedTags) {
            if (clean.equalsIgnoreCase(tag)) return clean;
        }
        return "en";
    }

    /** Callback for first-run automatic system language installation. */
    public interface AutoInstallCallback {
        void onResult(String tag, boolean ok, String errorKey);
    }

    /**
     * Normalizes legacy Android language codes (in-&gt;id, iw-&gt;he, no-&gt;nb) and maps Chinese
     * script/region variants to the exact pack tags shipped in this repo.
     */
    static Locale normalizeLocale(Locale locale) {
        if (locale == null) return null;
        String lang = locale.getLanguage();
        String country = locale.getCountry();
        String script = locale.getScript();
        if ("in".equalsIgnoreCase(lang)) lang = "id";
        else if ("iw".equalsIgnoreCase(lang)) lang = "he";
        else if ("no".equalsIgnoreCase(lang)) lang = "nb";
        if ("zh".equalsIgnoreCase(lang)) {
            if ("Hant".equalsIgnoreCase(script)
                    || "TW".equalsIgnoreCase(country)
                    || "HK".equalsIgnoreCase(country)
                    || "MO".equalsIgnoreCase(country)) {
                return Locale.forLanguageTag("zh-TW");
            }
            return Locale.forLanguageTag("zh-CN");
        }
        if (!lang.equalsIgnoreCase(locale.getLanguage())) {
            StringBuilder b = new StringBuilder(lang);
            if (!script.isEmpty()) b.append('-').append(script);
            if (!country.isEmpty()) b.append('-').append(country);
            return Locale.forLanguageTag(b.toString());
        }
        return locale;
    }

    /**
     * Pure decision and orchestration core for first-run auto-install.
     * Returns the pack tag whose download was started, or null if no download is needed.
     */
    static String runAutoInstall(
            boolean alreadyDone,
            String savedTag,
            Locale sysLocale,
            Set<String> installedTags,
            long lastAttemptMs,
            long nowMs,
            Runnable recordAttempt,
            Runnable markDone,
            BiConsumer<String, Consumer<Boolean>> downloader,
            Runnable applySystemDefault,
            Supplier<String> errorSupplier,
            AutoInstallCallback callback) {
        if (alreadyDone) return null;
        String cleanSaved = savedTag == null ? "" : savedTag.trim();
        if (!cleanSaved.isEmpty()) {
            markDone.run();
            return null;
        }
        if (lastAttemptMs > 0L && nowMs - lastAttemptMs < AUTO_RETRY_MS) return null;
        String tag = resolveDownloadableTag(sysLocale);
        if (tag == null) {
            markDone.run();
            return null;
        }
        for (String have : installedTags) {
            if (tag.equalsIgnoreCase(have)) {
                markDone.run();
                return null;
            }
        }
        if (recordAttempt != null) recordAttempt.run();
        downloader.accept(tag, ok -> {
            if (ok) {
                markDone.run();
                applySystemDefault.run();
                if (callback != null) callback.onResult(tag, true, null);
            } else {
                // Leave alreadyDone unset so a future launch can retry after the 24h throttle window.
                if (callback != null) callback.onResult(tag, false, errorSupplier != null ? errorSupplier.get() : null);
            }
        });
        return tag;
    }

    private static int readFileVersion(Context c, String tag) {
        File f = file(c, tag);
        if (!f.isFile()) return 0;
        try (InputStream in = new FileInputStream(f)) {
            return packVersion(new JSONObject(readUtf8(in)));
        } catch (Exception ignored) {
            return 0;
        }
    }

    static int effectivePackVersion(int fileVersion, int assetVersion) {
        return Math.max(fileVersion, assetVersion);
    }

    static Set<String> filterUpToDateTags(Iterable<String> tags, java.util.function.ToIntFunction<String> versionOf) {
        Set<String> out = new LinkedHashSet<>();
        for (String tag : tags) {
            if (isSupportedPackVersion(versionOf.applyAsInt(tag))) out.add(tag);
        }
        return out;
    }

    private static Set<String> upToDateInstalledTags(Context c) {
        return filterUpToDateTags(installedTags(c),
                tag -> effectivePackVersion(readFileVersion(c, tag), hasAsset(c, tag) ? readAssetVersion(c, tag) : 0));
    }

    private static void markAutoInitDone(Context c) {
        c.getSharedPreferences(M3Data.PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_AUTO_INIT_DONE, true).apply();
    }

    private static long lastAutoAttemptMs(Context c) {
        return c.getSharedPreferences(M3Data.PREFS, Context.MODE_PRIVATE)
                .getLong(KEY_AUTO_ATTEMPT_MS, 0L);
    }

    private static void setLastAutoAttemptMs(Context c, long nowMs) {
        c.getSharedPreferences(M3Data.PREFS, Context.MODE_PRIVATE)
                .edit().putLong(KEY_AUTO_ATTEMPT_MS, nowMs).apply();
    }

    /**
     * First-run hook: if the user is on "System default" and the device locale is a supported non-English
     * language whose pack is not yet installed, downloads it via {@link #install}, applies it, and calls
     * {@code onInstalled} on the main thread. Throttled to at most one attempt per 24 hours on failure;
     * never blocks and stays silently on English if offline.
     */
    public static void maybeAutoInstallSystemPack(Context context, Runnable onInstalled) {
        autoInstallSystemLanguage(context, (tag, ok, err) -> {
            if (ok && onInstalled != null) onInstalled.run();
        });
    }

    /**
     * First-run hook: if the device's system locale is non-English and its pack is not yet installed,
     * downloads and installs the pack via {@link #install}, selects "System default", and notifies {@code callback}.
     * Never blocks; on failure stays on English and retries after 24 hours.
     */
    public static void autoInstallSystemLanguage(Context context, AutoInstallCallback callback) {
        Context ctx = context.getApplicationContext();
        if (autoInitAttemptedThisSession || M3Data.opt(ctx, KEY_AUTO_INIT_DONE, false)) return;
        if (!AUTO_INIT_IN_FLIGHT.compareAndSet(false, true)) return;
        autoInitAttemptedThisSession = true;
        long now = System.currentTimeMillis();
        String started = runAutoInstall(
                false,
                savedTag(ctx),
                systemLocale(),
                upToDateInstalledTags(ctx),
                lastAutoAttemptMs(ctx),
                now,
                () -> setLastAutoAttemptMs(ctx, now),
                () -> markAutoInitDone(ctx),
                (tag, done) -> install(ctx, tag, done),
                () -> apply(ctx),
                M3Lang::lastInstallError,
                (tag, ok, err) -> {
                    AUTO_INIT_IN_FLIGHT.set(false);
                    if (callback != null) callback.onResult(tag, ok, err);
                });
        if (started == null) AUTO_INIT_IN_FLIGHT.set(false);
    }

    static String bestTag(Iterable<String> tags, Locale locale) {
        Locale norm = normalizeLocale(locale);
        if (norm == null || "en".equalsIgnoreCase(norm.getLanguage())) return null;
        String best = null;
        int bestScore = 0;
        for (String tag : tags) {
            Locale t = Locale.forLanguageTag(tag);
            if (!t.getLanguage().equalsIgnoreCase(norm.getLanguage())) continue;
            int score = 1;
            if (t.getCountry().isEmpty() && t.getScript().isEmpty()) score = 2;
            if (!t.getCountry().isEmpty() && t.getCountry().equalsIgnoreCase(norm.getCountry())) score = 3;
            if (!t.getScript().isEmpty() && t.getScript().equalsIgnoreCase(norm.getScript())) score = 3;
            if (score > bestScore) { best = tag; bestScore = score; }
        }
        return best;
    }
}
