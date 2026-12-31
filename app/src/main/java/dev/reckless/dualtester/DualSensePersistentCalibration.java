package dev.reckless.dualtester;

import android.hardware.usb.UsbDeviceConnection;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Persistent DualSense stick-center calibration over USB HID feature reports.
 *
 * Protocol sequence is derived from the MIT-licensed sense-calibrator /
 * DualShock Calibration GUI projects. This implementation intentionally
 * separates temporary controller-RAM calibration from the explicit NVS save.
 */
public final class DualSensePersistentCalibration {
    public interface SnapshotProvider {
        DualSenseUsbProtocol.Snapshot current();
    }

    public interface Progress {
        void onProgress(String message);
    }

    public static final class Result {
        public final double beforeLeftX, beforeLeftY, beforeRightX, beforeRightY;
        public final double afterLeftX, afterLeftY, afterRightX, afterRightY;
        public final double beforeNoise, afterNoise;
        Result(double blx,double bly,double brx,double bry,
               double alx,double aly,double arx,double ary,
               double bn,double an) {
            beforeLeftX=blx; beforeLeftY=bly; beforeRightX=brx; beforeRightY=bry;
            afterLeftX=alx; afterLeftY=aly; afterRightX=arx; afterRightY=ary;
            beforeNoise=bn; afterNoise=an;
        }
        public double beforeWorst() {
            return Math.max(Math.hypot(beforeLeftX-128,beforeLeftY-128),
                    Math.hypot(beforeRightX-128,beforeRightY-128));
        }
        public double afterWorst() {
            return Math.max(Math.hypot(afterLeftX-128,afterLeftY-128),
                    Math.hypot(afterRightX-128,afterRightY-128));
        }
        public boolean safeToSave() {
            return afterNoise <= 3.0 && afterWorst() <= beforeWorst()+2.0
                    && afterWorst() <= 18.0;
        }
        public String summary() {
            return String.format(java.util.Locale.US,
                    "Before center: L %.1f / %.1f  ·  R %.1f / %.1f\n"
                    + "After center:  L %.1f / %.1f  ·  R %.1f / %.1f\n"
                    + "Worst offset: %.1f → %.1f LSB\n"
                    + "Input noise: %.2f → %.2f LSB",
                    beforeLeftX,beforeLeftY,beforeRightX,beforeRightY,
                    afterLeftX,afterLeftY,afterRightX,afterRightY,
                    beforeWorst(),afterWorst(),beforeNoise,afterNoise);
        }
    }

    public static final class CalibrationException extends Exception {
        public final boolean requiresPowerCycle;
        public CalibrationException(String message, boolean powerCycle, Throwable cause) {
            super(message,cause);
            requiresPowerCycle=powerCycle;
        }
        public CalibrationException(String message, boolean powerCycle) {
            this(message,powerCycle,null);
        }
    }

    private static final int REPORT_LENGTH=64;
    private static final int REPORT_DATA_LENGTH=63;
    private static final int HID_SET_REPORT=0x21;
    private static final int HID_GET_REPORT=0xA1;
    private static final int FEATURE=0x03;
    private final UsbDeviceConnection connection;
    private final int interfaceId;
    private final SnapshotProvider snapshots;
    private final Progress progress;

    public DualSensePersistentCalibration(UsbDeviceConnection c,int id,
                                           SnapshotProvider provider,Progress callback) {
        connection=c; interfaceId=id; snapshots=provider; progress=callback;
    }

    private void say(String s) { if(progress!=null) progress.onProgress(s); }
    private void pause(long ms) throws InterruptedException { Thread.sleep(ms); }

    private void sendFeature(int reportId,int... bytes) throws CalibrationException {
        byte[] data=new byte[REPORT_DATA_LENGTH];
        for(int i=0;i<bytes.length&&i<data.length;i++) data[i]=(byte)bytes[i];
        int sent=connection.controlTransfer(HID_SET_REPORT,0x09,
                (FEATURE<<8)|reportId,interfaceId,data,data.length,1200);
        if(sent<0) throw new CalibrationException(
                String.format("USB feature report 0x%02X could not be sent.",reportId),false);
    }

    private byte[] receiveFeature(int reportId) throws CalibrationException {
        byte[] data=new byte[REPORT_LENGTH];
        int count=connection.controlTransfer(HID_GET_REPORT,0x01,
                (FEATURE<<8)|reportId,interfaceId,data,data.length,1200);
        if(count<=0) throw new CalibrationException(
                String.format("USB feature report 0x%02X returned no data.",reportId),false);
        if((data[0]&255)==reportId) {
            if(count<4) throw new CalibrationException("Controller feature response was truncated.",false);
            return data;
        }
        if(count==63) {
            byte[] withId=new byte[64];
            withId[0]=(byte)reportId;
            System.arraycopy(data,0,withId,1,63);
            return withId;
        }
        throw new CalibrationException(String.format(
                "Unexpected feature response for 0x%02X (first byte 0x%02X).",
                reportId,data[0]&255),false);
    }

    private byte[] request(int requestId,int[] payload,int responseId)
            throws CalibrationException {
        sendFeature(requestId,payload);
        return receiveFeature(responseId);
    }

    private static long be32(byte[] b,int offset) {
        return ((long)(b[offset]&255)<<24)|((long)(b[offset+1]&255)<<16)
                |((long)(b[offset+2]&255)<<8)|(long)(b[offset+3]&255);
    }

    private void calibrationCommand(int[] payload,long expected,boolean commit)
            throws CalibrationException {
        byte[] response=request(0x82,payload,0x83);
        long word=be32(response,0);
        if(word!=expected) {
            boolean maybeOpen=payload.length>0&&payload[0]==1;
            throw new CalibrationException(String.format(
                    "Controller rejected calibration command (0x%08X).",word),maybeOpen);
        }
    }

    public String readMemoryStatus() throws CalibrationException {
        byte[] r=request(0x80,new int[]{3,3},0x81);
        if((r[0]&255)!=0x81) throw new CalibrationException("Invalid controller memory-status reply.",false);
        long status=be32(r,1);
        if(status==0x03030201L) return "LOCKED";
        if(status==0x03030200L) return "UNLOCKED";
        if(status==0x15010100L) return "PENDING_REBOOT";
        return String.format(java.util.Locale.US,"UNKNOWN (0x%08X)",status);
    }

    private static final class Window {
        double lx,ly,rx,ry,noise;
    }

    private Window measureStable(String phase) throws CalibrationException,InterruptedException {
        say(phase+" — checking both sticks are released and steady…");
        List<int[]> values=new ArrayList<>();
        DualSenseUsbProtocol.Snapshot previous=null;
        long deadline=System.currentTimeMillis()+4500;
        while(values.size()<32&&System.currentTimeMillis()<deadline) {
            DualSenseUsbProtocol.Snapshot now=snapshots.current();
            if(now!=null&&now!=previous) {
                previous=now;
                values.add(new int[]{now.lx,now.ly,now.rx,now.ry});
            }
            pause(8);
        }
        if(values.size()<24) throw new CalibrationException(
                "Not enough live USB input reports. Keep the controller connected and retry.",false);
        Window w=new Window();
        double[] sums=new double[4],squares=new double[4];
        for(int[] v:values) for(int i=0;i<4;i++){sums[i]+=v[i];squares[i]+=(double)v[i]*v[i];}
        double[] means=new double[4],vars=new double[4];
        for(int i=0;i<4;i++){means[i]=sums[i]/values.size();vars[i]=Math.max(0,squares[i]/values.size()-means[i]*means[i]);}
        w.lx=means[0];w.ly=means[1];w.rx=means[2];w.ry=means[3];
        double[] radialStd={Math.hypot(Math.sqrt(vars[0]),Math.sqrt(vars[1])),
                Math.hypot(Math.sqrt(vars[2]),Math.sqrt(vars[3]))};
        w.noise=Math.max(radialStd[0],radialStd[1]);
        if(w.noise>2.5) throw new CalibrationException(
                String.format(java.util.Locale.US,
                        "Stick input is moving or noisy (%.1f LSB). Do not calibrate yet; release both sticks and retry.",w.noise),false);
        double worst=Math.max(Math.hypot(w.lx-128,w.ly-128),Math.hypot(w.rx-128,w.ry-128));
        if(worst>19.0) throw new CalibrationException(
                String.format(java.util.Locale.US,
                        "Resting offset is too large (%.1f LSB). This quick center calibration is not safe for that amount of drift.",worst),false);
        return w;
    }

    private void ensureStill(Window reference) throws CalibrationException,InterruptedException {
        DualSenseUsbProtocol.Snapshot previous=null;
        long deadline=System.currentTimeMillis()+700;
        while(System.currentTimeMillis()<deadline) {
            DualSenseUsbProtocol.Snapshot now=snapshots.current();
            if(now!=null&&now!=previous) {
                previous=now;
                if(Math.abs(now.lx-reference.lx)>6||Math.abs(now.ly-reference.ly)>6
                        ||Math.abs(now.rx-reference.rx)>6||Math.abs(now.ry-reference.ry)>6) {
                    throw new CalibrationException(
                            "A stick moved during calibration. The controller session was left open; turn the controller off for 10 seconds before trying again.",true);
                }
            }
            pause(8);
        }
    }

    public Result calibrateCenter() throws CalibrationException,InterruptedException {
        boolean sessionOpen=false;
        try {
            String memory=readMemoryStatus();
            if(!"LOCKED".equals(memory)) throw new CalibrationException(
                    "Controller memory is "+memory+". No calibration was started. Reboot the controller and reconnect before retrying.",false);
            Window before=measureStable("Pre-calibration");
            say("Starting temporary center calibration…");
            calibrationCommand(new int[]{1,1,1},0x83010101L,false);
            sessionOpen=true;
            for(int i=0;i<12;i++) {
                ensureStill(before);
                calibrationCommand(new int[]{3,1,1},0x83010101L,false);
                say("Recording center samples  "+(i+1)+" / 12");
                pause(85);
            }
            say("Applying temporary center calibration…");
            calibrationCommand(new int[]{2,1,1},0x83010102L,true);
            sessionOpen=false;
            Window after=measureStable("Verifying temporary calibration");
            return new Result(before.lx,before.ly,before.rx,before.ry,
                    after.lx,after.ly,after.rx,after.ry,before.noise,after.noise);
        } catch(CalibrationException e) {
            if(sessionOpen&&!e.requiresPowerCycle) {
                throw new CalibrationException(e.getMessage()
                        +" The calibration session may still be open. Turn the controller off for 10 seconds before reconnecting.",true,e);
            }
            throw e;
        } catch(InterruptedException e) {
            if(sessionOpen) throw new CalibrationException(
                    "Calibration was interrupted mid-session. Turn the controller off for 10 seconds before reconnecting.",true,e);
            throw e;
        }
    }

    public String saveToControllerMemory() throws CalibrationException,InterruptedException {
        String state=readMemoryStatus();
        if(!"LOCKED".equals(state)) throw new CalibrationException(
                "Controller memory is "+state+". Refusing to write because its state is not safely locked.",false);
        say("Unlocking controller calibration memory…");
        try {
            sendFeature(0x80,3,2,101,50,64,12);
            byte[] unlockReply=receiveFeature(0x81);
            if((unlockReply[0]&255)!=0x81) throw new CalibrationException("Unexpected memory-unlock response.",true);
        } catch(CalibrationException unlockFailure) {
            throw new CalibrationException(
                    "The controller memory unlock could not be verified. Power the controller fully off for 10 seconds before reconnecting; do not attempt another calibration yet.",
                    true,unlockFailure);
        }
        pause(500);
        say("Locking memory to commit the calibration…");
        try {
            sendFeature(0x80,3,1);
            byte[] lockReply=receiveFeature(0x81);
            if((lockReply[0]&255)!=0x81) throw new CalibrationException("Unexpected memory-lock response.",false);
        } catch(CalibrationException first) {
            say("Memory lock did not confirm; retrying the lock command once…");
            sendFeature(0x80,3,1);
            byte[] retry=receiveFeature(0x81);
            if((retry[0]&255)!=0x81) throw new CalibrationException(
                    "The memory lock could not be verified. Do not unplug the controller; restart it and reconnect before doing anything else.",true,first);
        }
        String verified=readMemoryStatus();
        if(!"LOCKED".equals(verified)&&!"PENDING_REBOOT".equals(verified)) {
            throw new CalibrationException("Calibration data was sent, but memory status is "+verified
                    +". Power-cycle the controller before attempting another write.",true);
        }
        return verified;
    }
}
