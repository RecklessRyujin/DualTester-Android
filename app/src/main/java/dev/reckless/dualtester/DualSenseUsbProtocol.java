package dev.reckless.dualtester;

import android.graphics.Color;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;

import java.util.Locale;

/**
 * USB-only DualSense HID protocol helpers.
 * Input/output layouts follow the upstream DualTester USB report format.
 */
public final class DualSenseUsbProtocol {
    private DualSenseUsbProtocol() { }

    public static final int REPORT_INPUT = 0x01;
    public static final int REPORT_OUTPUT = 0x02;
    public static final int REPORT_FEATURE_COMMAND = 0x80;
    public static final int REPORT_FEATURE_RESPONSE = 0x81;

    public static final String[] BUTTON_NAMES = {
            "D-pad Up", "D-pad Right", "D-pad Down", "D-pad Left",
            "Square", "Cross", "Circle", "Triangle",
            "L1", "R1", "L2", "R2", "Create", "Options", "L3", "R3",
            "PS", "Touchpad", "Mute", "Fn Left", "Fn Right",
            "Rear Left", "Rear Right"
    };

    public static final class Calibration {
        public double[] gyroScale=new double[3];
        public double[] accelBias=new double[3];
        public double[] accelScale=new double[3];
        public boolean valid;
    }

    public static Calibration parseCalibration(byte[] b) {
        if(b==null||b.length<33)return null;
        Calibration c=new Calibration();
        int speed=i16(b,19)+i16(b,21);
        int[] gyroOffsets={7,11,15},accelOffsets={23,27,31};
        c.valid=true;
        for(int i=0;i<3;i++){
            int den=Math.abs(i16(b,gyroOffsets[i]))+Math.abs(i16(b,gyroOffsets[i]+2));
            c.gyroScale[i]=den==0?0:(double)speed/den;
            int diff=i16(b,accelOffsets[i])-i16(b,accelOffsets[i]+2);
            c.accelBias[i]=(i16(b,accelOffsets[i])+i16(b,accelOffsets[i]+2))/2.0;
            c.accelScale[i]=diff==0?0:2.0/diff;
            c.valid &= c.gyroScale[i]>0&&c.gyroScale[i]<1&&c.accelScale[i]>0&&c.accelScale[i]<0.01;
        }
        return c;
    }

    public static final class Touch {
        public boolean active;
        public int id;
        public int x;
        public int y;
    }

    public static final class Snapshot {
        public int lx=128, ly=128, rx=128, ry=128, l2, r2;
        public boolean[] buttons = new boolean[BUTTON_NAMES.length];
        public float gyroX, gyroY, gyroZ;
        public float accelX, accelY, accelZ;
        public long sensorTimestamp;
        public int batteryLevel=-1;
        public String charging="Unknown";
        public boolean headphones;
        public boolean headsetMic;
        public boolean fullReport;
        public int sequence=-1;
        public Touch touch1=new Touch();
        public Touch touch2=new Touch();

        public String pressedButtons() {
            StringBuilder b=new StringBuilder();
            for(int i=0;i<buttons.length;i++) if(buttons[i]) {
                if(b.length()>0)b.append("  ·  ");
                b.append(BUTTON_NAMES[i]);
            }
            return b.length()==0?"No buttons pressed":b.toString();
        }

        public String touchText() {
            return touchText(touch1, "Touch 1")+"\n"+touchText(touch2, "Touch 2");
        }

        private static String touchText(Touch t,String name) {
            return t.active
                    ? String.format(Locale.US,"%s  ID %d  X %d  Y %d",name,t.id,t.x,t.y)
                    : name+"  Not touching";
        }

        public String motionText() {
            if(!fullReport)return "Motion sensors unavailable in this input report.";
            return String.format(Locale.US,
                    "GYROSCOPE  X %+.3f  Y %+.3f  Z %+.3f rad/s\nACCELEROMETER  X %+.3f  Y %+.3f  Z %+.3f g\nSensor timestamp  %d",
                    gyroX,gyroY,gyroZ,accelX,accelY,accelZ,sensorTimestamp);
        }

        public String batteryText() {
            if(!fullReport)return "Battery telemetry unavailable in basic report.";
            String level=batteryLevel<0?"Unknown":batteryLevel>=10?"100%":(batteryLevel*10)+"–"+((batteryLevel+1)*10)+"%";
            return String.format(Locale.US,"Battery  %s  ·  %s",level,charging);
        }

        public String headsetText() {
            if(!fullReport)return "Headset telemetry unavailable in basic report.";
            return "Headphones: "+(headphones?"Connected":"Not detected")
                    +"\nHeadset microphone: "+(headsetMic?"Detected":"Not detected");
        }
    }

    public static Snapshot parseInput(byte[] packet) { return parseInput(packet,null); }

    public static Snapshot parseInput(byte[] packet,Calibration calibration) {
        if(packet==null)return null;
        int offset=(packet.length>=64&&(packet[0]&255)==REPORT_INPUT)?1:0;
        if(packet.length<offset+10)return null;
        Snapshot s=new Snapshot();
        s.lx=u(packet[offset]);s.ly=u(packet[offset+1]);
        s.rx=u(packet[offset+2]);s.ry=u(packet[offset+3]);
        s.l2=u(packet[offset+4]);s.r2=u(packet[offset+5]);
        decodeButtons(s.buttons,u(packet[offset+7]),u(packet[offset+8]),u(packet[offset+9]));
        if(packet.length>=offset+55){
            s.fullReport=true;
            s.sequence=u(packet[offset+6]);
            int[] gyroOffsets={15,17,19},accelOffsets={21,23,25};
            float[] gyro=new float[3],accel=new float[3];
            for(int i=0;i<3;i++){
                int gv=i16(packet,offset+gyroOffsets[i]);
                int av=i16(packet,offset+accelOffsets[i]);
                gyro[i]=(float)(gv*(calibration!=null&&calibration.valid?calibration.gyroScale[i]:1.0/16.0));
                accel[i]=(float)(calibration!=null&&calibration.valid
                        ?(av-calibration.accelBias[i])*calibration.accelScale[i]:av/8192.0);
            }
            s.gyroX=gyro[0];s.gyroY=gyro[1];s.gyroZ=gyro[2];
            s.accelX=accel[0];s.accelY=accel[1];s.accelZ=accel[2];
            s.sensorTimestamp=u32(packet,offset+27);
            decodeTouch(s.touch1,packet,offset+32);
            decodeTouch(s.touch2,packet,offset+36);
            int status=u(packet[offset+52]);
            s.batteryLevel=Math.min(10,status&15);
            switch((status>>4)&15){
                case 0:s.charging="Discharging";break;
                case 1:s.charging="Charging";break;
                case 2:s.charging="Full";break;
                case 10:s.charging="Voltage state";break;
                case 11:s.charging="Temperature state";break;
                default:s.charging="Unknown / error";
            }
            int jack=u(packet[offset+53]);
            s.headphones=(jack&1)!=0;
            s.headsetMic=(jack&2)!=0;
        }
        return s;
    }

    private static void decodeButtons(boolean[] b,int a,int c,int d) {
        int hat=a&15;
        b[0]=hat==0||hat==1||hat==7;
        b[1]=hat==1||hat==2||hat==3;
        b[2]=hat==3||hat==4||hat==5;
        b[3]=hat==5||hat==6||hat==7;
        b[4]=(a&16)!=0;b[5]=(a&32)!=0;b[6]=(a&64)!=0;b[7]=(a&128)!=0;
        b[8]=(c&1)!=0;b[9]=(c&2)!=0;b[10]=(c&4)!=0;b[11]=(c&8)!=0;
        b[12]=(c&16)!=0;b[13]=(c&32)!=0;b[14]=(c&64)!=0;b[15]=(c&128)!=0;
        b[16]=(d&1)!=0;b[17]=(d&2)!=0;b[18]=(d&4)!=0;
        b[19]=(d&16)!=0;b[20]=(d&32)!=0;b[21]=(d&64)!=0;b[22]=(d&128)!=0;
    }

    private static void decodeTouch(Touch t,byte[] b,int o) {
        int first=u(b[o]),mid=u(b[o+2]);
        t.active=(first&0x80)==0;
        t.id=first&0x7f;
        t.x=u(b[o+1])|((mid&15)<<8);
        t.y=(mid>>4)|(u(b[o+3])<<4);
    }

    public static byte[] buildOutput(int rgb,int playerLeds,int ledBrightness,
                                     int muteLedMode,boolean micMuted,
                                     boolean resetAdaptiveTriggers) {
        byte[] report=new byte[48];
        report[0]=(byte)REPORT_OUTPUT;
        report[1]=0x00;
        report[2]=0x00;
        report[3]=0x00;
        report[4]=0x00;
        // Lightbar + mute LED + microphone state.
        report[2]=(byte)0x07;
        int muteValue=muteLedMode==0?(micMuted?1:0):muteLedMode==1?0:muteLedMode==2?1:2;
        report[9]=(byte)muteValue;
        report[10]=(byte)(micMuted?0x10:0x00);
        // Player LEDs, immediate update.
        report[2]|=0x10;
        report[44]=(byte)((playerLeds&0x1f)|0x20);
        // LED brightness: 0 bright, 1 dim, 2 off.
        report[39]=0x01;
        report[43]=(byte)Math.max(0,Math.min(2,ledBrightness));
        report[45]=(byte)Color.red(rgb);
        report[46]=(byte)Color.green(rgb);
        report[47]=(byte)Color.blue(rgb);
        if(resetAdaptiveTriggers){
            report[1]|=0x0c;
            report[11]=0x05;
            report[22]=0x05;
        }
        return report;
    }

    public static int sendOutput(UsbDeviceConnection c,UsbEndpoint out,int interfaceId,byte[] report) {
        if(c==null||report==null||report.length!=48)return -1;
        if(out!=null){
            int n=c.bulkTransfer(out,report,report.length,1000);
            if(n==report.length)return n;
        }
        byte[] payload=new byte[47];
        System.arraycopy(report,1,payload,0,47);
        int sent=c.controlTransfer(0x21,0x09,0x0202,interfaceId,payload,payload.length,1000);
        return sent==payload.length?sent:-1;
    }

    public static byte[] getFeature(UsbDeviceConnection c,int interfaceId,int reportId,int length) {
        byte[] data=new byte[length];
        int count=c.controlTransfer(0xA1,0x01,(0x03<<8)|reportId,interfaceId,data,data.length,700);
        if(count<=0)return null;
        if((data[0]&255)==reportId)return data;
        if(count==length-1){
            byte[] withId=new byte[count+1];withId[0]=(byte)reportId;
            System.arraycopy(data,0,withId,1,count);return withId;
        }
        return data;
    }

    public static byte[] setFeature(UsbDeviceConnection c,int interfaceId,int reportId,byte[] payload) {
        if(payload==null)return null;
        byte[] data=new byte[payload.length+1];
        data[0]=(byte)reportId;
        System.arraycopy(payload,0,data,1,payload.length);
        int n=c.controlTransfer(0x21,0x09,(0x03<<8)|reportId,interfaceId,data,data.length,1000);
        return n<0?null:data;
    }

    public static String hex(byte[] data,int max) {
        if(data==null)return "No report";
        StringBuilder b=new StringBuilder();
        for(int i=0;i<Math.min(data.length,max);i++){
            if(i>0)b.append(' ');
            b.append(String.format(Locale.US,"%02X",u(data[i])));
        }
        return b.toString();
    }

    private static int u(byte b){return b&255;}
    private static int i16(byte[] b,int o){return (short)(u(b[o])|(u(b[o+1])<<8));}
    private static long u32(byte[] b,int o){return (long)u(b[o])|((long)u(b[o+1])<<8)|((long)u(b[o+2])<<16)|((long)u(b[o+3])<<24);}
}
