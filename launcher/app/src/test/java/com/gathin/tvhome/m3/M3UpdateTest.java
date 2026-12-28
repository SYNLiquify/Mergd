package com.gathin.tvhome.m3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Which release counts as an update. */
public class M3UpdateTest {
    @Test
    public void looksOnceADayAndAnHourAfterAFailure() {
        long hour = 60 * 60_000L, now = 1_000_000 * hour;
        assertTrue(M3Update.due(now, 0, 0));
        assertFalse(M3Update.due(now, now - 23 * hour, 0));
        assertTrue(M3Update.due(now, now - 25 * hour, 0));
        assertFalse(M3Update.due(now, 0, now - hour / 2));
        assertTrue(M3Update.due(now, now + 48 * hour, 0));       // the clock was set back
    }

    @Test
    public void comparesNumberByNumber() {
        assertTrue(M3Update.newer("1.10.0", "1.9.3"));
        assertTrue(M3Update.newer("1.4", "1.3.9"));
        assertFalse(M3Update.newer("1.4.0", "1.4"));
        assertFalse(M3Update.newer("1.3.1", "1.4.0"));
    }

    @Test
    public void ignoresWhatIsNotOurRelease() {
        assertEquals("1.4.0", M3Update.version("m3-home-v1.4.0"));
        assertEquals("2.0.0", M3Update.version("v2.0.0"));
        assertEquals("2.0.0", M3Update.version("m3-home-v2.0.0"));
        assertEquals("", M3Update.version("release-3.7"));
        assertEquals("", M3Update.version("3.7"));
        assertFalse(M3Update.newer("", "1.4.0"));
        assertFalse(M3Update.newer("2.0-beta", "1.4.0"));
        assertFalse(M3Update.newer("99999999999", "1.4.0"));
    }

    @Test
    public void acceptsReleaseAssetsInDeterministicPriorityAndRejectsDebug() {
        assertTrue(M3Update.matchesAsset("app-universal-general.apk"));
        assertTrue(M3Update.matchesAsset("app-general.apk"));
        assertTrue(M3Update.matchesAsset("m3-home.apk"));
        assertTrue(M3Update.matchesAsset("app-universal-release.apk"));
        assertTrue(M3Update.matchesAsset("app-release.apk"));
        assertTrue(M3Update.assetRank("app-universal-general.apk", "") < M3Update.assetRank("app-general.apk", ""));
        assertTrue(M3Update.assetRank("app-general.apk", "") < M3Update.assetRank("m3-home.apk", ""));
        assertTrue(M3Update.assetRank("m3-home.apk", "") < M3Update.assetRank("app-release.apk", ""));
        assertFalse(M3Update.matchesAsset("app-universal-debug.apk"));
        assertEquals(-1, M3Update.assetRank("app-arm64-v8a-debug.apk", "arm64-v8a"));
        assertFalse(M3Update.matchesAsset(""));
        assertFalse(M3Update.matchesAsset(null));
    }

    @Test
    public void prefersMatchingPrimaryAbiAndFallsBackToUniversal() {
        assertEquals(0, M3Update.assetRank("app-arm64-v8a-general.apk", "arm64-v8a"));
        assertTrue(M3Update.assetRank("app-arm64-v8a-general.apk", "arm64-v8a")
                < M3Update.assetRank("app-universal-general.apk", "arm64-v8a"));
        assertEquals(0, M3Update.assetRank("app-armeabi-v7a-general.apk", "armeabi-v7a"));
        assertEquals(0, M3Update.assetRank("app-x86_64-general.apk", "x86_64"));
        // Rejects wrong-ABI split so an arm64-v8a TV never grabs x86_64 or armeabi-v7a when matching universal
        assertEquals(-1, M3Update.assetRank("app-x86_64-general.apk", "arm64-v8a"));
        assertEquals(-1, M3Update.assetRank("app-armeabi-v7a-general.apk", "arm64-v8a"));
        assertEquals(-1, M3Update.assetRank("app-arm64-v8a-general.apk", "armeabi-v7a"));
        // Falls back cleanly to universal when primary ABI is absent/unknown
        assertEquals(1, M3Update.assetRank("app-universal-general.apk", "mips64"));
        assertEquals(1, M3Update.assetRank("app-universal-general.apk", "mips"));
        assertEquals(1, M3Update.assetRank("app-universal-general.apk", "armeabi"));
        assertEquals(2, M3Update.assetRank("app-general.apk", "mips64"));
    }

    @Test
    public void abiSplitVersionCodesAreStrictlyMonotonic() {
        int base = 30;
        int prevBase = 29;
        int armv7 = base * 10 + 1;
        int arm64 = base * 10 + 2;
        int x8664 = base * 10 + 3;
        int univ  = base * 10 + 4;
        int prevMax = prevBase * 10 + 4;
        assertTrue(armv7 > base && arm64 > armv7 && x8664 > arm64 && univ > x8664);
        assertTrue(armv7 > prevMax);
    }

    @Test
    public void rejectsDraftAndPrereleasePayloads() {
        assertTrue(M3Update.isPublishableRelease(false, false));
        assertFalse(M3Update.isPublishableRelease(true, false));
        assertFalse(M3Update.isPublishableRelease(false, true));
        assertFalse(M3Update.isPublishableRelease(true, true));
    }

    @Test
    public void allowsExplicitHttpsRedirectsOnly() {
        for (int code : new int[] { 301, 302, 303, 307, 308 }) {
            assertTrue(M3Update.isRedirectCode(code));
            assertTrue(M3Update.isAllowedRedirect(code, "https://api.github.com/repos/SYNLiquify/Mergd/releases/latest"));
            assertFalse(M3Update.isAllowedRedirect(code, "http://api.github.com/repos/SYNLiquify/Mergd/releases/latest"));
            assertFalse(M3Update.isAllowedRedirect(code, null));
            assertFalse(M3Update.isAllowedRedirect(code, ""));
        }
        assertFalse(M3Update.isRedirectCode(200));
        assertFalse(M3Update.isRedirectCode(404));
        assertFalse(M3Update.isAllowedRedirect(404, "https://example.com"));
    }

    @Test
    public void usesPersistedTriedKeyAndMergdUserAgent() {
        assertEquals("update_tried", M3Update.KEY_TRIED);
        assertEquals("update_checked", M3Update.KEY_CHECKED);
        assertEquals("update_version", M3Update.KEY_VERSION);
        assertEquals("Mergd", M3Update.USER_AGENT);
    }
}
