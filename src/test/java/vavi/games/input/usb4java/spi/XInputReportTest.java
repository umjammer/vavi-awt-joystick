/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.games.input.usb4java.spi;

import java.util.ArrayList;
import java.util.List;

import net.java.games.input.Component;
import net.java.games.input.Component.Identifier.Axis;
import net.java.games.input.Component.Identifier.Button;
import net.java.games.input.Event;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;


/**
 * Unit tests for {@link XInputReport} and {@link Usb4JavaController} packet handling.
 */
class XInputReportTest {

    @Test
    void testValidAndInvalidReports() {
        assertFalse(XInputReport.isInputReport(null, 20));
        assertFalse(XInputReport.isInputReport(new byte[19], 19));
        assertFalse(XInputReport.isInputReport(new byte[] {0x01, 0x14, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}, 20));
        assertFalse(XInputReport.isInputReport(new byte[] {0x00, 0x03, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}, 20));

        byte[] valid = new byte[20];
        valid[0] = 0x00;
        valid[1] = 0x14;
        assertTrue(XInputReport.isInputReport(valid, 20));

        assertThrows(IllegalArgumentException.class, () -> XInputReport.parse(new byte[3], 3));
    }

    @Test
    void testButtonsAndTriggers() {
        byte[] raw = new byte[20];
        raw[0] = 0x00;
        raw[1] = 0x14;
        raw[2] = (byte) (XInputReport.BTN1_START | XInputReport.BTN1_LEFT_THUMB);
        raw[3] = (byte) (XInputReport.BTN2_A | XInputReport.BTN2_Y | XInputReport.BTN2_RB);
        raw[4] = (byte) 0xFF; // LT full
        raw[5] = (byte) 0x80; // RT ~0.5

        XInputReport r = XInputReport.parse(raw, raw.length);
        assertEquals(1.0f, r.getButton1(XInputReport.BTN1_START));
        assertEquals(0.0f, r.getButton1(XInputReport.BTN1_BACK));
        assertEquals(1.0f, r.getButton1(XInputReport.BTN1_LEFT_THUMB));
        assertEquals(0.0f, r.getButton1(XInputReport.BTN1_RIGHT_THUMB));

        assertEquals(1.0f, r.getButton2(XInputReport.BTN2_A));
        assertEquals(0.0f, r.getButton2(XInputReport.BTN2_B));
        assertEquals(0.0f, r.getButton2(XInputReport.BTN2_X));
        assertEquals(1.0f, r.getButton2(XInputReport.BTN2_Y));
        assertEquals(0.0f, r.getButton2(XInputReport.BTN2_LB));
        assertEquals(1.0f, r.getButton2(XInputReport.BTN2_RB));
        assertEquals(0.0f, r.getButton2(XInputReport.BTN2_GUIDE));

        assertEquals(1.0f, r.getLeftTrigger(), 0.001f);
        assertEquals(128.0f / 255.0f, r.getRightTrigger(), 0.001f);
    }

    @Test
    void testPovDirections() {
        assertEquals(Component.POV.OFF, parseDpad(0).getPov());
        assertEquals(Component.POV.UP, parseDpad(XInputReport.BTN1_DPAD_UP).getPov());
        assertEquals(Component.POV.UP_RIGHT, parseDpad(XInputReport.BTN1_DPAD_UP | XInputReport.BTN1_DPAD_RIGHT).getPov());
        assertEquals(Component.POV.RIGHT, parseDpad(XInputReport.BTN1_DPAD_RIGHT).getPov());
        assertEquals(Component.POV.DOWN_RIGHT, parseDpad(XInputReport.BTN1_DPAD_DOWN | XInputReport.BTN1_DPAD_RIGHT).getPov());
        assertEquals(Component.POV.DOWN, parseDpad(XInputReport.BTN1_DPAD_DOWN).getPov());
        assertEquals(Component.POV.DOWN_LEFT, parseDpad(XInputReport.BTN1_DPAD_DOWN | XInputReport.BTN1_DPAD_LEFT).getPov());
        assertEquals(Component.POV.LEFT, parseDpad(XInputReport.BTN1_DPAD_LEFT).getPov());
        assertEquals(Component.POV.UP_LEFT, parseDpad(XInputReport.BTN1_DPAD_UP | XInputReport.BTN1_DPAD_LEFT).getPov());
        // Opposing directions cancel out
        assertEquals(Component.POV.OFF, parseDpad(XInputReport.BTN1_DPAD_UP | XInputReport.BTN1_DPAD_DOWN).getPov());
    }

    private static XInputReport parseDpad(int dpadMask) {
        byte[] raw = new byte[20];
        raw[0] = 0x00;
        raw[1] = 0x14;
        raw[2] = (byte) dpadMask;
        return XInputReport.parse(raw, raw.length);
    }

    @Test
    void testAnalogSticks() {
        byte[] raw = new byte[20];
        raw[0] = 0x00;
        raw[1] = 0x14;
        // LX = -32768 (0x8000 LE -> 0x00, 0x80) -> -1.0
        raw[6] = 0x00;
        raw[7] = (byte) 0x80;
        // LY = +32767 (0x7FFF LE -> 0xFF, 0x7F) -> -1.0 (inverted for JInput Y up)
        raw[8] = (byte) 0xFF;
        raw[9] = 0x7F;
        // RX = +32767 -> +1.0
        raw[10] = (byte) 0xFF;
        raw[11] = 0x7F;
        // RY = -32768 -> +1.0 (inverted for JInput Y down)
        raw[12] = 0x00;
        raw[13] = (byte) 0x80;

        XInputReport r = XInputReport.parse(raw, raw.length);
        assertEquals(-1.0f, r.getLeftStickX(), 0.0001f);
        assertEquals(-1.0f, r.getLeftStickY(), 0.0001f);
        assertEquals(1.0f, r.getRightStickX(), 0.0001f);
        assertEquals(1.0f, r.getRightStickY(), 0.0001f);
    }

    @Test
    void testOutputPackets() {
        assertArrayEquals(
                new byte[] {0x00, 0x08, 0x00, (byte) 0xFF, (byte) 0x80, 0x00, 0x00, 0x00},
                XInputReport.buildRumblePacket(1.0f, 128.0f / 255.0f));
        assertArrayEquals(
                new byte[] {0x01, 0x03, 0x06},
                XInputReport.buildLedPacket(XInputReport.LED_1_ON));
    }

    @Test
    void testControllerEventDispatch() {
        Usb4JavaController controller = new Usb4JavaController(
                "Mock HORI OCTA", null, 0x0f0d, 0x0164, 0, (byte) 0x84, (byte) 0x03, 32);

        List<String> received = new ArrayList<>();
        controller.addInputEventListener(inputEvent -> {
            Event ev = new Event();
            while (inputEvent.getNextEvent(ev)) {
                received.add(ev.getComponent().getIdentifier() + "=" + ev.getValue());
            }
        });

        byte[] pressAAndUp = new byte[20];
        pressAAndUp[0] = 0x00;
        pressAAndUp[1] = 0x14;
        pressAAndUp[2] = XInputReport.BTN1_DPAD_UP;
        pressAAndUp[3] = XInputReport.BTN2_A;
        controller.handleInputPacket(pressAAndUp, 20);

        assertEquals(2, received.size());
        assertTrue(received.contains(Axis.POV + "=" + Component.POV.UP));
        assertTrue(received.contains(Button.A + "=1.0"));
        assertEquals(1.0f, ((Usb4JavaComponent) controller.getComponent(Button.A)).getCurrentValue());
        assertEquals(Component.POV.UP, ((Usb4JavaComponent) controller.getComponent(Axis.POV)).getCurrentValue());

        // Sending the identical packet again should emit no change events (unless fillAll is set)
        received.clear();
        controller.handleInputPacket(pressAAndUp, 20);
        assertTrue(received.isEmpty());
    }
}
