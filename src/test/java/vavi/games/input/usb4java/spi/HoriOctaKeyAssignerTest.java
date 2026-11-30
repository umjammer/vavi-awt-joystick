/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.games.input.usb4java.spi;

import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import vavi.games.input.usb4java.spi.HoriOctaKeyAssigner.ButtonSlot;
import vavi.games.input.usb4java.spi.HoriOctaKeyAssigner.KeyCode;
import vavi.util.Debug;

import static org.junit.jupiter.api.Assertions.*;


/**
 * Tests for {@link HoriOctaKeyAssigner}.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-30 nsano initial version <br>
 */
class HoriOctaKeyAssignerTest {

    @Test
    void testApplyPropertiesAndDecode() {
        byte[] base = new byte[HoriOctaKeyAssigner.PROFILE_LENGTH];
        // Preserve an arbitrary D-pad sensitivity byte in the UP slot (offset 58 + 5)
        base[ButtonSlot.UP.offset() + 1] = 0x02; // DeadEnabled
        base[ButtonSlot.UP.offset() + 5] = 0x42;

        Properties props = new Properties();
        props.setProperty("profile", "1");
        props.setProperty("name", "FightPad");
        props.setProperty("A", "B");
        props.setProperty("B", "A");
        props.setProperty("L1", "RT");
        props.setProperty("R3", "NC");
        props.setProperty("UP", "UP");

        byte[] updated = HoriOctaKeyAssigner.applyPropertiesToProfile(base, props);
        assertEquals("FightPad", HoriOctaKeyAssigner.getProfileName(updated));

        Map<ButtonSlot, KeyCode> decoded = HoriOctaKeyAssigner.decodeKeyMappings(updated);
        assertEquals(KeyCode.B, decoded.get(ButtonSlot.A));
        assertEquals(KeyCode.A, decoded.get(ButtonSlot.B));
        assertEquals(KeyCode.RT, decoded.get(ButtonSlot.LB));
        assertEquals(KeyCode.NC, decoded.get(ButtonSlot.R3));
        assertEquals(KeyCode.UP, decoded.get(ButtonSlot.UP));

        // Verify DeadEnabled flag and dead_rang byte were preserved
        assertEquals(0x06, updated[ButtonSlot.UP.offset() + 1] & 0xFF);
        assertEquals(0x42, updated[ButtonSlot.UP.offset() + 5] & 0xFF);
    }

    @Test
    void testBuildWriteProfilePayloads() {
        byte[] oldProfile = new byte[HoriOctaKeyAssigner.PROFILE_LENGTH];
        byte[] newProfile = oldProfile.clone();
        HoriOctaKeyAssigner.setButtonMapping(newProfile, ButtonSlot.A, KeyCode.X);

        List<byte[]> payloads = HoriOctaKeyAssigner.buildWriteProfilePayloads(2, oldProfile, newProfile);
        assertEquals(1, payloads.size());
        byte[] p = payloads.get(0);
        assertEquals(60, p[2]);
        assertEquals(HoriOctaKeyAssigner.CMD_WRITE_PROFILE, p[3]);
        assertEquals(2, p[4]); // profileIndex
        int offset = ((p[5] & 0xFF) << 8) | (p[6] & 0xFF);
        int len = p[7] & 0xFF;
        assertEquals(ButtonSlot.A.offset(), offset);
        assertEquals(9, len); // bytes 0..8 of the slot changed
        assertEquals(KeyCode.X.code(), p[8 + 8] & 0xFF);
    }

    @Test
    void testLoadPropertiesResource() throws Exception {
        Properties props = new Properties();
        try (InputStream is = getClass().getResourceAsStream("/hori-octa-keymap.properties")) {
            assertNotNull(is, "hori-octa-keymap.properties should exist on test classpath");
            props.load(is);
        }
        byte[] base = new byte[HoriOctaKeyAssigner.PROFILE_LENGTH];
        byte[] applied = HoriOctaKeyAssigner.applyPropertiesToProfile(base, props);
        Map<ButtonSlot, KeyCode> map = HoriOctaKeyAssigner.decodeKeyMappings(applied);
        assertEquals(KeyCode.A, map.get(ButtonSlot.A));
        assertEquals(KeyCode.RB, map.get(ButtonSlot.RB));
    }

    @Test
    @EnabledIfSystemProperty(named = "vavi.test", matches = "ide")
    void testReadCurrentProfile() throws Exception {
        try (HoriOctaKeyAssigner assigner = new HoriOctaKeyAssigner()) {
            assigner.enterConfigMode();
            try {
                String fw = assigner.readFirmwareVersion();
                int current = assigner.readCurrentProfileIndex();
                byte[] profile = assigner.readProfile(current);
                String name = HoriOctaKeyAssigner.getProfileName(profile);
                Map<ButtonSlot, KeyCode> map = HoriOctaKeyAssigner.decodeKeyMappings(profile);

Debug.println("OCTA FW=" + fw + ", currentProfile=" + current + ", name='" + name + "'");
                for (Map.Entry<ButtonSlot, KeyCode> e : map.entrySet()) {
Debug.println("  " + e.getKey() + " -> " + e.getValue());
                }

                assertFalse(fw.isEmpty(), "Expected non-empty firmware version");
                assertTrue(current >= 1 && current <= 4);
                assertEquals(HoriOctaKeyAssigner.PROFILE_LENGTH, profile.length);
            } finally {
                assigner.exitConfigMode();
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "vavi.test", matches = "ide")
    void testWriteAndVerifyPersistenceRoundTrip() throws Exception {
        int testProfile = 4;
        byte[] original;
        try (HoriOctaKeyAssigner assigner = new HoriOctaKeyAssigner()) {
            assigner.enterConfigMode();
            try {
                original = assigner.readProfile(testProfile);
                Properties swap = new Properties();
                swap.setProperty("A", "B");
                swap.setProperty("B", "A");
                byte[] modified = HoriOctaKeyAssigner.applyPropertiesToProfile(original, swap);
                assigner.writeProfile(testProfile, original, modified);
            } finally {
                assigner.exitConfigMode();
            }
        }

        // Re-enter Config Mode and verify persistence, then restore original profile
        try (HoriOctaKeyAssigner assigner = new HoriOctaKeyAssigner()) {
            assigner.enterConfigMode();
            try {
                byte[] readBack = assigner.readProfile(testProfile);
                Map<ButtonSlot, KeyCode> map = HoriOctaKeyAssigner.decodeKeyMappings(readBack);
Debug.println("Profile " + testProfile + " after reconnect: A->" + map.get(ButtonSlot.A) + ", B->" + map.get(ButtonSlot.B));
                assertEquals(KeyCode.B, map.get(ButtonSlot.A));
                assertEquals(KeyCode.A, map.get(ButtonSlot.B));

                // Restore original profile
                assigner.writeProfile(testProfile, readBack, original);
            } finally {
                assigner.exitConfigMode();
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "vavi.test", matches = "ide")
    void testApplyKeyMapFromProperties() throws Exception {
        Properties props = new Properties();
        try (InputStream is = getClass().getResourceAsStream("/hori-octa-keymap.properties")) {
            assertNotNull(is);
            props.load(is);
        }
        try (HoriOctaKeyAssigner assigner = new HoriOctaKeyAssigner()) {
            assigner.applyKeyMap(props);
        }
    }
}
