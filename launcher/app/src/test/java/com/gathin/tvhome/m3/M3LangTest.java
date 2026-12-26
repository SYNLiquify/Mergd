package com.gathin.tvhome.m3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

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

    @Test
    public void localeToDownloadableTagMappingCoversAllKeyLocalesAndUnsupported() {
        // English locales are built-in -> no downloadable pack
        assertNull(M3Lang.resolveDownloadableTag(Locale.ENGLISH));
        assertNull(M3Lang.resolveDownloadableTag(Locale.US));
        assertNull(M3Lang.resolveDownloadableTag(Locale.UK));
        assertNull(M3Lang.resolveDownloadableTag(null));

        // Regional, script & legacy Android locale variants
        assertEquals("ja", M3Lang.resolveDownloadableTag(Locale.JAPAN));
        assertEquals("ja", M3Lang.resolveDownloadableTag(Locale.JAPANESE));
        assertEquals("pt-BR", M3Lang.resolveDownloadableTag(Locale.forLanguageTag("pt-BR")));
        assertEquals("pt-PT", M3Lang.resolveDownloadableTag(Locale.forLanguageTag("pt-PT")));
        assertEquals("pt-BR", M3Lang.resolveDownloadableTag(Locale.forLanguageTag("pt")));
        assertEquals("es", M3Lang.resolveDownloadableTag(Locale.forLanguageTag("es")));
        assertEquals("es", M3Lang.resolveDownloadableTag(Locale.forLanguageTag("es-ES")));
        assertEquals("es-419", M3Lang.resolveDownloadableTag(Locale.forLanguageTag("es-419")));
        assertEquals("zh-CN", M3Lang.resolveDownloadableTag(Locale.forLanguageTag("zh-CN")));
        assertEquals("zh-TW", M3Lang.resolveDownloadableTag(Locale.forLanguageTag("zh-TW")));
        assertEquals("zh-CN", M3Lang.resolveDownloadableTag(Locale.forLanguageTag("zh-Hans")));
        assertEquals("zh-TW", M3Lang.resolveDownloadableTag(Locale.forLanguageTag("zh-Hant")));
        assertEquals("zh-TW", M3Lang.resolveDownloadableTag(Locale.forLanguageTag("zh-HK")));
        assertEquals("zh-TW", M3Lang.resolveDownloadableTag(Locale.forLanguageTag("zh-MO")));
        assertEquals("zh-CN", M3Lang.resolveDownloadableTag(Locale.forLanguageTag("zh")));
        assertEquals("id", M3Lang.resolveDownloadableTag(new Locale("in", "ID")));
        assertEquals("he", M3Lang.resolveDownloadableTag(new Locale("iw", "IL")));
        assertEquals("nb", M3Lang.resolveDownloadableTag(new Locale("no", "NO")));
        assertEquals("sr-Latn", M3Lang.resolveDownloadableTag(Locale.forLanguageTag("sr-Latn-RS")));
        assertEquals("fr", M3Lang.resolveDownloadableTag(Locale.FRANCE));

        // Unsupported locales fall back to English (null)
        assertNull(M3Lang.resolveDownloadableTag(Locale.forLanguageTag("sw-KE")));
        assertNull(M3Lang.resolveDownloadableTag(Locale.forLanguageTag("tl-PH")));

        // Every declared downloadable tag round-trips to itself
        assertEquals(31, M3Lang.downloadableTags().size());
        for (String tag : M3Lang.downloadableTags()) {
            assertEquals("Round-trip failed for " + tag,
                    tag, M3Lang.resolveDownloadableTag(Locale.forLanguageTag(tag)));
        }
    }

    @Test
    public void firstRunEnglishLocaleDoesNotRequestDownload() {
        AtomicBoolean markedDone = new AtomicBoolean(false);
        AtomicBoolean downloadRequested = new AtomicBoolean(false);
        AtomicBoolean appliedSystemDefault = new AtomicBoolean(false);
        AtomicBoolean callbackCalled = new AtomicBoolean(false);

        String started = M3Lang.runAutoInstall(
                false, "", Locale.US, Collections.emptySet(),
                0L, 1000L, () -> { },
                () -> markedDone.set(true),
                (tag, done) -> { downloadRequested.set(true); done.accept(true); },
                () -> appliedSystemDefault.set(true),
                () -> null,
                (tag, ok, err) -> callbackCalled.set(true));

        assertNull(started);
        assertFalse(downloadRequested.get());
        assertFalse(appliedSystemDefault.get());
        assertFalse(callbackCalled.get());
        assertTrue(markedDone.get());
    }

    @Test
    public void firstRunUnsupportedLocaleFallsBackToEnglishWithoutDownloadOrError() {
        AtomicBoolean markedDone = new AtomicBoolean(false);
        AtomicBoolean downloadRequested = new AtomicBoolean(false);
        AtomicBoolean callbackCalled = new AtomicBoolean(false);

        String started = M3Lang.runAutoInstall(
                false, "", Locale.forLanguageTag("sw-KE"), Collections.emptySet(),
                0L, 1000L, () -> { },
                () -> markedDone.set(true),
                (tag, done) -> { downloadRequested.set(true); done.accept(true); },
                () -> { },
                () -> null,
                (tag, ok, err) -> callbackCalled.set(true));

        assertNull(started);
        assertFalse(downloadRequested.get());
        assertFalse(callbackCalled.get());
        assertTrue(markedDone.get());
    }

    @Test
    public void firstRunNonEnglishLocaleDownloadsAndSelectsSystemDefault() {
        AtomicBoolean markedDone = new AtomicBoolean(false);
        AtomicBoolean attemptRecorded = new AtomicBoolean(false);
        AtomicReference<String> downloadedTag = new AtomicReference<>();
        AtomicReference<String> savedSelection = new AtomicReference<>("unset");
        AtomicBoolean callbackOk = new AtomicBoolean(false);
        Set<String> installed = new HashSet<>();

        String started = M3Lang.runAutoInstall(
                false, "", Locale.JAPAN, installed,
                0L, 1000L, () -> attemptRecorded.set(true),
                () -> markedDone.set(true),
                (tag, done) -> {
                    downloadedTag.set(tag);
                    installed.add(tag);
                    done.accept(true);
                },
                () -> savedSelection.set(""),
                () -> null,
                (tag, ok, err) -> {
                    assertEquals("ja", tag);
                    assertNull(err);
                    callbackOk.set(ok);
                });

        assertEquals("ja", started);
        assertEquals("ja", downloadedTag.get());
        assertTrue(attemptRecorded.get());
        assertTrue(markedDone.get());
        assertEquals("", savedSelection.get());
        assertTrue(callbackOk.get());
        // Saved selection "" (System default) resolves to the installed system locale on subsequent launches
        assertEquals("ja", M3Lang.resolveTag(savedSelection.get(), Locale.JAPAN, installed));
    }

    @Test
    public void firstRunDownloadFailureStaysEnglishAndAllowsRetryAfter24Hours() {
        AtomicBoolean markedDone = new AtomicBoolean(false);
        AtomicBoolean appliedSystemDefault = new AtomicBoolean(false);
        AtomicBoolean attemptRecorded = new AtomicBoolean(false);
        AtomicReference<String> failedTag = new AtomicReference<>();
        AtomicBoolean callbackOk = new AtomicBoolean(true);
        Set<String> installed = new HashSet<>();

        long t0 = 1_700_000_000_000L;
        String started = M3Lang.runAutoInstall(
                false, "", Locale.forLanguageTag("pt-BR"), installed,
                0L, t0, () -> attemptRecorded.set(true),
                () -> markedDone.set(true),
                (tag, done) -> done.accept(false),
                () -> appliedSystemDefault.set(true),
                () -> null,
                (tag, ok, err) -> {
                    failedTag.set(tag);
                    callbackOk.set(ok);
                });

        assertEquals("pt-BR", started);
        assertEquals("pt-BR", failedTag.get());
        assertTrue(attemptRecorded.get());
        assertFalse(callbackOk.get());
        assertFalse(markedDone.get());
        assertFalse(appliedSystemDefault.get());
        // Stays on built-in English while pack is not installed
        assertEquals("en", M3Lang.resolveTag("", Locale.forLanguageTag("pt-BR"), installed));

        // Throttled inside 24h window
        AtomicBoolean retriedEarly = new AtomicBoolean(false);
        assertNull(M3Lang.runAutoInstall(
                false, "", Locale.forLanguageTag("pt-BR"), installed,
                t0, t0 + M3Lang.AUTO_RETRY_MS - 1L, () -> { },
                () -> { }, (t, d) -> retriedEarly.set(true), () -> { }, () -> null, null));
        assertFalse(retriedEarly.get());

        // Allowed again once 24h has elapsed
        AtomicBoolean retriedLater = new AtomicBoolean(false);
        assertEquals("pt-BR", M3Lang.runAutoInstall(
                false, "", Locale.forLanguageTag("pt-BR"), installed,
                t0, t0 + M3Lang.AUTO_RETRY_MS, () -> { },
                () -> { }, (t, d) -> retriedLater.set(true), () -> { }, () -> null, null));
        assertTrue(retriedLater.get());
    }

    @Test
    public void firstRunSkippedWhenAlreadyDoneOrInstalledOrExplicitlyChosen() {
        AtomicBoolean downloadRequested = new AtomicBoolean(false);
        assertNull(M3Lang.runAutoInstall(
                true, "", Locale.JAPAN, Collections.emptySet(),
                0L, 1000L, () -> { },
                () -> { }, (t, d) -> downloadRequested.set(true), () -> { }, () -> null, null));
        assertNull(M3Lang.runAutoInstall(
                false, "", Locale.JAPAN, Collections.singleton("ja"),
                0L, 1000L, () -> { },
                () -> { }, (t, d) -> downloadRequested.set(true), () -> { }, () -> null, null));
        assertNull(M3Lang.runAutoInstall(
                false, "en", Locale.JAPAN, Collections.emptySet(),
                0L, 1000L, () -> { },
                () -> { }, (t, d) -> downloadRequested.set(true), () -> { }, () -> null, null));
        assertFalse(downloadRequested.get());
    }

    @Test
    public void selectedSystemDefaultResolvesToDeviceLocaleWhenInstalled() {
        Set<String> jaOnly = Collections.singleton("ja");
        Set<String> ptBrOnly = Collections.singleton("pt-BR");
        Set<String> both = new HashSet<>(Arrays.asList("ja", "fr"));

        assertEquals("ja", M3Lang.resolveTag("", Locale.JAPAN, jaOnly));
        assertEquals("pt-BR", M3Lang.resolveTag("", Locale.forLanguageTag("pt-BR"), ptBrOnly));
        assertEquals("en", M3Lang.resolveTag("", Locale.JAPAN, Collections.emptySet()));
        assertEquals("en", M3Lang.resolveTag("", Locale.US, jaOnly));
        assertEquals("fr", M3Lang.resolveTag("fr", Locale.JAPAN, both));
    }

    @Test
    public void staleV1PackTriggersAutoDownloadWhileV2OrBundledSkips() {
        // 1. Stale v1 pack on disk (no bundled asset) does NOT satisfy already-installed -> downloads v2
        Set<String> staleOnly = M3Lang.filterUpToDateTags(
                Collections.singleton("de"),
                tag -> M3Lang.effectivePackVersion(1, 0));
        assertTrue(staleOnly.isEmpty());
        AtomicBoolean downloadedV2 = new AtomicBoolean(false);
        assertEquals("de", M3Lang.runAutoInstall(
                false, "", Locale.GERMANY, staleOnly,
                0L, 1000L, () -> { },
                () -> { }, (t, d) -> { downloadedV2.set(true); d.accept(true); }, () -> { }, () -> null, null));
        assertTrue(downloadedV2.get());

        // 2. v2 pack on disk DOES satisfy already-installed -> skips and marks done
        Set<String> v2OnDisk = M3Lang.filterUpToDateTags(
                Collections.singleton("de"),
                tag -> M3Lang.effectivePackVersion(2, 0));
        assertTrue(v2OnDisk.contains("de"));
        AtomicBoolean skippedV2 = new AtomicBoolean(true);
        AtomicBoolean markedDoneV2 = new AtomicBoolean(false);
        assertNull(M3Lang.runAutoInstall(
                false, "", Locale.GERMANY, v2OnDisk,
                0L, 1000L, () -> { },
                () -> markedDoneV2.set(true), (t, d) -> skippedV2.set(false), () -> { }, () -> null, null));
        assertTrue(skippedV2.get());
        assertTrue(markedDoneV2.get());

        // 3. Bundled asset with version >= 2 counts as installed
        Set<String> bundledV2 = M3Lang.filterUpToDateTags(
                Collections.singleton("ja"),
                tag -> M3Lang.effectivePackVersion(0, 2));
        assertTrue(bundledV2.contains("ja"));

        // 4. Stale v1 pack on disk whose bundled counterpart is v2 counts as installed (max wins)
        Set<String> staleWithBundledV2 = M3Lang.filterUpToDateTags(
                Collections.singleton("ja"),
                tag -> M3Lang.effectivePackVersion(1, 2));
        assertTrue(staleWithBundledV2.contains("ja"));
        AtomicBoolean skippedBundled = new AtomicBoolean(true);
        assertNull(M3Lang.runAutoInstall(
                false, "", Locale.JAPAN, staleWithBundledV2,
                0L, 1000L, () -> { },
                () -> { }, (t, d) -> skippedBundled.set(false), () -> { }, () -> null, null));
        assertTrue(skippedBundled.get());
    }
}
