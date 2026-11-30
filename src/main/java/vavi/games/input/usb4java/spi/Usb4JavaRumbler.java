/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.games.input.usb4java.spi;

import net.java.games.input.Component.Identifier;
import net.java.games.input.Rumbler;


/**
 * Rumbler / output channel for an XInput USB controller (left/right motors and LED).
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-30 nsano initial version <br>
 */
public class Usb4JavaRumbler implements Rumbler {

    /** Output identifiers for XInput controllers. */
    public enum XInputOutput implements Identifier {
        LEFT_MOTOR("Left Motor"),
        RIGHT_MOTOR("Right Motor"),
        LED("LED");

        private final String name;

        XInputOutput(String name) {
            this.name = name;
        }

        @Override
        public String getName() {
            return name;
        }
    }

    private final XInputOutput identifier;
    private float value;

    public Usb4JavaRumbler(XInputOutput identifier) {
        this.identifier = identifier;
    }

    @Override
    public void setValue(float value) {
        this.value = value;
    }

    public float getValue() {
        return value;
    }

    @Override
    public String getOutputName() {
        return identifier.getName();
    }

    @Override
    public Identifier getOutputIdentifier() {
        return identifier;
    }

    @Override
    public String toString() {
        return getOutputName();
    }
}
