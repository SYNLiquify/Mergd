package com.gathin.tvhome.m3;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;

/** Verifies the 15 folded M3Setup and M3Assistant UI-chrome keys exist and translate in ja.json. */
public class M3SetupLangTest {

    private static final String[] KEYS = {
            "A few questions and your TV is ready: where your shows come from, which apps have Live TV, and how the remote's Home button finds this screen. About two minutes.",
            "This TV has more than one. Continue watching, title pages and playback come from the one you pick. Press Left for Next.",
            "Continue watching, title pages and playback open in Nuvio. Nothing to do here.",
            "Continue watching, title pages and playback open in Nuvio, which isn't on this TV yet. Install the Google Play version, the one from Nuvio's GitHub, or a fork, then check again. Without it, the top of Home shows suggestions only.",
            "Which apps do you watch Live TV in? Each gets a card on the Live tab. Pick any number, or none, then press Left for Next.",
            "Your Xperience add-on picks the movies and shows on For you, and powers search. Paste your add-on's link: it ends in /manifest.json. Tip: the Google TV app on your phone has a keyboard, so you can paste it from there.",
            "Turn on \u201cM3 Home button\u201d in Accessibility. No developer mode. The TV's own home may flash for a moment at start-up, and some updates switch the helper off.",
            "Needs Developer options once, then USB debugging on. M3 Home asks the TV itself to make it Home (you press Allow) and switches debugging off again.",
            "The TV's own launcher still answers Home; the Home button helper (option A) can take it from there.",
            "Setup is done with it. Leaving debugging on lets anything on your network ask to control the TV.",
            "This TV only offers Wireless debugging with a pairing code, which M3 Home can't use. Use the Home button helper instead.",
            "Couldn't reach the TV's debugging. Turn on Developer options (Settings \u203a System \u203a About \u203a press Build seven times), then USB debugging, and try again.",
            "To change the top left button, hold OK on it. To run setup again, hold OK on the settings button.",
            "The Home button helper didn't start, so nothing was switched on. Turn on \u201cM3 Home button\u201d in Accessibility and try again.",
            "On this TV, turning off Google's launcher can break the remote's app buttons, so it stays on."
    };

    private static Map<String, String> loadPack(String name) throws Exception {
        File f = new File("src/main/lang/" + name);
        if (!f.isFile()) f = new File("app/src/main/lang/" + name);
        String json = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        return M3Lang.parseTranslations(new JSONObject(json));
    }

    @Test
    public void allFifteenSetupAndAssistantKeysTranslateInJapanese() throws Exception {
        Map<String, String> ja = loadPack("ja.json");
        java.lang.reflect.Field field = M3Lang.class.getDeclaredField("activeMap");
        field.setAccessible(true);
        Object prev = field.get(null);
        try {
            field.set(null, ja);
            for (String k : KEYS) {
                assertTrue("Missing key in ja.json: " + k, ja.containsKey(k));
                String tr = M3Lang.t(k);
                assertFalse("Empty translation for: " + k, tr == null || tr.isEmpty());
                assertFalse("Untranslated English returned for: " + k, k.equals(tr));
            }
        } finally {
            field.set(null, prev);
        }
    }
}
