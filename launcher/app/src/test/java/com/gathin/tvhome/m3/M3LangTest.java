package com.gathin.tvhome.m3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Map;

/** Verifies M3Lang format-string fallback, _pack_version precedence, and metadata key filtering. */
public class M3LangTest {

    @Test
    public void formatOverloadFallsBackToEnglishAndSubstitutesPlaceholders() {
        // Under default/English (or missing key), t(template, args) must return English with {0} substituted, never raw {0}.
        assertEquals("Copied Cyber Pulse into Custom theme.",
                M3Lang.t("Copied {0} into Custom theme.", "Cyber Pulse"));
        assertEquals("Language switched to 日本語.",
                M3Lang.t("Language switched to {0}.", "日本語"));
        assertEquals("No placeholders here", M3Lang.t("No placeholders here", "unused"));
    }

    @Test
    public void packVersionDefaultsToOneForLegacyUnversionedPacks() throws Exception {
        assertEquals(1, M3Lang.packVersion(new JSONObject("{\"Home\":\"ホーム\"}")));
        assertEquals(2, M3Lang.packVersion(new JSONObject("{\"_pack_version\":\"2\",\"Home\":\"ホーム\"}")));
        assertEquals(3, M3Lang.packVersion(new JSONObject("{\"_pack_version\":\"3\"}")));
        assertEquals(1, M3Lang.packVersion(new JSONObject("{\"_pack_version\":\"bad\"}")));
    }

    @Test
    public void parseTranslationsStripsMetadataMarkerKeys() throws Exception {
        JSONObject obj = new JSONObject("{\"_pack_version\":\"2\",\"_comment\":\"meta\",\"Home\":\"ホーム\"}");
        Map<String, String> map = M3Lang.parseTranslations(obj);
        assertFalse(map.containsKey("_pack_version"));
        assertFalse(map.containsKey("_comment"));
        assertTrue(map.containsKey("Home"));
        assertEquals("ホーム", map.get("Home"));
    }
}
