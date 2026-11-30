/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.games.input.usb4java.spi;

import java.io.Closeable;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.hid4java.HidDevice;
import org.hid4java.HidDevices;
import org.hid4java.HidSpecification;
import org.usb4java.Context;
import org.usb4java.Device;
import org.usb4java.DeviceDescriptor;
import org.usb4java.DeviceHandle;
import org.usb4java.DeviceList;
import org.usb4java.LibUsb;
import org.usb4java.LibUsbException;

import static java.lang.System.getLogger;


/**
 * Persistent hardware key assigner for the HORI Fighting Commander OCTA (SPF-023, {@code 0x0f0d:0x0164}).
 *
 * <p>Protocol overview (reverse-engineered from HORI Device Manager):
 * <ol>
 *   <li>In PC MODE ({@code 0x0f0d:0x0164}), send a 4-step XInput rumble knock sequence
 *       ({@code 0x33, 0x19, 0x33, 0x7F} on both motors) to interrupt OUT endpoint {@code 0x03}.</li>
 *   <li>The controller re-enumerates in Config Mode as HID device {@code 0x0f0d:0x021A}
 *       (vendor usage page {@code 0xFF00}).</li>
 *   <li>64-byte HID Output Reports with Report ID {@code 0x0F} ({@code 15}) and prefix {@code [0, 0, 60, cmd, ...]}
 *       read/write the 431-byte persistent profile stored in device flash/EEPROM.
 *       Responses arrive on Report ID {@code 0x10} ({@code 16}).</li>
 *   <li>Sending {@code ExitProfileConfig} ({@code cmd = 2}) commits and re-enumerates the device
 *       back to normal PC MODE ({@code 0x0f0d:0x0164}).</li>
 * </ol>
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-30 nsano initial version <br>
 */
public class HoriOctaKeyAssigner implements Closeable {

    private static final Logger logger = getLogger(HoriOctaKeyAssigner.class.getName());

    public static final int HORI_VID = 0x0f0d;
    public static final int OCTA_PC_PID = 0x0164;
    public static final int OCTA_CONFIG_PID = 0x021a;
    public static final int CONFIG_USAGE_PAGE = 0xfff0;

    public static final int PROFILE_LENGTH = 431;
    public static final int NAME_LENGTH = 32;
    public static final int MAPPING_SECTION_OFFSET = 58;
    public static final int MAPPING_SLOT_LENGTH = 14;
    public static final int MAX_CHUNK_SIZE = 55;

    static final int REPORT_ID_OUT = 15; // 0x0F
    static final int REPORT_ID_IN = 16;  // 0x10

    // Protocol command IDs (byte 4 of 64-byte HID report)
    static final int CMD_ENTER_CONFIG = 1;
    static final int CMD_EXIT_CONFIG = 2;
    static final int CMD_WRITE_PROFILE = 3;
    static final int CMD_READ_PROFILE = 4;
    static final int CMD_READ_PROFILE_ACK = 5;
    static final int CMD_ACK = 6;
    static final int CMD_SWITCH_PROFILE = 7;
    static final int CMD_WRITE_EEPROM = 8;
    static final int CMD_READ_FW_VERSION = 9;
    static final int CMD_READ_FW_VERSION_ACK = 10;
    static final int CMD_READ_CURRENT_PROFILE = 11;
    static final int CMD_READ_CURRENT_PROFILE_ACK = 12;

    // XInput rumble knock sequence (high bytes of [13311, 6655, 13311, 32767])
    private static final int[] RUMBLE_KNOCK = {0x33, 0x19, 0x33, 0x7F};

    /**
     * HORI profile key function codes ({@code PROFILE_INDEX_*}).
     */
    public enum KeyCode {
        UP(1, "UP"),
        DOWN(2, "DOWN", "UNDER"),
        LEFT(3, "LEFT"),
        RIGHT(4, "RIGHT"),
        LB(5, "LB", "L1"),
        RB(6, "RB", "R1"),
        L3(7, "L3", "LSB"),
        R3(8, "R3", "RSB"),
        FL1(9, "FL1"),
        FL2(10, "FL2"),
        FR1(11, "FR1"),
        FR2(12, "FR2"),
        LT(13, "LT", "L2"),
        RT(14, "RT", "R2"),
        A(15, "A", "CRO", "CROSS"),
        B(16, "B", "CIR", "CIRCLE"),
        X(17, "X", "SQU", "SQUARE"),
        Y(18, "Y", "TRI", "TRIANGLE"),
        LEFT_PEDAL(19, "LEFTPEDAL", "LPEDAL"),
        RIGHT_PEDAL(20, "RIGHTPEDAL", "RPEDAL"),
        PS(21, "PS", "GUIDE", "HOME"),
        BACK(22, "BACK", "SEL", "SELECT", "SHARE"),
        START(23, "START", "STA", "OPTION", "OPTIONS"),
        TOUCHPAD(24, "TOUCHPAD", "CAMERA"),
        NC(255, "NC", "NONE", "DISABLED", "OFF");

        private final int code;
        private final String[] aliases;

        KeyCode(int code, String... aliases) {
            this.code = code;
            this.aliases = aliases;
        }

        public int code() {
            return code;
        }

        public static KeyCode fromCode(int code) {
            for (KeyCode k : values()) {
                if (k.code == (code & 0xFF)) {
                    return k;
                }
            }
            return null;
        }

        public static KeyCode parse(String name) {
            String norm = name.trim().toUpperCase(Locale.ROOT);
            for (KeyCode k : values()) {
                for (String alias : k.aliases) {
                    if (alias.equals(norm)) {
                        return k;
                    }
                }
            }
            throw new IllegalArgumentException("Unknown HORI key name: '" + name + "'");
        }
    }

    /**
     * Physical button slots in the 431-byte profile (in exact binary order starting at offset 58).
     */
    public enum ButtonSlot {
        UP(0, KeyCode.UP),
        DOWN(1, KeyCode.DOWN),
        LEFT(2, KeyCode.LEFT),
        RIGHT(3, KeyCode.RIGHT),
        LB(4, KeyCode.LB),
        RB(5, KeyCode.RB),
        L3(6, KeyCode.L3),
        R3(7, KeyCode.R3),
        FL1(8, KeyCode.FL1),
        FL2(9, KeyCode.FL2),
        FR1(10, KeyCode.FR1),
        FR2(11, KeyCode.FR2),
        LT(12, KeyCode.LT),
        RT(13, KeyCode.RT),
        A(14, KeyCode.A),
        B(15, KeyCode.B),
        X(16, KeyCode.X),
        Y(17, KeyCode.Y),
        LEFT_PEDAL(18, KeyCode.LEFT_PEDAL),
        RIGHT_PEDAL(19, KeyCode.RIGHT_PEDAL),
        PS(20, KeyCode.PS),
        BACK(21, KeyCode.BACK),
        START(22, KeyCode.START),
        TOUCHPAD(23, KeyCode.TOUCHPAD);

        private final int slotIndex;
        private final KeyCode defaultKey;

        ButtonSlot(int slotIndex, KeyCode defaultKey) {
            this.slotIndex = slotIndex;
            this.defaultKey = defaultKey;
        }

        /** Byte offset of this 14-byte slot within the 431-byte profile. */
        public int offset() {
            return MAPPING_SECTION_OFFSET + slotIndex * MAPPING_SLOT_LENGTH;
        }

        public KeyCode defaultKey() {
            return defaultKey;
        }

        public static ButtonSlot parse(String name) {
            KeyCode kc = KeyCode.parse(name);
            for (ButtonSlot slot : values()) {
                if (slot.defaultKey == kc) {
                    return slot;
                }
            }
            throw new IllegalArgumentException("Not a mappable physical button slot: '" + name + "'");
        }
    }

    private HidDevices hidDevices;
    private HidDevice hidDevice;
    private final BlockingQueue<byte[]> rxQueue = new LinkedBlockingQueue<>();

    /**
     * Switches the OCTA from PC MODE ({@code 0x0f0d:0x0164}) into Config Mode ({@code 0x0f0d:0x021A})
     * if needed, and opens the Config Mode HID interface ({@code 0xFF00}).
     */
    public void enterConfigMode() throws IOException, InterruptedException {
        Context ctx = new Context();
        int res = LibUsb.init(ctx);
        if (res != LibUsb.SUCCESS) {
            throw new IOException("LibUsb.init failed: " + LibUsb.strError(res), new LibUsbException(res));
        }

        try {
            Device configDev = findUsbDevice(ctx, HORI_VID, OCTA_CONFIG_PID);
            if (configDev == null) {
                Device xinputDev = findUsbDevice(ctx, HORI_VID, OCTA_PC_PID);
                if (xinputDev == null) {
                    throw new IOException("HORI Fighting Commander OCTA (0f0d:0164 or 0f0d:021a) not found");
                }
                logger.log(Level.DEBUG, "Found OCTA in PC MODE (0f0d:0164); sending XInput rumble knock");
                try {
                    sendRumbleKnock(xinputDev);
                } finally {
                    LibUsb.unrefDevice(xinputDev);
                }
                for (int i = 0; i < 50; i++) {
                    Thread.sleep(100);
                    configDev = findUsbDevice(ctx, HORI_VID, OCTA_CONFIG_PID);
                    if (configDev != null) {
                        break;
                    }
                }
            }
            if (configDev == null) {
                throw new IOException("HORI OCTA did not enter Config Mode (0f0d:021a)");
            }
            LibUsb.unrefDevice(configDev);
        } finally {
            LibUsb.exit(ctx);
        }

        // Allow macOS IOHIDManager to enumerate the newly attached HID interface
        Thread.sleep(400);

        HidSpecification spec = new HidSpecification();
        spec.setAutoStart(false);
        spec.setAutoShutdown(false);
        spec.setScanMode(HidSpecification.ScanMode.NO_SCAN);
        hidDevices = new HidDevices(spec);
        hidDevices.start();

        HidDevice found = null;
        for (int attempt = 0; attempt < 10 && found == null; attempt++) {
            for (HidDevice d : hidDevices.getHidDevices()) {
                if ((d.getVendorId() & 0xFFFF) == HORI_VID
                        && (d.getProductId() & 0xFFFF) == OCTA_CONFIG_PID
                        && (d.getUsagePage() & 0xFFFF) == CONFIG_USAGE_PAGE) {
                    found = d;
                    break;
                }
            }
            if (found == null) {
                Thread.sleep(200);
                hidDevices.scan();
            }
        }
        if (found == null) {
            close();
            throw new IOException("Could not find OCTA Config Mode HID interface (0f0d:021a usagePage=0xFF00)");
        }

        this.hidDevice = found;
        this.hidDevice.addInputReportListener(e -> {
            int id = e.getReportId() & 0xFF;
            byte[] data = e.getReport();
            int len = e.getLength();
            if (id == REPORT_ID_IN || (len > 0 && (data[0] & 0xFF) == REPORT_ID_IN)) {
                byte[] norm;
                if (len > 0 && (data[0] & 0xFF) == REPORT_ID_IN) {
                    norm = Arrays.copyOf(data, len);
                } else {
                    norm = new byte[len + 1];
                    norm[0] = (byte) id;
                    System.arraycopy(data, 0, norm, 1, len);
                }
                rxQueue.offer(norm);
            }
        });
        this.hidDevice.open();
        // Send initial HeartBeat ([15, 0xAA, 0x55, 0x5A, 0xA5]) as HORI Device Manager does on connect
        writeHidPayload(new byte[] {(byte) 0xAA, 0x55, 0x5A, (byte) 0xA5});
        Thread.sleep(50);
    }

    /**
     * Reads the controller firmware version string (e.g. {@code "1.4.0"}).
     */
    public String readFirmwareVersion() throws IOException, InterruptedException {
        byte[] resp = sendAndExpect(new byte[] {0, 0, 60, CMD_READ_FW_VERSION}, CMD_READ_FW_VERSION_ACK);
        if (resp.length < 13) {
            return "";
        }
        return new String(resp, 5, 8, StandardCharsets.US_ASCII).replace("\0", "").trim();
    }

    /**
     * Reads the currently active profile index ({@code 1..4}).
     */
    public int readCurrentProfileIndex() throws IOException, InterruptedException {
        byte[] resp = sendAndExpect(new byte[] {0, 0, 60, CMD_READ_CURRENT_PROFILE}, CMD_READ_CURRENT_PROFILE_ACK);
        int idx = resp[5] & 0xFF;
        return (idx >= 1 && idx <= 4) ? idx : 1;
    }

    /**
     * Reads the complete 431-byte profile for {@code profileIndex} ({@code 1..4}).
     */
    public byte[] readProfile(int profileIndex) throws IOException, InterruptedException {
        validateProfileIndex(profileIndex);
        byte[] profile = new byte[PROFILE_LENGTH];
        int remaining = PROFILE_LENGTH;
        for (int chunk = 0; remaining > 0; chunk++) {
            int offset = chunk * MAX_CHUNK_SIZE;
            int len = Math.min(MAX_CHUNK_SIZE, remaining);
            byte[] resp = sendAndExpect(new byte[] {
                0, 0, 60, CMD_READ_PROFILE,
                (byte) profileIndex,
                (byte) (offset >> 8),
                (byte) (offset & 0xFF),
                (byte) len
            }, CMD_READ_PROFILE_ACK);
            if (resp.length < 9 + len) {
                throw new IOException("Truncated ReadProfileAck at offset " + offset + " (len=" + resp.length + ")");
            }
            System.arraycopy(resp, 9, profile, offset, len);
            remaining -= len;
        }
        return profile;
    }

    /**
     * Writes modified profile bytes persistently to {@code profileIndex} ({@code 1..4}).
     */
    public void writeProfile(int profileIndex, byte[] oldProfile, byte[] newProfile)
            throws IOException, InterruptedException {
        validateProfileIndex(profileIndex);
        List<byte[]> packets = buildWriteProfilePayloads(profileIndex, oldProfile, newProfile);
        if (packets.isEmpty()) {
            logger.log(Level.DEBUG, "Profile " + profileIndex + " unchanged; skipping write");
            return;
        }
        for (byte[] payload : packets) {
            sendAndExpect(payload, CMD_ACK);
        }
    }

    /**
     * Switches the active profile on the device ({@code 1..4}).
     */
    public void switchProfile(int profileIndex) throws IOException, InterruptedException {
        validateProfileIndex(profileIndex);
        sendAndExpect(new byte[] {0, 0, 60, CMD_SWITCH_PROFILE, (byte) profileIndex}, CMD_ACK);
    }

    /**
     * Exits Config Mode so the OCTA re-enumerates back to PC MODE ({@code 0x0f0d:0x0164}).
     */
    public void exitConfigMode() throws IOException, InterruptedException {
        if (hidDevice != null && hidDevice.isOpen()) {
            writeHidPayload(new byte[] {0, 0, 60, CMD_EXIT_CONFIG});
        }
        close();

        // Wait briefly for PC MODE (0f0d:0164) to return
        Context ctx = new Context();
        if (LibUsb.init(ctx) == LibUsb.SUCCESS) {
            try {
                for (int i = 0; i < 30; i++) {
                    Thread.sleep(100);
                    Device back = findUsbDevice(ctx, HORI_VID, OCTA_PC_PID);
                    if (back != null) {
                        LibUsb.unrefDevice(back);
                        break;
                    }
                }
            } finally {
                LibUsb.exit(ctx);
            }
        }
    }

    @Override
    public void close() {
        HidDevice dev = this.hidDevice;
        this.hidDevice = null;
        HidDevices devs = this.hidDevices;
        this.hidDevices = null;
        if (dev != null || devs != null) {
            Thread closer = new Thread(() -> {
                if (dev != null) {
                    try {
                        if (dev.isOpen()) {
                            dev.close();
                        }
                    } catch (IOException e) {
                        logger.log(Level.DEBUG, "Error closing HID device: " + e.getMessage());
                    }
                }
                if (devs != null) {
                    devs.shutdown();
                }
            }, "hori-hid-close");
            closer.setDaemon(true);
            closer.start();
            try {
                closer.join(1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Convenience method: enters Config Mode, reads the target profile (from {@code profile} property
     * or the currently active profile), applies the keymap from {@code props}, writes it persistently
     * to the controller, and exits Config Mode back to PC MODE.
     */
    public void applyKeyMap(Properties props) throws IOException, InterruptedException {
        enterConfigMode();
        try {
            int profileIndex = props.containsKey("profile")
                    ? Integer.parseInt(props.getProperty("profile").trim())
                    : readCurrentProfileIndex();
            byte[] oldProfile = readProfile(profileIndex);
            byte[] newProfile = applyPropertiesToProfile(oldProfile, props);
            writeProfile(profileIndex, oldProfile, newProfile);
        } finally {
            exitConfigMode();
        }
    }

    // ---- Pure profile codec helpers (unit-testable without hardware) ----

    /** Extracts the UTF-8 profile name from bytes {@code 0..31}. */
    public static String getProfileName(byte[] profile) {
        return new String(profile, 0, NAME_LENGTH, StandardCharsets.UTF_8).replace("\0", "").trim();
    }

    /** Sets the UTF-8 profile name in bytes {@code 0..31}. */
    public static void setProfileName(byte[] profile, String name) {
        Arrays.fill(profile, 0, NAME_LENGTH, (byte) 0);
        byte[] bytes = name.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(bytes, 0, profile, 0, Math.min(bytes.length, NAME_LENGTH));
    }

    /** Decodes all 24 button slot assignments from a 431-byte profile. */
    public static Map<ButtonSlot, KeyCode> decodeKeyMappings(byte[] profile) {
        if (profile.length < PROFILE_LENGTH) {
            throw new IllegalArgumentException("Profile must be " + PROFILE_LENGTH + " bytes");
        }
        Map<ButtonSlot, KeyCode> map = new LinkedHashMap<>();
        for (ButtonSlot slot : ButtonSlot.values()) {
            int off = slot.offset();
            int mapVal = profile[off + 8] & 0xFF;
            KeyCode assigned = (mapVal > 0) ? KeyCode.fromCode(mapVal) : slot.defaultKey();
            map.put(slot, assigned != null ? assigned : slot.defaultKey());
        }
        return map;
    }

    /**
     * Returns a copy of {@code baseProfile} with button mappings (and optional {@code name})
     * updated from {@code props}. All non-mapping bytes (e.g. D-pad sensitivity, stick config)
     * are preserved intact.
     */
    public static byte[] applyPropertiesToProfile(byte[] baseProfile, Properties props) {
        if (baseProfile.length != PROFILE_LENGTH) {
            throw new IllegalArgumentException("Profile must be " + PROFILE_LENGTH + " bytes");
        }
        byte[] updated = baseProfile.clone();

        String name = props.getProperty("name");
        if (name != null && !name.isBlank()) {
            setProfileName(updated, name.trim());
        }

        for (String key : props.stringPropertyNames()) {
            if (key.equalsIgnoreCase("profile") || key.equalsIgnoreCase("name")) {
                continue;
            }
            ButtonSlot slot = ButtonSlot.parse(key);
            KeyCode target = KeyCode.parse(props.getProperty(key));
            setButtonMapping(updated, slot, target);
        }
        return updated;
    }

    /** Updates a single 14-byte button slot inside a 431-byte profile buffer. */
    public static void setButtonMapping(byte[] profile, ButtonSlot slot, KeyCode target) {
        int off = slot.offset();
        profile[off] = 1; // Index = 1
        // Preserve DeadEnabled / TurboEnabled / LinearEnabled bits, set MappingEnabled (bit 2 = 0x04)
        profile[off + 1] = (byte) ((profile[off + 1] & 0xFF) | 0x04);
        profile[off + 7] = 1; // map_index = 1
        profile[off + 8] = (byte) (target.code() & 0xFF);
    }

    /**
     * Builds the list of {@code WriteProfile} ({@code cmd = 3}) HID payloads (without Report ID byte)
     * covering the minimal changed byte range between {@code oldProfile} and {@code newProfile}.
     */
    static List<byte[]> buildWriteProfilePayloads(int profileIndex, byte[] oldProfile, byte[] newProfile) {
        if (oldProfile.length != PROFILE_LENGTH || newProfile.length != PROFILE_LENGTH) {
            throw new IllegalArgumentException("Profiles must be " + PROFILE_LENGTH + " bytes");
        }
        int start = -1;
        int end = -1;
        for (int i = 0; i < PROFILE_LENGTH; i++) {
            if (oldProfile[i] != newProfile[i]) {
                if (start < 0) start = i;
                end = i;
            }
        }
        List<byte[]> payloads = new ArrayList<>();
        if (start < 0) {
            return payloads;
        }
        int remaining = end - start + 1;
        int pos = start;
        while (remaining > 0) {
            int len = Math.min(MAX_CHUNK_SIZE, remaining);
            byte[] payload = new byte[63]; // Report ID 15 is passed separately to HidDevice.write
            payload[0] = 0;
            payload[1] = 0;
            payload[2] = 60;
            payload[3] = CMD_WRITE_PROFILE;
            payload[4] = (byte) profileIndex;
            payload[5] = (byte) (pos >> 8);
            payload[6] = (byte) (pos & 0xFF);
            payload[7] = (byte) len;
            System.arraycopy(newProfile, pos, payload, 8, len);
            payloads.add(payload);
            pos += len;
            remaining -= len;
        }
        return payloads;
    }

    // ---- Low-level USB / HID helpers ----

    private void writeHidPayload(byte[] payload) throws IOException {
        byte[] buf = new byte[63];
        System.arraycopy(payload, 0, buf, 0, Math.min(payload.length, buf.length));
        int written = hidDevice.write(buf, buf.length, REPORT_ID_OUT);
        if (written < 0) {
            throw new IOException("HID write failed (returned " + written + ")");
        }
    }

    private byte[] sendAndExpect(byte[] payload, int expectedCmd) throws IOException, InterruptedException {
        rxQueue.clear();
        writeHidPayload(payload);
        long deadline = System.currentTimeMillis() + 2000L;
        while (System.currentTimeMillis() < deadline) {
            byte[] resp = rxQueue.poll(250, TimeUnit.MILLISECONDS);
            if (resp != null && resp.length >= 5) {
                int cmd = resp[4] & 0xFF;
                if (cmd == expectedCmd) {
                    return resp;
                }
                logger.log(Level.INFO, "Received unexpected HORI cmd=" + cmd + " (expected " + expectedCmd + ")");
            }
        }
        throw new IOException("Timed out waiting for HORI Config Mode response cmd=" + expectedCmd);
    }

    private static void sendRumbleKnock(Device dev) throws IOException, InterruptedException {
        DeviceHandle h = new DeviceHandle();
        int res = LibUsb.open(dev, h);
        if (res != LibUsb.SUCCESS) {
            throw new IOException("Unable to open 0f0d:0164: " + LibUsb.strError(res), new LibUsbException(res));
        }
        try {
            res = LibUsb.claimInterface(h, 0);
            if (res != LibUsb.SUCCESS) {
                throw new IOException("Unable to claim interface 0: " + LibUsb.strError(res), new LibUsbException(res));
            }
            try {
                for (int i = 0; i < RUMBLE_KNOCK.length; i++) {
                    byte v = (byte) RUMBLE_KNOCK[i];
                    sendUsbOut(h, (byte) 0x03, new byte[] {0x00, 0x08, 0x00, v, v, 0x00, 0x00, 0x00});
                    Thread.sleep(i == RUMBLE_KNOCK.length - 1 ? 5 : 15);
                    sendUsbOut(h, (byte) 0x03, new byte[] {0x00, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00});
                    Thread.sleep(5);
                }
            } finally {
                LibUsb.releaseInterface(h, 0);
            }
        } finally {
            LibUsb.close(h);
        }
    }

    private static void sendUsbOut(DeviceHandle h, byte epOut, byte[] data) throws IOException {
        ByteBuffer buf = ByteBuffer.allocateDirect(data.length);
        buf.put(data).flip();
        IntBuffer tx = IntBuffer.allocate(1);
        int res = LibUsb.interruptTransfer(h, epOut, buf, tx, 1000L);
        if (res != LibUsb.SUCCESS) {
            throw new IOException("USB interrupt write failed: " + LibUsb.strError(res), new LibUsbException(res));
        }
    }

    private static Device findUsbDevice(Context ctx, int vid, int pid) {
        DeviceList list = new DeviceList();
        int n = LibUsb.getDeviceList(ctx, list);
        if (n < 0) return null;
        Device found = null;
        try {
            for (Device d : list) {
                DeviceDescriptor desc = new DeviceDescriptor();
                if (LibUsb.getDeviceDescriptor(d, desc) == LibUsb.SUCCESS) {
                    if ((desc.idVendor() & 0xFFFF) == vid && (desc.idProduct() & 0xFFFF) == pid) {
                        found = d;
                        LibUsb.refDevice(found);
                        break;
                    }
                }
            }
        } finally {
            LibUsb.freeDeviceList(list, true);
        }
        return found;
    }

    private static void validateProfileIndex(int profileIndex) {
        if (profileIndex < 1 || profileIndex > 4) {
            throw new IllegalArgumentException("Profile index must be 1..4, got " + profileIndex);
        }
    }
}
