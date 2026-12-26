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
        assertTrue(M3Update.matchesAsset("app-general.apk"));
        assertTrue(M3Update.matchesAsset("m3-home.apk"));
        assertTrue(M3Update.matchesAsset("app-release.apk"));
        assertTrue(M3Update.assetRank("app-general.apk") < M3Update.assetRank("m3-home.apk"));
        assertTrue(M3Update.assetRank("m3-home.apk") < M3Update.assetRank("app-release.apk"));
        assertFalse(M3Update.matchesAsset("app-debug.apk"));
        assertEquals(-1, M3Update.assetRank("app-debug.apk"));
        assertFalse(M3Update.matchesAsset(""));
        assertFalse(M3Update.matchesAsset(null));
    }
}
