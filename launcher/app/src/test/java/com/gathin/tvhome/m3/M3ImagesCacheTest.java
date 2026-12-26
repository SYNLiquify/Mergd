package com.gathin.tvhome.m3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Verifies thumbnail eviction (TMDB/YouTube variants, RAM keys, disk .0/.1 pairs) and orphan sweep. */
public class M3ImagesCacheTest {

    @Test
    public void sizedCapsTmdbAtW1280() {
        String orig = "https://image.tmdb.org/t/p/original/abc123.jpg";
        assertEquals("https://image.tmdb.org/t/p/w185/abc123.jpg", M3Images.sized(orig, 180));
        assertEquals("https://image.tmdb.org/t/p/w300/abc123.jpg", M3Images.sized(orig, 344));
        assertEquals("https://image.tmdb.org/t/p/w780/abc123.jpg", M3Images.sized(orig, 780));
        assertEquals("https://image.tmdb.org/t/p/w1280/abc123.jpg", M3Images.sized(orig, 1040));
        assertEquals("https://image.tmdb.org/t/p/w1280/abc123.jpg", M3Images.sized(orig, 1280));
        assertEquals("https://image.tmdb.org/t/p/w1280/abc123.jpg", M3Images.sized(orig, 1920));
        assertEquals("https://image.tmdb.org/t/p/w1280/abc123.jpg", M3Images.sized(orig, 3840));
        String mh = "https://images.metahub.space/background/medium/tt0460649/img";
        assertEquals("https://images.metahub.space/background/small/tt0460649/img", M3Images.sized(mh, 344));
        assertEquals("https://images.metahub.space/background/small/tt0460649/img", M3Images.sized(mh, 480));
        assertEquals(mh, M3Images.sized(mh, 780));
        assertEquals(mh, M3Images.sized(mh, 1040));
        String liveMh = "https://live.metahub.space/background/medium/tt0460649/img";
        assertEquals("https://live.metahub.space/background/small/tt0460649/img", M3Images.sized(liveMh, 480));
        assertEquals(liveMh, M3Images.sized(liveMh, 780));
    }

    @Test
    public void urlMatcherHandlesTmdbSizesYoutubeFallbacksAndMemKeys() {
        String tmdbOrig = "https://image.tmdb.org/t/p/original/showBg.jpg";
        String mhMed = "https://images.metahub.space/background/medium/tt0460649/img";
        String ytMax = "https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg";
        String logo = "https://images.metahub.space/logo/medium/tt0460649/img";
        M3Images.UrlMatcher m = M3Images.UrlMatcher.of(Arrays.asList(tmdbOrig, mhMed, ytMax, logo));

        assertTrue(m.matchesUrl("https://image.tmdb.org/t/p/w342/showBg.jpg"));
        assertTrue(m.matchesUrl("https://image.tmdb.org/t/p/w1280/showBg.jpg"));
        assertFalse(m.matchesUrl("https://image.tmdb.org/t/p/w342/other.jpg"));

        assertTrue(m.matchesUrl("https://images.metahub.space/background/small/tt0460649/img"));
        assertTrue(m.matchesUrl("https://live.metahub.space/background/small/tt0460649/img"));
        assertFalse(m.matchesUrl("https://images.metahub.space/background/small/tt9999999/img"));

        assertTrue(m.matchesUrl("https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg"));
        assertTrue(m.matchesUrl("https://i.ytimg.com/vi_webp/dQw4w9WgXcQ/mqdefault.webp"));
        assertFalse(m.matchesUrl("https://i.ytimg.com/vi/otherVid123/hq720.jpg"));

        assertTrue(m.matchesCacheKey("https://image.tmdb.org/t/p/w342/showBg.jpg@344x194"));
        assertTrue(m.matchesCacheKey("herologo|" + logo));
        assertTrue(m.matchesCacheKey("logo|" + logo + "@200x100"));
        assertTrue(m.matchesCacheKey("logoraw|" + logo + "@280x160"));
        assertFalse(m.matchesCacheKey("herologo|https://images.metahub.space/logo/medium/tt9999999/img"));
    }

    @Test
    public void evictDiskUrlsDeletesMatchingPairsOnly() throws Exception {
        File dir = Files.createTempDirectory("m3http").toFile();
        try {
            writeCacheEntry(dir, "aaaa", "https://image.tmdb.org/t/p/w342/removed.jpg", 1000L);
            writeCacheEntry(dir, "bbbb", "https://image.tmdb.org/t/p/w1280/removed.jpg", 1000L);
            writeCacheEntry(dir, "cccc", "https://image.tmdb.org/t/p/w342/kept.jpg", 1000L);

            M3Images.UrlMatcher m = M3Images.UrlMatcher.of(
                    Collections.singleton("https://image.tmdb.org/t/p/original/removed.jpg"));
            int deleted = M3Images.evictDiskUrls(dir, m);

            assertEquals(2, deleted);
            assertFalse(new File(dir, "aaaa.0").exists());
            assertFalse(new File(dir, "aaaa.1").exists());
            assertFalse(new File(dir, "bbbb.0").exists());
            assertFalse(new File(dir, "bbbb.1").exists());
            assertTrue(new File(dir, "cccc.0").exists());
            assertTrue(new File(dir, "cccc.1").exists());
        } finally {
            deleteRecursive(dir);
        }
    }

    @Test
    public void sweepHttpOrphansRemovesOldOrphansAndKeepsActiveOrRecent() throws Exception {
        File dir = Files.createTempDirectory("m3sweep").toFile();
        try {
            long now = 10_000_000_000L;
            long grace = 24L * 60 * 60 * 1000L;
            long old = now - grace - 60_000L;
            long recent = now - 60_000L;

            writeCacheEntry(dir, "active", "https://image.tmdb.org/t/p/w342/active.jpg", old);
            writeCacheEntry(dir, "orphan_old", "https://image.tmdb.org/t/p/w342/orphan.jpg", old);
            writeCacheEntry(dir, "orphan_recent", "https://image.tmdb.org/t/p/w342/recent.jpg", recent);

            Set<String> active = new HashSet<>(Collections.singleton("https://image.tmdb.org/t/p/original/active.jpg"));
            int deleted = M3Images.sweepHttpOrphans(dir, active, now, grace);

            assertEquals(1, deleted);
            assertTrue(new File(dir, "active.0").exists());
            assertFalse(new File(dir, "orphan_old.0").exists());
            assertFalse(new File(dir, "orphan_old.1").exists());
            assertTrue(new File(dir, "orphan_recent.0").exists());
        } finally {
            deleteRecursive(dir);
        }
    }

    @Test
    public void collectItemUrlsExtractsAllHttpArtworkFields() {
        M3Data.Item it = new M3Data.Item();
        it.wide = "https://image.tmdb.org/t/p/w780/w.jpg";
        it.backdrop = "https://images.metahub.space/background/medium/tt1234567/img";
        it.backdropAlt = "https://image.tmdb.org/t/p/w780/alt.jpg";
        it.poster = "content://com.example/poster/1";
        it.logo = "https://images.metahub.space/logo/medium/tt1234567/img";

        Set<String> urls = M3Data.collectItemUrls(Collections.singletonList(it));
        assertEquals(4, urls.size());
        assertTrue(urls.contains(it.wide));
        assertTrue(urls.contains(it.backdrop));
        assertTrue(urls.contains(it.backdropAlt));
        assertTrue(urls.contains(it.logo));
        assertFalse(urls.contains(it.poster));
    }

    @Test
    public void measuredDiskSavingsOnContinueWatchingRemovalAndSweep() throws Exception {
        File dir = Files.createTempDirectory("m3measure").toFile();
        try {
            long now = 10_000_000_000L;
            long grace = 24L * 60 * 60 * 1000L;
            long old = now - grace - 60_000L;
            int thumbBytes = 25 * 1024;
            int heroBytes = 140 * 1024;
            int logoBytes = 30 * 1024;

            // 3 Continue Watching titles (card thumb + hero backdrop + logo each)
            for (int i = 1; i <= 3; i++) {
                writeSizedEntry(dir, "cw" + i + "_t", "https://image.tmdb.org/t/p/w342/cw" + i + ".jpg", thumbBytes, old);
                writeSizedEntry(dir, "cw" + i + "_h", "https://image.tmdb.org/t/p/w1280/cw" + i + ".jpg", heroBytes, old);
                writeSizedEntry(dir, "cw" + i + "_l", "https://images.metahub.space/logo/medium/tt000000" + i + "/img", logoBytes, old);
            }
            // 2 orphaned titles left from earlier sessions
            writeSizedEntry(dir, "orp1_t", "https://image.tmdb.org/t/p/w342/old1.jpg", thumbBytes, old);
            writeSizedEntry(dir, "orp1_h", "https://image.tmdb.org/t/p/w1280/old1.jpg", heroBytes, old);
            writeSizedEntry(dir, "orp2_t", "https://image.tmdb.org/t/p/w342/old2.jpg", thumbBytes, old);
            writeSizedEntry(dir, "orp2_h", "https://image.tmdb.org/t/p/w1280/old2.jpg", heroBytes, old);

            long beforeAll = M3Images.dirBytes(dir);
            assertTrue("Expected >900 KB fixture, got " + beforeAll, beforeAll > 900 * 1024);

            // Single Continue Watching item removed (using unsized original URL, as stored by Nuvio)
            M3Images.UrlMatcher removeOne = M3Images.UrlMatcher.of(Arrays.asList(
                    "https://image.tmdb.org/t/p/original/cw1.jpg",
                    "https://images.metahub.space/logo/medium/tt0000001/img"));
            assertEquals(3, M3Images.evictDiskUrls(dir, removeOne));
            long afterOne = M3Images.dirBytes(dir);
            long freedOne = beforeAll - afterOne;
            assertTrue("Single CW removal should free >=195 KB, freed " + freedOne, freedOne >= 195 * 1024);

            // Clear-all remaining Continue Watching items
            M3Images.UrlMatcher clearRest = M3Images.UrlMatcher.of(Arrays.asList(
                    "https://image.tmdb.org/t/p/original/cw2.jpg",
                    "https://images.metahub.space/logo/medium/tt0000002/img",
                    "https://image.tmdb.org/t/p/original/cw3.jpg",
                    "https://images.metahub.space/logo/medium/tt0000003/img"));
            assertEquals(6, M3Images.evictDiskUrls(dir, clearRest));
            long afterClearAll = M3Images.dirBytes(dir);
            long freedClearAll = afterOne - afterClearAll;
            assertTrue("Clear-all CW should free >=390 KB, freed " + freedClearAll, freedClearAll >= 390 * 1024);

            // Periodic orphan sweep reclaims the remaining 2 old orphaned titles (>=330 KB)
            assertEquals(4, M3Images.sweepHttpOrphans(dir, Collections.emptySet(), now, grace));
            assertEquals(0L, M3Images.dirBytes(dir));
        } finally {
            deleteRecursive(dir);
        }
    }

    @Test
    public void sweepCinemetaDirCleansTempOrphansAndDisabledCatalogs() throws Exception {
        File dir = Files.createTempDirectory("m3cinemeta").toFile();
        try {
            long now = 10_000_000_000L;
            long old = now - 2L * 60 * 60 * 1000L;
            File movies = new File(dir, "movie_top.json");
            File series = new File(dir, "series_top.json");
            File temp = new File(dir, "part12345.tmp");
            File orphan = new File(dir, "stale_extra.json");
            for (File f : new File[]{movies, series, temp, orphan}) {
                try (FileOutputStream out = new FileOutputStream(f)) { out.write("{}".getBytes(StandardCharsets.UTF_8)); }
                f.setLastModified(old);
            }
            // Suggestions enabled: keeps movie_top/series_top, deletes temp + orphan
            assertEquals(2, M3Images.sweepCinemetaDir(dir, true, now));
            assertTrue(movies.exists());
            assertTrue(series.exists());
            assertFalse(temp.exists());
            assertFalse(orphan.exists());

            // Suggestions disabled: reclaims movie_top + series_top too
            assertEquals(2, M3Images.sweepCinemetaDir(dir, false, now));
            assertEquals(0L, M3Images.dirBytes(dir));
        } finally {
            deleteRecursive(dir);
        }
    }

    @Test
    public void sweepUsesSizeAwareGracePurgesJsonAndTieredCapEvictsSmallBeforeLarge() throws Exception {
        File dir = Files.createTempDirectory("m3tier").toFile();
        try {
            long now = 10_000_000_000L;
            long thirtyMinAgo = now - 30L * 60 * 1000L;
            long oneMinAgo = now - 60_000L;

            // Large 200 KB orphan (30m old) -> collected by 15m large grace; small 18 KB orphan (30m old) -> kept by 6h grace
            writeSizedEntry(dir, "big_orphan", "https://images.metahub.space/background/medium/tt1111111/img", 200 * 1024, thirtyMinAgo);
            writeSizedEntry(dir, "small_recent", "https://image.tmdb.org/t/p/w342/small.jpg", 18 * 1024, thirtyMinAgo);
            // Non-image JSON/weather leftovers + legacy Metahub logo PNGs in cache/http/ (even 1m old) -> purged immediately
            writeSizedEntry(dir, "lang_leak", "https://raw.githubusercontent.com/SYNLiquify/m3-home/main/launcher/app/src/main/lang/es.json", 24 * 1024, oneMinAgo);
            writeSizedEntry(dir, "wx_leak", "https://api.open-meteo.com/v1/forecast?latitude=1&longitude=2", 263, oneMinAgo);
            writeSizedEntry(dir, "legacy_logo", "https://images.metahub.space/logo/medium/tt0460649/img", 190 * 1024, oneMinAgo);

            int swept = M3Images.sweepHttpOrphans(dir, Collections.emptySet(), now, 6L * 60 * 60 * 1000L);
            assertEquals(4, swept);
            assertFalse(new File(dir, "big_orphan.0").exists());
            assertFalse(new File(dir, "lang_leak.0").exists());
            assertFalse(new File(dir, "wx_leak.0").exists());
            assertFalse(new File(dir, "legacy_logo.0").exists());
            assertTrue(new File(dir, "small_recent.0").exists());

            // Tiered soft-cap: add a 150 KB background (older) + a 20 KB thumb (newer); cap at 160 KB must evict small thumbs first
            writeSizedEntry(dir, "bg_keep", "https://live.metahub.space/background/medium/tt2222222/img", 150 * 1024, thirtyMinAgo - 60_000L);
            writeSizedEntry(dir, "thumb2", "https://image.tmdb.org/t/p/w342/t2.jpg", 20 * 1024, oneMinAgo);
            int trimmed = M3Images.enforceHttpTieredCap(dir, Collections.emptySet(), 160 * 1024);
            assertEquals(2, trimmed);
            assertTrue("Expensive background should survive while cheap thumbs are evicted", new File(dir, "bg_keep.0").exists());
            assertFalse(new File(dir, "small_recent.0").exists());
            assertFalse(new File(dir, "thumb2.0").exists());
        } finally {
            deleteRecursive(dir);
        }
    }

    @Test
    public void logoWebpCacheNormalizesMetahubHostsEvictsAndSweeps() throws Exception {
        String imgMh = "https://images.metahub.space/logo/medium/tt0460649/img";
        String liveMh = "https://live.metahub.space/logo/small/tt0460649/img";
        assertEquals("logo_tt0460649.webp", M3Images.logoCacheFileName(imgMh));
        assertEquals("logo_tt0460649.webp", M3Images.logoCacheFileName(liveMh));

        File logoDir = Files.createTempDirectory("m3logos").toFile();
        try {
            long now = 10_000_000_000L;
            long old = now - 7L * 60 * 60 * 1000L;
            File activeLogo = new File(logoDir, "logo_tt0460649.webp");
            File removedLogo = new File(logoDir, "logo_tt9999999.webp");
            File orphanLogo = new File(logoDir, "logo_tt8888888.webp");
            for (File f : new File[]{activeLogo, removedLogo, orphanLogo}) {
                try (FileOutputStream out = new FileOutputStream(f)) { out.write(new byte[20 * 1024]); }
                f.setLastModified(old);
            }
            // Direct eviction when CW/suggestion item is removed
            assertEquals(1, M3Images.evictLogoFiles(logoDir,
                    Collections.singleton("https://live.metahub.space/logo/medium/tt9999999/img")));
            assertFalse(removedLogo.exists());
            assertTrue(activeLogo.exists());

            // Periodic sweep removes old unreferenced orphanLogo, keeps activeLogo
            assertEquals(1, M3Images.sweepLogoDir(logoDir, Collections.singleton(imgMh), now, 6L * 60 * 60 * 1000L, 2L * 1024 * 1024));
            assertFalse(orphanLogo.exists());
            assertTrue(activeLogo.exists());
        } finally {
            deleteRecursive(logoDir);
        }
    }

    @Test
    public void evictOversizedBackdropsReplacesOldQualityFilesWithoutTouchingCards() throws Exception {
        File dir = Files.createTempDirectory("m3qual").toFile();
        try {
            long now = 10_000_000_000L;
            writeSizedEntry(dir, "mh_med", "https://images.metahub.space/background/medium/tt1/img", 400 * 1024, now);
            writeSizedEntry(dir, "mh_sm", "https://images.metahub.space/background/small/tt1/img", 21 * 1024, now);
            writeSizedEntry(dir, "tmdb_hi", "https://image.tmdb.org/t/p/w1280/a.jpg", 140 * 1024, now);
            writeSizedEntry(dir, "tmdb_card", "https://image.tmdb.org/t/p/w300/a.jpg", 14 * 1024, now);

            // Balanced (quality=1): drops w1280, keeps mh_med, mh_sm, tmdb_card
            assertEquals(1, M3Images.evictOversizedBackdropsDisk(dir, 1));
            assertFalse(new File(dir, "tmdb_hi.0").exists());
            assertTrue(new File(dir, "mh_med.0").exists());
            assertTrue(new File(dir, "mh_sm.0").exists());
            assertTrue(new File(dir, "tmdb_card.0").exists());

            // Data saver (quality=2): drops mh_med, keeps mh_sm and tmdb_card
            assertEquals(1, M3Images.evictOversizedBackdropsDisk(dir, 2));
            assertFalse(new File(dir, "mh_med.0").exists());
            assertTrue(new File(dir, "mh_sm.0").exists());
            assertTrue(new File(dir, "tmdb_card.0").exists());
        } finally {
            deleteRecursive(dir);
        }
    }

    private static void writeSizedEntry(File dir, String base, String url, int bodySize, long lastModified) throws Exception {
        File meta = new File(dir, base + ".0");
        File body = new File(dir, base + ".1");
        try (FileOutputStream out = new FileOutputStream(meta)) {
            out.write((url + "\nGET\n0\nHTTP/1.1 200 OK\n").getBytes(StandardCharsets.UTF_8));
        }
        try (FileOutputStream out = new FileOutputStream(body)) {
            out.write(new byte[bodySize]);
        }
        meta.setLastModified(lastModified);
        body.setLastModified(lastModified);
    }

    private static void writeCacheEntry(File dir, String base, String url, long lastModified) throws Exception {
        File meta = new File(dir, base + ".0");
        File body = new File(dir, base + ".1");
        try (FileOutputStream out = new FileOutputStream(meta)) {
            out.write((url + "\nGET\n0\nHTTP/1.1 200 OK\n").getBytes(StandardCharsets.UTF_8));
        }
        try (FileOutputStream out = new FileOutputStream(body)) {
            out.write(new byte[]{1, 2, 3, 4});
        }
        meta.setLastModified(lastModified);
        body.setLastModified(lastModified);
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRecursive(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
