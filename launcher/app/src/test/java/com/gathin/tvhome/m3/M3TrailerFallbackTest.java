package com.gathin.tvhome.m3;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Intent;

import org.junit.Test;

public class M3TrailerFallbackTest {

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
