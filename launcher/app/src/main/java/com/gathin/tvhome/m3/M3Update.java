package com.gathin.tvhome.m3;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.DigestInputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * Updates from M3 Home's GitHub releases. Home looks once a day while it's on screen (a switch in Launcher settings)
 * and only puts a dot on the gear; nothing is downloaded until the person asks. The request says nothing about the
 * TV. The download is checked against the SHA-256 GitHub lists, and
 * Android's own installer asks before it installs and refuses an APK signed with another key.
 */
final class M3Update {
    private static final String LATEST = "https://api.github.com/repos/SYNLiquify/Mergd/releases/latest";
    private static final String[] TAG_PREFIXES = { "m3-home-v", "v" };
    /** Canonical fallback release APK names in deterministic selection priority. */
    private static final String[] ASSETS = {
            "app-universal-general.apk",
            "app-general.apk",
            "m3-home.apk",
            "app-universal-release.apk",
            "app-release.apk"
    };
    private static final long MAX_APK = 50L * 1024 * 1024;
    private static final int MAX_REDIRECTS = 5;
    static final String KEY_CHECKED = "update_checked";
    static final String KEY_TRIED = "update_tried";
    static final String KEY_VERSION = "update_version";
    static final String USER_AGENT = "Mergd";

    private static final long DAY_MS = 24 * 60 * 60_000L, RETRY_MS = 60 * 60_000L;
    /** When Home last tried, mirrored to m3.xml under KEY_TRIED so failure backoff survives restarts. */
    private static volatile long tried;

    private M3Update() { }

    static boolean auto(Context c) { return M3Data.opt(c, "update_auto", true); }

    /** Whether Home should look now. */
    static boolean due(Context c) {
        android.content.SharedPreferences p = prefs(c);
        long lastTried = Math.max(tried, p.getLong(KEY_TRIED, 0));
        return auto(c) && due(System.currentTimeMillis(), p.getLong(KEY_CHECKED, 0), lastTried);
    }

    /** Once a day, and an hour after a try that failed. A clock set back counts as due. */
    static boolean due(long now, long checked, long tried) {
        return Math.abs(now - checked) > DAY_MS && Math.abs(now - tried) > RETRY_MS;
    }

    /** Off the main thread: looks, and remembers the answer for available(). */
    static void look(Context c) {
        long now = System.currentTimeMillis();
        tried = now;
        prefs(c).edit().putLong(KEY_TRIED, now).apply();
        try {
            remember(c, latest());
        } catch (IOException | JSONException | RuntimeException ignored) { }    // offline: the next try
    }

    static void remember(Context c, Release r) {
        prefs(c).edit().putString(KEY_VERSION, r.version).putLong(KEY_CHECKED, System.currentTimeMillis()).apply();
    }

    /** The newer version found by the last look, or null: none, or looking by itself is off. */
    static String available(Context c) {
        String seen = prefs(c).getString(KEY_VERSION, "");
        return auto(c) && newer(seen, installed(c)) ? seen : null;
    }

    private static android.content.SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(M3Data.PREFS, Context.MODE_PRIVATE);
    }

    /** The newest release. url and sha256 are empty when it can't be downloaded from here. */
    static final class Release {
        String version = "", url = "", sha256 = "";
    }

    /** A reason to show the person as it is. */
    static final class Failed extends IOException {
        Failed(String message) { super(message); }
    }

    static String installed(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    static Release latest() throws IOException, JSONException {
        HttpURLConnection c = open(LATEST);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            for (int r; (r = in.read(buf)) > 0; ) {
                out.write(buf, 0, r);
                if (out.size() > 1024 * 1024) throw new IOException("Too long");
            }
            JSONObject o = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
            Release release = new Release();
            if (!isPublishableRelease(o.optBoolean("draft", false), o.optBoolean("prerelease", false))) {
                return release;
            }
            release.version = version(o.getString("tag_name"));
            JSONArray assets = o.getJSONArray("assets");
            int bestRank = Integer.MAX_VALUE;
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                String digest = a.optString("digest");
                int rank = assetRank(a.optString("name"));
                if (rank < 0 || rank >= bestRank || !digest.startsWith("sha256:")) continue;
                bestRank = rank;
                release.url = a.getString("browser_download_url");
                release.sha256 = digest.substring("sha256:".length());
                if (bestRank == 0) break;
            }
            return release;
        } finally {
            c.disconnect();
        }
    }

    private static String primaryAbi() {
        String[] abis = Build.SUPPORTED_ABIS;
        return abis != null && abis.length > 0 && abis[0] != null ? abis[0] : "";
    }

    /** Returns priority rank (0 = highest) for a release asset name, or -1 if ignored. */
    static int assetRank(String name) {
        return assetRank(name, primaryAbi());
    }

    /**
     * Prefers the general APK matching {@code primaryAbi}, then falls back to universal/legacy release names.
     * Rejects debug APKs and splits built for a different ABI.
     */
    static int assetRank(String name, String primaryAbi) {
        if (name == null || name.isEmpty()) return -1;
        if (primaryAbi != null && !primaryAbi.isEmpty()) {
            String abiGeneral = "app-" + primaryAbi + "-general.apk";
            if (abiGeneral.equals(name)) return 0;
        }
        for (int i = 0; i < ASSETS.length; i++) {
            if (ASSETS[i].equals(name)) return i + 1;
        }
        return -1;
    }

    /** Accepts canonical release APK filenames attached to a fork release. */
    static boolean matchesAsset(String name) {
        return assetRank(name) >= 0;
    }

    static boolean isPublishableRelease(boolean draft, boolean prerelease) {
        return !draft && !prerelease;
    }

    static boolean isRedirectCode(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    static boolean isAllowedRedirect(int code, String location) {
        return isRedirectCode(code) && location != null && location.startsWith("https://");
    }

    /** "m3-home-v1.4.0" or "v1.4.0" -> "1.4.0"; anything else isn't one of ours. */
    static String version(String tag) {
        for (String prefix : TAG_PREFIXES) {
            if (tag.startsWith(prefix)) return tag.substring(prefix.length());
        }
        return "";
    }

    /** Compared number by number, so 1.10 is newer than 1.9. Something that isn't a version is never newer. */
    static boolean newer(String offered, String have) {
        if (!offered.matches("\\d{1,6}(\\.\\d{1,6})*") || !have.matches("\\d{1,6}(\\.\\d{1,6})*")) return false;
        String[] a = offered.split("\\."), b = have.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? Integer.parseInt(a[i]) : 0, y = i < b.length ? Integer.parseInt(b[i]) : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    /** Downloads and checks the APK. percent runs on this thread. */
    static File download(Context c, Release release, IntConsumer percent) throws IOException, GeneralSecurityException {
        File apk = new File(c.getCacheDir(), "update.apk");
        boolean good = false;
        HttpURLConnection h = open(release.url);
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            long length = h.getContentLengthLong(), done = 0;
            int last = -1;
            try (InputStream in = new DigestInputStream(h.getInputStream(), sha); OutputStream out = new FileOutputStream(apk)) {
                byte[] buf = new byte[32 * 1024];
                for (int r; (r = in.read(buf)) > 0; ) {
                    out.write(buf, 0, r);
                    done += r;
                    if (done > MAX_APK) throw new IOException("Too long");
                    int now = length > 0 ? (int) (done * 100 / length) : 0;
                    if (now != last) percent.accept(last = now);
                }
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : sha.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", b));
            if (!hex.toString().equalsIgnoreCase(release.sha256))
                throw new Failed("The download didn't match the one on GitHub, so it wasn't installed. Try again.");
            PackageManager pm = c.getPackageManager();
            PackageInfo p = pm.getPackageArchiveInfo(apk.getPath(), 0);
            try {
                if (p == null || !c.getPackageName().equals(p.packageName)
                        || code(p) <= code(pm.getPackageInfo(c.getPackageName(), 0)))
                    throw new Failed("The download isn't a newer Mergd for this TV, so it wasn't installed.");
            } catch (PackageManager.NameNotFoundException e) {
                throw new IOException(e);
            }
            good = true;
            return apk;
        } finally {
            h.disconnect();
            if (!good) apk.delete();
        }
    }

    @SuppressWarnings("deprecation")
    private static long code(PackageInfo p) {
        return Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode;
    }

    /**
     * Hands the APK to Android's installer, which asks the person. said gets what went wrong, on the main thread;
     * after a good install Android restarts this app, so there is nothing to say. Returns the receiver to unregister.
     */
    static BroadcastReceiver install(Context c, File apk, Consumer<String> said) throws IOException {
        Context app = c.getApplicationContext();
        // New each time: before Android 13 any app could send this receiver a made-up answer, if it knew the name.
        String action = app.getPackageName() + ".UPDATE_STATUS." + java.util.UUID.randomUUID();
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            @SuppressWarnings("deprecation")
            public void onReceive(Context context, Intent i) {
                int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent ask = i.getParcelableExtra(Intent.EXTRA_INTENT);
                    try {
                        c.startActivity(ask);
                    } catch (RuntimeException e) {
                        said.accept("This TV didn't open its installer.");
                    }
                } else if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                    said.accept("The update wasn't installed.");
                } else if (status == PackageInstaller.STATUS_FAILURE_CONFLICT
                        || status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE) {
                    said.accept("Android refused the update: this copy of Mergd was built or signed differently.");
                } else if (status != PackageInstaller.STATUS_SUCCESS) {
                    said.accept("Android couldn't install the update.");
                }
            }
        };
        IntentFilter filter = new IntentFilter(action);
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerOld(app, receiver, filter);
        PackageInstaller installer = app.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(app.getPackageName());
        int id = -1;
        try {
            id = installer.createSession(params);
            try (PackageInstaller.Session s = installer.openSession(id)) {
                try (OutputStream out = s.openWrite("mergd", 0, apk.length())) {
                    Files.copy(apk.toPath(), out);
                    s.fsync(out);
                }
                s.commit(PendingIntent.getBroadcast(app, id, new Intent(action).setPackage(app.getPackageName()),
                        PendingIntent.FLAG_UPDATE_CURRENT
                                | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0)).getIntentSender());
            }
            return receiver;
        } catch (IOException | RuntimeException e) {
            app.unregisterReceiver(receiver);
            if (id != -1) try { installer.abandonSession(id); } catch (RuntimeException ignored) { }
            throw e;
        } finally {
            apk.delete();
        }
    }

    /** Before Android 13 a receiver can't be marked private: the action's name is secret instead (see install()). */
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private static void registerOld(Context app, BroadcastReceiver receiver, IntentFilter filter) {
        app.registerReceiver(receiver, filter);
    }

    private static HttpURLConnection open(String url) throws IOException {
        String current = url;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            if (!current.startsWith("https://")) throw new IOException("Not https");
            HttpURLConnection c = (HttpURLConnection) new URL(current).openConnection();
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(10_000);
            c.setReadTimeout(15_000);
            c.setRequestProperty("User-Agent", USER_AGENT);    // GitHub asks for one; it names the app, not the TV
            int code = c.getResponseCode();
            if (code == 200) return c;
            String location = c.getHeaderField("Location");
            c.disconnect();
            if (!isAllowedRedirect(code, location)) throw new IOException("HTTP " + code);
            current = location;
        }
        throw new IOException("Too many redirects");
    }
}
