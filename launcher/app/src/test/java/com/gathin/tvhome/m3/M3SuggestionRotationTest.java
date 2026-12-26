package com.gathin.tvhome.m3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class M3SuggestionRotationTest {

    @Test
    public void optionsCoverRequiredIntervalsAndDefaultIs24Hours() {
        assertEquals(1440, M3Data.DEFAULT_SUGGEST_ROTATION_MINUTES);
        assertEquals(8, M3Data.SUGGEST_ROTATION_MINUTES.length);
        assertEquals(8, M3Data.SUGGEST_ROTATION_LABELS.length);
        assertEquals(6, M3Data.suggestRotationIndex(1440));
        assertEquals(0, M3Data.suggestRotationIndex(15));
        assertEquals(7, M3Data.suggestRotationIndex(0));
        assertEquals(6, M3Data.suggestRotationIndex(9999)); // unknown falls back to 24 hr
    }

    @Test
    public void defaultPrefKeyAndFallbackMatch24HourContract() {
        assertEquals("suggest_rotation_minutes", M3Data.KEY_SUGGEST_ROTATION);
        assertEquals("last_rotated_at", M3Data.KEY_LAST_ROTATED_AT);
        assertEquals("force_rotate", M3Data.KEY_FORCE_ROTATE);
        assertEquals(1440, M3Data.DEFAULT_SUGGEST_ROTATION_MINUTES);
        assertEquals("24 hr", M3Data.SUGGEST_ROTATION_LABELS[M3Data.suggestRotationIndex(M3Data.DEFAULT_SUGGEST_ROTATION_MINUTES)]);
    }

    @Test
    public void neverOptionPopulatesOnceThenNeverAutoRotates() {
        // Initial population when no pool exists yet: runs once even under Never
        assertTrue(M3Data.shouldRotateSuggestions(1_000_000L, 0L, 0, false, false));
        // Once the pool exists, automatic ticks must never rotate under Never
        assertFalse(M3Data.shouldRotateSuggestions(10_000_000_000L, 1_000_000L, 0, true, false));
        assertFalse(M3Data.shouldRotateSuggestions(10_000_000_000L, 0L, 0, true, false));
    }

    @Test
    public void manualRefreshForceRotatesEvenUnderNever() {
        assertTrue(M3Data.shouldRotateSuggestions(1_000_000L, 0L, 0, false, true));
        assertTrue(M3Data.shouldRotateSuggestions(1_000_000L, 1_000_000L, 0, true, true));
    }

    @Test
    public void positiveIntervalRotatesWhenNoPoolExists() {
        assertTrue(M3Data.shouldRotateSuggestions(1_000_000L, 1_000_000L, 1440, false, false));
        assertTrue(M3Data.shouldRotateSuggestions(1_000_000L, 1_000_000L, 15, false, false));
    }

    @Test
    public void respectsConfiguredIntervalAcrossSimulatedColdRestart() {
        long rotatedAt = 1_700_000_000_000L;
        long fifteenMin = 15 * 60_000L;
        // Simulated cold restart before interval expires: must NOT rotate immediately
        assertFalse(M3Data.shouldRotateSuggestions(rotatedAt + 5_000L, rotatedAt, 15, true, false));
        assertFalse(M3Data.shouldRotateSuggestions(rotatedAt + fifteenMin - 1, rotatedAt, 15, true, false));
        assertTrue(M3Data.shouldRotateSuggestions(rotatedAt + fifteenMin, rotatedAt, 15, true, false));

        long sixHours = 360 * 60_000L;
        assertFalse(M3Data.shouldRotateSuggestions(rotatedAt + sixHours - 1_000L, rotatedAt, 360, true, false));
        assertTrue(M3Data.shouldRotateSuggestions(rotatedAt + sixHours, rotatedAt, 360, true, false));
    }

    @Test
    public void legacyDayFallbackMatchesPriorDailyRotationBoundary() {
        long legacyDay = 20_000L;
        long dayMs = 24L * 60L * 60L * 1000L;
        long legacyLastRotatedAt = legacyDay * dayMs;
        // Same UTC day: must not rotate
        assertFalse(M3Data.shouldRotateSuggestions(legacyLastRotatedAt + dayMs - 1, legacyLastRotatedAt, 1440, true, false));
        // Next UTC day boundary: rotates identically to legacy day != now/dayMs
        assertTrue(M3Data.shouldRotateSuggestions(legacyLastRotatedAt + dayMs, legacyLastRotatedAt, 1440, true, false));
    }
}
