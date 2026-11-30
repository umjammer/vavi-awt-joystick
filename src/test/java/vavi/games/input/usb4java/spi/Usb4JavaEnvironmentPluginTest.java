/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.games.input.usb4java.spi;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import net.java.games.input.Controller;
import net.java.games.input.ControllerEnvironment;
import net.java.games.input.Event;
import net.java.games.input.EventQueue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import vavi.util.Debug;

import static org.junit.jupiter.api.Assertions.*;


/**
 * Integration tests for {@link Usb4JavaEnvironmentPlugin} with a physical XInput USB gamepad
 * (e.g. HORI Fighting Commander OCTA {@code 0x0f0d:0x0164}).
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-30 nsano initial version <br>
 */
class Usb4JavaEnvironmentPluginTest {

    private static final int HORI_VID = 0x0f0d;
    private static final int HORI_OCTA_PID = 0x0164;

    @Test
    void testServiceRegistration() {
        ControllerEnvironment env = ControllerEnvironment.getEnvironmentByName("usb4java");
        assertNotNull(env);
        assertInstanceOf(Usb4JavaEnvironmentPlugin.class, env);
        assertTrue(env.isSupported());
        ((Usb4JavaEnvironmentPlugin) env).close();
    }

    @Test
    @EnabledIfSystemProperty(named = "vavi.test", matches = "ide")
    void testHoriOctaDiscoveryAndOpen() throws Exception {
        try (Usb4JavaEnvironmentPlugin env = new Usb4JavaEnvironmentPlugin()) {
            assertTrue(env.isSupported());
            Usb4JavaController[] controllers = env.getControllers();
            assertTrue(controllers.length > 0, "Expected at least one XInput USB controller");

            Usb4JavaController hori = env.getController(HORI_VID, HORI_OCTA_PID);
            assertNotNull(hori);
            assertEquals(Controller.Type.GAMEPAD, hori.getType());
            assertEquals(Controller.PortType.USB, hori.getPortType());
            assertEquals(18, hori.getComponents().length);
Debug.println("Found controller: " + hori.getName() + ", components=" + hori.getComponents().length);

            AtomicInteger eventCount = new AtomicInteger();
            hori.addInputEventListener(inputEvent -> {
                Event ev = new Event();
                while (inputEvent.getNextEvent(ev)) {
                    eventCount.incrementAndGet();
Debug.println("Event: " + ev.getComponent().getName() + " (" + ev.getComponent().getIdentifier() + ") = " + ev.getValue());
                }
            });

            hori.open();
            assertTrue(hori.isOpen());

            // Test LED control output
            hori.setLed(XInputReport.LED_1_ON);

            // Poll briefly to ensure polling loop works cleanly
            Event ev = new Event();
            for (int i = 0; i < 10; i++) {
                assertTrue(hori.poll());
                EventQueue q = hori.getEventQueue();
                while (q.getNextEvent(ev)) {
Debug.println("Polled: " + ev.getComponent().getName() + " = " + ev.getValue());
                }
                Thread.sleep(20);
            }

            hori.close();
            assertFalse(hori.isOpen());
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "vavi.test", matches = "ide")
    void testInteractiveMonitor() throws Exception {
        try (Usb4JavaEnvironmentPlugin env = new Usb4JavaEnvironmentPlugin()) {
            Usb4JavaController hori = env.getController(HORI_VID, HORI_OCTA_PID);
            hori.addInputEventListener(inputEvent -> {
                Event ev = new Event();
                while (inputEvent.getNextEvent(ev)) {
                    System.out.printf("%s (%s) = %.3f%n",
                            ev.getComponent().getName(), ev.getComponent().getIdentifier(), ev.getValue());
                }
            });
            hori.open();
            new CountDownLatch(1).await(30, TimeUnit.SECONDS);
            hori.close();
        }
    }
}
