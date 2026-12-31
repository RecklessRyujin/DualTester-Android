package dev.reckless.dualtester;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.*;
import android.hardware.usb.*;
import android.hardware.input.InputManager;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.KeyEvent;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.os.*;
import android.graphics.Typeface;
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
    private UsbEndpoint inputEndpoint;
    private UsbInterface claimedInterface;
    private volatile boolean reading;
    private Thread reader, diagnosticsReader;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private LinearLayout content, nav;
    private TextView status, model, dashboardSummary, sticks, drift, triggers, buttons, raw, diagnostics, stickHint, screenTitle, drawerConnection;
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
        heading("OVERVIEW","Your controller at a glance");
        dashboardSummary=card(content,"Waiting for controller connection.",0xFFFFFFFF);
        actionButton(content,"CONNECT VIA USB",()->findController());
        secondaryActionButton(content,"PAIR / CONNECT VIA BLUETOOTH",()->openBluetoothSettings());
        secondaryActionButton(content,"DISCONNECT",()->closeController());
        section("QUICK TESTS");
        infoCard("ANALOG STICKS","Open Sticks to inspect live axes and resting positions.");
        infoCard("BUTTON INPUT","Open Buttons to see each control respond in real time.");
        infoCard("LIFETIME DATA","Open Diagnostics to request controller-stored usage statistics.");
        section("CONNECTION");
        infoCard("USB MODE","Use a USB-C data cable. Charging-only cables will not work. Tap Connect via USB when you are ready; the app will not request USB access automatically.");
        updateDashboard();
    }

    private void buildSticks(){
        heading("ANALOG STICKS","Live input and resting-position inspection");
        sticks=card(content,String.format(Locale.US,"LEFT STICK\nX  %3d       Y  %3d\n\nRIGHT STICK\nX  %3d       Y  %3d",currentLx,currentLy,currentRx,currentRy),0xFFFFFFFF);
        section("CENTERING / DRIFT CHECK");
        drift=card(content,String.format(Locale.US,"RESTING OFFSET (CENTER = 128)\nLeft  X %+.3f  ·  Y %+.3f\nRight X %+.3f  ·  Y %+.3f\n\n%s",(currentLx-128)/127.0,(currentLy-128)/127.0,(currentRx-128)/127.0,(currentRy-128)/127.0,bluetoothConnected()?"Bluetooth axes reported by Android.":"Release the sticks to inspect their resting position."),0xFFB9C5D1);
        section("SAMPLE STATISTICS");
        stickHint=card(content,samples==0?"Samples: 0\nAverage position: waiting for input":String.format(Locale.US,"Samples: %d\nAverage raw position\nLeft  X %.1f  Y %.1f\nRight X %.1f  Y %.1f",samples,sumLx/samples,sumLy/samples,sumRx/samples,sumRy/samples),0xFF9AA8B7);
        actionButton(content,"RESET SAMPLE AVERAGES",()->{samples=0;sumLx=sumLy=sumRx=sumRy=0;if(stickHint!=null)stickHint.setText("Samples: 0\nAverage position: waiting for input");});
        infoCard("HOW TO TEST","Release each stick without touching it. A persistent non-zero offset can indicate centering error, but this raw test alone cannot confirm physical stick drift.");
    }

    private void buildButtons(){
        heading("BUTTON TESTER","Live button and trigger activity");
        buttons=card(content,currentButtonText,0xFFFFFFFF);
        section("ANALOG TRIGGERS");
        triggers=card(content,String.format(Locale.US,"L2   %3d / 255\nR2   %3d / 255",currentL2,currentR2),0xFFFFFFFF);
        section("TEST INSTRUCTIONS");
        infoCard("BUTTONS","Press each button and verify its name appears in the live input panel. Test D-pad directions individually.");
        infoCard("TRIGGERS","Squeeze L2 and R2 slowly. Values should move smoothly from 0 to 255.");
        infoCard("STICK CLICKS","Press L3 and R3 while watching the button state list.");
    }

    private void buildDiagnostics(){
        heading("DIAGNOSTICS","Firmware and controller-reported statistics");
        actionButton(content,"REFRESH CONNECTION DIAGNOSTICS",()->refreshDiagnostics());
        diagnostics=card(content,bluetoothConnected()?"BLUETOOTH CONNECTED\nLive controller input is active. Firmware and lifetime feature reports require a USB connection.":"Connect a DualSense over USB to request firmware and lifetime information.",0xFFFFFFFF);
        section("RAW USB INPUT");
        raw=card(content,bluetoothConnected()?"USB RAW REPORTS UNAVAILABLE\nBluetooth input is handled by Android gamepad events. Raw HID reports are USB-only.":"Waiting for USB input reports…",0xFF9AA8B7); raw.setVisibility(showRaw?View.VISIBLE:View.GONE);
        infoCard("CONNECTION NOTE","Live input works over USB or Bluetooth. Firmware and lifetime counters use USB HID feature reports and are not currently available over the standard Android Bluetooth gamepad interface.");
        infoCard("DATA NOTE","Lifetime counters are supplied by controller firmware. Some firmware revisions do not expose every counter. This app does not infer battery health, stick wear, or a definitive drift diagnosis from unavailable data.");
    }

    private void buildSettings(){
        heading("SETTINGS","Connection and display preferences");
        actionButton(content,"CONNECT VIA USB",()->findController());
        actionButton(content,"PAIR / CONNECT VIA BLUETOOTH",()->openBluetoothSettings());
        secondaryActionButton(content,"DISCONNECT CONTROLLER",()->closeController());
        section("DISPLAY");
        Switch rawSwitch=new Switch(this); rawSwitch.setText("Show raw USB report"); rawSwitch.setTextColor(0xFFFFFFFF); rawSwitch.setChecked(showRaw); content.addView(rawSwitch); rawSwitch.setOnCheckedChangeListener((v,checked)->{showRaw=checked;if(raw!=null)raw.setVisibility(checked?View.VISIBLE:View.GONE);});
        section("ABOUT");
        infoCard("DUALTESTER ANDROID","Native Android USB controller tester. Designed for Sony DualSense and DualSense Edge controllers.");
        infoCard("SUPPORTED CONNECTION","USB HID and Android Bluetooth gamepad input. Bluetooth pairing is completed in Android Settings; reconnect here after pairing.");
        infoCard("BLUETOOTH LIMITATIONS","Bluetooth mode reads the controller inputs exposed by Android's gamepad framework. Raw Bluetooth HID reports, lifetime feature reports, touch contacts, gyro telemetry, adaptive-trigger output, and haptics are not exposed through this generic input path.");
        infoCard("USB AUDIO PRIVACY PROMPT","DualTester does not request RECORD_AUDIO and does not record microphone audio. Android may still display its own USB audio warning because the DualSense exposes audio hardware. The operating system controls that warning; suppressing it is not possible from the app without risking USB access. USB access is now requested only after you tap Connect via USB.");
    }

    private void showDrawer(){
        if(drawer!=null&&drawer.isShowing()){drawer.dismiss();return;}
        LinearLayout panel=new LinearLayout(this);
        panel.setOrientation(1);
        panel.setPadding(dp(18),dp(22),dp(18),dp(18));
        panel.setBackgroundColor(0xFF111B24);
        applySystemBarInsets(panel,dp(18),dp(22),dp(18),dp(18));

        LinearLayout top=new LinearLayout(this);
        top.setOrientation(1);
        TextView brand=text("DUALTESTER",23,0xFFFFFFFF,true);
        top.addView(brand);
        TextView sub=text("CONTROLLER LAB",10,0xFF1AAE66,true);
        sub.setPadding(0,dp(4),0,dp(15));
        top.addView(sub);
        panel.addView(top);

        LinearLayout connectionBox=new LinearLayout(this);
        connectionBox.setOrientation(1);
        connectionBox.setPadding(dp(12),dp(10),dp(12),dp(10));
        connectionBox.setBackground(rounded(0xFF1A2833,0xFF30404D,dp(12)));
        drawerConnection=text(controllerConnected()?"●  CONTROLLER CONNECTED":"○  NO ACTIVE CONTROLLER",11,controllerConnected()?0xFF55D99A:0xFFFFC46B,true);
        connectionBox.addView(drawerConnection);
        TextView connectionSub=text(controllerConnected()?(connection!=null?"USB connection":"Bluetooth connection"):"Connect over USB or Bluetooth to begin testing.",10,0xFF9AA8B7,false);
        connectionSub.setPadding(0,dp(4),0,0);
        connectionBox.addView(connectionSub);
        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2);
        cp.bottomMargin=dp(20);
        panel.addView(connectionBox,cp);

        TextView navLabel=text("WORKSPACE",10,0xFF718394,true);
        navLabel.setPadding(dp(5),0,0,dp(8));
        panel.addView(navLabel);
        String[] labels={"Overview","Analog sticks","Button tester","Diagnostics","Settings"};
        String[] icons={"⌂","◉","✣","▤","⚙"};
        for(int i=0;i<labels.length;i++){
            final int tab=i;
            LinearLayout item=new LinearLayout(this);
            item.setOrientation(0);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(13),0,dp(10),0);
            item.setBackground(rounded(activeTab==i?0xFF173B30:0xFF17222C,activeTab==i?0xFF1AAE66:0xFF263541,dp(11)));
            TextView glyph=text(icons[i],19,activeTab==i?0xFF55D99A:0xFF9AA8B7,true);
            glyph.setGravity(Gravity.CENTER);
            item.addView(glyph,new LinearLayout.LayoutParams(dp(32),dp(48)));
            TextView label=text(labels[i],13,activeTab==i?0xFFFFFFFF:0xFFD4DDE5,activeTab==i);
            label.setPadding(dp(7),0,0,0);
            item.addView(label);
            LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(-1,dp(48));
            ip.bottomMargin=dp(7);
            panel.addView(item,ip);
            item.setOnClickListener(v->showTab(tab));
        }

        View spacer=new View(this);
        panel.addView(spacer,new LinearLayout.LayoutParams(1,0,1));
        View divider=new View(this);
        divider.setBackgroundColor(0xFF293743);
        panel.addView(divider,new LinearLayout.LayoutParams(-1,dp(1)));
        TextView connectLabel=text("CONNECTION",10,0xFF718394,true);
        connectLabel.setPadding(dp(5),dp(17),0,dp(8));
        panel.addView(connectLabel);
        drawerAction(panel,"＋  Connect via USB",()->{drawer.dismiss();findController();},true);
        drawerAction(panel,"⌁  Pair Bluetooth controller",()->{drawer.dismiss();openBluetoothSettings();},false);
        TextView foot=text("DUALSENSE  ·  DUALSENSE EDGE",9,0xFF718394,true);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0,dp(18),0,0);
        panel.addView(foot);

        int drawerWidth=Math.min(dp(318),getResources().getDisplayMetrics().widthPixels-dp(44));
        drawer=new PopupWindow(panel,drawerWidth,-1,true);
        drawer.setBackgroundDrawable(new ColorDrawable(0xFF111B24));
        drawer.setOutsideTouchable(true);
        drawer.setElevation(dp(22));
        drawer.setAnimationStyle(android.R.style.Animation_Dialog);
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

    private int axisByte(float v){return Math.max(0,Math.min(255,Math.round((v+1f)*127.5f)));}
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
        currentLx=axisByte(e.getAxisValue(MotionEvent.AXIS_X));
        currentLy=axisByte(e.getAxisValue(MotionEvent.AXIS_Y));
        float rx=e.getAxisValue(MotionEvent.AXIS_Z),ry=e.getAxisValue(MotionEvent.AXIS_RZ);
        float alternateRx=e.getAxisValue(MotionEvent.AXIS_RX),alternateRy=e.getAxisValue(MotionEvent.AXIS_RY);
        if(Math.abs(rx)<0.001f&&Math.abs(alternateRx)>0.001f)rx=alternateRx;
        if(Math.abs(ry)<0.001f&&Math.abs(alternateRy)>0.001f)ry=alternateRy;
        currentRx=axisByte(rx);currentRy=axisByte(ry);

        currentL2=triggerByte(normalizedTrigger(e,MotionEvent.AXIS_LTRIGGER,MotionEvent.AXIS_BRAKE));
        currentR2=triggerByte(normalizedTrigger(e,MotionEvent.AXIS_RTRIGGER,MotionEvent.AXIS_GAS));

        samples++;sumLx+=currentLx;sumLy+=currentLy;sumRx+=currentRx;sumRy+=currentRy;
        if(sticks!=null)sticks.setText(String.format(Locale.US,"LEFT STICK\nX  %3d       Y  %3d\n\nRIGHT STICK\nX  %3d       Y  %3d",currentLx,currentLy,currentRx,currentRy));
        if(triggers!=null)triggers.setText(String.format(Locale.US,"L2   %3d / 255\nR2   %3d / 255",currentL2,currentR2));
        if(drift!=null)drift.setText(String.format(Locale.US,"RESTING OFFSET (CENTER = 128)\nLeft  X %+.3f  ·  Y %+.3f\nRight X %+.3f  ·  Y %+.3f\n\nBluetooth axes reported by Android.",(currentLx-128)/127.0,(currentLy-128)/127.0,(currentRx-128)/127.0,(currentRy-128)/127.0));
        if(stickHint!=null)stickHint.setText(String.format(Locale.US,"Samples: %d\nAverage raw position\nLeft  X %.1f  Y %.1f\nRight X %.1f  Y %.1f",samples,sumLx/samples,sumLy/samples,sumRx/samples,sumRy/samples));

        int hatX=Math.round(e.getAxisValue(MotionEvent.AXIS_HAT_X));
        int hatY=Math.round(e.getAxisValue(MotionEvent.AXIS_HAT_Y));
        int state=e.getButtonState();
        bluetoothMotionButtons[0]=hatY<0;bluetoothMotionButtons[1]=hatX>0;
        bluetoothMotionButtons[2]=hatY>0;bluetoothMotionButtons[3]=hatX<0;
        bluetoothMotionButtons[4]=(state&0x1000)!=0; // Android gamepad X / Square
        bluetoothMotionButtons[5]=(state&0x0100)!=0; // Android gamepad A / Cross
        bluetoothMotionButtons[6]=(state&0x0200)!=0; // Android gamepad B / Circle
        bluetoothMotionButtons[7]=(state&0x2000)!=0; // Android gamepad Y / Triangle
        bluetoothMotionButtons[8]=(state&0x0008)!=0;
        bluetoothMotionButtons[9]=(state&0x0010)!=0;
        bluetoothMotionButtons[10]=(state&0x0020)!=0;
        bluetoothMotionButtons[11]=(state&0x0040)!=0;
        bluetoothMotionButtons[12]=(state&0x200000)!=0;
        bluetoothMotionButtons[13]=(state&0x100000)!=0;
        bluetoothMotionButtons[14]=(state&0x40000)!=0;
        bluetoothMotionButtons[15]=(state&0x80000)!=0;
        bluetoothMotionButtons[16]=(state&0x400000)!=0;
        bluetoothMotionButtons[17]=(state&0x0400)!=0;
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
        if(!bluetoothMode||e.getDeviceId()!=bluetoothDeviceId)return false;
        int index=buttonIndex(e.getKeyCode());if(index<0)return false;
        bluetoothKeyButtons[index]=down;
        renderBluetoothButtons();
        return true;
    }
    @Override public boolean onGenericMotionEvent(MotionEvent event){
        if(event.getAction()==MotionEvent.ACTION_MOVE&&event.getDevice()!=null&&isDualSenseInput(event.getDevice())&&
                (event.getSource()&InputDevice.SOURCE_JOYSTICK)==InputDevice.SOURCE_JOYSTICK){
            if(bluetoothDeviceId!=event.getDeviceId())scanBluetoothController();
            if(bluetoothDeviceId==event.getDeviceId()){bluetoothMode=true;updateBluetoothMotion(event);return true;}
        }
        return super.onGenericMotionEvent(event);
    }
    @Override public boolean onKeyDown(int keyCode,KeyEvent event){return handleBluetoothKey(event,true)||super.onKeyDown(keyCode,event);}
    @Override public boolean onKeyUp(int keyCode,KeyEvent event){return handleBluetoothKey(event,false)||super.onKeyUp(keyCode,event);}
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
            setStatus("●  DISCONNECTED\\nNo DualSense found. Check the USB-C data cable.");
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
        UsbEndpoint in=null;
        for(int i=0;i<d.getInterfaceCount();i++){
            UsbInterface it=d.getInterface(i);
            if(it.getInterfaceClass()!=UsbConstants.USB_CLASS_HID)continue;
            for(int e=0;e<it.getEndpointCount();e++){
                UsbEndpoint ep=it.getEndpoint(e);
                if(ep.getDirection()==UsbConstants.USB_DIR_IN&&ep.getType()==UsbConstants.USB_ENDPOINT_XFER_INT){
                    chosen=it;
                    in=ep;
                    break;
                }
            }
            if(chosen!=null)break;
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
                if(bluetoothConnected())diagnostics.setText("BLUETOOTH CONNECTED\nLive controller input is active. Firmware and lifetime feature reports require USB HID and are not available through Android's standard Bluetooth gamepad interface.\n\nConnect the controller with USB-C and tap Connect via USB to read lifetime data.");
                else diagnostics.setText("NO CONTROLLER CONNECTED\nConnect via USB or pair the controller over Bluetooth.\n\nFirmware and lifetime feature reports require a USB connection.");
            }
            if(raw!=null&&bluetoothConnected())raw.setText("USB RAW REPORTS UNAVAILABLE\nBluetooth input is being received through Android's gamepad API. Raw USB HID reports require a wired USB connection.");
            return;
        }
        if(diagnostics!=null)diagnostics.setText("USB CONNECTED\nRequesting controller firmware and lifetime data…");
        Thread old=diagnosticsReader;
        if(old!=null&&old.isAlive())old.interrupt();
        diagnosticsReader=new Thread(()->{
            String result=DualSenseDiagnostics.read(active,intf,edge);
            ui.post(()->{if(connection==active&&diagnostics!=null)diagnostics.setText("USB CONNECTED\n"+result);});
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
        if(sticks!=null)sticks.setText(String.format(Locale.US,"LEFT STICK\nX  %3d       Y  %3d\n\nRIGHT STICK\nX  %3d       Y  %3d",lx,ly,rx,ry));
        if(triggers!=null)triggers.setText(String.format(Locale.US,"L2   %3d / 255\nR2   %3d / 255",l2,r2));
        if(buttons!=null)buttons.setText(currentButtonText);
        if(drift!=null)drift.setText(String.format(Locale.US,"RESTING OFFSET (CENTER = 128)\nLeft  X %+.3f  ·  Y %+.3f\nRight X %+.3f  ·  Y %+.3f\n\nRelease the sticks to inspect their resting position.",(lx-128)/127.0,(ly-128)/127.0,(rx-128)/127.0,(ry-128)/127.0));
        if(stickHint!=null)stickHint.setText(String.format(Locale.US,"Samples: %d\nAverage raw position\nLeft  X %.1f  Y %.1f\nRight X %.1f  Y %.1f",samples,sumLx/samples,sumLy/samples,sumRx/samples,sumRy/samples));
        if(raw!=null&&showRaw){StringBuilder hex=new StringBuilder();for(int i=0;i<Math.min(32,b.length);i++)hex.append(String.format(Locale.US,"%02X ",u(b,i)));raw.setText("Report length: "+b.length+" bytes\n"+hex.toString().trim());}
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
        connection=null;connectedUsbDevice=null;claimedInterface=null;inputEndpoint=null;setStatus("●  DISCONNECTED\nNo active USB controller session.");if(model!=null)model.setText("NO CONTROLLER");updateDashboard();
    }
    @Override protected void onDestroy(){closeController();try{unregisterReceiver(permissionReceiver);}catch(Exception ignored){}if(inputManager!=null)inputManager.unregisterInputDeviceListener(this);super.onDestroy();}
}
