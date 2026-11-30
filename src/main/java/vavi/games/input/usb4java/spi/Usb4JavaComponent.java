/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.games.input.usb4java.spi;

import java.io.IOException;
import java.util.function.Function;

import net.java.games.input.Component;
import net.java.games.input.PollingComponent;


/**
 * A JInput {@link Component} backed by a field of an {@link XInputReport}.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-30 nsano initial version <br>
 */
public class Usb4JavaComponent extends PollingComponent {

    private final Function<XInputReport, Float> extractor;
    private volatile float value;

    /**
     * Creates a component with the given display name, JInput identifier, and value extractor.
     */
    protected Usb4JavaComponent(String name, Identifier id, Function<XInputReport, Float> extractor) {
        super(name, id);
        this.extractor = extractor;
    }

    /**
     * Updates this component's value from the given report.
     *
     * @return the new value
     */
    float extract(XInputReport report) {
        float newValue = extractor.apply(report);
        this.value = newValue;
        return newValue;
    }

    /** Returns the current cached value without polling USB. */
    float getCurrentValue() {
        return value;
    }

    @Override
    protected float poll() throws IOException {
        return value;
    }

    @Override
    public boolean isRelative() {
        return false;
    }

    /**
     * Creates the standard set of 18 XInput gamepad components:
     * D-Pad (POV), 11 digital buttons, 2 triggers, and 4 analog stick axes.
     */
    static Usb4JavaComponent[] createStandardXInputComponents() {
        return new Usb4JavaComponent[] {
            // D-Pad (POV)
            new Usb4JavaComponent("D-Pad", Identifier.Axis.POV, XInputReport::getPov),

            // Face buttons
            new Usb4JavaComponent("A", Identifier.Button.A, r -> r.getButton2(XInputReport.BTN2_A)),
            new Usb4JavaComponent("B", Identifier.Button.B, r -> r.getButton2(XInputReport.BTN2_B)),
            new Usb4JavaComponent("X", Identifier.Button.X, r -> r.getButton2(XInputReport.BTN2_X)),
            new Usb4JavaComponent("Y", Identifier.Button.Y, r -> r.getButton2(XInputReport.BTN2_Y)),

            // Shoulder buttons
            new Usb4JavaComponent("LB", Identifier.Button.LEFT_THUMB, r -> r.getButton2(XInputReport.BTN2_LB)),
            new Usb4JavaComponent("RB", Identifier.Button.RIGHT_THUMB, r -> r.getButton2(XInputReport.BTN2_RB)),

            // Menu / system buttons
            new Usb4JavaComponent("Back", Identifier.Button.SELECT, r -> r.getButton1(XInputReport.BTN1_BACK)),
            new Usb4JavaComponent("Start", Identifier.Button.START, r -> r.getButton1(XInputReport.BTN1_START)),
            new Usb4JavaComponent("Guide", Identifier.Button.MODE, r -> r.getButton2(XInputReport.BTN2_GUIDE)),

            // Stick clicks
            new Usb4JavaComponent("L3", Identifier.Button.LEFT_THUMB3, r -> r.getButton1(XInputReport.BTN1_LEFT_THUMB)),
            new Usb4JavaComponent("R3", Identifier.Button.RIGHT_THUMB3, r -> r.getButton1(XInputReport.BTN1_RIGHT_THUMB)),

            // Analog triggers
            new Usb4JavaComponent("Left Trigger", Identifier.Axis.Z, XInputReport::getLeftTrigger),
            new Usb4JavaComponent("Right Trigger", Identifier.Axis.RZ, XInputReport::getRightTrigger),

            // Analog sticks
            new Usb4JavaComponent("Left Stick X", Identifier.Axis.X, XInputReport::getLeftStickX),
            new Usb4JavaComponent("Left Stick Y", Identifier.Axis.Y, XInputReport::getLeftStickY),
            new Usb4JavaComponent("Right Stick X", Identifier.Axis.RX, XInputReport::getRightStickX),
            new Usb4JavaComponent("Right Stick Y", Identifier.Axis.RY, XInputReport::getRightStickY),
        };
    }
}
