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
        out.append("DUALSENSE USB DEVICE REPORT\n");
        try {
            byte[] firmware = getFeature(connection, interfaceId, 0x20);
            boolean complete = false;
            int update = 0;
            if (firmware != null && firmware.length >= 60) {
                String build = ascii(firmware, 1, 19);
                int type = u16(firmware,20);
                int series = u16(firmware,22);
                long hardware = u32(firmware,24);
                long main = u32(firmware,28);
                update = u16(firmware,44);
                out.append("Firmware build: ").append(build.isEmpty() ? "Available" : build).append('\n');
                out.append(String.format(Locale.US,"Firmware type / series: %d / %d\n",type,series));
                out.append(String.format(Locale.US,"Hardware code: 0x%08X\n",hardware));
                out.append(String.format(Locale.US,"Main firmware: %d  ·  Update: %d\n",main,update));
                out.append(String.format(Locale.US,"Bootloader: %d  ·  DSP: %d  ·  Spider: %d\n",
                        u32(firmware,48),u32(firmware,52),u32(firmware,56)));
                complete = update > (edge ? 374 : 1106);
            } else {
                out.append("Firmware details: Not available\n");
            }

            byte[] calibration = getFeature(connection, interfaceId, 0x05);
            if (calibration != null && calibration.length >= 33) {
                int speed = i16(calibration,19) + i16(calibration,21);
                double[] gyro = new double[3], accel = new double[3];
                int[] go={7,11,15}, ao={23,27,31};
                boolean valid=true;
                for(int i=0;i<3;i++){
                    int den=Math.abs(i16(calibration,go[i]))+Math.abs(i16(calibration,go[i]+2));
                    gyro[i]=den==0?0:(double)speed/den;
                    int diff=i16(calibration,ao[i])-i16(calibration,ao[i]+2);
                    accel[i]=diff==0?0:2.0/diff;
                    valid &= gyro[i]>0&&gyro[i]<1&&accel[i]>0&&accel[i]<0.01;
                }
                out.append("Factory motion calibration: ").append(valid?"Valid":"Received, outside expected range").append('\n');
                out.append(String.format(Locale.US,"Gyroscope scale: %.6f / %.6f / %.6f\n",gyro[0],gyro[1],gyro[2]));
            } else out.append("Factory motion calibration: Not available\n");

            byte[] usage = command(connection, interfaceId, 0x70, 0x01, edge ? 6 : 4);
            if (usage == null || usage.length < 56) {
                out.append("\nLIFETIME USAGE\nController did not return a usage report.\n");
                out.append("Feature-report support can vary by controller firmware and USB host behavior.");
                return out.toString();
            }
            int base=1;
            long activeSeconds=time24(usage,base+21);
            out.append("\nLIFETIME USAGE\n");
            out.append("Active use: ").append(formatDuration(activeSeconds)).append('\n');
            if(!complete){
                out.append("This firmware reports active hours only; detailed counters are not available.\n");
            } else {
                long records=u32(usage,base+17);
                if(records==0xFFFFFFFFL)records=0;else if(edge)records=Math.max(0,records-0xEDF00000L);
                out.append("Saved usage records: ").append(records).append('\n');
                out.append("Charging time: ").append(formatDuration(time24(usage,base+25))).append('\n');
                out.append("Haptic motor time: ").append(formatDuration(time24(usage,base+29))).append('\n');
                out.append("Left trigger active time: ").append(formatDuration(readCount(usage,base+33))).append('\n');
                out.append("Right trigger active time: ").append(formatDuration(readCount(usage,base+37))).append('\n');
                out.append("Charge cycles: ").append(u16or8(usage,base+41)).append('\n');
                out.append("Power connections: ").append(u16(usage,base+55)).append('\n');
                out.append("Full charges: ").append(u16(usage,base+60)).append('\n');
                out.append("Headset connections: ").append(u16(usage,base+62)).append('\n');
                out.append("Headphone connections: ").append(u16(usage,base+64)).append('\n');
                out.append("USB connections: ").append(u16(usage,base+66)).append('\n');
                out.append("Power-on errors: ").append(u16(usage,base+72)).append('\n');
                out.append("Power source counts: PC ").append(u16(usage,base+43))
                        .append("  ·  Fast PC ").append(u16or8(usage,base+45))
                        .append("  ·  Charger ").append(u16(usage,base+47))
                        .append("  ·  1.5A ").append(u16(usage,base+49))
                        .append("  ·  3.0A ").append(u16(usage,base+51))
                        .append("  ·  Other ").append(u16(usage,base+53)).append('\n');
                out.append("Charge errors: voltage ").append(u8(usage,base+57))
                        .append("  ·  temperature ").append(u8(usage,base+58))
                        .append("  ·  circuit ").append(u8(usage,base+59)).append('\n');

                out.append("\nCONTROLLER BUTTON COUNTERS\n");
                if(edge){
                    String[] names={"D-pad up","D-pad down","D-pad left","D-pad right","Triangle","Cross","Square","Circle","L1","R1","Touchpad touches","Touchpad clicks","Options","Create","PS"};
                    int[] offsets={86,90,94,98,102,106,110,114,118,134,150,154,158,162,166};
                    for(int i=0;i<names.length;i++)appendCounter(out,usage,base,names[i],offsets[i]);
                    out.append("L2 trigger strokes: ").append(stroke(usage,base+122)+stroke(usage,base+126)+stroke(usage,base+130)).append('\n');
                    out.append("R2 trigger strokes: ").append(stroke(usage,base+138)+stroke(usage,base+142)+stroke(usage,base+146)).append('\n');
                    out.append("Mute presses: ").append(countHigh(usage,base+170)).append('\n');
                    out.append("Rear left presses: ").append(countHigh(usage,base+174)).append('\n');
                    out.append("Rear right presses: ").append(countHigh(usage,base+178)).append('\n');
                }else{
                    String[] names={"D-pad up","D-pad down","D-pad left","D-pad right","Triangle","Cross","Square","Circle","L1","L2","L3","R1","R2","R3","Touchpad touches","Touchpad clicks","Options","Create","PS","Mute"};
                    for(int i=0;i<names.length;i++)appendCounter(out,usage,base,names[i],110+i*4);
                }

                out.append("\nSTICK USAGE / WEAR ESTIMATE\n");
                if(!edge && usage.length>=110){
                    long lx=u32(usage,base+86),ly=u32(usage,base+92),rx=u32(usage,base+98),ry=u32(usage,base+104);
                    long lc=readCount(usage,base+150),rc=readCount(usage,base+162);
                    out.append("Left stick X / Y cycles: ").append(lx).append(" / ").append(ly).append('\n');
                    out.append("Right stick X / Y cycles: ").append(rx).append(" / ").append(ry).append('\n');
                    out.append("Stick click counts L3 / R3: ").append(lc).append(" / ").append(rc).append('\n');
                    double wear=Math.max(Math.max(lx/2000000.0,ly/2000000.0),Math.max(Math.max(rx/2000000.0,ry/2000000.0),Math.max(lc/500000.0,rc/500000.0)));
                    out.append(String.format(Locale.US,"Highest estimated rated-cycle usage: %.2f%%\n",wear*100.0));
                }else if(edge&&usage.length>=256){
                    long lx=u32(usage,base+199),ly=u32(usage,base+205),rx=u32(usage,base+236),ry=u32(usage,base+242);
                    out.append("Left stick X / Y cycles: ").append(lx).append(" / ").append(ly).append('\n');
                    out.append("Right stick X / Y cycles: ").append(rx).append(" / ").append(ry).append('\n');
                    out.append("Stick click counts L3 / R3: ").append(u32(usage,base+211)).append(" / ").append(u32(usage,base+248)).append('\n');
                    out.append("Fn left / right counts: ").append(u32(usage,base+215)).append(" / ").append(u32(usage,base+252)).append('\n');
                    double wear=Math.max(Math.max(lx/2000000.0,ly/2000000.0),Math.max(rx/2000000.0,ry/2000000.0));
                    out.append(String.format(Locale.US,"Highest stick axis rated-cycle usage: %.2f%%\n",wear*100.0));
                }else out.append("Stick wear counters unavailable in this usage response.\n");
            }

            byte[] sensor=command(connection,interfaceId,4,3,1);
            if(sensor!=null&&sensor.length>=4){
                int mv=(sensor[0]&255)|((sensor[1]&255)<<8);
                int raw=(sensor[2]&255)|((sensor[3]&255)<<8);
                if(mv>=2500&&mv<=4500){
                    double celsius=raw>0&&raw<4096?1.0/(1.0/298.15+Math.log(raw/(4096.0-raw))/3950.0)-273.15:Double.NaN;
                    out.append("\nBATTERY SENSOR\nVoltage: ").append(String.format(Locale.US,"%.3f V",mv/1000.0)).append('\n');
                    if(!Double.isNaN(celsius))out.append("Battery temperature estimate: ").append(String.format(Locale.US,"%.1f °C",celsius)).append('\n');
                }
            }

            if(complete && firmware!=null && firmware.length>=60
                    && (u16(firmware,20)==2 || u16(firmware,20)==3)
                    && u32(firmware,24)>=777 && u32(firmware,28)>=65655){
                out.append("\nFACTORY DEVICE DETAILS\n");
                String serial=ascii(command(connection,interfaceId,1,19,1),0,32);
                if(!serial.isEmpty()){
                    out.append("Controller serial: ").append(serial).append(System.lineSeparator());
                    if(serial.length()>=6){
                        String color=serial.substring(4,6);
                        out.append("Factory color: ").append(color).append(" / ").append(colorName(color)).append(System.lineSeparator());
                    }
                }
                String battery=ascii(command(connection,interfaceId,1,24,1),0,32);
                String leftVcm=ascii(command(connection,interfaceId,1,26,1),0,32);
                String rightVcm=ascii(command(connection,interfaceId,1,28,1),0,32);
                String pcba=ascii(command(connection,interfaceId,1,17,1),0,24);
                if(!battery.isEmpty())out.append("Battery module: ").append(battery).append(System.lineSeparator());
                if(!leftVcm.isEmpty())out.append("Left haptic motor: ").append(leftVcm).append(System.lineSeparator());
                if(!rightVcm.isEmpty())out.append("Right haptic motor: ").append(rightVcm).append(System.lineSeparator());
                if(!pcba.isEmpty())out.append("PCBA: ").append(new StringBuilder(pcba).reverse()).append(System.lineSeparator());
                byte[] address=getFeature(connection,interfaceId,0x09);
                if(address!=null&&address.length>=16){
                    out.append("Controller Bluetooth address: ").append(mac(address,1)).append(System.lineSeparator());
                    if(!allZero(address,10,16))out.append("Last paired host address: ").append(mac(address,10)).append(System.lineSeparator());
                }
                byte[] patch=getFeature(connection,interfaceId,0x22);
                if(patch!=null&&patch.length>=35)out.append("Bluetooth patch: 0x").append(String.format(Locale.US,"%08X",u32(patch,31))).append(System.lineSeparator());
                if(patch!=null&&patch.length>=53){
                    out.append("Touchpad firmware ID: ").append(hexRange(patch,45,8)).append(System.lineSeparator());
                    out.append("Touchpad firmware version: ").append((patch[39]&255)).append('.').append((patch[40]&255)).append('.').append((patch[41]&255)).append('.').append((patch[42]&255)).append(System.lineSeparator());
                }
                for(int side=1;side<=2;side++){
                    byte[] trigger=command(connection,interfaceId,7,37,1,side);
                    if(trigger!=null&&trigger.length>=27&&trigger[0]==0){
                        String module=hexRange(trigger,12,7);
                        String motor=ascii(trigger,19,8);
                        out.append(side==1?"L2 trigger module: ":"R2 trigger module: ").append(module);
                        if(!motor.isEmpty())out.append("  ·  motor ").append(motor);
                        out.append(System.lineSeparator());
                    }
                }
            }

            byte[] uid=command(connection,interfaceId,1,9,1);
            if(uid!=null&&uid.length>=9&&uid[0]==0){
                out.append("\nDEVICE IDENTIFIER\nUID: 0x");
                for(int i=8;i>=1;i--)out.append(String.format(Locale.US,"%02X",uid[i]&255));
                out.append('\n');
            }
            out.append("\nThese values are read from controller memory. They are not app session counters or a definitive health diagnosis.");
            return out.toString();
        } catch (Exception e) {
            return "DUALSENSE USB DIAGNOSTICS\nRequest failed: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    private static byte[] command(UsbDeviceConnection connection, int interfaceId,
                                  int device, int action, int pages, int... params) {
        // HID SET_REPORT carries the report ID in wValue; its data stage excludes that ID.
        byte[] request = new byte[63];
        request[0] = (byte) device;
        request[1] = (byte) action;
        for(int i=0;i<params.length&&i+2<request.length;i++)request[i+2]=(byte)params[i];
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

    private static int i16(byte[] b,int o) {
        if(o<0||o+1>=b.length)return 0;
        return (short)((b[o]&255)|((b[o+1]&255)<<8));
    }
    private static int u8(byte[] b,int o) {
        if(o<0||o>=b.length)return 0;
        int v=b[o]&255;return v==255?0:v;
    }
    private static long countHigh(byte[] b,int o) {
        if(o<0||o+3>=b.length)return 0;
        int v=(b[o+2]&255)|((b[o+3]&255)<<8);return v<0xFF00?v:0;
    }
    private static long stroke(byte[] b,int o) {
        long v=u32(b,o),lo=v&0xFFFFL,hi=v>>>16;
        if(lo>=0xFF00L)return lo-0xFF00L;
        return hi<0x0200L?v:lo;
    }

    private static String mac(byte[] data,int offset){
        StringBuilder out=new StringBuilder();
        for(int i=5;i>=0;i--){if(out.length()>0)out.append(':');out.append(String.format(Locale.US,"%02X",data[offset+i]&255));}
        return out.toString();
    }
    private static boolean allZero(byte[] data,int start,int end){
        for(int i=start;i<end&&i<data.length;i++)if(data[i]!=0&&(data[i]&255)!=255)return false;
        return true;
    }
    private static String hexRange(byte[] data,int offset,int length){
        StringBuilder out=new StringBuilder();
        for(int i=offset;i<Math.min(data.length,offset+length);i++)out.append(String.format(Locale.US,"%02X",data[i]&255));
        return out.toString();
    }

    private static String colorName(String code) {
        switch(code){
            case "00":return "White";
            case "01":return "Midnight Black";
            case "02":return "Cosmic Red";
            case "03":return "Nova Pink";
            case "04":return "Galactic Purple";
            case "05":return "Starlight Blue";
            case "06":return "Grey Camouflage";
            case "07":return "Volcanic Red";
            case "08":return "Sterling Silver";
            case "09":return "Cobalt Blue";
            case "10":return "Chroma Teal";
            case "11":return "Chroma Indigo";
            case "12":return "Chroma Pearl";
            case "13":return "Techno Red";
            case "30":return "30th Anniversary";
            case "Z1":return "God of War Ragnarok";
            case "Z2":return "Spider-Man 2";
            case "Z3":return "Astro Bot";
            case "Z4":return "Fortnite";
            case "ZE":return "Genshin Impact";
            default:return "Unmapped / special edition";
        }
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
