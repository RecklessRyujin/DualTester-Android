package dev.reckless.dualtester;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.*;
import android.hardware.usb.*;
import android.hardware.input.InputManager;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.KeyEvent;
import android.view.InputDevice;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.os.*;
import android.graphics.Typeface;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.HashMap;
import java.util.Locale;

public class MainActivity extends Activity implements InputManager.InputDeviceListener {
    private static final int SONY=0x054C, DUALSENSE=0x0CE6, DUALSENSE_EDGE=0x0DF2;
    private static final String ACTION_USB_PERMISSION="dev.reckless.dualtester.USB_PERMISSION";
    private static final String ACTION_USB_PERMISSION_RESULT="dev.reckless.dualtester.USB_PERMISSION_RESULT";
    private UsbManager usbManager;
    private InputManager inputManager;
    private int bluetoothDeviceId=-1;
    private boolean bluetoothMode=false;
    private boolean bluetoothSearchRequested=false;
    private PopupWindow drawer;
    private View rootView;
    private volatile UsbDeviceConnection connection;
    private UsbDevice connectedUsbDevice;
    private UsbEndpoint inputEndpoint, outputEndpoint;
    private UsbInterface claimedInterface;
    private volatile boolean reading;
    private Thread reader, diagnosticsReader;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private LinearLayout content, nav;
    private TextView status, model, dashboardSummary, sticks, drift, triggers, buttons, raw, diagnostics, stickHint, screenTitle, drawerConnection, stickReadout, bluetoothEventDebug, lightValue;
    private View lightPreview;
    private String lastBluetoothEvent="No Bluetooth key events received yet.";
    private String lastBluetoothMotionEvent="No Bluetooth motion events received yet.";
    private int selectedLightColor=Color.rgb(0,64,255);
    private StickPadView leftStickView, rightStickView;
    private Button[] navButtons=new Button[5];
    private int activeTab=0, diagnosticsInterfaceId=-1;
    private boolean diagnosticsEdge=false, showRaw=true;
    private int samples=0;
    private double sumLx=0,sumLy=0,sumRx=0,sumRy=0;
    private int currentLx=128,currentLy=128,currentRx=128,currentRy=128,currentL2=0,currentR2=0;
    private String currentButtonText="No buttons pressed";
    private final boolean[] bluetoothKeyButtons=new boolean[19];
    private final boolean[] bluetoothMotionButtons=new boolean[19];
    private final String[] tabNames={"HOME","STICKS","BUTTONS","DIAGNOSTICS","SETTINGS"};
    private final String[] buttonNames={"D-pad Up","D-pad Right","D-pad Down","D-pad Left","Square","Cross","Circle","Triangle","L1","R1","L2","R2","Create","Options","L3","R3","PS","Touchpad","Mute"};
    private final BroadcastReceiver permissionReceiver=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            if(UsbManager.ACTION_USB_DEVICE_DETACHED.equals(i.getAction())){
                UsbDevice detached;
                if(Build.VERSION.SDK_INT>=33)detached=i.getParcelableExtra(UsbManager.EXTRA_DEVICE,UsbDevice.class);
                else detached=i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if(connection!=null&&detached!=null&&connectedUsbDevice!=null&&detached.getDeviceName().equals(connectedUsbDevice.getDeviceName())){
                    closeController();
                    setStatus("●  DISCONNECTED  ·  USB controller unplugged.");
                }
                return;
            }
            if(!ACTION_USB_PERMISSION_RESULT.equals(i.getAction()))return;
            UsbDevice d;
            if(Build.VERSION.SDK_INT>=33)d=i.getParcelableExtra(UsbManager.EXTRA_DEVICE,UsbDevice.class);
            else d=i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if(d==null)d=findConnectedDualSense();
            final UsbDevice grantedDevice=d;
            boolean granted=i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED,false);
            if(granted&&grantedDevice!=null){
                setStatus("USB ACCESS GRANTED\\nConnecting automatically…");
                ui.post(()->openDeviceAfterPermission(grantedDevice,0));
            }else if(granted){
                setStatus("USB access granted. Rechecking connected controller…");
                ui.postDelayed(()->{
                    UsbDevice found=findConnectedDualSense();
                    if(found!=null)openDeviceAfterPermission(found,0);
                    else setStatus("USB access granted, but the DualSense could not be identified. Reconnect the cable and retry.");
                },300);
            }else setStatus("USB permission denied. Tap Connect to try again.");
        }
    };

    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        getWindow().setStatusBarColor(0xFF10151C);
        getWindow().setNavigationBarColor(0xFF0B1118);
        if(Build.VERSION.SDK_INT>=29){
            getWindow().setNavigationBarContrastEnforced(false);
            getWindow().setStatusBarContrastEnforced(false);
        }
        if(Build.VERSION.SDK_INT>=30) getWindow().setDecorFitsSystemWindows(false);
        usbManager=(UsbManager)getSystemService(USB_SERVICE);
        inputManager=(InputManager)getSystemService(INPUT_SERVICE);
        if(inputManager!=null) inputManager.registerInputDeviceListener(this,ui);
        IntentFilter filter=new IntentFilter(ACTION_USB_PERMISSION_RESULT);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if(Build.VERSION.SDK_INT>=33) registerReceiver(permissionReceiver,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(permissionReceiver,filter);
        buildShell();
        showTab(0);
        setStatus("●  DISCONNECTED\nTap Connect via USB or pair a controller over Bluetooth.");
    }

    private void buildShell(){
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(1);
        root.setBackgroundColor(0xFF0B1118);

        LinearLayout header=new LinearLayout(this);
        header.setOrientation(1);
        header.setPadding(dp(18),dp(10),dp(18),dp(14));
        header.setBackgroundColor(0xFF101821);

        LinearLayout toolbar=new LinearLayout(this);
        toolbar.setOrientation(0);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        TextView menu=text("☰",25,0xFFFFFFFF,true);
        menu.setGravity(Gravity.CENTER);
        menu.setBackground(rounded(0xFF1B2833,0xFF30404D,dp(13)));
        toolbar.addView(menu,new LinearLayout.LayoutParams(dp(46),dp(44)));
        menu.setOnClickListener(v->showDrawer());

        LinearLayout brandBox=new LinearLayout(this);
        brandBox.setOrientation(1);
        brandBox.setPadding(dp(12),0,0,0);
        TextView brand=text("DUALTESTER",18,0xFFFFFFFF,true);
        brandBox.addView(brand);
        TextView sub=text("CONTROLLER LAB  /  ANDROID",9,0xFF8FA0B1,true);
        brandBox.addView(sub);
        toolbar.addView(brandBox,new LinearLayout.LayoutParams(0,-2,1));
        TextView version=text("BETA",9,0xFF1AAE66,true);
        version.setPadding(dp(9),dp(6),dp(9),dp(6));
        version.setBackground(rounded(0x1F1AAE66,0x661AAE66,dp(20)));
        toolbar.addView(version);
        header.addView(toolbar);

        LinearLayout statePanel=new LinearLayout(this);
        statePanel.setOrientation(1);
        statePanel.setPadding(dp(14),dp(11),dp(14),dp(10));
        statePanel.setBackground(rounded(0xFF17232D,0xFF2B3A47,dp(14)));
        LinearLayout.LayoutParams stateLp=new LinearLayout.LayoutParams(-1,-2);
        stateLp.topMargin=dp(12);
        header.addView(statePanel,stateLp);
        status=text("●  DISCONNECTED  /  READY",12,0xFFFFC46B,true);
        statePanel.addView(status);
        model=text("No controller session",11,0xFF9AA8B7,false);
        model.setPadding(0,dp(4),0,0);
        statePanel.addView(model);
        root.addView(header);

        nav=new LinearLayout(this);
        nav.setVisibility(View.GONE);
        navButtons=new Button[5];
        root.addView(nav,new LinearLayout.LayoutParams(0,0));

        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        content=new LinearLayout(this);
        content.setOrientation(1);
        content.setPadding(dp(18),dp(18),dp(18),dp(34));
        scroll.addView(content);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(root);
        rootView=root;
        applySystemBarInsets(root,0,0,0,0);
    }

    private void applySystemBarInsets(View target,int left,int top,int right,int bottom){
        if(Build.VERSION.SDK_INT>=30){
            target.setOnApplyWindowInsetsListener((view,insets)->{
                android.graphics.Insets bars=insets.getInsets(android.view.WindowInsets.Type.systemBars());
                view.setPadding(left,top+bars.top,right,bottom+bars.bottom);
                return insets;
            });
            target.requestApplyInsets();
        }else target.setFitsSystemWindows(true);
    }

    private void showTab(int index){
        activeTab=Math.max(0,Math.min(4,index));
        content.removeAllViews();
        if(screenTitle!=null)screenTitle.setText(tabNames[activeTab]);
        if(index==0)buildHome();
        else if(index==1)buildSticks();
        else if(index==2)buildButtons();
        else if(index==3){buildDiagnostics();refreshDiagnostics();}
        else buildSettings();
        if(drawer!=null&&drawer.isShowing())drawer.dismiss();
    }

    private void buildHome(){
        heading("OVERVIEW","Your DualSense controller workspace");
        dashboardSummary=card(content,"No controller connected\nConnect over USB or Bluetooth to begin testing.",0xFFFFFFFF);
        section("CONNECTION");
        actionButton(content,"CONNECT VIA USB",()->findController());
        secondaryActionButton(content,"PAIR BLUETOOTH CONTROLLER",()->openBluetoothSettings());
        secondaryActionButton(content,"DISCONNECT",()->closeController());
        section("TEST YOUR CONTROLLER");
        navigationCard("01","ANALOG STICKS","Live stick position, centering and drift checks",1);
        navigationCard("02","BUTTON TESTER","Buttons, D-pad, stick clicks and trigger response",2);
        navigationCard("03","DIAGNOSTICS","USB reports and controller-reported information",3);
        section("QUICK NOTES");
        infoCard("USB CONNECTION","Use a USB-C data cable. Tap Connect via USB and approve Android's device-access prompt.");
        infoCard("BLUETOOTH CONNECTION","Pair the controller in Android Bluetooth settings, return to DualTester, then test the live Android gamepad input.");
        updateDashboard();
    }

    private void buildSticks(){
        heading("ANALOG STICKS","Live position, centering and drift inspection");
        TextView intro=text("Move each stick through its full range, then release it. The dot shows the live position; the crosshair marks the electrical center.",13,0xFFB7C4D0,false);
        intro.setLineSpacing(dp(2),1f);intro.setPadding(0,0,0,dp(14));content.addView(intro);
        LinearLayout pair=new LinearLayout(this);pair.setOrientation(1);
        leftStickView=new StickPadView(this,"LEFT STICK");
        rightStickView=new StickPadView(this,"RIGHT STICK");
        addStickPanel(pair,leftStickView);
        addStickPanel(pair,rightStickView);
        content.addView(pair);
        section("LIVE AXIS VALUES");
        stickReadout=card(content,stickValuesText(),0xFFFFFFFF);
        section("CENTERING / DRIFT CHECK");
        drift=card(content,driftText(),0xFFB9C5D1);
        section("SAMPLE STATISTICS");
        stickHint=card(content,sampleText(),0xFF9AA8B7);
        actionButton(content,"RESET SAMPLE AVERAGES",()->{samples=0;sumLx=sumLy=sumRx=sumRy=0;refreshStickScreen();});
        infoCard("HOW TO INTERPRET","A centered stick should return close to X 128 / Y 128. A small offset can be normal. Compare the resting position over time; this screen reports raw input and does not apply a deadzone or claim a definitive hardware diagnosis.");
        refreshStickScreen();
    }
    private void addStickPanel(LinearLayout parent,StickPadView pad){
        LinearLayout box=new LinearLayout(this);box.setOrientation(1);box.setPadding(dp(13),dp(12),dp(13),dp(12));
        box.setBackground(rounded(0xFF17222C,0xFF2B3B48,dp(16)));
        TextView label=text(pad.getLabel(),11,0xFF55D99A,true);label.setLetterSpacing(0.1f);box.addView(label);
        LinearLayout.LayoutParams vp=new LinearLayout.LayoutParams(-1,dp(190));vp.topMargin=dp(5);box.addView(pad,vp);
        TextView note=text("CENTER  128 / 128     RANGE  0–255",9,0xFF8193A3,true);note.setGravity(Gravity.CENTER);note.setPadding(0,dp(3),0,0);box.addView(note);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(10);parent.addView(box,lp);
    }
    private String stickValuesText(){
        return String.format(Locale.US,"LEFT     X %3d     Y %3d\nRIGHT  X %3d     Y %3d",currentLx,currentLy,currentRx,currentRy);
    }
    private String driftText(){
        return String.format(Locale.US,"LEFT   X %+.3f   Y %+.3f\nRIGHT X %+.3f   Y %+.3f\n\nCenter reference: 128 / 128",
            (currentLx-128)/127.0,(currentLy-128)/127.0,(currentRx-128)/127.0,(currentRy-128)/127.0);
    }
    private String sampleText(){
        if(samples==0)return "Samples collected: 0\nMove a stick to begin collecting input.";
        return String.format(Locale.US,"Samples collected: %d\nLEFT average   X %.1f   Y %.1f\nRIGHT average X %.1f   Y %.1f",
            samples,sumLx/samples,sumLy/samples,sumRx/samples,sumRy/samples);
    }
    private void refreshStickScreen(){
        if(leftStickView!=null)leftStickView.setPosition(currentLx,currentLy);
        if(rightStickView!=null)rightStickView.setPosition(currentRx,currentRy);
        if(stickReadout!=null)stickReadout.setText(stickValuesText());
        if(drift!=null)drift.setText(driftText());
        if(stickHint!=null)stickHint.setText(sampleText());
    }

    private void buildButtons(){
        heading("BUTTON TESTER","Check every control and analog trigger");
        buttons=card(content,currentButtonText,0xFFFFFFFF);
        section("BLUETOOTH INPUT EVENT INSPECTOR");
        bluetoothEventDebug=card(content,lastBluetoothEvent+"\n\n"+lastBluetoothMotionEvent,0xFF9AA8B7);
        section("TRIGGER RESPONSE");
        triggers=card(content,String.format(Locale.US,"L2  %3d / 255\nR2  %3d / 255",currentL2,currentR2),0xFFFFFFFF);
        section("TEST CHECKLIST");
        infoCard("FACE BUTTONS","Test Cross, Circle, Square and Triangle individually, then hold two or more together.");
        infoCard("SHOULDERS & TRIGGERS","Test L1 / R1 and squeeze L2 / R2 gradually. Trigger values should rise smoothly.");
        infoCard("D-PAD & STICKS","Test all four D-pad directions, then click L3 and R3.");
        infoCard("SYSTEM CONTROLS","Test Create, Options, PS, touchpad click and Mute where exposed by the device.");
    }

    private void buildDiagnostics(){
        heading("DIAGNOSTICS","Connection health and controller data");
        actionButton(content,"REFRESH DIAGNOSTICS",()->refreshDiagnostics());
        diagnostics=card(content,bluetoothConnected()?"BLUETOOTH INPUT ACTIVE\nLive gamepad input is available. USB-only feature reports are not available in this connection mode.":"Connect a controller to view connection diagnostics.",0xFFFFFFFF);
        section(bluetoothConnected()?"BLUETOOTH INPUT SNAPSHOT":"USB INPUT REPORT");
        raw=card(content,bluetoothConnected()?"RAW USB REPORT NOT AVAILABLE\nThe current connection uses Android Bluetooth gamepad events.":"No USB input report received yet.",0xFF9AA8B7);
        raw.setVisibility(showRaw?View.VISIBLE:View.GONE);
        section("CAPABILITY NOTES");
        infoCard("LIVE INPUT","Analog sticks, buttons and triggers are tested over USB and supported Bluetooth gamepad connections.");
        infoCard("CONTROLLER LIFETIME DATA","When connected by USB, DualTester requests the controller's supported firmware and lifetime usage feature reports, including stored button-use counters where the controller returns them. This is controller-stored data, not an app session estimate. Some fields may be unavailable depending on controller model, firmware or response.");
        infoCard("BLUETOOTH LIMITATION","Bluetooth mode can test live input, but Android does not expose the raw DualSense feature reports needed to read its stored lifetime counters. Connect by USB to request the controller-reported lifetime data.");
    }

    private void buildSettings(){
        heading("SETTINGS","Configure the tester");
        section("CONTROLLER CONNECTION");
        infoCard("CURRENT CONNECTION",connection!=null?"USB controller is connected.":bluetoothConnected()?"Bluetooth controller is connected.":"No controller is currently connected.");
        actionButton(content,"CONNECT VIA USB",()->findController());
        secondaryActionButton(content,"OPEN BLUETOOTH SETTINGS",()->openBluetoothSettings());
        secondaryActionButton(content,"DISCONNECT CONTROLLER",()->closeController());
        section("DIAGNOSTICS DISPLAY");
        LinearLayout option=new LinearLayout(this);option.setGravity(Gravity.CENTER_VERTICAL);option.setPadding(dp(14),dp(10),dp(12),dp(10));
        option.setBackground(rounded(0xFF17222C,0xFF2B3B48,dp(13)));
        LinearLayout copy=new LinearLayout(this);copy.setOrientation(1);
        copy.addView(text("Show raw USB input report",13,0xFFEAF0F4,true));
        TextView detail=text("Display the latest received USB report bytes on the Diagnostics screen.",10,0xFF91A2B2,false);detail.setPadding(0,dp(3),0,0);copy.addView(detail);
        option.addView(copy,new LinearLayout.LayoutParams(0,-2,1));
        Switch rawSwitch=new Switch(this);rawSwitch.setChecked(showRaw);option.addView(rawSwitch);
        rawSwitch.setOnCheckedChangeListener((v,checked)->{showRaw=checked;if(raw!=null)raw.setVisibility(checked?View.VISIBLE:View.GONE);});
        addCard(option);
        section("CONTROLLER LIGHTING");
        buildLightingControls();
        section("DATA");
        secondaryActionButton(content,"RESET STICK SAMPLE AVERAGES",()->{samples=0;sumLx=sumLy=sumRx=sumRy=0;refreshStickScreen();});
        section("ABOUT DUALTESTER");
        infoCard("SUPPORTED CONTROLLERS","Sony DualSense and DualSense Edge. USB uses the controller's HID input interface; Bluetooth uses Android's gamepad input framework.");
        infoCard("PRIVACY","The app does not request microphone recording permission and does not record audio. Android may display its own USB-device audio warning when granting access.");
        infoCard("LIMITATIONS","Bluetooth diagnostics depend on the axes and buttons Android exposes. USB feature-report availability depends on the controller, firmware and Android USB access.");
    }

    private void buildLightingControls(){
        TextView note=text("Change the DualSense light bar color. Android's standard Bluetooth gamepad API cannot send the controller's raw HID output reports, so lighting control is currently available over USB only.",11,0xFF9AA8B7,false);
        note.setPadding(0,0,0,dp(10));content.addView(note);
        lightPreview=new View(this);
        lightPreview.setBackground(rounded(selectedLightColor,0xFF344653,dp(14)));
        LinearLayout.LayoutParams previewParams=new LinearLayout.LayoutParams(-1,dp(42));previewParams.bottomMargin=dp(8);content.addView(lightPreview,previewParams);
        lightValue=text(String.format(Locale.US,"RGB  %d, %d, %d",Color.red(selectedLightColor),Color.green(selectedLightColor),Color.blue(selectedLightColor)),12,0xFFEAF0F4,true);
        content.addView(lightValue);
        addColorSlider("RED",0);
        addColorSlider("GREEN",1);
        addColorSlider("BLUE",2);
        addColorPreset("BLUE  ·  DEFAULT",0,64,255);
        addColorPreset("RED",255,0,0);
        addColorPreset("GREEN",0,255,80);
        addColorPreset("PURPLE",160,32,255);
        addColorPreset("WHITE",255,255,255);
        addColorPreset("ORANGE",255,96,0);
        actionButton(content,"APPLY LIGHT BAR COLOR",()->applyControllerLightColor());
        secondaryActionButton(content,"RESET DEFAULT BLUE",()->{selectedLightColor=Color.rgb(0,64,255);refreshLightPreview();applyControllerLightColor();});
    }
    private void addColorSlider(String label,int channel){
        LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(0,dp(4),0,dp(4));
        TextView name=text(label,10,0xFF9AA8B7,true);row.addView(name,new LinearLayout.LayoutParams(dp(54),-2));
        SeekBar slider=new SeekBar(this);slider.setMax(255);
        int initial=channel==0?Color.red(selectedLightColor):channel==1?Color.green(selectedLightColor):Color.blue(selectedLightColor);
        slider.setProgress(initial);row.addView(slider,new LinearLayout.LayoutParams(0,dp(34),1));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            @Override public void onProgressChanged(SeekBar seekBar,int value,boolean fromUser){
                if(!fromUser)return;
                int r=Color.red(selectedLightColor),g=Color.green(selectedLightColor),b=Color.blue(selectedLightColor);
                if(channel==0)r=value;else if(channel==1)g=value;else b=value;
                selectedLightColor=Color.rgb(r,g,b);refreshLightPreview();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar){}
            @Override public void onStopTrackingTouch(SeekBar seekBar){}
        });
        content.addView(row);
    }
    private void addColorPreset(String label,int r,int g,int b){
        secondaryActionButton(content,label,()->{selectedLightColor=Color.rgb(r,g,b);refreshLightPreview();});
    }
    private void refreshLightPreview(){
        if(lightPreview!=null)lightPreview.setBackground(rounded(selectedLightColor,0xFF344653,dp(14)));
        if(lightValue!=null)lightValue.setText(String.format(Locale.US,"RGB  %d, %d, %d",Color.red(selectedLightColor),Color.green(selectedLightColor),Color.blue(selectedLightColor)));
    }
    private void applyControllerLightColor(){
        if(connection==null){setStatus(bluetoothConnected()?"Light bar control is not available over Android Bluetooth gamepad mode. Connect by USB to change the controller lighting.":"Connect the controller by USB before applying a light color.");return;}
        final UsbDeviceConnection active=connection;
        final UsbEndpoint endpoint=outputEndpoint;
        final int intf=diagnosticsInterfaceId;
        final int color=selectedLightColor;
        setStatus("Sending light bar color over USB…");
        new Thread(()->{
            byte[] report=new byte[48];
            report[0]=0x02;
            report[2]=0x04;
            report[45]=(byte)Color.red(color);
            report[46]=(byte)Color.green(color);
            report[47]=(byte)Color.blue(color);
            int sent=-1;
            try{
                if(endpoint!=null)sent=active.bulkTransfer(endpoint,report,report.length,1000);
                if(sent<0){
                    byte[] controlPayload=new byte[47];
                    System.arraycopy(report,1,controlPayload,0,controlPayload.length);
                    sent=active.controlTransfer(0x21,0x09,0x0202,intf,controlPayload,controlPayload.length,1000);
                }
            }catch(Exception ignored){}
            final int result=sent;
            ui.post(()->{
                if(connection!=active)return;
                if(result>=0)setStatus("Light bar color command sent over USB. Check the controller.");
                else setStatus("The controller did not accept the USB lighting command. The HID output endpoint may be unavailable.");
            });
        },"DualSense-Light-Output").start();
    }

    private void showDrawer(){
        if(drawer!=null&&drawer.isShowing()){drawer.dismiss();return;}
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(1);
        panel.setPadding(dp(18),dp(26),dp(18),dp(18));panel.setBackgroundColor(0xFF0E1720);
        applySystemBarInsets(panel,dp(18),dp(26),dp(18),dp(18));
        TextView brand=text("dualtester",25,0xFFF3F6F8,true);panel.addView(brand);
        TextView sub=text("CONTROLLER TESTING LAB",9,0xFF55D99A,true);sub.setLetterSpacing(0.15f);sub.setPadding(0,dp(4),0,dp(18));panel.addView(sub);
        LinearLayout session=new LinearLayout(this);session.setOrientation(1);session.setPadding(dp(13),dp(12),dp(13),dp(12));
        session.setBackground(rounded(0xFF172630,0xFF2C414D,dp(14)));
        TextView state=text(controllerConnected()?"●  CONTROLLER CONNECTED":"○  NO ACTIVE CONTROLLER",11,controllerConnected()?0xFF55D99A:0xFFFFC46B,true);session.addView(state);
        TextView detail=text(connection!=null?"USB HID connection":bluetoothConnected()?"Bluetooth gamepad connection":"Connect a controller to start testing.",10,0xFF9AA8B7,false);detail.setPadding(0,dp(5),0,0);session.addView(detail);
        LinearLayout.LayoutParams sl=new LinearLayout.LayoutParams(-1,-2);sl.bottomMargin=dp(22);panel.addView(session,sl);
        TextView group=text("WORKSPACE",9,0xFF718394,true);group.setLetterSpacing(0.14f);group.setPadding(dp(4),0,0,dp(9));panel.addView(group);
        String[] labels={"Overview","Analog sticks","Button tester","Diagnostics","Settings"};
        String[] descriptions={"Connection and test shortcuts","Live stick position and centering","Buttons, D-pad and trigger response","USB reports and connection details","Connection and display preferences"};
        String[] icons={"⌂","◎","✣","▤","⚙"};
        for(int i=0;i<labels.length;i++){
            final int tab=i;boolean selected=activeTab==i;
            LinearLayout item=new LinearLayout(this);item.setOrientation(1);item.setPadding(dp(13),dp(10),dp(10),dp(10));
            item.setBackground(rounded(selected?0xFF173B30:0xFF15212B,selected?0xFF1AAE66:0xFF263743,dp(12)));
            LinearLayout top=new LinearLayout(this);top.setGravity(Gravity.CENTER_VERTICAL);
            TextView glyph=text(icons[i],19,selected?0xFF55D99A:0xFF9AA8B7,true);top.addView(glyph,new LinearLayout.LayoutParams(dp(31),dp(28)));
            TextView label=text(labels[i],13,selected?0xFFFFFFFF:0xFFE0E7ED,true);top.addView(label);
            if(selected){TextView current=text("CURRENT",8,0xFF55D99A,true);current.setGravity(Gravity.CENTER);LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-2,dp(20));cp.gravity=Gravity.RIGHT;cp.leftMargin=dp(8);top.addView(current,cp);}
            item.addView(top);
            TextView desc=text(descriptions[i],10,0xFF8293A2,false);desc.setPadding(dp(31),dp(2),0,0);item.addView(desc);
            LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(-1,-2);ip.bottomMargin=dp(7);panel.addView(item,ip);
            item.setOnClickListener(v->showTab(tab));
        }
        View spacer=new View(this);panel.addView(spacer,new LinearLayout.LayoutParams(1,0,1));
        View line=new View(this);line.setBackgroundColor(0xFF293743);panel.addView(line,new LinearLayout.LayoutParams(-1,dp(1)));
        TextView actions=text("QUICK ACTIONS",9,0xFF718394,true);actions.setLetterSpacing(0.14f);actions.setPadding(dp(4),dp(16),0,dp(9));panel.addView(actions);
        drawerAction(panel,"＋  Connect via USB",()->{drawer.dismiss();findController();},true);
        drawerAction(panel,"⌁  Bluetooth settings",()->{drawer.dismiss();openBluetoothSettings();},false);
        TextView foot=text("DUALSENSE  ·  DUALSENSE EDGE",9,0xFF718394,true);foot.setGravity(Gravity.CENTER);foot.setPadding(0,dp(15),0,0);panel.addView(foot);
        int drawerWidth=Math.min(dp(340),getResources().getDisplayMetrics().widthPixels-dp(38));
        drawer=new PopupWindow(panel,drawerWidth,-1,true);drawer.setBackgroundDrawable(new ColorDrawable(0xFF0E1720));
        drawer.setOutsideTouchable(true);drawer.setElevation(dp(24));drawer.setAnimationStyle(android.R.style.Animation_Dialog);
        drawer.showAtLocation(rootView,Gravity.START,0,0);
    }

    private void drawerAction(LinearLayout parent,String label,Runnable action,boolean primary){
        TextView item=text(label,12,primary?0xFFFFFFFF:0xFFD4DDE5,true);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(dp(13),0,dp(8),0);
        item.setBackground(rounded(primary?0xFF147B4A:0xFF1B2833,primary?0xFF1AAE66:0xFF30404D,dp(10)));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(45));
        lp.bottomMargin=dp(7);
        parent.addView(item,lp);
        item.setOnClickListener(v->action.run());
    }

    private void openBluetoothSettings(){
        bluetoothSearchRequested=true;
        try{
            startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
            setStatus("BLUETOOTH PAIRING\nPair your DualSense in Android Bluetooth settings, then return here.");
        }catch(Exception e){setStatus("Bluetooth settings are unavailable on this device.");}
    }

    private boolean isDualSenseInput(InputDevice d){
        if(d==null)return false;
        if(d.getVendorId()==SONY&&(d.getProductId()==DUALSENSE||d.getProductId()==DUALSENSE_EDGE))return true;
        String n=d.getName()==null?"":d.getName().toLowerCase(Locale.US);
        return n.contains("dualsense")||n.equals("wireless controller");
    }

    private void scanBluetoothController(){
        if(inputManager==null||connection!=null||!bluetoothSearchRequested)return;
        for(int id:inputManager.getInputDeviceIds()){
            InputDevice d=inputManager.getInputDevice(id);
            if(isDualSenseInput(d)&&!d.isVirtual()){
                if(bluetoothDeviceId!=id){java.util.Arrays.fill(bluetoothKeyButtons,false);java.util.Arrays.fill(bluetoothMotionButtons,false);}
                bluetoothDeviceId=id;bluetoothMode=true;
                String name=d.getName()==null?"DualSense":d.getName();
                model.setText(name+"  ·  BLUETOOTH / ANDROID GAMEPAD");
                setStatus("●  BLUETOOTH CONNECTED\nAndroid gamepad input is active.");
                updateDashboard();return;
            }
        }
        if(bluetoothMode&&bluetoothDeviceId>=0){
            bluetoothMode=false;bluetoothDeviceId=-1;
            if(connection==null){model.setText("NO CONTROLLER");setStatus("●  DISCONNECTED\nNo active controller session.");}
            updateDashboard();
        }
    }

    private int axisByte(float v){return Math.max(0,Math.min(255,Math.round((Math.max(-1f,Math.min(1f,v))+1f)*127.5f)));}
    private float readStickAxis(MotionEvent e,int preferred,int fallback){
        InputDevice d=e.getDevice();
        InputDevice.MotionRange range=d==null?null:d.getMotionRange(preferred,e.getSource());
        int axis=preferred;
        if(range==null){axis=fallback;range=d==null?null:d.getMotionRange(axis,e.getSource());}
        float value=e.getAxisValue(axis);
        if(range==null)return value;
        float max=Math.max(Math.abs(range.getMin()),Math.abs(range.getMax()));
        return max>0f?Math.max(-1f,Math.min(1f,value/max)):value;
    }
    private int triggerByte(float v){
        return Math.max(0,Math.min(255,Math.round(v*255f)));
    }
    private float normalizedTrigger(MotionEvent event,int axis,int fallbackAxis){
        InputDevice device=event.getDevice();
        int selectedAxis=axis;
        InputDevice.MotionRange range=device==null?null:device.getMotionRange(axis,event.getSource());
        if(range==null){
            selectedAxis=fallbackAxis;
            range=device==null?null:device.getMotionRange(selectedAxis,event.getSource());
        }
        float value=event.getAxisValue(selectedAxis);
        if(range!=null){
            float span=range.getMax()-range.getMin();
            if(span>0f)value=(value-range.getMin())/span;
        }else if(value<0f){
            value=(value+1f)*0.5f;
        }
        return Math.max(0f,Math.min(1f,value));
    }
    private void updateBluetoothMotion(MotionEvent e){
        currentLx=axisByte(readStickAxis(e,MotionEvent.AXIS_X,MotionEvent.AXIS_X));
        currentLy=axisByte(readStickAxis(e,MotionEvent.AXIS_Y,MotionEvent.AXIS_Y));
        // Android's standard joystick layout uses Z/RZ for the right stick. Some
        // controllers expose RX/RY instead; choose by advertised axis range, not
        // by whether the current value happens to be zero (a centered stick is zero).
        currentRx=axisByte(readStickAxis(e,MotionEvent.AXIS_Z,MotionEvent.AXIS_RX));
        currentRy=axisByte(readStickAxis(e,MotionEvent.AXIS_RZ,MotionEvent.AXIS_RY));

        currentL2=triggerByte(normalizedTrigger(e,MotionEvent.AXIS_LTRIGGER,MotionEvent.AXIS_BRAKE));
        currentR2=triggerByte(normalizedTrigger(e,MotionEvent.AXIS_RTRIGGER,MotionEvent.AXIS_GAS));

        samples++;sumLx+=currentLx;sumLy+=currentLy;sumRx+=currentRx;sumRy+=currentRy;
        refreshStickScreen();
        if(triggers!=null)triggers.setText(String.format(Locale.US,"L2   %3d / 255\nR2   %3d / 255",currentL2,currentR2));

        int hatX=Math.round(e.getAxisValue(MotionEvent.AXIS_HAT_X));
        int hatY=Math.round(e.getAxisValue(MotionEvent.AXIS_HAT_Y));
        // Android delivers controller buttons as KeyEvents; getButtonState() is
        // intended for mouse/stylus buttons. Keep only the D-pad hat state here.
        java.util.Arrays.fill(bluetoothMotionButtons,false);
        bluetoothMotionButtons[0]=hatY<0;bluetoothMotionButtons[1]=hatX>0;
        bluetoothMotionButtons[2]=hatY>0;bluetoothMotionButtons[3]=hatX<0;
        bluetoothMotionButtons[17]=(e.getButtonState()&MotionEvent.BUTTON_PRIMARY)!=0;
        bluetoothMotionButtons[18]=(e.getButtonState()&MotionEvent.BUTTON_SECONDARY)!=0;
        renderBluetoothButtons();
        updateDashboard();
    }

    private void renderBluetoothButtons(){
        StringBuilder pressed=new StringBuilder();
        for(int i=0;i<buttonNames.length;i++){
            if(bluetoothKeyButtons[i]||bluetoothMotionButtons[i]){
                if(pressed.length()>0)pressed.append("  ·  ");
                pressed.append(buttonNames[i]);
            }
        }
        currentButtonText=pressed.length()==0
                ?"No buttons pressed"
                :"PRESSED: "+pressed.toString();
        if(buttons!=null)buttons.setText(currentButtonText);
    }

    private int extraButtonIndex(int key){
        switch(key){
            case KeyEvent.KEYCODE_MUTE:case KeyEvent.KEYCODE_VOLUME_MUTE:case 248:return 18; // KEYCODE_MICMUTE (Android keycode 248)
            case KeyEvent.KEYCODE_BUTTON_1:return 17;
            case KeyEvent.KEYCODE_BUTTON_2:return 18;
            case KeyEvent.KEYCODE_ENTER:return 17;
            default:return -1;
        }
    }
    private boolean[] combinedBluetoothButtons(){boolean[] state=new boolean[19];for(int i=0;i<19;i++)state[i]=bluetoothKeyButtons[i]||bluetoothMotionButtons[i];return state;}
    private int buttonIndex(int key){
        switch(key){
            case KeyEvent.KEYCODE_DPAD_UP:return 0;case KeyEvent.KEYCODE_DPAD_RIGHT:return 1;case KeyEvent.KEYCODE_DPAD_DOWN:return 2;case KeyEvent.KEYCODE_DPAD_LEFT:return 3;
            case KeyEvent.KEYCODE_BUTTON_X:return 4;case KeyEvent.KEYCODE_BUTTON_A:return 5;case KeyEvent.KEYCODE_BUTTON_B:return 6;case KeyEvent.KEYCODE_BUTTON_Y:return 7;
            case KeyEvent.KEYCODE_BUTTON_L1:return 8;case KeyEvent.KEYCODE_BUTTON_R1:return 9;case KeyEvent.KEYCODE_BUTTON_L2:return 10;case KeyEvent.KEYCODE_BUTTON_R2:return 11;
            case KeyEvent.KEYCODE_BUTTON_SELECT:return 12;case KeyEvent.KEYCODE_BUTTON_START:return 13;case KeyEvent.KEYCODE_BUTTON_THUMBL:return 14;case KeyEvent.KEYCODE_BUTTON_THUMBR:return 15;
            case KeyEvent.KEYCODE_BUTTON_MODE:return 16;case KeyEvent.KEYCODE_BUTTON_1:return 17;
            case KeyEvent.KEYCODE_BUTTON_2:return 18;default:return -1;
        }
    }
    private boolean handleBluetoothKey(KeyEvent e,boolean down){
        InputDevice source=e.getDevice();
        if(!isDualSenseInput(source))return false;
        if(bluetoothDeviceId!=e.getDeviceId()){bluetoothDeviceId=e.getDeviceId();bluetoothMode=true;}
        int index=buttonIndex(e.getKeyCode());if(index<0)index=extraButtonIndex(e.getKeyCode());if(index<0)return false;
        boolean changed=bluetoothKeyButtons[index]!=down;
        bluetoothKeyButtons[index]=down;
        renderBluetoothButtons();
        return true;
    }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent event){
        if(event.getDevice()!=null&&isDualSenseInput(event.getDevice())){
            int source=event.getSource(),action=event.getActionMasked();
            if((source&InputDevice.SOURCE_MOUSE)==InputDevice.SOURCE_MOUSE &&
                    (action==MotionEvent.ACTION_BUTTON_PRESS||action==MotionEvent.ACTION_BUTTON_RELEASE) &&
                    event.getActionButton()==MotionEvent.BUTTON_PRIMARY){
                if(bluetoothDeviceId!=event.getDeviceId()){bluetoothDeviceId=event.getDeviceId();bluetoothMode=true;}
                boolean down=action==MotionEvent.ACTION_BUTTON_PRESS;
                boolean changed=bluetoothKeyButtons[17]!=down;bluetoothKeyButtons[17]=down;
                renderBluetoothButtons();return true;
            }
        }
        if(event.getDevice()!=null&&isDualSenseInput(event.getDevice())&&connection==null&&
                (event.getSource()&InputDevice.SOURCE_JOYSTICK)==InputDevice.SOURCE_JOYSTICK){
            lastBluetoothMotionEvent=String.format(Locale.US,"MOTION EVENT  ·  SOURCE 0x%X\nButton state: 0x%X  ·  Action: %d  ·  Device: %s",
                    event.getSource(),event.getButtonState(),event.getActionMasked(),event.getDevice().getName());
            if(bluetoothEventDebug!=null)bluetoothEventDebug.setText(lastBluetoothEvent+"\n\n"+lastBluetoothMotionEvent);
        }
        if(event.getActionMasked()==MotionEvent.ACTION_MOVE&&event.getDevice()!=null&&isDualSenseInput(event.getDevice())&&
                (event.getSource()&InputDevice.SOURCE_JOYSTICK)==InputDevice.SOURCE_JOYSTICK){
            if(bluetoothDeviceId!=event.getDeviceId())scanBluetoothController();
            if(bluetoothDeviceId==event.getDeviceId()){bluetoothMode=true;updateBluetoothMotion(event);return true;}
        }
        return super.dispatchGenericMotionEvent(event);
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        if(isDualSenseInput(event.getDevice())&&connection==null){
            lastBluetoothEvent=String.format(Locale.US,"%s  ·  %s (%d)\nScan code: %d  ·  Source: 0x%X  ·  Device: %s",
                    event.getAction()==KeyEvent.ACTION_DOWN?"KEY DOWN":"KEY UP",
                    KeyEvent.keyCodeToString(event.getKeyCode()),event.getKeyCode(),event.getScanCode(),
                    event.getSource(),event.getDevice().getName());
            if(bluetoothEventDebug!=null)bluetoothEventDebug.setText(lastBluetoothEvent+"\n\n"+lastBluetoothMotionEvent);
        }
        if(event.getAction()==KeyEvent.ACTION_DOWN&&handleBluetoothKey(event,true))return true;
        if(event.getAction()==KeyEvent.ACTION_UP&&handleBluetoothKey(event,false))return true;
        return super.dispatchKeyEvent(event);
    }
    @Override public void onInputDeviceAdded(int deviceId){scanBluetoothController();}
    @Override public void onInputDeviceChanged(int deviceId){scanBluetoothController();}
    @Override public void onInputDeviceRemoved(int deviceId){
        if(deviceId==bluetoothDeviceId){
            bluetoothDeviceId=-1;bluetoothMode=false;
            java.util.Arrays.fill(bluetoothKeyButtons,false);
            java.util.Arrays.fill(bluetoothMotionButtons,false);
            currentButtonText="No buttons pressed";currentL2=0;currentR2=0;
            if(connection==null){
                if(model!=null)model.setText("NO CONTROLLER");
                setStatus("●  DISCONNECTED  ·  No active USB or Bluetooth controller session.");
            }
            scanBluetoothController();renderBluetoothButtons();refreshDiagnostics();updateDashboard();
        }
    }
    @Override protected void onResume(){
        super.onResume();
        if(bluetoothSearchRequested){
            ui.postDelayed(()->{
                if(!isFinishing()){
                    scanBluetoothController();
                    updateDashboard();
                    if(bluetoothConnected())refreshDiagnostics();
                }
            },300);
        }else{scanBluetoothController();updateDashboard();}
    }

    private void navigationCard(String number,String title,String description,int tab){
        LinearLayout box=new LinearLayout(this);box.setGravity(Gravity.CENTER_VERTICAL);box.setPadding(dp(14),dp(13),dp(12),dp(13));
        box.setBackground(rounded(0xFF17222C,0xFF2B3B48,dp(13)));
        TextView index=text(number,11,0xFF55D99A,true);index.setGravity(Gravity.CENTER);index.setBackground(rounded(0xFF203A32,0xFF315849,dp(9)));
        box.addView(index,new LinearLayout.LayoutParams(dp(36),dp(36)));
        LinearLayout copy=new LinearLayout(this);copy.setOrientation(1);copy.setPadding(dp(12),0,0,0);
        copy.addView(text(title,12,0xFFF0F4F7,true));TextView d=text(description,10,0xFF91A2B2,false);d.setPadding(0,dp(3),0,0);copy.addView(d);
        box.addView(copy,new LinearLayout.LayoutParams(0,-2,1));TextView arrow=text("›",24,0xFF55D99A,true);box.addView(arrow);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);content.addView(box,lp);
        box.setOnClickListener(v->showTab(tab));
    }
    private void heading(String title,String subtitle){
        screenTitle=text(title,10,0xFF1AAE66,true);
        screenTitle.setLetterSpacing(0.12f);
        content.addView(screenTitle);
        TextView t=text(title,26,0xFFF3F6F8,true);
        t.setPadding(0,dp(5),0,0);
        content.addView(t);
        TextView sub=text(subtitle,13,0xFF91A2B2,false);
        sub.setPadding(0,dp(5),0,dp(18));
        content.addView(sub);
    }
    private void section(String s){
        TextView t=text(s,10,0xFF55D99A,true);
        t.setLetterSpacing(0.12f);
        t.setPadding(0,dp(17),0,dp(8));
        content.addView(t);
    }
    private void infoCard(String title,String body){
        LinearLayout box=new LinearLayout(this);
        box.setOrientation(1);
        box.setPadding(dp(15),dp(13),dp(15),dp(13));
        box.setBackground(rounded(0xFF17222C,0xFF273642,dp(13)));
        TextView a=text(title,10,0xFF55D99A,true);
        a.setLetterSpacing(0.08f);
        box.addView(a);
        TextView b=text(body,13,0xFFD4DDE5,false);
        b.setLineSpacing(dp(2),1f);
        b.setPadding(0,dp(6),0,0);
        box.addView(b);
        addCard(box);
    }
    private TextView card(LinearLayout parent,String value,int color){
        TextView t=text(value,14,color,false);
        t.setLineSpacing(dp(3),1f);
        t.setPadding(dp(15),dp(14),dp(15),dp(14));
        t.setBackground(rounded(0xFF17222C,0xFF273642,dp(13)));
        addCardTo(parent,t);
        return t;
    }
    private void addCard(View v){addCardTo(content,v);}
    private void addCardTo(LinearLayout p,View v){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(9);p.addView(v,lp);}
    private void actionButton(LinearLayout p,String label,Runnable action){
        TextView b=text(label,12,0xFFFFFFFF,true);
        b.setGravity(Gravity.CENTER);
        b.setLetterSpacing(0.04f);
        b.setBackground(rounded(0xFF168B53,0xFF25B96F,dp(11)));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(49));
        lp.bottomMargin=dp(9);
        p.addView(b,lp);
        b.setOnClickListener(v->action.run());
    }
    private void secondaryActionButton(LinearLayout p,String label,Runnable action){
        TextView b=text(label,12,0xFFDCE5EC,true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(rounded(0xFF1B2833,0xFF344653,dp(11)));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(47));
        lp.bottomMargin=dp(9);
        p.addView(b,lp);
        b.setOnClickListener(v->action.run());
    }
    private GradientDrawable rounded(int fill,int stroke,int radius){
        GradientDrawable d=new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if(stroke!=0)d.setStroke(dp(1),stroke);
        return d;
    }
    private TextView text(String s,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;}
    private int dp(int n){return (int)(n*getResources().getDisplayMetrics().density+0.5f);}
    private boolean controllerConnected(){return connection!=null||bluetoothConnected();}
    private boolean bluetoothConnected(){return bluetoothMode&&bluetoothDeviceId>=0&&inputManager!=null&&inputManager.getInputDevice(bluetoothDeviceId)!=null;}
    private void updateDashboard(){
        if(dashboardSummary==null)return;
        if(connection!=null)dashboardSummary.setText("●  CONNECTED VIA USB\n"+model.getText()+"\nInput samples: "+samples);
        else if(bluetoothConnected())dashboardSummary.setText("●  CONNECTED VIA BLUETOOTH\n"+model.getText()+"\nInput samples: "+samples);
        else dashboardSummary.setText("●  DISCONNECTED\nNo active USB or Bluetooth controller session.");
    }

    private UsbDevice findConnectedDualSense(){
        if(usbManager==null)return null;
        HashMap<String,UsbDevice> devices=usbManager.getDeviceList();
        for(UsbDevice device:devices.values()){
            if(device.getVendorId()==SONY&&(device.getProductId()==DUALSENSE||device.getProductId()==DUALSENSE_EDGE))return device;
        }
        return null;
    }

    private void findController(){
        UsbDevice d=findConnectedDualSense();
        if(d==null){
            if(bluetoothConnected())setStatus("●  BLUETOOTH CONNECTED  ·  No USB controller found. Bluetooth input remains active.");
            else setStatus("●  DISCONNECTED\\nNo DualSense found. Check the USB-C data cable.");
            updateDashboard();
            return;
        }
        if(usbManager.hasPermission(d))openDeviceAfterPermission(d,0);
        else requestPermission(d);
    }

    private void requestPermission(UsbDevice d){
        Intent i=new Intent(this,UsbPermissionReceiver.class);
        i.setAction(ACTION_USB_PERMISSION);
        i.setPackage(getPackageName());
        int flags=PendingIntent.FLAG_UPDATE_CURRENT;
        // UsbManager must attach EXTRA_DEVICE and EXTRA_PERMISSION_GRANTED to this PendingIntent.
        // It therefore has to be mutable on Android 12+; an immutable token can show the
        // system dialog but strip the callback extras, leaving the app waiting for another tap.
        if(Build.VERSION.SDK_INT>=31)flags|=PendingIntent.FLAG_MUTABLE;
        PendingIntent pending=PendingIntent.getBroadcast(this,0,i,flags);
        usbManager.requestPermission(d,pending);
        setStatus("◷  WAITING FOR USB PERMISSION\\nApprove the Android USB prompt. The app will connect automatically.");
    }

    private void openDeviceAfterPermission(UsbDevice d,int attempt){
        final UsbDevice targetDevice=d==null?findConnectedDualSense():d;
        if(targetDevice==null){
            setStatus("USB permission was approved, but the controller is no longer connected.");
            return;
        }
        if(!usbManager.hasPermission(targetDevice)){
            if(attempt<8){
                final int next=attempt+1;
                ui.postDelayed(()->openDeviceAfterPermission(findConnectedDualSense(),next),300);
            }else setStatus("USB permission was not confirmed. Tap Connect via USB to retry.");
            return;
        }

        UsbDeviceConnection grantedConnection=usbManager.openDevice(targetDevice);
        if(grantedConnection==null){
            if(attempt<8){
                setStatus("USB access granted. Waiting for Android to release the controller…");
                final int next=attempt+1;
                ui.postDelayed(()->openDeviceAfterPermission(targetDevice,next),300);
            }else setStatus("●  CONNECTION FAILED\\nAndroid granted access but did not release the controller. Unplug and reconnect USB, then retry.");
            return;
        }

        if(!openDevice(targetDevice,grantedConnection)){
            if(attempt<8){
                setStatus("USB access granted. Retrying controller interface…");
                final int next=attempt+1;
                ui.postDelayed(()->openDeviceAfterPermission(targetDevice,next),300);
            }
        }
    }

    private boolean openDevice(UsbDevice d,UsbDeviceConnection c){
        closeController();
        UsbInterface chosen=null;
        UsbEndpoint in=null, out=null;
        for(int i=0;i<d.getInterfaceCount();i++){
            UsbInterface it=d.getInterface(i);
            if(it.getInterfaceClass()!=UsbConstants.USB_CLASS_HID)continue;
            for(int e=0;e<it.getEndpointCount();e++){
                UsbEndpoint ep=it.getEndpoint(e);
                if(ep.getDirection()==UsbConstants.USB_DIR_IN&&ep.getType()==UsbConstants.USB_ENDPOINT_XFER_INT){
                    chosen=it;in=ep;
                }else if(ep.getDirection()==UsbConstants.USB_DIR_OUT&&ep.getType()==UsbConstants.USB_ENDPOINT_XFER_INT){
                    out=ep;
                }
            }
            if(chosen!=null&&in!=null)break;
        }
        if(chosen==null||in==null){
            c.close();
            setStatus("●  UNSUPPORTED USB INTERFACE\\nNo HID interrupt input endpoint found.");
            return false;
        }
        if(!c.claimInterface(chosen,true)){
            c.close();
            setStatus("USB interface is not ready yet. Retrying…");
            return false;
        }
        connection=c;
        connectedUsbDevice=d;
        claimedInterface=chosen;
        inputEndpoint=in;
        outputEndpoint=out;
        diagnosticsInterfaceId=chosen.getId();
        diagnosticsEdge=d.getProductId()==DUALSENSE_EDGE;
        String name=d.getProductName();
        if(name==null)name=diagnosticsEdge?"DualSense Edge":"DualSense";
        model.setText(name+String.format(Locale.US,"  ·  VID %04X / PID %04X",d.getVendorId(),d.getProductId()));
        setStatus("●  CONNECTED\\nUSB input stream active.");
        startReader();
        refreshDiagnostics();
        updateDashboard();
        return true;
    }

    private void refreshDiagnostics(){
        final UsbDeviceConnection active=connection;
        final int intf=diagnosticsInterfaceId;
        final boolean edge=diagnosticsEdge;
        if(active==null||intf<0){
            if(diagnostics!=null){
                if(bluetoothConnected())diagnostics.setText("BLUETOOTH CONNECTED\nLive controller input is active. Android's Bluetooth gamepad interface does not expose the USB HID feature reports required to read the controller's stored lifetime counters.\n\nConnect by USB to request supported controller-stored lifetime data.");
                else diagnostics.setText("NO CONTROLLER CONNECTED\nConnect via USB or pair the controller over Bluetooth.\n\nFirmware and lifetime feature reports require a USB connection.");
            }
            if(raw!=null&&bluetoothConnected())raw.setText("BLUETOOTH INPUT SNAPSHOT\nAndroid does not expose raw DualSense Bluetooth HID packets to ordinary apps. This snapshot shows decoded gamepad data instead.\n\n"+String.format(Locale.US,"Left stick: %d, %d\nRight stick: %d, %d\nTriggers: L2 %d / R2 %d\n\nButtons: %s",currentLx,currentLy,currentRx,currentRy,currentL2,currentR2,currentButtonText));
            return;
        }
        if(diagnostics!=null)diagnostics.setText("USB CONNECTED\nRequesting controller-reported firmware and lifetime data…");
        Thread old=diagnosticsReader;
        if(old!=null&&old.isAlive())old.interrupt();
        diagnosticsReader=new Thread(()->{
            String result=DualSenseDiagnostics.read(active,intf,edge);
            ui.post(()->{if(connection==active&&diagnostics!=null)diagnostics.setText("USB CONNECTED\n"+result+"\n\nThese are controller-reported feature values, not app session estimates. Any unavailable field was not returned by the controller.");});
        },"DualSense-Diagnostics");
        diagnosticsReader.start();
    }

    private void startReader(){
        reading=true;final UsbDeviceConnection active=connection;final UsbEndpoint endpoint=inputEndpoint;
        reader=new Thread(()->{byte[] packet=new byte[Math.max(64,endpoint.getMaxPacketSize())];while(reading&&connection==active){int n=active.bulkTransfer(endpoint,packet,packet.length,100);if(n>0){byte[] copy=new byte[n];System.arraycopy(packet,0,copy,0,n);ui.post(()->{if(connection==active)parseReport(copy);});}}},"DualSense-Input");reader.start();
    }
    private void parseReport(byte[] b){
        int o=b.length>=64&&(b[0]&255)==1?1:0;if(b.length<o+10)return;
        int lx=u(b,o),ly=u(b,o+1),rx=u(b,o+2),ry=u(b,o+3),l2=u(b,o+4),r2=u(b,o+5),a=u(b,o+7),bb=u(b,o+8),cc=u(b,o+9);
        boolean[] n=new boolean[19];int h=a&15;n[0]=h==0||h==1||h==7;n[1]=h==1||h==2||h==3;n[2]=h==3||h==4||h==5;n[3]=h==5||h==6||h==7;
        n[4]=(a&16)!=0;n[5]=(a&32)!=0;n[6]=(a&64)!=0;n[7]=(a&128)!=0;
        n[8]=(bb&1)!=0;n[9]=(bb&2)!=0;n[10]=(bb&4)!=0;n[11]=(bb&8)!=0;n[12]=(bb&16)!=0;n[13]=(bb&32)!=0;n[14]=(bb&64)!=0;n[15]=(bb&128)!=0;n[16]=(cc&1)!=0;n[17]=(cc&2)!=0;n[18]=(cc&4)!=0;
        StringBuilder pressed=new StringBuilder();for(int i=0;i<n.length;i++)if(n[i]){if(pressed.length()>0)pressed.append("  ·  ");pressed.append(buttonNames[i]);}
        currentLx=lx;currentLy=ly;currentRx=rx;currentRy=ry;currentL2=l2;currentR2=r2;
        currentButtonText=pressed.length()==0?"No buttons pressed":pressed.toString();
        samples++;sumLx+=lx;sumLy+=ly;sumRx+=rx;sumRy+=ry;
        refreshStickScreen();
        if(triggers!=null)triggers.setText(String.format(Locale.US,"L2   %3d / 255\nR2   %3d / 255",l2,r2));
        if(buttons!=null)buttons.setText(currentButtonText);
        if(raw!=null&&showRaw){StringBuilder hex=new StringBuilder();for(int i=0;i<Math.min(32,b.length);i++)hex.append(String.format(Locale.US,"%02X ",u(b,i)));raw.setText("USB HID INPUT REPORT  ·  "+b.length+" BYTES\n"+hex.toString().trim());}
        updateDashboard();
    }
    private int u(byte[] b,int i){return b[i]&255;}
    private void setStatus(String s){
        if(s!=null)s=s.replace("\\n","  ·  ");
        if(status!=null){
            status.setText(s);
            status.setTextColor(s.toUpperCase(Locale.US).contains("CONNECTED")&&!s.toUpperCase(Locale.US).contains("DISCONNECTED")?0xFF55D99A:s.toUpperCase(Locale.US).contains("FAILED")||s.toUpperCase(Locale.US).contains("DENIED")?0xFFFF7777:0xFFFFC46B);
        }
        if(drawerConnection!=null){drawerConnection.setText(controllerConnected()?"●  CONTROLLER CONNECTED":"○  NO ACTIVE CONTROLLER");drawerConnection.setTextColor(controllerConnected()?0xFF55D99A:0xFFFFC46B);}
    }
    private void closeController(){
        reading=false;Thread d=diagnosticsReader;diagnosticsReader=null;if(d!=null)d.interrupt();diagnosticsInterfaceId=-1;
        bluetoothMode=false;bluetoothDeviceId=-1;bluetoothSearchRequested=false;
        java.util.Arrays.fill(bluetoothKeyButtons,false);
        java.util.Arrays.fill(bluetoothMotionButtons,false);
        currentButtonText="No buttons pressed";currentL2=0;currentR2=0;
        if(connection!=null){try{if(claimedInterface!=null)connection.releaseInterface(claimedInterface);}catch(Exception ignored){}try{connection.close();}catch(Exception ignored){}}
        connection=null;connectedUsbDevice=null;claimedInterface=null;inputEndpoint=null;outputEndpoint=null;setStatus("●  DISCONNECTED\nNo active USB controller session.");if(model!=null)model.setText("NO CONTROLLER");updateDashboard();
    }
    @Override protected void onDestroy(){closeController();try{unregisterReceiver(permissionReceiver);}catch(Exception ignored){}if(inputManager!=null)inputManager.unregisterInputDeviceListener(this);super.onDestroy();}
}
