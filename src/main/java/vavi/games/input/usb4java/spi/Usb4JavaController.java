/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.games.input.usb4java.spi;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import net.java.games.input.Controller;
import net.java.games.input.Event;
import net.java.games.input.PollingController;
import net.java.games.input.usb.HidController;
import net.java.games.input.usb.HidReportType;
import org.usb4java.Device;
import org.usb4java.DeviceHandle;
import org.usb4java.LibUsb;
import org.usb4java.LibUsbException;
import vavi.games.input.usb4java.spi.Usb4JavaRumbler.XInputOutput;

import static java.lang.System.getLogger;


/**
 * JInput {@link PollingController} and {@link HidController} backed by libusb ({@code usb4java})
 * for Xbox 360 / XInput USB gamepads (interface class {@code 0xFF}, subclass {@code 0x5D}, protocol {@code 0x01}),
 * such as the HORI Fighting Commander OCTA ({@code 0x0f0d:0x0164}).
 *
 * <p>Supports both JInput polling ({@link #poll()} + {@link #getEventQueue()}) and
 * event-driven listening ({@link #addInputEventListener} + {@link #open()}).
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-30 nsano initial version <br>
 */
public class Usb4JavaController extends PollingController implements HidController {

    private static final Logger logger = getLogger(Usb4JavaController.class.getName());

    private static final long READ_TIMEOUT_MS = 100L;
    private static final long WRITE_TIMEOUT_MS = 1000L;
    private static final int MAX_PENDING_EVENTS = 256;

    private final Device device;
    private final int vendorId;
    private final int productId;
    private final int interfaceNumber;
    private final byte endpointIn;
    private final byte endpointOut;
    private final int maxPacketSizeIn;
    private final Usb4JavaComponent[] xinputComponents;
    private final Usb4JavaRumbler leftMotorRumbler;
    private final Usb4JavaRumbler rightMotorRumbler;
    private final Usb4JavaRumbler ledRumbler;

    private DeviceHandle handle;
    private boolean kernelDriverDetached;
    private volatile boolean running;
    private Thread readerThread;
    private boolean deviceUnreffed;

    private final Queue<Event> pendingEvents = new ConcurrentLinkedQueue<>();

    /**
     * Creates a new XInput USB controller.
     * The caller must have already incremented {@code device}'s reference count via {@link LibUsb#refDevice(Device)}.
     */
    protected Usb4JavaController(String name,
                                 Device device,
                                 int vendorId,
                                 int productId,
                                 int interfaceNumber,
                                 byte endpointIn,
                                 byte endpointOut,
                                 int maxPacketSizeIn) {
        this(name, device, vendorId, productId, interfaceNumber, endpointIn, endpointOut, maxPacketSizeIn,
                Usb4JavaComponent.createStandardXInputComponents(),
                new Usb4JavaRumbler[] {
                    new Usb4JavaRumbler(XInputOutput.LEFT_MOTOR),
                    new Usb4JavaRumbler(XInputOutput.RIGHT_MOTOR),
                    new Usb4JavaRumbler(XInputOutput.LED)
                });
    }

    private Usb4JavaController(String name,
                               Device device,
                               int vendorId,
                               int productId,
                               int interfaceNumber,
                               byte endpointIn,
                               byte endpointOut,
                               int maxPacketSizeIn,
                               Usb4JavaComponent[] components,
                               Usb4JavaRumbler[] rumblers) {
        super(name, components, new Controller[0], rumblers);
        this.device = device;
        this.vendorId = vendorId & 0xFFFF;
        this.productId = productId & 0xFFFF;
        this.interfaceNumber = interfaceNumber;
        this.endpointIn = endpointIn;
        this.endpointOut = endpointOut;
        this.maxPacketSizeIn = Math.max(maxPacketSizeIn, XInputReport.INPUT_REPORT_LENGTH);
        this.xinputComponents = components;
        this.leftMotorRumbler = rumblers[0];
        this.rightMotorRumbler = rumblers[1];
        this.ledRumbler = rumblers[2];
        setEventQueueSize(Math.max(EVENT_QUEUE_DEPTH, components.length * 2));
    }

    /** Returns the underlying libusb {@link Device}. */
    public Device getDevice() {
        return device;
    }

    @Override
    public int getVendorId() {
        return vendorId;
    }

    @Override
    public int getProductId() {
        return productId;
    }

    @Override
    public Type getType() {
        return Type.GAMEPAD;
    }

    @Override
    public PortType getPortType() {
        return PortType.USB;
    }

    @Override
    public synchronized void open() throws IOException {
        if (isOpen()) {
            return;
        }
        if (deviceUnreffed) {
            throw new IOException("Controller device has already been released");
        }

        DeviceHandle h = new DeviceHandle();
        int res = LibUsb.open(device, h);
        if (res != LibUsb.SUCCESS) {
            throw new IOException("Unable to open USB device " + formatId() + ": " + LibUsb.strError(res),
                    new LibUsbException(res));
        }

        boolean claimed = false;
        try {
            int kernelActive = LibUsb.kernelDriverActive(h, interfaceNumber);
            if (kernelActive == 1) {
                int detachRes = LibUsb.detachKernelDriver(h, interfaceNumber);
                if (detachRes == LibUsb.SUCCESS) {
                    kernelDriverDetached = true;
                } else {
                    logger.log(Level.DEBUG, "detachKernelDriver(" + interfaceNumber + ") returned " + LibUsb.strError(detachRes));
                }
            }

            res = LibUsb.claimInterface(h, interfaceNumber);
            if (res != LibUsb.SUCCESS) {
                throw new IOException("Unable to claim USB interface " + interfaceNumber + " on " + formatId()
                        + ": " + LibUsb.strError(res), new LibUsbException(res));
            }
            claimed = true;
            this.handle = h;
            super.open();

            // Initialize controller LED to Player 1 ON (also wakes some XInput devices)
            if (endpointOut != 0) {
                try {
                    sendOutputPacket(XInputReport.buildLedPacket(XInputReport.LED_1_ON));
                } catch (IOException e) {
                    logger.log(Level.DEBUG, "Initial LED packet failed (non-fatal): " + e.getMessage());
                }
            }

            running = true;
            readerThread = new Thread(this::readLoop, "usb4java-xinput-" + formatId());
            readerThread.setDaemon(true);
            readerThread.start();
        } catch (IOException | RuntimeException e) {
            if (claimed) {
                LibUsb.releaseInterface(h, interfaceNumber);
            }
            if (kernelDriverDetached) {
                LibUsb.attachKernelDriver(h, interfaceNumber);
                kernelDriverDetached = false;
            }
            LibUsb.close(h);
            this.handle = null;
            throw e;
        }
    }

    @Override
    public synchronized void close() throws IOException {
        if (!isOpen() && handle == null) {
            return;
        }
        running = false;
        Thread t = readerThread;
        readerThread = null;
        if (t != null && t != Thread.currentThread()) {
            t.interrupt();
            try {
                t.join(READ_TIMEOUT_MS * 5);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        DeviceHandle h = handle;
        handle = null;
        if (h != null) {
            int relRes = LibUsb.releaseInterface(h, interfaceNumber);
            if (relRes != LibUsb.SUCCESS && relRes != LibUsb.ERROR_NO_DEVICE) {
                logger.log(Level.DEBUG, "releaseInterface(" + interfaceNumber + "): " + LibUsb.strError(relRes));
            }
            if (kernelDriverDetached) {
                LibUsb.attachKernelDriver(h, interfaceNumber);
                kernelDriverDetached = false;
            }
            LibUsb.close(h);
        }
        pendingEvents.clear();
        if (isOpen()) {
            super.close();
        }
    }

    /** Releases the native {@link Device} reference when the environment plugin closes. */
    synchronized void dispose() {
        try {
            close();
        } catch (IOException e) {
            logger.log(Level.DEBUG, "Error closing controller during dispose: " + e.getMessage());
        }
        if (!deviceUnreffed) {
            deviceUnreffed = true;
            LibUsb.unrefDevice(device);
        }
    }

    private void readLoop() {
        ByteBuffer buffer = ByteBuffer.allocateDirect(maxPacketSizeIn);
        IntBuffer transferred = IntBuffer.allocate(1);

        while (running) {
            DeviceHandle h = this.handle;
            if (h == null) {
                break;
            }
            buffer.clear();
            transferred.clear();
            int res = LibUsb.interruptTransfer(h, endpointIn, buffer, transferred, READ_TIMEOUT_MS);
            if (res == LibUsb.SUCCESS) {
                int len = transferred.get(0);
                if (len > 0) {
                    byte[] raw = new byte[len];
                    buffer.rewind();
                    buffer.get(raw, 0, len);
                    handleInputPacket(raw, len);
                }
            } else if (res == LibUsb.ERROR_TIMEOUT) {
                // Normal idle timeout
            } else if (res == LibUsb.ERROR_NO_DEVICE || res == LibUsb.ERROR_NOT_FOUND || !running) {
                logger.log(Level.DEBUG, "Stopping XInput reader for " + formatId() + ": " + LibUsb.strError(res));
                break;
            } else {
                logger.log(Level.WARNING, "USB interrupt read error on " + formatId() + ": " + LibUsb.strError(res));
                try {
                    Thread.sleep(50L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    /**
     * Parses a raw USB interrupt-IN packet, updates component values, enqueues polling events,
     * and dispatches an {@link Usb4JavaInputEvent} to listeners.
     */
    void handleInputPacket(byte[] raw, int length) {
        if (!XInputReport.isInputReport(raw, length)) {
            logger.log(Level.TRACE, () -> "Ignoring non-input XInput packet (len=" + length + ")");
            return;
        }

        XInputReport report = XInputReport.parse(raw, length);
        boolean fillAll = Boolean.getBoolean("net.java.games.input.InputEvent.fillAll");
        long nanos = System.nanoTime();
        Deque<Event> packetEvents = new ArrayDeque<>();

        for (Usb4JavaComponent comp : xinputComponents) {
            float prev = comp.getCurrentValue();
            float next = comp.extract(report);
            if (fillAll || Float.compare(prev, next) != 0) {
                Event ev = new Event();
                ev.set(comp, next, nanos);
                packetEvents.offer(ev);

                // Bound the polling queue if nobody is polling
                while (pendingEvents.size() >= MAX_PENDING_EVENTS) {
                    pendingEvents.poll();
                }
                Event pollEv = new Event();
                pollEv.set(comp, next, nanos);
                pendingEvents.offer(pollEv);
            }
        }

        if (!packetEvents.isEmpty()) {
            fireOnInput(new Usb4JavaInputEvent(this, raw, packetEvents));
        }
    }

    @Override
    protected void pollDevice() throws IOException {
        if (!isOpen()) {
            open();
        }
    }

    @Override
    protected boolean getNextDeviceEvent(Event event) throws IOException {
        Event next = pendingEvents.poll();
        if (next == null) {
            return false;
        }
        event.set(next);
        return true;
    }

    /**
     * Sends an XInput rumble command to the controller.
     *
     * @param leftMotor  low-frequency motor intensity in {@code [0.0, 1.0]}
     * @param rightMotor high-frequency motor intensity in {@code [0.0, 1.0]}
     */
    public void setRumble(float leftMotor, float rightMotor) throws IOException {
        leftMotorRumbler.setValue(leftMotor);
        rightMotorRumbler.setValue(rightMotor);
        sendOutputPacket(XInputReport.buildRumblePacket(leftMotor, rightMotor));
    }

    /**
     * Sends an XInput LED pattern command to the controller (e.g. {@link XInputReport#LED_1_ON}).
     */
    public void setLed(int pattern) throws IOException {
        ledRumbler.setValue(pattern);
        sendOutputPacket(XInputReport.buildLedPacket(pattern));
    }

    @Override
    public void output(Report report) throws IOException {
        report.cascadeTo(getRumblers());
        sendOutputPacket(XInputReport.buildRumblePacket(leftMotorRumbler.getValue(), rightMotorRumbler.getValue()));
    }

    @Override
    public void writeReport(HidReportType type, int reportId, byte[] data) throws IOException {
        sendOutputPacket(data);
    }

    @Override
    public int readReport(HidReportType type, int reportId, byte[] data) throws IOException {
        if (!isOpen()) {
            open();
        }
        DeviceHandle h = this.handle;
        if (h == null) {
            throw new IOException("Controller is not open");
        }
        ByteBuffer buf = ByteBuffer.allocateDirect(data.length);
        IntBuffer transferred = IntBuffer.allocate(1);
        int res = LibUsb.interruptTransfer(h, endpointIn, buf, transferred, WRITE_TIMEOUT_MS);
        if (res != LibUsb.SUCCESS) {
            throw new IOException("USB interrupt read failed: " + LibUsb.strError(res), new LibUsbException(res));
        }
        int len = transferred.get(0);
        buf.rewind();
        buf.get(data, 0, Math.min(len, data.length));
        return len;
    }

    private synchronized void sendOutputPacket(byte[] packet) throws IOException {
        if (endpointOut == 0) {
            throw new IOException("No interrupt OUT endpoint on " + formatId());
        }
        if (!isOpen()) {
            open();
        }
        DeviceHandle h = this.handle;
        if (h == null) {
            throw new IOException("Controller is not open");
        }
        ByteBuffer buf = ByteBuffer.allocateDirect(packet.length);
        buf.put(packet).flip();
        IntBuffer transferred = IntBuffer.allocate(1);
        int res = LibUsb.interruptTransfer(h, endpointOut, buf, transferred, WRITE_TIMEOUT_MS);
        if (res != LibUsb.SUCCESS) {
            throw new IOException("USB interrupt write failed on " + formatId() + ": " + LibUsb.strError(res),
                    new LibUsbException(res));
        }
    }

    private String formatId() {
        return String.format("%04x:%04x", vendorId, productId);
    }
}
