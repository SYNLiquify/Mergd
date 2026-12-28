package com.gathin.tvhome.m3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Intent;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

public class M3TrailerFallbackTest {

    @Test
    public void trailerYouTubeKeyExistsAndIsTranslatedInAll31Packs() throws Exception {
        File dir = new File("src/main/lang");
        if (!dir.isDirectory()) dir = new File("launcher/app/src/main/lang");
        assertTrue("lang dir not found: " + dir.getAbsolutePath(), dir.isDirectory());
        File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
        assertEquals(31, files == null ? 0 : files.length);
        for (File f : files) {
            String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            JSONObject obj = new JSONObject(raw);
            assertTrue(f.getName() + " missing Trailer", obj.has("Trailer"));
            String trailer = obj.getString("Trailer").trim();
            assertFalse(f.getName() + " empty Trailer", trailer.isEmpty());
            for (String bad : Arrays.asList("Anh\u00e4nger", "Anhenger", "Rimorchio", "Aanhangwagen",
                    "Przyczepa", "Reboque", "\u0645\u0642\u0637\u0648\u0631\u0629", "\u0422\u0440\u0430\u0438\u043b\u0435\u0440")) {
                assertFalse(f.getName() + " has vehicle-trailer/bad Trailer value: " + trailer, bad.equals(trailer));
            }
            assertTrue(f.getName() + " missing Details", obj.has("Details"));
            assertTrue(f.getName() + " missing Trailer (YouTube)", obj.has("Trailer (YouTube)"));
            String val = obj.getString("Trailer (YouTube)").trim();
            assertFalse(f.getName() + " empty Trailer (YouTube)", val.isEmpty());
            assertFalse(f.getName() + " untranslated Trailer (YouTube)", "Trailer (YouTube)".equals(val));
        }
    }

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
