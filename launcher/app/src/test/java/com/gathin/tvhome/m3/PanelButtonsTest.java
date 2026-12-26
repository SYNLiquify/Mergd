package com.gathin.tvhome.m3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class PanelButtonsTest {
    @Test
    public void nothingSavedIsTheUsualOrder() {
        assertEquals(PanelButtons.ALL, PanelButtons.order(""));
        assertTrue(PanelButtons.hidden("").isEmpty());
    }

    @Test
    public void savedOrderComesFirstAndNothingIsLostOrInvented() {
        // Updated to match commit d58b28e's slider-migration contract: legacy saved orders
        // without sliders have volume and dimmer prepended before the saved order.
        List<String> got = PanelButtons.order("off,gone,sound,off");
        assertEquals(Arrays.asList(PanelButtons.VOLUME, PanelButtons.DIMMER_ID, "off", "sound", "network"),
                got.subList(0, 5));
        assertEquals(PanelButtons.ALL.size(), got.size());
        assertEquals(new java.util.HashSet<>(PanelButtons.ALL), new java.util.HashSet<>(got));
        assertTrue(PanelButtons.hidden("gone,sound").equals(java.util.Collections.singleton("sound")));
    }

    @Test
    public void movingSkipsButtonsThisTvDoesNotHave() {
        // Use index-relative lookups against PanelButtons.ALL so future prepended items
        // (such as d58b28e's volume/dimmer sliders) do not break position assertions.
        int networkIdx = PanelButtons.ALL.indexOf("network");
        int bluetoothIdx = PanelButtons.ALL.indexOf("bluetooth");
        int soundIdx = PanelButtons.ALL.indexOf("sound");
        List<String> shown = Arrays.asList("network", "sound", "off");
        List<String> got = PanelButtons.move(PanelButtons.ALL, shown, "network", 1);
        assertEquals("sound", got.get(networkIdx));
        assertEquals("network", got.get(soundIdx));
        assertEquals("bluetooth", got.get(bluetoothIdx));
        assertEquals(PanelButtons.ALL, PanelButtons.move(PanelButtons.ALL, shown, "network", -1));
        assertEquals(PanelButtons.ALL, PanelButtons.move(PanelButtons.ALL, shown, "off", 1));
    }
}
