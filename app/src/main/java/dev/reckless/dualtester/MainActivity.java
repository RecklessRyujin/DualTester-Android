package dev.reckless.dualtester;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int SONY = 0x054C;
    private static final int DUALSENSE = 0x0CE6;
    private static final int DUALSENSE_EDGE = 0x0DF2;
    private static final String ACTION_USB_PERMISSION = "dev.reckless.dualtester.USB_PERMISSION";
    private UsbManager usbManager;
    private UsbDeviceConnection connection;
    private UsbEndpoint inputEndpoint;
    private UsbInterface claimedInterface;
    private volatile boolean reading;
    private Thread reader;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView status, model, sticks, triggers, buttons, drift, raw, diagnostics;
    private volatile Thread diagnosticsReader;
    private int diagnosticsInterfaceId = -1;
    private boolean diagnosticsEdge;
    private final String[] buttonNames = {"D-pad Up", "D-pad Right", "D-pad Down", "D-pad Left", "Square", "Cross", "Circle", "Triangle", "L1", "R1", "L2", "R2", "Create", "Options", "L3", "R3", "PS", "Touchpad", "Mute"};
    private final boolean[] pressed = new boolean[19];
    private int samples;
    private double sumLx, sumLy, sumRx, sumRy;
    private final BroadcastReceiver permissionReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (ACTION_USB_PERMISSION.equals(intent.getAction())) {
                UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                if (granted && device != null) openDevice(device);
                else setStatus("USB permission was not granted. Tap Connect and allow access.");
            }
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        usbManager = (UsbManager) getSystemService(USB_SERVICE);
        buildUi();
        IntentFilter filter = new IntentFilter(ACTION_USB_PERMISSION);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(permissionReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(permissionReceiver, filter);
        setStatus("Connect your DualSense using a USB-C data cable, then tap Connect.");
        findController();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this); page.setOrientation(LinearLayout.VERTICAL); page.setPadding(dp(18), dp(20), dp(18), dp(28)); page.setBackgroundColor(0xFF10151C);
        scroll.addView(page);
        TextView title = text("DUALTESTER", 27, 0xFFFFFFFF, true); page.addView(title);
        TextView subtitle = text("Native Android · USB diagnostics", 13, 0xFF9AA8B7, false); page.addView(subtitle);
        status = cardText(page, "CONNECTION\nNot connected", 0xFF1AAE66);
        model = cardText(page, "CONTROLLER\nWaiting for DualSense", 0xFFFFFFFF);
        Button connect = new Button(this); connect.setText("CONNECT CONTROLLER"); connect.setOnClickListener(v -> findController()); page.addView(connect);
        Button disconnect = new Button(this); disconnect.setText("DISCONNECT"); disconnect.setOnClickListener(v -> closeController()); page.addView(disconnect);
        section(page, "ANALOG STICKS");
        sticks = cardText(page, "Left X: —    Left Y: —\nRight X: —   Right Y: —", 0xFFFFFFFF);
        drift = cardText(page, "CENTERING CHECK\nMove both sticks, then release them. Measurements will appear here.", 0xFFB9C5D1);
        section(page, "TRIGGERS"); triggers = cardText(page, "L2: 0 / 255\nR2: 0 / 255", 0xFFFFFFFF);
        section(page, "BUTTON TEST"); buttons = cardText(page, "No buttons pressed", 0xFFFFFFFF);
        section(page, "USB REPORT"); raw = cardText(page, "Waiting for input reports…", 0xFF9AA8B7);
        section(page, "CONTROLLER LIFETIME DIAGNOSTICS");
        diagnostics = cardText(page, "Connect a DualSense to request firmware and lifetime usage counters.\n\nNot every controller firmware exposes every counter.", 0xFFFFFFFF);
        Button refreshDiagnostics = new Button(this);
        refreshDiagnostics.setText("REFRESH LIFETIME DATA");
        refreshDiagnostics.setOnClickListener(v -> refreshDiagnostics());
        page.addView(refreshDiagnostics);
        setContentView(scroll);
    }

    private void findController() {
        HashMap<String, UsbDevice> devices = usbManager.getDeviceList();
        for (UsbDevice d : devices.values()) {
            if (d.getVendorId() == SONY && (d.getProductId() == DUALSENSE || d.getProductId() == DUALSENSE_EDGE)) {
                if (usbManager.hasPermission(d)) openDevice(d); else requestPermission(d);
                return;
            }
        }
        setStatus("No DualSense detected. Check the USB-C cable supports data, then reconnect and tap Connect.");
    }

    private void requestPermission(UsbDevice device) {
        Intent intent = new Intent(ACTION_USB_PERMISSION);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getBroadcast(this, 0, intent, flags);
        usbManager.requestPermission(device, pi);
        setStatus("Waiting for Android USB permission…");
    }

    private void openDevice(UsbDevice device) {
        closeController();
        UsbDeviceConnection c = usbManager.openDevice(device);
        if (c == null) { setStatus("Android could not open the controller. Check USB permission and cable."); return; }
        UsbInterface chosen = null; UsbEndpoint in = null;
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface it = device.getInterface(i);
            if (it.getInterfaceClass() != UsbConstants.USB_CLASS_HID) continue;
            for (int e = 0; e < it.getEndpointCount(); e++) {
                UsbEndpoint ep = it.getEndpoint(e);
                if (ep.getDirection() == UsbConstants.USB_DIR_IN && ep.getType() == UsbConstants.USB_ENDPOINT_XFER_INT) { chosen = it; in = ep; break; }
            }
            if (chosen != null) break;
        }
        if (chosen == null || in == null) { c.close(); setStatus("DualSense found, but no USB HID input endpoint was available."); return; }
        if (!c.claimInterface(chosen, true)) { c.close(); setStatus("Could not claim the controller USB interface. Close other controller apps and retry."); return; }
        connection = c; claimedInterface = chosen; inputEndpoint = in;
        String name = device.getProductName();
        model.setText("CONTROLLER\n" + (name == null ? (device.getProductId() == DUALSENSE_EDGE ? "DualSense Edge" : "DualSense") : name) + String.format(Locale.US, "\nVID %04X · PID %04X", device.getVendorId(), device.getProductId()));
        setStatus("Connected over USB · Listening for controller input");
        startReader();
        diagnosticsInterfaceId = chosen.getId();
        diagnosticsEdge = device.getProductId() == DUALSENSE_EDGE;
        refreshDiagnostics();
    }

    private void refreshDiagnostics() {
        final UsbDeviceConnection active = connection;
        final int interfaceId = diagnosticsInterfaceId;
        final boolean edge = diagnosticsEdge;
        if (active == null || interfaceId < 0) {
            if (diagnostics != null) diagnostics.setText("Connect a DualSense over USB before requesting lifetime data.");
            return;
        }
        Thread old = diagnosticsReader;
        if (old != null && old.isAlive()) old.interrupt();
        diagnostics.setText("Requesting controller firmware and lifetime counters…\nKeep the controller connected.");
        diagnosticsReader = new Thread(() -> {
            String result = DualSenseDiagnostics.read(active, interfaceId, edge);
            ui.post(() -> {
                if (connection == active && diagnostics != null) diagnostics.setText(result);
            });
        }, "DualSense-Lifetime-Diagnostics");
        diagnosticsReader.start();
    }

    private void startReader() {
        reading = true;
        reader = new Thread(() -> {
            byte[] packet = new byte[Math.max(64, inputEndpoint.getMaxPacketSize())];
            while (reading && connection != null) {
                int n = connection.bulkTransfer(inputEndpoint, packet, packet.length, 100);
                if (n > 0) {
                    final byte[] data = new byte[n]; System.arraycopy(packet, 0, data, 0, n);
                    ui.post(() -> parseReport(data));
                }
            }
        }, "DualSense-USB-Reader");
        reader.start();
    }

    // USB report 0x01 includes its report ID at byte 0; browser WebHID strips it.
    private void parseReport(byte[] b) {
        int o = (b.length >= 64 && (b[0] & 255) == 0x01) ? 1 : 0;
        if (b.length < o + 10) return;
        int lx=u(b,o), ly=u(b,o+1), rx=u(b,o+2), ry=u(b,o+3), l2=u(b,o+4), r2=u(b,o+5);
        int a=u(b,o+7), bb=u(b,o+8), cc=u(b,o+9);
        boolean[] now = new boolean[19];
        int hat=a & 15; now[0]=hat==0||hat==1||hat==7; now[1]=hat==1||hat==2||hat==3; now[2]=hat==3||hat==4||hat==5; now[3]=hat==5||hat==6||hat==7;
        now[4]=(a&16)!=0; now[5]=(a&32)!=0; now[6]=(a&64)!=0; now[7]=(a&128)!=0;
        now[8]=(bb&1)!=0; now[9]=(bb&2)!=0; now[10]=(bb&4)!=0; now[11]=(bb&8)!=0;
        now[12]=(bb&16)!=0; now[13]=(bb&32)!=0; now[14]=(bb&64)!=0; now[15]=(bb&128)!=0;
        now[16]=(cc&1)!=0; now[17]=(cc&2)!=0; now[18]=(cc&4)!=0;
        StringBuilder active = new StringBuilder();
        for (int i=0;i<now.length;i++) { pressed[i]=now[i]; if(now[i]) { if(active.length()>0) active.append("  ·  "); active.append(buttonNames[i]); } }
        samples++; sumLx+=lx; sumLy+=ly; sumRx+=rx; sumRy+=ry;
        sticks.setText(String.format(Locale.US,"Left X: %3d    Left Y: %3d\nRight X: %3d   Right Y: %3d",lx,ly,rx,ry));
        triggers.setText(String.format(Locale.US,"L2: %3d / 255\nR2: %3d / 255",l2,r2));
        buttons.setText(active.length()==0 ? "No buttons pressed" : active.toString());
        double cx=(lx-128)/127.0, cy=(ly-128)/127.0, crx=(rx-128)/127.0, cry=(ry-128)/127.0;
        drift.setText(String.format(Locale.US,"CENTER OFFSET\nLeft: X %+.3f · Y %+.3f\nRight: X %+.3f · Y %+.3f\n\nRelease sticks to check their resting position. Small offsets can be normal; this is a raw measurement, not a definitive drift diagnosis.",cx,cy,crx,cry));
        StringBuilder hex=new StringBuilder(); for(int i=0;i<Math.min(b.length,24);i++) hex.append(String.format(Locale.US,"%02X ",u(b,i)));
        raw.setText("Report bytes: "+b.length+"\n"+hex.toString().trim());
    }

    private int u(byte[] b,int i) { return b[i]&255; }
    private void closeController() {
        reading=false;
        Thread diagnosticsThread = diagnosticsReader;
        diagnosticsReader = null;
        if (diagnosticsThread != null) diagnosticsThread.interrupt();
        diagnosticsInterfaceId = -1;
        if (connection!=null) { try { if(claimedInterface!=null) connection.releaseInterface(claimedInterface); } catch(Exception ignored) {} try { connection.close(); } catch(Exception ignored) {} }
        connection=null; claimedInterface=null; inputEndpoint=null;
    }
    private void setStatus(String s) { if(status!=null) status.setText("CONNECTION\n"+s); }
    private TextView cardText(LinearLayout parent,String value,int color) { TextView t=text(value,15,color,false); t.setPadding(dp(14),dp(14),dp(14),dp(14)); t.setBackgroundColor(0xFF1A232D); LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2); p.topMargin=dp(8); p.bottomMargin=dp(8); parent.addView(t,p); return t; }
    private void section(LinearLayout p,String s) { TextView t=text(s,12,0xFF1AAE66,true); t.setPadding(0,dp(18),0,dp(2)); p.addView(t); }
    private TextView text(String s,int size,int color,boolean bold) { TextView t=new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color); if(bold)t.setTypeface(null,1); return t; }
    private int dp(int v) { return (int)(v*getResources().getDisplayMetrics().density+0.5f); }
    @Override protected void onDestroy() { closeController(); try { unregisterReceiver(permissionReceiver); } catch(Exception ignored) {} super.onDestroy(); }
}
