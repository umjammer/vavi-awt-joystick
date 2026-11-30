/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.games.input.usb4java.spi;

import java.util.ArrayDeque;
import java.util.Deque;

import net.java.games.input.Event;
import net.java.games.input.InputEvent;
import net.java.games.input.usb.HidInputEvent;


/**
 * {@link InputEvent} fired by {@link Usb4JavaController} when an XInput USB report arrives.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-30 nsano initial version <br>
 */
public class Usb4JavaInputEvent extends InputEvent implements HidInputEvent {

    private final byte[] data;
    private final Deque<Event> events;

    public Usb4JavaInputEvent(Object source, byte[] data, Deque<Event> events) {
        super(source);
        this.data = data.clone();
        this.events = new ArrayDeque<>(events);
    }

    @Override
    public byte[] getData() {
        return data.clone();
    }

    @Override
    public boolean getNextEvent(Event event) {
        Event next = events.poll();
        if (next == null) {
            return false;
        }
        event.set(next);
        return true;
    }
}
