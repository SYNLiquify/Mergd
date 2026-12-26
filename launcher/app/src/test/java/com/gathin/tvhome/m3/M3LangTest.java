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

    @Test
    public void minPackVersionRejectsStaleV1AndAcceptsV2Plus() {
        assertFalse(M3Lang.isSupportedPackVersion(0));
        assertFalse(M3Lang.isSupportedPackVersion(1));
        assertTrue(M3Lang.isSupportedPackVersion(2));
        assertTrue(M3Lang.isSupportedPackVersion(3));
    }

    private static Map<String, String> loadJaPack() throws Exception {
        java.io.File f = new java.io.File("src/main/lang/ja.json");
        if (!f.isFile()) f = new java.io.File("app/src/main/lang/ja.json");
        String json = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
        return M3Lang.parseTranslations(new JSONObject(json));
    }

    private static void withActiveMap(Map<String, String> map, Runnable body) throws Exception {
        java.lang.reflect.Field field = M3Lang.class.getDeclaredField("activeMap");
        field.setAccessible(true);
        Object prev = field.get(null);
        try {
            field.set(null, map);
            body.run();
        } finally {
            field.set(null, prev);
        }
    }

    @Test
    public void noneZeroCaseTranslatesInJapaneseAndIsNotLiteralEnglish() throws Exception {
        withActiveMap(loadJaPack(), () -> {
            String zeroBadge = M3Lang.t("None");
            assertEquals("なし", zeroBadge);
            assertFalse("None".equals(zeroBadge));
        });
    }

    @Test
    public void fullCountParentheticalCompositionResolvesViaBaseKeyInJapanese() throws Exception {
        withActiveMap(loadJaPack(), () -> {
            assertEquals("上限 (6/6)", M3Lang.t("Full (6/6)"));
            assertEquals("6 件中 1 件", M3Lang.t("{0} of {1}", 1, 6));
        });
    }

    @Test
    public void updateFlowKeysTranslateInJapaneseAndDoubleWrappingIsIdempotent() throws Exception {
        withActiveMap(loadJaPack(), () -> {
            String help = M3Lang.t("You have M3 Home {0}. Updates come from its releases on GitHub. Your settings stay.", "2.0.0");
            assertFalse(help.contains("You have M3 Home"));
            assertTrue(help.contains("2.0.0"));
            assertEquals(help, M3Lang.t(help));

            String once = M3Lang.t("Version {0} is out.", "2.0.0");
            assertFalse(once.contains("Version "));
            assertTrue(once.contains("2.0.0"));
            assertEquals(once, M3Lang.t(once));
        });
    }
}
