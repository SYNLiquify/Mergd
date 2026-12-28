package com.gathin.tvhome.m3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Intent;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class M3TrailerFallbackTest {

    @Test
    public void routesTrailerToNuvioOnlyWhenBothNuvioAndDetailsExist() {
        assertTrue(M3Data.canRouteTrailerToNuvio(true, true));
        assertFalse(M3Data.canRouteTrailerToNuvio(true, false));
        assertFalse(M3Data.canRouteTrailerToNuvio(false, true));
        assertFalse(M3Data.canRouteTrailerToNuvio(false, false));
    }

    @Test
    public void candidateOrderPrefersYouTubeThenTizenTubeThenUnpackagedFallback() {
        List<String> order = M3Data.trailerCandidatePackages();
        assertEquals(Arrays.asList(M3Data.YOUTUBE, "io.gh.reisxd.tizentube.cobalt", null), order);
    }

    @Test
    public void skipsAbsentPinnedPackagesAndFallsBackToUnpackaged() {
        assertEquals(M3Data.YOUTUBE, M3Data.pickTrailerPackage(pkg -> true));
        assertEquals("io.gh.reisxd.tizentube.cobalt",
                M3Data.pickTrailerPackage(pkg -> "io.gh.reisxd.tizentube.cobalt".equals(pkg)));
        assertNull(M3Data.pickTrailerPackage(pkg -> pkg == null));
        assertNull(M3Data.pickTrailerPackage(pkg -> false));
    }

    @Test
    public void retriesUnpackagedOnlyForPackageLockedHttpsView() {
        assertTrue(M3Data.canRetryUnpackaged(Intent.ACTION_VIEW, M3Data.YOUTUBE, "https"));
        assertTrue(M3Data.canRetryUnpackaged(Intent.ACTION_VIEW, M3Data.YOUTUBE, "HTTPS"));
    }

    @Test
    public void refusesRetryWhenAlreadyUnpackagedOrNonHttpsOrNonView() {
        assertFalse(M3Data.canRetryUnpackaged(Intent.ACTION_VIEW, null, "https"));
        assertFalse(M3Data.canRetryUnpackaged(Intent.ACTION_VIEW, "", "https"));
        assertFalse(M3Data.canRetryUnpackaged(Intent.ACTION_VIEW, M3Data.YOUTUBE, "http"));
        assertFalse(M3Data.canRetryUnpackaged(Intent.ACTION_VIEW, M3Data.NUVIO_PLAY, "nuvio"));
        assertFalse(M3Data.canRetryUnpackaged(Intent.ACTION_MAIN, M3Data.YOUTUBE, "https"));
        assertFalse(M3Data.canRetryUnpackaged(null, M3Data.YOUTUBE, "https"));
        assertFalse(M3Data.canRetryUnpackaged(Intent.ACTION_VIEW, M3Data.YOUTUBE, null));
        assertNull(M3Data.trailerFallback(null));
    }
}
