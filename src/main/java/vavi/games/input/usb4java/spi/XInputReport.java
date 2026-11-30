/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.games.input.usb4java.spi;

import net.java.games.input.Component;


/**
 * Codec for the standard 20-byte Xbox 360 / XInput USB protocol
 * (USB interface class 0xFF, subclass 0x5D, protocol 0x01).
 *
 * <p>Input report layout (20 bytes):
 * <ul>
 *   <li>Byte 0: message type ({@code 0x00} = input report)</li>
 *   <li>Byte 1: packet length ({@code 0x14} = 20)</li>
 *   <li>Byte 2: D-Pad Up/Down/Left/Right, Start, Back, L3, R3</li>
 *   <li>Byte 3: LB, RB, Guide, (unused), A, B, X, Y</li>
 *   <li>Byte 4: Left Trigger (0..255)</li>
 *   <li>Byte 5: Right Trigger (0..255)</li>
 *   <li>Bytes 6-7: Left Stick X (signed 16-bit LE)</li>
 *   <li>Bytes 8-9: Left Stick Y (signed 16-bit LE, positive = up)</li>
 *   <li>Bytes 10-11: Right Stick X (signed 16-bit LE)</li>
 *   <li>Bytes 12-13: Right Stick Y (signed 16-bit LE, positive = up)</li>
 *   <li>Bytes 14-19: reserved</li>
 * </ul>
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-30 nsano initial version <br>
 */
public final class XInputReport {

    /** USB vendor-specific class for XInput devices. */
    public static final int XINPUT_INTERFACE_CLASS = 0xFF;
    /** USB subclass for XInput devices. */
    public static final int XINPUT_INTERFACE_SUBCLASS = 0x5D;
    /** USB protocol for XInput controller interface. */
    public static final int XINPUT_INTERFACE_PROTOCOL = 0x01;

    /** Input report message type byte. */
    public static final int REPORT_TYPE_INPUT = 0x00;
    /** Standard XInput input report length in bytes. */
    public static final int INPUT_REPORT_LENGTH = 20;

    // Byte 2 button bitmasks
    public static final int BTN1_DPAD_UP    = 0x01;
    public static final int BTN1_DPAD_DOWN  = 0x02;
    public static final int BTN1_DPAD_LEFT  = 0x04;
    public static final int BTN1_DPAD_RIGHT = 0x08;
    public static final int BTN1_START      = 0x10;
    public static final int BTN1_BACK       = 0x20;
    public static final int BTN1_LEFT_THUMB = 0x40;
    public static final int BTN1_RIGHT_THUMB = 0x80;

    // Byte 3 button bitmasks
    public static final int BTN2_LB    = 0x01;
    public static final int BTN2_RB    = 0x02;
    public static final int BTN2_GUIDE = 0x04;
    public static final int BTN2_A     = 0x10;
    public static final int BTN2_B     = 0x20;
    public static final int BTN2_X     = 0x40;
    public static final int BTN2_Y     = 0x80;

    // Standard XInput LED patterns
    public static final int LED_OFF       = 0x00;
    public static final int LED_ALL_BLINK = 0x01;
    public static final int LED_1_ON      = 0x06;
    public static final int LED_2_ON      = 0x07;
    public static final int LED_3_ON      = 0x08;
    public static final int LED_4_ON      = 0x09;

    private final int buttons1;
    private final int buttons2;
    private final int leftTrigger;
    private final int rightTrigger;
    private final short leftStickX;
    private final short leftStickY;
    private final short rightStickX;
    private final short rightStickY;

    private XInputReport(int buttons1, int buttons2,
                         int leftTrigger, int rightTrigger,
                         short leftStickX, short leftStickY,
                         short rightStickX, short rightStickY) {
        this.buttons1 = buttons1;
        this.buttons2 = buttons2;
        this.leftTrigger = leftTrigger;
        this.rightTrigger = rightTrigger;
        this.leftStickX = leftStickX;
        this.leftStickY = leftStickY;
        this.rightStickX = rightStickX;
        this.rightStickY = rightStickY;
    }

    /** Neutral (all released / centered) report. */
    public static XInputReport neutral() {
        return new XInputReport(0, 0, 0, 0, (short) 0, (short) 0, (short) 0, (short) 0);
    }

    /**
     * Checks whether the given raw USB interrupt-IN packet is a valid 20-byte XInput input report.
     */
    public static boolean isInputReport(byte[] data, int length) {
        return data != null
                && length >= INPUT_REPORT_LENGTH
                && (data[0] & 0xFF) == REPORT_TYPE_INPUT
                && (data[1] & 0xFF) == INPUT_REPORT_LENGTH;
    }

    /**
     * Parses a 20-byte XInput input report.
     *
     * @throws IllegalArgumentException if {@code data} is not a valid XInput input report
     */
    public static XInputReport parse(byte[] data, int length) {
        if (!isInputReport(data, length)) {
            throw new IllegalArgumentException("Invalid XInput input report (length=" + length + ")");
        }
        int b1 = data[2] & 0xFF;
        int b2 = data[3] & 0xFF;
        int lt = data[4] & 0xFF;
        int rt = data[5] & 0xFF;
        short lx = readShortLE(data, 6);
        short ly = readShortLE(data, 8);
        short rx = readShortLE(data, 10);
        short ry = readShortLE(data, 12);
        return new XInputReport(b1, b2, lt, rt, lx, ly, rx, ry);
    }

    private static short readShortLE(byte[] data, int offset) {
        return (short) ((data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8));
    }

    /** Converts the 4 D-Pad bits in byte 2 into a JInput {@link Component.POV} float value. */
    public float getPov() {
        boolean up    = (buttons1 & BTN1_DPAD_UP) != 0;
        boolean down  = (buttons1 & BTN1_DPAD_DOWN) != 0;
        boolean left  = (buttons1 & BTN1_DPAD_LEFT) != 0;
        boolean right = (buttons1 & BTN1_DPAD_RIGHT) != 0;

        if (up && !down) {
            if (left && !right) return Component.POV.UP_LEFT;
            if (right && !left) return Component.POV.UP_RIGHT;
            return Component.POV.UP;
        }
        if (down && !up) {
            if (left && !right) return Component.POV.DOWN_LEFT;
            if (right && !left) return Component.POV.DOWN_RIGHT;
            return Component.POV.DOWN;
        }
        if (left && !right) return Component.POV.LEFT;
        if (right && !left) return Component.POV.RIGHT;
        return Component.POV.OFF;
    }

    public float getButton1(int mask) {
        return (buttons1 & mask) != 0 ? 1.0f : 0.0f;
    }

    public float getButton2(int mask) {
        return (buttons2 & mask) != 0 ? 1.0f : 0.0f;
    }

    /** Left trigger normalized to {@code [0.0, 1.0]}. */
    public float getLeftTrigger() {
        return leftTrigger / 255.0f;
    }

    /** Right trigger normalized to {@code [0.0, 1.0]}. */
    public float getRightTrigger() {
        return rightTrigger / 255.0f;
    }

    /** Left stick X normalized to {@code [-1.0, 1.0]} (right positive). */
    public float getLeftStickX() {
        return normalizeAxis(leftStickX, false);
    }

    /** Left stick Y normalized to {@code [-1.0, 1.0]} (JInput convention: up negative, down positive). */
    public float getLeftStickY() {
        return normalizeAxis(leftStickY, true);
    }

    /** Right stick X normalized to {@code [-1.0, 1.0]} (right positive). */
    public float getRightStickX() {
        return normalizeAxis(rightStickX, false);
    }

    /** Right stick Y normalized to {@code [-1.0, 1.0]} (JInput convention: up negative, down positive). */
    public float getRightStickY() {
        return normalizeAxis(rightStickY, true);
    }

    private static float normalizeAxis(short raw, boolean invert) {
        float v = raw < 0 ? raw / 32768.0f : raw / 32767.0f;
        if (invert) {
            v = -v;
        }
        if (v == -0.0f) {
            return 0.0f;
        }
        return Math.max(-1.0f, Math.min(1.0f, v));
    }

    /**
     * Builds the 8-byte XInput rumble output report.
     *
     * @param leftMotor  low-frequency (heavy) motor intensity in {@code [0.0, 1.0]}
     * @param rightMotor high-frequency (light) motor intensity in {@code [0.0, 1.0]}
     */
    public static byte[] buildRumblePacket(float leftMotor, float rightMotor) {
        int left = Math.round(Math.max(0.0f, Math.min(1.0f, leftMotor)) * 255.0f);
        int right = Math.round(Math.max(0.0f, Math.min(1.0f, rightMotor)) * 255.0f);
        return new byte[] {
            0x00, 0x08, 0x00, (byte) left, (byte) right, 0x00, 0x00, 0x00
        };
    }

    /**
     * Builds the 3-byte XInput LED control output report.
     *
     * @param pattern LED pattern byte (e.g. {@link #LED_1_ON})
     */
    public static byte[] buildLedPacket(int pattern) {
        return new byte[] {
            0x01, 0x03, (byte) (pattern & 0xFF)
        };
    }
}
