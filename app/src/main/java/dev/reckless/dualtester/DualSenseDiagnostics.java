package dev.reckless.dualtester;

import android.hardware.usb.UsbDeviceConnection;

import java.nio.charset.Charset;
import java.util.Locale;

/**
 * Sony DualSense USB HID feature-report diagnostics.
 *
 * The command and usage layouts follow the open-source DualTester protocol
 * implementation. This class deliberately exposes only values decoded from
 * a complete controller response; missing/unsupported data is reported as such.
 */
public final class DualSenseDiagnostics {
    private static final int HID_GET_REPORT = 0xA1;
    private static final int HID_SET_REPORT = 0x21;
    private static final int HID_REPORT_TYPE_FEATURE = 0x03;
    private static final int REPORT_LENGTH = 64;
    private static final int REPORT_COMMAND = 0x80;
    private static final int REPORT_RESPONSE = 0x81;

    private DualSenseDiagnostics() { }

    public static String read(UsbDeviceConnection connection, int interfaceId, boolean edge) {
        StringBuilder out = new StringBuilder();
        out.append("CONTROLLER LIFETIME DATA\n");
        try {
            byte[] firmware = getFeature(connection, interfaceId, 0x20);
            if (firmware != null && firmware.length >= 30) {
                String build = ascii(firmware, 1, 19);
                long hardware = u32(firmware, 25);
                out.append("Firmware build: ").append(build.isEmpty() ? "Available" : build).append('\n');
                out.append(String.format(Locale.US, "Hardware code: 0x%08X\n", hardware));
            } else {
                out.append("Firmware details: Not available\n");
            }

            byte[] usage = command(connection, interfaceId, 0x70, 0x01, edge ? 6 : 4);
            if (usage == null || usage.length < 224) {
                out.append("\nUsage counters: Controller did not return a complete usage report.\n");
                out.append("Some firmware versions or connection states may not expose these counters.");
                return out.toString();
            }

            // The first byte is the usage block status byte. Offsets below match
            // the upstream parser, which starts its DataView immediately after it.
            int base = 1;
            long activeSeconds = time24(usage, base + 21);
            out.append("\nActive use: ").append(formatDuration(activeSeconds)).append('\n');

            long records = u32(usage, base + 17);
            if (records == 0xFFFFFFFFL) records = 0;
            else if (edge) records = Math.max(0, records - 0xEDF00000L);
            out.append("Saved usage records: ").append(records).append('\n');
            out.append("Charging time: ").append(formatDuration(time24(usage, base + 25))).append('\n');
            out.append("Haptic motor time: ").append(formatDuration(time24(usage, base + 29))).append('\n');
            out.append("Left trigger use: ").append(readCount(usage, base + 33)).append('\n');
            out.append("Right trigger use: ").append(readCount(usage, base + 37)).append('\n');
            out.append("Charge cycles: ").append(u16or8(usage, base + 41)).append('\n');
            out.append("Full charges: ").append(u16(usage, base + 60)).append('\n');
            out.append("USB connections: ").append(u16(usage, base + 66)).append('\n');
            out.append("Bluetooth connections: ").append(u16(usage, base + 68)).append('\n');

            out.append("\nBUTTON PRESS COUNTERS\n");
            if (edge) {
                appendCounter(out, usage, base, "D-pad up", 86);
                appendCounter(out, usage, base, "D-pad down", 90);
                appendCounter(out, usage, base, "D-pad left", 94);
                appendCounter(out, usage, base, "D-pad right", 98);
                appendCounter(out, usage, base, "Triangle", 102);
                appendCounter(out, usage, base, "Cross", 106);
                appendCounter(out, usage, base, "Square", 110);
                appendCounter(out, usage, base, "Circle", 114);
                appendCounter(out, usage, base, "L1", 118);
                appendCounter(out, usage, base, "R1", 134);
                appendCounter(out, usage, base, "Touchpad touches", 150);
                appendCounter(out, usage, base, "Touchpad clicks", 154);
                appendCounter(out, usage, base, "Options", 158);
                appendCounter(out, usage, base, "Create", 162);
                appendCounter(out, usage, base, "PS", 166);
                appendCounter(out, usage, base, "Mute", 170);
                appendCounter(out, usage, base, "Rear left button", 174);
                appendCounter(out, usage, base, "Rear right button", 178);
            } else {
                String[] names = {"D-pad up", "D-pad down", "D-pad left", "D-pad right",
                        "Triangle", "Cross", "Square", "Circle", "L1", "L2",
                        "L3", "R1", "R2", "R3", "Touchpad touches", "Touchpad clicks",
                        "Options", "Create", "PS", "Mute"};
                for (int i = 0; i < names.length; i++) {
                    appendCounter(out, usage, base, names[i], 110 + i * 4);
                }
            }
            out.append("\nNote: These are controller-reported lifetime counters, not a live drift or hardware-health verdict.");
            return out.toString();
        } catch (Exception e) {
            return "CONTROLLER LIFETIME DATA\nDiagnostics request failed: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    private static byte[] command(UsbDeviceConnection connection, int interfaceId,
                                  int device, int action, int pages) {
        byte[] request = new byte[REPORT_LENGTH];
        request[0] = (byte) REPORT_COMMAND;
        request[1] = (byte) device;
        request[2] = (byte) action;
        int sent = connection.controlTransfer(HID_SET_REPORT,
                0x09, (HID_REPORT_TYPE_FEATURE << 8) | REPORT_COMMAND,
                interfaceId, request, request.length, 1000);
        if (sent < 0) return null;

        byte[] result = new byte[pages * 56];
        int receivedPages = 0;
        long started = System.currentTimeMillis();
        while (receivedPages < pages && System.currentTimeMillis() - started < 1800) {
            byte[] response = getFeature(connection, interfaceId, REPORT_RESPONSE);
            if (response == null || response.length < 60) {
                pause(12);
                continue;
            }
            if ((response[1] & 0xFF) == device && (response[2] & 0xFF) == action
                    && ((response[3] & 0xFF) == 2 || (response[3] & 0xFF) == 3)) {
                System.arraycopy(response, 4, result, receivedPages * 56, 56);
                receivedPages++;
                if ((response[3] & 0xFF) == 2) break;
            } else if (receivedPages > 0) {
                break;
            } else {
                pause(12);
            }
        }
        if (receivedPages == 0) return null;
        if (receivedPages < pages) {
            byte[] partial = new byte[receivedPages * 56];
            System.arraycopy(result, 0, partial, 0, partial.length);
            return partial;
        }
        return result;
    }

    private static byte[] getFeature(UsbDeviceConnection connection, int interfaceId, int reportId) {
        byte[] data = new byte[REPORT_LENGTH];
        int count = connection.controlTransfer(HID_GET_REPORT, 0x01,
                (HID_REPORT_TYPE_FEATURE << 8) | reportId,
                interfaceId, data, data.length, 500);
        if (count <= 0) return null;
        if ((data[0] & 0xFF) == reportId) return data;
        if (count == 63) {
            byte[] withId = new byte[64];
            withId[0] = (byte) reportId;
            System.arraycopy(data, 0, withId, 1, 63);
            return withId;
        }
        return data;
    }

    private static void appendCounter(StringBuilder out, byte[] data, int base, String name, int offset) {
        out.append(name).append(": ").append(readCount(data, base + offset)).append('\n');
    }

    private static long readCount(byte[] b, int o) {
        long value = u32(b, o);
        long low = value & 0xFFFFL;
        long high = value >>> 16;
        if (high < 0x0200L) return value;
        if (high >= 0xFF00L && low >= 0xFF00L) return 0;
        return low;
    }

    private static long u32(byte[] b, int o) {
        if (o < 0 || o + 3 >= b.length) return 0;
        return ((long) b[o] & 255) | (((long) b[o + 1] & 255) << 8)
                | (((long) b[o + 2] & 255) << 16) | (((long) b[o + 3] & 255) << 24);
    }

    private static int u16(byte[] b, int o) {
        if (o < 0 || o + 1 >= b.length) return 0;
        int value = (b[o] & 255) | ((b[o + 1] & 255) << 8);
        return value == 0xFFFF ? 0 : value;
    }

    private static int u16or8(byte[] b, int o) {
        if (o < 0 || o + 1 >= b.length) return 0;
        return (b[o + 1] & 255) < 0xE0 ? u16(b, o) : (b[o] & 255);
    }

    private static long time24(byte[] b, int o) {
        long value = u32(b, o) & 0xFFFFFFL;
        return value >= 0xFFFF00L ? 0 : value;
    }

    private static String formatDuration(long seconds) {
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        return String.format(Locale.US, "%d h %02d min", hours, minutes);
    }

    private static String ascii(byte[] b, int offset, int length) {
        if (offset >= b.length) return "";
        int end = Math.min(b.length, offset + length);
        String value = new String(b, offset, end - offset, Charset.forName("US-ASCII"));
        int zero = value.indexOf('\0');
        return (zero >= 0 ? value.substring(0, zero) : value).trim();
    }

    private static void pause(long millis) {
        try { Thread.sleep(millis); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
