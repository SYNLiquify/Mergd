package com.gathin.tvhome.m3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class M3ReleaseYearTest {

    @Test
    public void stripsTrailingDashFromOngoingSeries() {
        assertEquals("2025", M3Data.formatReleaseYear("2025\u2013"));
        assertEquals("2026", M3Data.formatReleaseYear("2026-"));
        assertEquals("2027", M3Data.formatReleaseYear("2027\u2014"));
        assertEquals("2025", M3Data.formatReleaseYear("2025 - "));
    }

    @Test
    public void preservesCompletedRangesAndSingleYears() {
        assertEquals("2019\u20132023", M3Data.formatReleaseYear("2019\u20132023"));
        assertEquals("2024", M3Data.formatReleaseYear("2024"));
        assertNull(M3Data.formatReleaseYear(null));
        assertNull(M3Data.formatReleaseYear(""));
        assertNull(M3Data.formatReleaseYear("-"));
        assertNull(M3Data.formatReleaseYear("\u2013"));
    }
}
