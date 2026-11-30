/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.games.input.usb4java.spi;

import java.io.Closeable;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.List;

import net.java.games.input.ControllerListenerSupport;
import net.java.games.input.usb.HidControllerEnvironment;
import org.usb4java.ConfigDescriptor;
import org.usb4java.Context;
import org.usb4java.Device;
import org.usb4java.DeviceDescriptor;
import org.usb4java.DeviceHandle;
import org.usb4java.DeviceList;
import org.usb4java.EndpointDescriptor;
import org.usb4java.Interface;
import org.usb4java.InterfaceDescriptor;
import org.usb4java.LibUsb;

import static java.lang.System.getLogger;


/**
 * JInput {@link net.java.games.input.ControllerEnvironment} SPI implementation using {@code usb4java} (libusb)
 * to discover and control Xbox 360 / XInput USB gamepads directly without a macOS HID driver.
 *
 * <p>Automatically detects any USB device exposing an XInput controller interface
 * ({@code bInterfaceClass = 0xFF}, {@code bInterfaceSubClass = 0x5D}, {@code bInterfaceProtocol = 0x01}),
 * including the HORI Fighting Commander OCTA ({@code 0x0f0d:0x0164}).
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-30 nsano initial version <br>
 */
public final class Usb4JavaEnvironmentPlugin extends ControllerListenerSupport
        implements HidControllerEnvironment, Closeable {

    private static final Logger logger = getLogger(Usb4JavaEnvironmentPlugin.class.getName());

    private Context context;
    private boolean supported;
    private List<Usb4JavaController> controllers;

    public Usb4JavaEnvironmentPlugin() {
        try {
            Context ctx = new Context();
            int res = LibUsb.init(ctx);
            if (res == LibUsb.SUCCESS) {
                this.context = ctx;
                this.supported = true;
            } else {
                logger.log(Level.WARNING, "LibUsb.init failed: " + LibUsb.strError(res));
                this.supported = false;
            }
        } catch (Throwable t) {
            logger.log(Level.WARNING, "Unable to initialize usb4java: " + t.getMessage(), t);
            this.supported = false;
        }
    }

    @Override
    public boolean isSupported() {
        return supported;
    }

    private synchronized void enumerate() {
        controllers = new ArrayList<>();
        if (!supported || context == null) {
            return;
        }

        DeviceList list = new DeviceList();
        int count = LibUsb.getDeviceList(context, list);
        if (count < 0) {
            logger.log(Level.WARNING, "LibUsb.getDeviceList failed: " + LibUsb.strError(count));
            return;
        }

        try {
            for (Device device : list) {
                Usb4JavaController controller = probeXInputDevice(device);
                if (controller != null) {
                    controllers.add(controller);
                    logger.log(Level.DEBUG, String.format("Found XInput USB controller: %s (%04x:%04x)",
                            controller.getName(), controller.getVendorId(), controller.getProductId()));
                }
            }
        } finally {
            LibUsb.freeDeviceList(list, true);
        }
    }

    private static Usb4JavaController probeXInputDevice(Device device) {
        DeviceDescriptor devDesc = new DeviceDescriptor();
        if (LibUsb.getDeviceDescriptor(device, devDesc) != LibUsb.SUCCESS) {
            return null;
        }

        int numConfigs = devDesc.bNumConfigurations() & 0xFF;
        for (int c = 0; c < numConfigs; c++) {
            ConfigDescriptor cfg = new ConfigDescriptor();
            if (LibUsb.getConfigDescriptor(device, (byte) c, cfg) != LibUsb.SUCCESS) {
                continue;
            }
            try {
                for (Interface iface : cfg.iface()) {
                    for (InterfaceDescriptor alt : iface.altsetting()) {
                        int cls = alt.bInterfaceClass() & 0xFF;
                        int sub = alt.bInterfaceSubClass() & 0xFF;
                        int proto = alt.bInterfaceProtocol() & 0xFF;
                        if (cls == XInputReport.XINPUT_INTERFACE_CLASS
                                && sub == XInputReport.XINPUT_INTERFACE_SUBCLASS
                                && proto == XInputReport.XINPUT_INTERFACE_PROTOCOL) {
                            byte epIn = 0;
                            byte epOut = 0;
                            int maxPacketIn = XInputReport.INPUT_REPORT_LENGTH;
                            for (EndpointDescriptor ep : alt.endpoint()) {
                                byte addr = ep.bEndpointAddress();
                                if ((addr & 0x80) != 0) {
                                    epIn = addr;
                                    maxPacketIn = ep.wMaxPacketSize() & 0xFFFF;
                                } else {
                                    epOut = addr;
                                }
                            }
                            if (epIn != 0) {
                                int vid = devDesc.idVendor() & 0xFFFF;
                                int pid = devDesc.idProduct() & 0xFFFF;
                                String name = readProductName(device, devDesc, vid, pid);
                                LibUsb.refDevice(device);
                                return new Usb4JavaController(
                                        name,
                                        device,
                                        vid,
                                        pid,
                                        alt.bInterfaceNumber() & 0xFF,
                                        epIn,
                                        epOut,
                                        maxPacketIn);
                            }
                        }
                    }
                }
            } finally {
                LibUsb.freeConfigDescriptor(cfg);
            }
        }
        return null;
    }

    private static String readProductName(Device device, DeviceDescriptor devDesc, int vid, int pid) {
        DeviceHandle handle = new DeviceHandle();
        if (LibUsb.open(device, handle) == LibUsb.SUCCESS) {
            try {
                String product = LibUsb.getStringDescriptor(handle, devDesc.iProduct());
                if (product != null && !product.isBlank()) {
                    return product.trim();
                }
            } finally {
                LibUsb.close(handle);
            }
        }
        return String.format("XInput USB Controller (%04x:%04x)", vid, pid);
    }

    @Override
    public synchronized Usb4JavaController[] getControllers() {
        if (controllers == null) {
            enumerate();
        }
        return controllers.toArray(Usb4JavaController[]::new);
    }

    @Override
    public Usb4JavaController getController(int mid, int pid) {
        for (Usb4JavaController controller : getControllers()) {
            if (controller.getVendorId() == (mid & 0xFFFF) && controller.getProductId() == (pid & 0xFFFF)) {
                return controller;
            }
        }
        throw new IllegalArgumentException(String.format("no device (mid=0x%04x, pid=0x%04x)", mid & 0xFFFF, pid & 0xFFFF));
    }

    @Override
    public synchronized void close() {
        if (controllers != null) {
            for (Usb4JavaController controller : controllers) {
                controller.dispose();
            }
            controllers.clear();
            controllers = null;
        }
        if (context != null) {
            LibUsb.exit(context);
            context = null;
            supported = false;
        }
    }
}
