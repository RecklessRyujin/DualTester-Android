package dev.reckless.dualtester;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.*;
import android.hardware.usb.*;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.graphics.Typeface;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.HashMap;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int SONY=0x054C, DUALSENSE=0x0CE6, DUALSENSE_EDGE=0x0DF2;
    private static final String ACTION_USB_PERMISSION="dev.reckless.dualtester.USB_PERMISSION";
    private static final String ACTION_USB_PERMISSION_RESULT="dev.reckless.dualtester.USB_PERMISSION_RESULT";
    private static final int REQUEST_EXPORT_REPORT=7412;
    private UsbManager usbManager;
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
    private TextView status, model, dashboardSummary, sticks, drift, triggers, buttons, raw, diagnostics, stickHint, screenTitle, drawerConnection, stickReadout, lightValue, motionTelemetry, touchTelemetry, batteryTelemetry, headsetTelemetry;
    private View lightPreview;
    private EditText colorHexInput;
    private TextView effectSpeedValue;
    private volatile int selectedLightColor=Color.rgb(0,64,255);
    private volatile int lightingBaseColor=Color.rgb(0,64,255);
    private volatile int selectedLightEffect=0;
    private volatile float lightingSpeed=1.0f;
    private volatile boolean lightingAnimationRunning=false;
    private boolean previousMutePressed=false;
    private Thread lightingAnimationThread;
    private int selectedPlayerLeds=4, selectedLedBrightness=0, selectedMuteLedMode=0;
    private boolean selectedMicMuted=false;
    private volatile DualSenseUsbProtocol.Snapshot latestSnapshot;
    private TextView persistentCalibrationStatus;
    private volatile boolean persistentCalibrationRunning=false;
    private DualSensePersistentCalibration.Result pendingPersistentCalibration;
    private UsbDeviceConnection pendingPersistentConnection;
    private boolean persistentCalibrationSaved=false;
    private volatile DualSenseUsbProtocol.Calibration motionCalibration;
    private StickPadView leftStickView, rightStickView;
    private DualSenseControllerView controllerView;
    private Button[] navButtons=new Button[7];
    private int activeTab=0, diagnosticsInterfaceId=-1;
    private boolean diagnosticsEdge=false, showRaw=true;
    private int samples=0;
    private double sumLx=0,sumLy=0,sumRx=0,sumRy=0;
    private int centerLx=128,centerLy=128,centerRx=128,centerRy=128;
    private int minLx=0,minLy=0,minRx=0,minRy=0,maxLx=255,maxLy=255,maxRx=255,maxRy=255;
    private float deadzonePercent=0.08f,leftNoise=0,rightNoise=0;
    private boolean rangeCalibrated=false;
    private boolean capturingCenter=false,capturingRange=false;
    private long calibrationCaptureStart=0;
    private int calibrationCaptureSamples=0;
    private double captureLx=0,captureLy=0,captureRx=0,captureRy=0,captureLx2=0,captureLy2=0,captureRx2=0,captureRy2=0;
    private int captureMinLx=255,captureMinLy=255,captureMinRx=255,captureMinRy=255;
    private int captureMaxLx=0,captureMaxLy=0,captureMaxRx=0,captureMaxRy=0;
    private TextView calibrationStatus,deadzoneLabel,effectiveReadout;
    private SeekBar deadzoneSlider;
    private int currentLx=128,currentLy=128,currentRx=128,currentRy=128,currentL2=0,currentR2=0;
    private String currentButtonText="No buttons pressed";
    private final String[] tabNames={"HOME","STICKS","BUTTONS","USAGE","DEVICE","DIAGNOSTICS","SETTINGS"};
    private final UsbLinkMonitor linkMonitor=new UsbLinkMonitor();
    private String latestDiagnosticsText="Controller diagnostics have not been read yet.";
    private TextView usageDetails,livePressDetails,deviceDetails,connectionQuality,rawFieldDetails,sensorCalibrationDetails,overviewSummary;
    private DualSenseControllerView homeControllerView;
    private ConnectionQualityView connectionQualityGraph;
    private LinearLayout usageHeatmap;
    private final long[] liveButtonPresses=new long[DualSenseUsbProtocol.BUTTON_NAMES.length];
    private final boolean[] previousButtons=new boolean[DualSenseUsbProtocol.BUTTON_NAMES.length];
    private final String[] buttonNames=DualSenseUsbProtocol.BUTTON_NAMES;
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
                setStatus("USB ACCESS GRANTED\nConnecting automatically…");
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
        loadStickCalibration();
        IntentFilter filter=new IntentFilter(ACTION_USB_PERMISSION_RESULT);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if(Build.VERSION.SDK_INT>=33) registerReceiver(permissionReceiver,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(permissionReceiver,filter);
        buildShell();
        showTab(0);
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
        navButtons=new Button[7];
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
        activeTab=Math.max(0,Math.min(6,index));
        content.removeAllViews();
        if(screenTitle!=null)screenTitle.setText(tabNames[activeTab]);
        try{
            if(activeTab==0)buildHome();
            else if(activeTab==1)buildSticks();
            else if(activeTab==2)buildButtons();
            else if(activeTab==3){buildUsage();if(connection!=null)refreshDiagnostics();}
            else if(activeTab==4){buildDevice();if(connection!=null)refreshDiagnostics();}
            else if(activeTab==5){buildDiagnostics();refreshDiagnostics();}
            else buildSettings();
        }catch(RuntimeException error){
            android.util.Log.e("DualTester","Unable to open "+tabNames[activeTab],error);
            showScreenError(tabNames[activeTab],error);
        }
        if(drawer!=null&&drawer.isShowing())drawer.dismiss();
    }

    private void showScreenError(String screen,RuntimeException error){
        content.removeAllViews();
        heading(screen,"This screen encountered an error");
        String message=error.getClass().getSimpleName()+": "+String.valueOf(error.getMessage());
        infoCard("SCREEN ERROR",message);
        StringBuilder trace=new StringBuilder("DualTester screen error: ").append(screen).append("\\n").append(message);
        for(StackTraceElement line:error.getStackTrace())trace.append("\\n at ").append(line.toString());
        final String report=trace.toString();
        actionButton(content,"COPY ERROR DETAILS",()->{
            android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
            if(clipboard!=null){clipboard.setPrimaryClip(ClipData.newPlainText("DualTester screen error",report));setStatus("Screen error details copied.");}
        });
        secondaryActionButton(content,"RETURN TO OVERVIEW",()->showTab(0));
        infoCard("WHAT TO SEND","If this screen still fails, use COPY ERROR DETAILS and paste the result here. It identifies the exact failing class and line.");
    }

    private void buildHome(){
        heading("OVERVIEW","Your DualSense controller workspace");
        section("CONNECTION");
        actionButton(content,"CONNECT VIA USB",()->findController());
        secondaryActionButton(content,"DISCONNECT",()->closeController());
        section("LIVE CONTROLLER OVERVIEW");
        homeControllerView=new DualSenseControllerView(this);
        homeControllerView.setBackground(rounded(0xFF111A23,0xFF2B3B48,dp(14)));
        LinearLayout.LayoutParams homeMapParams=new LinearLayout.LayoutParams(-1,dp(190));homeMapParams.bottomMargin=dp(10);
        content.addView(homeControllerView,homeMapParams);
        overviewSummary=card(content,"Connect a DualSense controller to see live input and controller telemetry.",0xFFFFFFFF);
        section("TEST YOUR CONTROLLER");
        navigationCard("01","ANALOG STICKS","Live stick position, centering and drift checks",1);
        navigationCard("02","BUTTON TESTER","Buttons, D-pad, stick clicks and trigger response",2);
        navigationCard("03","USAGE & WEAR","Lifetime counters, stick wear and button history",3);
        navigationCard("04","DEVICE INFORMATION","Firmware, factory parts and sensor calibration",4);
        navigationCard("05","DIAGNOSTICS","USB report stream, raw input and telemetry",5);
        section("QUICK NOTES");
        infoCard("USB CONNECTION","Use a USB-C data cable. Tap Connect via USB and approve Android's device-access prompt.");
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
        section("CONTROLLER-SIDE CALIBRATION  ·  PS5");
        String persistentText=persistentCalibrationSaved
                ?"Calibration was saved to the DualSense memory. Power the controller fully off for 10 seconds, then connect it to your PS5 to test."
                :pendingPersistentCalibration==null
                    ?"This writes the stick-center calibration into the DualSense itself. It can remain active when the controller is moved to your PS5. Connect by USB and leave both sticks untouched during calibration."
                    :pendingPersistentCalibration.summary()+"\n\n"+(pendingPersistentCalibration.safeToSave()?"Verified enough to offer a permanent save.":"The result did not pass the safety check. Do not save it.");
        persistentCalibrationStatus=card(content,persistentText,0xFFB7C4D0);
        actionButton(content,"CALIBRATE DUALSENSE CENTER",()->startPersistentCenterCalibration());
        secondaryActionButton(content,"SAVE VERIFIED CALIBRATION TO CONTROLLER",()->confirmSavePersistentCalibration());
        section("APP-ONLY CALIBRATION");
        calibrationStatus=card(content,calibrationStatusText(),0xFFB7C4D0);
        actionButton(content,"APP-ONLY CENTER CALIBRATION",()->startCenterCalibration());
        secondaryActionButton(content,"APP-ONLY RANGE CALIBRATION",()->startRangeCalibration());
        secondaryActionButton(content,"RESET APP-ONLY CALIBRATION",()->resetStickCalibration());
        deadzoneLabel=text("APP-ONLY SOFTWARE DEADZONE  "+Math.round(deadzonePercent*100)+"%",11,0xFF55D99A,true);
        deadzoneLabel.setPadding(0,dp(12),0,dp(4));content.addView(deadzoneLabel);
        deadzoneSlider=new SeekBar(this);deadzoneSlider.setMax(20);deadzoneSlider.setProgress(Math.round(deadzonePercent*100));content.addView(deadzoneSlider);
        deadzoneSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int value,boolean fromUser){
                deadzonePercent=value/100f;
                if(deadzoneLabel!=null)deadzoneLabel.setText("SOFTWARE DEADZONE  "+value+"%");
                saveStickCalibration();refreshStickScreen();
            }
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
        });
        effectiveReadout=card(content,effectiveStickText(),0xFFFFFFFF);
        actionButton(content,"RESET SAMPLE AVERAGES",()->{samples=0;sumLx=sumLy=sumRx=sumRy=0;refreshStickScreen();});
        infoCard("IMPORTANT","The PS5-persistent center calibration above uses the DualSense USB feature-report protocol to update the controller itself. The separate APP-ONLY center, range and software deadzone controls below only affect DualTester’s display and are not sent to the PS5. Hardware wear or a damaged stick still requires repair.");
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
        return String.format(Locale.US,"LEFT center offset  X %+.1f  Y %+.1f\nRIGHT center offset X %+.1f  Y %+.1f\n\nRest noise: L %.2f%%  ·  R %.2f%%",
             (float)(centerLx-128),(float)(centerLy-128),(float)(centerRx-128),(float)(centerRy-128),leftNoise*100,rightNoise*100);
    }
    private String effectiveStickText(){
        float[] l=calibratedStick(currentLx,currentLy,centerLx,centerLy,minLx,minLy,maxLx,maxLy);
        float[] r=calibratedStick(currentRx,currentRy,centerRx,centerRy,minRx,minRy,maxRx,maxRy);
        return String.format(Locale.US,"LEFT  raw %d / %d   calibrated %+.2f / %+.2f\nRIGHT raw %d / %d   calibrated %+.2f / %+.2f\n\nValues inside the %.0f%% radial deadzone are zeroed.",
            currentLx,currentLy,l[0],l[1],currentRx,currentRy,r[0],r[1],deadzonePercent*100);
    }
    private float normalizeAxis(int value,int center,int min,int max){
        if(value>=center)return Math.max(0f,Math.min(1f,(value-center)/(float)Math.max(1,max-center)));
        return -Math.max(0f,Math.min(1f,(center-value)/(float)Math.max(1,center-min)));
    }
    private float[] calibratedStick(int x,int y,int cx,int cy,int minX,int minY,int maxX,int maxY){
        float nx=normalizeAxis(x,cx,minX,maxX),ny=normalizeAxis(y,cy,minY,maxY);
        float magnitude=(float)Math.sqrt(nx*nx+ny*ny);
        if(magnitude<=deadzonePercent||magnitude==0)return new float[]{0,0};
        float safeDeadzone=Math.max(0f,Math.min(0.30f,deadzonePercent));
        float scaled=Math.min(1f,(magnitude-safeDeadzone)/Math.max(0.001f,1f-safeDeadzone))/magnitude;
        return new float[]{nx*scaled,ny*scaled};
    }
    private String calibrationStatusText(){
        return String.format(Locale.US,"CENTER L %d/%d  ·  R %d/%d\nRANGE L X %d–%d Y %d–%d\nRANGE R X %d–%d Y %d–%d\nRest noise L %.2f%%  ·  R %.2f%%",
            centerLx,centerLy,centerRx,centerRy,minLx,maxLx,minLy,maxLy,minRx,maxRx,minRy,maxRy,leftNoise*100,rightNoise*100);
    }
    private void loadStickCalibration(){
        android.content.SharedPreferences p=getSharedPreferences("stick_calibration",MODE_PRIVATE);
        centerLx=p.getInt("clx",128);centerLy=p.getInt("cly",128);centerRx=p.getInt("crx",128);centerRy=p.getInt("cry",128);
        minLx=p.getInt("mlx",0);minLy=p.getInt("mly",0);minRx=p.getInt("mrx",0);minRy=p.getInt("mry",0);
        maxLx=p.getInt("xlx",255);maxLy=p.getInt("xly",255);maxRx=p.getInt("xrx",255);maxRy=p.getInt("xry",255);
        deadzonePercent=Math.max(0f,Math.min(0.20f,p.getFloat("dz",0.08f)));
        leftNoise=Math.max(0f,Math.min(1f,p.getFloat("ln",0)));
        rightNoise=Math.max(0f,Math.min(1f,p.getFloat("rn",0)));
        rangeCalibrated=p.getBoolean("range",false);
        centerLx=Math.max(1,Math.min(254,centerLx));centerLy=Math.max(1,Math.min(254,centerLy));
        centerRx=Math.max(1,Math.min(254,centerRx));centerRy=Math.max(1,Math.min(254,centerRy));
        minLx=Math.max(0,Math.min(254,minLx));minLy=Math.max(0,Math.min(254,minLy));
        minRx=Math.max(0,Math.min(254,minRx));minRy=Math.max(0,Math.min(254,minRy));
        maxLx=Math.max(minLx+1,Math.min(255,maxLx));maxLy=Math.max(minLy+1,Math.min(255,maxLy));
        maxRx=Math.max(minRx+1,Math.min(255,maxRx));maxRy=Math.max(minRy+1,Math.min(255,maxRy));
    }
    private void saveStickCalibration(){
        getSharedPreferences("stick_calibration",MODE_PRIVATE).edit()
            .putInt("clx",centerLx).putInt("cly",centerLy).putInt("crx",centerRx).putInt("cry",centerRy)
            .putInt("mlx",minLx).putInt("mly",minLy).putInt("mrx",minRx).putInt("mry",minRy)
            .putInt("xlx",maxLx).putInt("xly",maxLy).putInt("xrx",maxRx).putInt("xry",maxRy)
            .putFloat("dz",deadzonePercent).putFloat("ln",leftNoise).putFloat("rn",rightNoise)
            .putBoolean("range",rangeCalibrated).apply();
    }

    private void startPersistentCenterCalibration(){
        if(connection==null){setStatus("Connect a standard DualSense by USB before calibrating.");return;}
        if(connectedUsbDevice!=null&&connectedUsbDevice.getProductId()==DUALSENSE_EDGE){
            setStatus("Persistent calibration is currently limited to the standard DualSense. Edge calibration is not enabled because its stick-module protocol needs separate validation.");
            return;
        }
        if(persistentCalibrationRunning){setStatus("A controller calibration operation is already running.");return;}
        final UsbDeviceConnection active=connection;
        final int intf=diagnosticsInterfaceId;
        if(intf<0){setStatus("The controller USB interface is not ready.");return;}
        pendingPersistentCalibration=null;
        pendingPersistentConnection=null;
        persistentCalibrationSaved=false;
        persistentCalibrationRunning=true;
        if(persistentCalibrationStatus!=null)persistentCalibrationStatus.setText("Preparing USB controller calibration…");
        setStatus("Checking controller memory and stick stability…");
        new Thread(()->{
            try{
                Thread diagnostic=diagnosticsReader;
                if(diagnostic!=null&&diagnostic!=Thread.currentThread()&&diagnostic.isAlive()){
                    diagnostic.join(15000);
                    if(diagnostic.isAlive())throw new IllegalStateException("Controller diagnostics are still using the USB feature-report channel. Wait a moment and retry.");
                }
                if(connection!=active)throw new IllegalStateException("The controller disconnected before calibration began.");
                DualSensePersistentCalibration engine=new DualSensePersistentCalibration(
                    active,intf,()->latestSnapshot,message->ui.post(()->{
                        if(persistentCalibrationStatus!=null)persistentCalibrationStatus.setText(message);
                    }));
                DualSensePersistentCalibration.Result result=engine.calibrateCenter();
                ui.post(()->{
                    pendingPersistentCalibration=result;
                    pendingPersistentConnection=active;
                    persistentCalibrationSaved=false;
                    if(persistentCalibrationStatus!=null){
                        persistentCalibrationStatus.setText(result.summary()+"\n\n"+
                            (result.safeToSave()
                                ?"The temporary calibration passed the safety checks. Test the live readings, then choose SAVE TO CONTROLLER MEMORY if they look better."
                                :"The result did not pass the safety checks. Do not save it to controller memory."));
                    }
                    setStatus(result.safeToSave()
                        ?"Temporary DualSense center calibration applied. Review the before/after readings before saving."
                        :"Calibration completed, but the result was not considered safe to save.");
                });
            }catch(Exception error){
                final String message=error.getMessage()==null?error.getClass().getSimpleName():error.getMessage();
                final boolean power=error instanceof DualSensePersistentCalibration.CalibrationException
                    &&((DualSensePersistentCalibration.CalibrationException)error).requiresPowerCycle;
                ui.post(()->{
                    if(persistentCalibrationStatus!=null)persistentCalibrationStatus.setText("CALIBRATION NOT VERIFIED\n"+message);
                    setStatus(power
                        ?"CALIBRATION INTERRUPTED — turn the controller fully off for 10 seconds before reconnecting."
                        :"CALIBRATION NOT APPLIED — "+message);
                });
            }finally{
                persistentCalibrationRunning=false;
            }
        },"DualSense-Persistent-Center-Calibration").start();
    }

    private void confirmSavePersistentCalibration(){
        if(persistentCalibrationRunning){setStatus("Wait for the current controller operation to finish.");return;}
        if(pendingPersistentCalibration==null){setStatus("Run the controller-side center calibration first.");return;}
        if(!pendingPersistentCalibration.safeToSave()){
            setStatus("This result failed the safety check and cannot be saved. Do not write it to controller memory.");
            return;
        }
        new android.app.AlertDialog.Builder(this)
            .setTitle("Save calibration to DualSense?")
            .setMessage("This writes the verified center calibration into the controller's non-volatile memory. It is intended to remain active when you reconnect the controller to your PS5. Only continue if the before/after readings improved. Do not disconnect the cable during the write.")
            .setNegativeButton("CANCEL",null)
            .setPositiveButton("SAVE TO CONTROLLER",(dialog,which)->savePersistentCalibration())
            .show();
    }

    private void savePersistentCalibration(){
        if(connection==null||pendingPersistentCalibration==null||connection!=pendingPersistentConnection){setStatus("The original controller connection is no longer active. Reconnect it and run the center calibration again before saving.");return;}
        if(persistentCalibrationRunning)return;
        final UsbDeviceConnection active=connection;
        final int intf=diagnosticsInterfaceId;
        persistentCalibrationRunning=true;
        if(persistentCalibrationStatus!=null)persistentCalibrationStatus.setText("Saving calibration into controller memory… do not disconnect.");
        setStatus("Writing DualSense calibration memory…");
        new Thread(()->{
            try{
                if(connection!=active)throw new IllegalStateException("The controller disconnected before the memory write.");
                DualSensePersistentCalibration engine=new DualSensePersistentCalibration(
                    active,intf,()->latestSnapshot,message->ui.post(()->{
                        if(persistentCalibrationStatus!=null)persistentCalibrationStatus.setText(message);
                    }));
                String state=engine.saveToControllerMemory();
                ui.post(()->{
                    persistentCalibrationSaved=true;
                    if(persistentCalibrationStatus!=null)persistentCalibrationStatus.setText(
                        "SAVED TO DUALSENSE MEMORY\nMemory status: "+state+
                        "\n\nNow hold the controller's PS button for about 10 seconds until it powers off. Then connect it directly to your PS5 and test the same game. The correction is stored in the controller, not in this Android app.");
                    setStatus("Calibration saved to the DualSense. Power it fully off before testing on PS5.");
                });
            }catch(Exception error){
                final String message=error.getMessage()==null?error.getClass().getSimpleName():error.getMessage();
                final boolean power=error instanceof DualSensePersistentCalibration.CalibrationException
                    &&((DualSensePersistentCalibration.CalibrationException)error).requiresPowerCycle;
                ui.post(()->{
                    if(persistentCalibrationStatus!=null)persistentCalibrationStatus.setText("MEMORY SAVE NOT VERIFIED\n"+message);
                    setStatus(power
                        ?"MEMORY STATE UNCERTAIN — power the controller fully off for 10 seconds before reconnecting."
                        :"MEMORY SAVE FAILED — "+message);
                });
            }finally{
                persistentCalibrationRunning=false;
            }
        },"DualSense-Persistent-Memory-Write").start();
    }

    private void startCenterCalibration(){
        if(connection==null){setStatus("Connect the controller by USB before calibrating.");return;}
        capturingCenter=true;capturingRange=false;calibrationCaptureStart=SystemClock.elapsedRealtime();calibrationCaptureSamples=0;
        captureLx=captureLy=captureRx=captureRy=0;captureLx2=captureLy2=captureRx2=captureRy2=0;leftNoise=rightNoise=0;
        if(calibrationStatus!=null)calibrationStatus.setText("CENTER CALIBRATION RUNNING\nRelease both sticks and leave them untouched for 3 seconds.");
        setStatus("Center calibration started. Do not touch either stick for 3 seconds.");
    }
    private void startRangeCalibration(){
        if(connection==null){setStatus("Connect the controller by USB before calibrating.");return;}
        capturingRange=true;capturingCenter=false;calibrationCaptureStart=SystemClock.elapsedRealtime();calibrationCaptureSamples=0;
        captureMinLx=captureMinLy=captureMinRx=captureMinRy=255;captureMaxLx=captureMaxLy=captureMaxRx=captureMaxRy=0;
        if(calibrationStatus!=null)calibrationStatus.setText("RANGE CALIBRATION RUNNING\nMove both sticks slowly around their full physical range for 6 seconds.");
        setStatus("Range calibration started. Rotate both sticks through their full range for 6 seconds.");
    }
    private void finishStickCapture(){
        final boolean wasRangeCapture=capturingRange;
        boolean rangeCaptureAccepted=true;
        if(calibrationCaptureSamples<30){
            capturingCenter=false;capturingRange=false;
            setStatus("Calibration cancelled: not enough input samples were collected.");
            return;
        }
        if(capturingCenter){
            centerLx=(int)Math.round(captureLx/calibrationCaptureSamples);centerLy=(int)Math.round(captureLy/calibrationCaptureSamples);
            centerRx=(int)Math.round(captureRx/calibrationCaptureSamples);centerRy=(int)Math.round(captureRy/calibrationCaptureSamples);
            double n=calibrationCaptureSamples;
            double lvx=Math.max(0,captureLx2/n-(captureLx/n)*(captureLx/n));
            double lvy=Math.max(0,captureLy2/n-(captureLy/n)*(captureLy/n));
            double rvx=Math.max(0,captureRx2/n-(captureRx/n)*(captureRx/n));
            double rvy=Math.max(0,captureRy2/n-(captureRy/n)*(captureRy/n));
            leftNoise=(float)(Math.sqrt(lvx+lvy)/127.0);
            rightNoise=(float)(Math.sqrt(rvx+rvy)/127.0);
            deadzonePercent=Math.min(0.20f,Math.max(0.03f,Math.max(leftNoise,rightNoise)*1.5f+0.01f));
            if(deadzoneSlider!=null)deadzoneSlider.setProgress(Math.round(deadzonePercent*100));
        }else if(capturingRange){
            rangeCaptureAccepted=(captureMaxLx-captureMinLx)>=100&&(captureMaxLy-captureMinLy)>=100
                &&(captureMaxRx-captureMinRx)>=100&&(captureMaxRy-captureMinRy)>=100;
            if(rangeCaptureAccepted){
                minLx=captureMinLx;minLy=captureMinLy;minRx=captureMinRx;minRy=captureMinRy;
                maxLx=captureMaxLx;maxLy=captureMaxLy;maxRx=captureMaxRx;maxRy=captureMaxRy;
                rangeCalibrated=true;
            }
        }
        capturingCenter=false;capturingRange=false;saveStickCalibration();refreshStickScreen();
        setStatus(wasRangeCapture&&!rangeCaptureAccepted
            ?"Range calibration was incomplete; the previous range settings were kept. Repeat and move each stick through all directions."
            :"Stick calibration captured and saved on this Android device.");
    }
    private void resetStickCalibration(){
        centerLx=centerLy=centerRx=centerRy=128;minLx=minLy=minRx=minRy=0;maxLx=maxLy=maxRx=maxRy=255;
        deadzonePercent=0.08f;leftNoise=rightNoise=0;rangeCalibrated=false;capturingCenter=capturingRange=false;
        if(deadzoneSlider!=null)deadzoneSlider.setProgress(8);
        saveStickCalibration();refreshStickScreen();setStatus("Stick calibration reset to default values.");
    }
    private String sampleText(){
        if(samples==0)return "Samples collected: 0\nMove a stick to begin collecting input.";
        return String.format(Locale.US,"Samples collected: %d\nLEFT average   X %.1f   Y %.1f\nRIGHT average X %.1f   Y %.1f",
            samples,sumLx/samples,sumLy/samples,sumRx/samples,sumRy/samples);
    }
    private void refreshStickScreen(){
        float[] l=calibratedStick(currentLx,currentLy,centerLx,centerLy,minLx,minLy,maxLx,maxLy);
        float[] r=calibratedStick(currentRx,currentRy,centerRx,centerRy,minRx,minRy,maxRx,maxRy);
        if(leftStickView!=null){leftStickView.setPosition(Math.round(128+l[0]*127),Math.round(128+l[1]*127));leftStickView.setDeadzone(deadzonePercent);}
        if(rightStickView!=null){rightStickView.setPosition(Math.round(128+r[0]*127),Math.round(128+r[1]*127));rightStickView.setDeadzone(deadzonePercent);}
        if(stickReadout!=null)stickReadout.setText(stickValuesText());
        if(drift!=null)drift.setText(driftText());
        if(stickHint!=null)stickHint.setText(sampleText());
        if(calibrationStatus!=null&&!capturingCenter&&!capturingRange)calibrationStatus.setText(calibrationStatusText());
        if(deadzoneLabel!=null)deadzoneLabel.setText("SOFTWARE DEADZONE  "+Math.round(deadzonePercent*100)+"%");
        if(effectiveReadout!=null)effectiveReadout.setText(effectiveStickText());
    }

    private void buildButtons(){
        heading("BUTTON TESTER","Check every control and analog trigger");
        section("LIVE CONTROLLER MAP");
        controllerView=new DualSenseControllerView(this);
        controllerView.setBackground(rounded(0xFF111A23,0xFF2B3B48,dp(14)));
        LinearLayout.LayoutParams mapParams=new LinearLayout.LayoutParams(-1,dp(205));mapParams.bottomMargin=dp(10);content.addView(controllerView,mapParams);
        if(latestSnapshot!=null)controllerView.setButtons(latestSnapshot.buttons);
        buttons=card(content,currentButtonText,0xFFFFFFFF);
        section("TRIGGER RESPONSE");
        triggers=card(content,String.format(Locale.US,"L2  %3d / 255\nR2  %3d / 255",currentL2,currentR2),0xFFFFFFFF);
        section("TEST CHECKLIST");
        infoCard("FACE BUTTONS","Test Cross, Circle, Square and Triangle individually, then hold two or more together.");
        infoCard("SHOULDERS & TRIGGERS","Test L1 / R1 and squeeze L2 / R2 gradually. Trigger values should rise smoothly.");
        infoCard("D-PAD & STICKS","Test all four D-pad directions, then click L3 and R3.");
        infoCard("SYSTEM CONTROLS","Test Create, Options, PS, touchpad click and Mute where exposed by the device.");
    }

    private void buildUsage(){
        heading("USAGE & WEAR","Controller-stored lifetime data and live input counts");
        section("LIFETIME USAGE");
        usageDetails=card(content,extractUsage(latestDiagnosticsText),0xFFFFFFFF);
        actionButton(content,"REFRESH LIFETIME DATA",()->refreshDiagnostics());
        section("LIVE BUTTON COUNTERS");
        livePressDetails=card(content,livePressText(),0xFFFFFFFF);
        section("CONTROLLER LIFETIME BUTTON HEATMAP");
        usageHeatmap=new LinearLayout(this);usageHeatmap.setOrientation(1);addCard(usageHeatmap);
        buildUsageHeatmap(latestDiagnosticsText);
        infoCard("COUNTER SOURCE","Lifetime values are read from the controller's own memory. Live button counts are measured by DualTester while this app is open; they are not written back into the controller.");
        section("STICK WEAR");
        infoCard("WEAR ESTIMATE","Where the controller exposes stick movement counters, the original DualTester estimates wear against the published rated-cycle reference. This is an estimate, not a physical inspection or a guarantee of remaining life.");
    }

    private void buildDevice(){
        heading("DEVICE INFORMATION","Controller identity, firmware and factory hardware");
        section("IDENTIFICATION & FIRMWARE");
        deviceDetails=card(content,extractDevice(latestDiagnosticsText),0xFFFFFFFF);
        actionButton(content,"READ DEVICE INFORMATION AGAIN",()->refreshDiagnostics());
        section("FACTORY COMPONENTS");
        infoCard("HARDWARE DETAILS","The USB diagnostic command set may return the controller serial, factory color, board revision, battery module, haptic motors and trigger modules. Some controllers and firmware versions do not expose every field.");
        section("MOTION SENSOR CALIBRATION");
        infoCard("FACTORY CALIBRATION","The controller's factory gyro and accelerometer calibration is read from its feature report. It is used to scale the live motion telemetry; it does not recalibrate or rewrite the sensor.");
        section("SENSOR CALIBRATION DATA");
        sensorCalibrationDetails=card(content,motionCalibrationText(),0xFFFFFFFF);
        actionButton(content,"COPY DEVICE REPORT",()->copyReportToClipboard());
        secondaryActionButton(content,"EXPORT REPORT AS JSON",()->exportReportJson());
    }

    private String extractUsage(String source){
        if(source==null)return "Connect a controller and read its lifetime usage report.";
        int start=source.indexOf("LIFETIME USAGE");
        if(start<0)return "Lifetime usage is not available yet. Connect by USB and refresh.";
        int end=source.indexOf("\nBATTERY SENSOR",start);if(end<0)end=source.indexOf("\nFACTORY DEVICE DETAILS",start);if(end<0)end=source.length();
        return source.substring(start,end).trim();
    }
    private String extractDevice(String source){
        if(source==null||source.isEmpty())return "Connect a DualSense by USB to read device information.";
        StringBuilder out=new StringBuilder();
        for(String line:source.split("\n")){
            String lower=line.toLowerCase(Locale.US);
            if(lower.contains("dualsense usb diagnostics")||lower.contains("controller")||lower.contains("model")||
                lower.contains("firmware")||lower.contains("hardware")||lower.contains("bootloader")||
                lower.contains("dsp")||lower.contains("factory")||lower.contains("serial")||
                lower.contains("color")||lower.contains("board")||lower.contains("battery module")||
                lower.contains("motor")||lower.contains("pcba")||lower.contains("trigger module")||
                lower.contains("touchpad")||lower.contains("uid")||lower.contains("motion calibration")||
                lower.contains("gyroscope scale"))out.append(line).append('\n');
        }
        return out.length()==0?"Device information is not available yet.":out.toString().trim();
    }
    private String livePressText(){
        StringBuilder out=new StringBuilder("COUNTED WHILE THIS APP IS OPEN\n");
        for(int i=0;i<liveButtonPresses.length;i++)if(liveButtonPresses[i]>0)
            out.append(DualSenseUsbProtocol.BUTTON_NAMES[i]).append(": ").append(liveButtonPresses[i]).append('\n');
        if(out.toString().endsWith("OPEN\n"))out.append("No button presses counted yet.");
        return out.toString().trim();
    }
    private String buildReportJson(){
        StringBuilder json=new StringBuilder("{\n");
        json.append("  \"app\": \"DualTester Android\",\n");
        json.append("  \"exportedAt\": \"").append(new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX",Locale.US).format(new java.util.Date())).append("\",\n");
        json.append("  \"device\": \"").append(jsonEscape(model==null?"Unknown":model.getText().toString())).append("\",\n");
        json.append("  \"connection\": \"USB\",\n");
        json.append("  \"stickCalibration\": {\"center\":[")
            .append(centerLx).append(',').append(centerLy).append(',').append(centerRx).append(',').append(centerRy)
            .append("],\"minimum\":[").append(minLx).append(',').append(minLy).append(',').append(minRx).append(',').append(minRy)
            .append("],\"maximum\":[").append(maxLx).append(',').append(maxLy).append(',').append(maxRx).append(',').append(maxRy)
            .append("],\"rangeCaptured\":").append(rangeCalibrated)
            .append(",\"deadzonePercent\":").append(Math.round(deadzonePercent*100))
            .append(",\"leftRestNoise\":").append(leftNoise)
            .append(",\"rightRestNoise\":").append(rightNoise).append("},\n");
        json.append("  \"latestInput\": {");
        if(latestSnapshot==null)json.append("\"available\":false");
        else json.append("\"available\":true,\"lx\":").append(latestSnapshot.lx)
            .append(",\"ly\":").append(latestSnapshot.ly).append(",\"rx\":").append(latestSnapshot.rx)
            .append(",\"ry\":").append(latestSnapshot.ry).append(",\"l2\":").append(latestSnapshot.l2)
            .append(",\"r2\":").append(latestSnapshot.r2)
            .append(",\"pressedButtons\":\"").append(jsonEscape(latestSnapshot.pressedButtons())).append("\"");
        json.append("},\n  \"liveButtonPresses\": {");
        for(int i=0;i<liveButtonPresses.length;i++){if(i>0)json.append(',');json.append("\n    \"").append(jsonEscape(buttonNames[i])).append("\":").append(liveButtonPresses[i]);}
        json.append("\n  },\n  \"controllerDiagnostics\": \"").append(jsonEscape(latestDiagnosticsText)).append("\"\n}");
        return json.toString();
    }
    private void copyReportToClipboard(){
        android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("DualTester device report",buildReportJson()));
        setStatus("Device report copied to clipboard.");
    }
    private void exportReportJson(){
        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE,"DualTester-controller-report.json");
        try{startActivityForResult(intent,REQUEST_EXPORT_REPORT);}
        catch(Exception e){setStatus("Unable to open Android file picker: "+e.getMessage());}
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode!=REQUEST_EXPORT_REPORT||resultCode!=RESULT_OK||data==null||data.getData()==null)return;
        try(java.io.OutputStream out=getContentResolver().openOutputStream(data.getData())){
            if(out==null)throw new java.io.IOException("Could not open selected file");
            out.write(buildReportJson().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.flush();
            setStatus("Controller report exported as JSON.");
        }catch(Exception e){setStatus("Report export failed: "+e.getMessage());}
    }
    private String jsonEscape(String value){
        return value.replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n").replace("\r","\\r");
    }

    private void buildUsageHeatmap(String source){
        if(usageHeatmap==null)return;
        usageHeatmap.removeAllViews();
        int start=source==null?-1:source.indexOf("CONTROLLER BUTTON COUNTERS");
        int end=start<0?-1:source.indexOf("STICK USAGE / WEAR ESTIMATE",start);
        if(start<0){usageHeatmap.addView(text("Lifetime button counters are not available for this controller firmware.",11,0xFF9AA8B7,false));return;}
        String section=source.substring(start,end<0?source.length():end);
        java.util.ArrayList<String[]> rows=new java.util.ArrayList<>();
        for(String line:section.split("\n")){
            int colon=line.lastIndexOf(':');if(colon<=0)continue;
            String name=line.substring(0,colon).trim(),value=line.substring(colon+1).trim();
            try{long count=Long.parseLong(value.replaceAll("[^0-9]",""));if(!name.isEmpty())rows.add(new String[]{name,String.valueOf(count)});}catch(Exception ignored){}
        }
        java.util.Collections.sort(rows,(a,b)->Long.compare(Long.parseLong(b[1]),Long.parseLong(a[1])));
        long max=1;for(String[] row:rows)max=Math.max(max,Long.parseLong(row[1]));
        for(String[] entry:rows){
            LinearLayout row=new LinearLayout(this);row.setOrientation(1);row.setPadding(dp(2),dp(6),dp(2),dp(6));
            LinearLayout top=new LinearLayout(this);top.setGravity(Gravity.CENTER_VERTICAL);
            TextView name=text(entry[0],11,0xFFE5ECF1,true);top.addView(name,new LinearLayout.LayoutParams(0,-2,1));
            top.addView(text(entry[1],11,0xFF55D99A,true));row.addView(top);
            ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);bar.setProgress((int)(Long.parseLong(entry[1])*100/max));
            LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(-1,dp(5));bp.topMargin=dp(5);row.addView(bar,bp);
            usageHeatmap.addView(row);
        }
        if(rows.isEmpty())usageHeatmap.addView(text("No controller-stored button counters were returned.",11,0xFF9AA8B7,false));
    }

    private String motionCalibrationText(){
        DualSenseUsbProtocol.Calibration c=motionCalibration;
        if(c==null)return "Factory motion calibration was not returned.";
        return "STATUS  "+(c.valid?"VALID":"INVALID / DEFAULT SCALING USED")+
            String.format(Locale.US,"\nGYRO SCALE  %.6f  /  %.6f  /  %.6f\nACCEL BIAS  %.1f  /  %.1f  /  %.1f\nACCEL SCALE  %.7f  /  %.7f  /  %.7f",
                c.gyroScale[0],c.gyroScale[1],c.gyroScale[2],c.accelBias[0],c.accelBias[1],c.accelBias[2],
                c.accelScale[0],c.accelScale[1],c.accelScale[2]);
    }

    private String rawFieldText(DualSenseUsbProtocol.Snapshot s,int length){
        return String.format(Locale.US,"REPORT  0x01  ·  %d bytes  ·  sequence %d\nSTICKS  LX %d  LY %d  ·  RX %d  RY %d\nTRIGGERS  L2 %d  ·  R2 %d\nBUTTONS  %s\nGYROSCOPE  %.3f  /  %.3f  /  %.3f\nACCELEROMETER  %.3f  /  %.3f  /  %.3f\nTOUCH  1: %s  ·  2: %s\nBATTERY  %s  ·  %s\nHEADSET  %s  ·  MIC %s",
            length,s.sequence,s.lx,s.ly,s.rx,s.ry,s.l2,s.r2,s.pressedButtons(),
            s.gyroX,s.gyroY,s.gyroZ,s.accelX,s.accelY,s.accelZ,
            s.touch1.active?(s.touch1.x+","+s.touch1.y):"none",s.touch2.active?(s.touch2.x+","+s.touch2.y):"none",
            s.batteryLevel<0?"unknown":(s.batteryLevel*10)+"%",s.charging,s.headphones?"connected":"none",s.headsetMic?"present":"none");
    }

    private void copyRawReport(){
        if(latestSnapshot==null){setStatus("No USB input report is available to copy yet.");return;}
        android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("DualSense raw input",rawFieldDetails==null?"":rawFieldDetails.getText()));
        setStatus("Decoded USB input fields copied to clipboard.");
    }

    private void buildDiagnostics(){
        heading("DIAGNOSTICS","USB HID report stream, raw input and live telemetry");
        diagnostics=card(content,"Connect a DualSense over USB to read controller information.",0xFFFFFFFF);
        section("USB CONNECTION QUALITY");
        connectionQuality=card(content,"Waiting for USB input reports…",0xFFFFFFFF);
        connectionQualityGraph=new ConnectionQualityView(this);
        connectionQualityGraph.setBackground(rounded(0xFF111A23,0xFF2B3B48,dp(12)));
        LinearLayout.LayoutParams qualityGraphParams=new LinearLayout.LayoutParams(-1,dp(94));
        qualityGraphParams.topMargin=dp(8);qualityGraphParams.bottomMargin=dp(12);
        content.addView(connectionQualityGraph,qualityGraphParams);
        actionButton(content,"REFRESH DIAGNOSTICS",()->refreshDiagnostics());
        section("BATTERY & HEADSET");
        batteryTelemetry=card(content,"Battery telemetry will appear when a full USB input report is received.",0xFFFFFFFF);
        headsetTelemetry=card(content,"Headset telemetry unavailable.",0xFFB9C5D1);
        section("MOTION SENSORS");
        motionTelemetry=card(content,"Gyroscope and accelerometer data will appear here.",0xFFFFFFFF);
        section("TOUCHPAD CONTACTS");
        touchTelemetry=card(content,"Touchpad contact data will appear here.",0xFFFFFFFF);
        section("DECODED REPORT FIELDS");
        rawFieldDetails=card(content,"Waiting for an input report.",0xFFFFFFFF);
        section("RAW USB INPUT REPORT");
        raw=card(content,"No USB input report received yet.",0xFF9AA8B7);
        secondaryActionButton(content,"COPY RAW INPUT REPORT",()->copyRawReport());
        raw.setVisibility(showRaw?View.VISIBLE:View.GONE);
        section("CONTROLLER LIFETIME DATA");
        infoCard("CONTROLLER-STORED USAGE","Firmware and lifetime usage are requested directly from the controller using USB HID feature reports. These are controller-stored values, not app session estimates. Availability depends on model and firmware.");
    }

    private void buildSettings(){
        heading("SETTINGS","Configure the tester");
        section("CONTROLLER CONNECTION");
        actionButton(content,"CONNECT VIA USB",()->findController());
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
        infoCard("PRIVACY","The app does not request microphone recording permission and does not record audio. Android may display its own USB-device audio warning when granting access.");
    }

    private void buildLightingControls(){
        TextView note=text("Configure DualSense light bar, player indicators and mute-light behavior using USB HID output reports.",11,0xFF9AA8B7,false);
        note.setPadding(0,0,0,dp(10));content.addView(note);
        lightPreview=new View(this);
        lightPreview.setBackground(rounded(selectedLightColor,0xFF344653,dp(14)));
        LinearLayout.LayoutParams previewParams=new LinearLayout.LayoutParams(-1,dp(42));previewParams.bottomMargin=dp(8);content.addView(lightPreview,previewParams);
        lightValue=text(String.format(Locale.US,"RGB  %d, %d, %d",Color.red(selectedLightColor),Color.green(selectedLightColor),Color.blue(selectedLightColor)),12,0xFFEAF0F4,true);
        content.addView(lightValue);
        colorHexInput=new EditText(this);colorHexInput.setSingleLine(true);colorHexInput.setTextColor(0xFFEAF0F4);
        colorHexInput.setHintTextColor(0xFF718394);colorHexInput.setHint("#0040FF");colorHexInput.setTextSize(13);
        colorHexInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        colorHexInput.setText(String.format(Locale.US,"#%06X",(0xFFFFFF&selectedLightColor)));
        content.addView(colorHexInput,new LinearLayout.LayoutParams(-1,dp(48)));
        secondaryActionButton(content,"APPLY HEX COLOR",()->applyHexColor());
        section("HSV COLOR MIXER");
        addHsvSlider("HUE",0,359);
        addHsvSlider("SATURATION",1,100);
        addHsvSlider("VALUE / BRIGHTNESS",2,100);
        section("RGB CHANNELS");
        addColorSlider("RED",0);addColorSlider("GREEN",1);addColorSlider("BLUE",2);
        addColorPreset("PLAYSTATION BLUE",0,64,255);
        addColorPreset("ICE",64,176,255);addColorPreset("TEAL",0,208,160);
        addColorPreset("GREEN",0,255,48);addColorPreset("YELLOW",255,180,0);
        addColorPreset("ORANGE",255,80,0);addColorPreset("RED",255,0,0);
        addColorPreset("PINK",255,32,112);addColorPreset("PURPLE",128,0,255);
        addColorPreset("WHITE",255,255,255);
        actionButton(content,"APPLY LIGHT BAR COLOR",()->applyControllerLightColor());
        secondaryActionButton(content,"RESET DEFAULT BLUE",()->{stopLightingAnimation();selectedLightEffect=0;selectedLightColor=Color.rgb(0,64,255);lightingBaseColor=selectedLightColor;selectedPlayerLeds=4;selectedLedBrightness=0;selectedMuteLedMode=0;selectedMicMuted=false;refreshLightPreview();applyControllerLightColor();});
        section("LIGHT BAR EFFECT");
        secondaryActionButton(content,"STEADY",()->setLightingEffect(0));
        secondaryActionButton(content,"BREATHE",()->setLightingEffect(1));
        secondaryActionButton(content,"BLINK",()->setLightingEffect(2));
        secondaryActionButton(content,"RAINBOW",()->setLightingEffect(3));
        section("EFFECT SPEED");
        effectSpeedValue=text("SPEED  "+String.format(Locale.US,"%.2fX",lightingSpeed),10,0xFF55D99A,true);
        content.addView(effectSpeedValue);
        SeekBar speedSlider=new SeekBar(this);speedSlider.setMax(275);speedSlider.setProgress(Math.round((lightingSpeed-0.25f)*100));content.addView(speedSlider);
        speedSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int value,boolean fromUser){
                lightingSpeed=0.25f+value/100f;
                if(effectSpeedValue!=null)effectSpeedValue.setText("SPEED  "+String.format(Locale.US,"%.2fX",lightingSpeed));
            }
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
        });
        section("PLAYER INDICATORS");
        secondaryActionButton(content,"PLAYER LEDS · OFF",()->{selectedPlayerLeds=0;applyControllerLightColor();});
        secondaryActionButton(content,"PLAYER 1",()->{selectedPlayerLeds=0x04;applyControllerLightColor();});
        secondaryActionButton(content,"PLAYER 2",()->{selectedPlayerLeds=0x0A;applyControllerLightColor();});
        secondaryActionButton(content,"PLAYER 3",()->{selectedPlayerLeds=0x15;applyControllerLightColor();});
        secondaryActionButton(content,"PLAYER 4",()->{selectedPlayerLeds=0x1B;applyControllerLightColor();});
        secondaryActionButton(content,"ALL PLAYER LEDS",()->{selectedPlayerLeds=0x1F;applyControllerLightColor();});
        section("PLAYER LED BRIGHTNESS");
        secondaryActionButton(content,"BRIGHT",()->{selectedLedBrightness=0;applyControllerLightColor();});
        secondaryActionButton(content,"MEDIUM",()->{selectedLedBrightness=1;applyControllerLightColor();});
        secondaryActionButton(content,"DIM",()->{selectedLedBrightness=2;applyControllerLightColor();});
        section("MUTE LIGHT");
        secondaryActionButton(content,"MUTE LIGHT · AUTO",()->{selectedMuteLedMode=0;applyControllerLightColor();});
        secondaryActionButton(content,"MUTE LIGHT · OFF",()->{selectedMuteLedMode=1;applyControllerLightColor();});
        secondaryActionButton(content,"MUTE LIGHT · ON",()->{selectedMuteLedMode=2;applyControllerLightColor();});
        secondaryActionButton(content,"MUTE LIGHT · BLINK",()->{selectedMuteLedMode=3;applyControllerLightColor();});
        secondaryActionButton(content,"MIC MUTED STATE · TOGGLE",()->{selectedMicMuted=!selectedMicMuted;applyControllerLightColor();});
        section("ADAPTIVE TRIGGERS");
        secondaryActionButton(content,"RESET BOTH TRIGGERS TO NO EFFECT",()->applyControllerLightColor());
    }
    private void applyHexColor(){
        if(colorHexInput==null)return;
        String value=colorHexInput.getText().toString().trim();
        if(!value.startsWith("#"))value="#"+value;
        try{
            if(value.length()!=7)throw new IllegalArgumentException();
            selectedLightColor=Color.parseColor(value);lightingBaseColor=selectedLightColor;
            refreshLightPreview();if(selectedLightEffect!=0)startLightingAnimation();
            setStatus("Light bar color updated from HEX.");
        }catch(Exception e){colorHexInput.setError("Enter a six-digit HEX color such as #0040FF");}
    }
    private void addHsvSlider(String label,int channel,int max){
        LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(0,dp(4),0,dp(4));
        TextView name=text(label,9,0xFF9AA8B7,true);row.addView(name,new LinearLayout.LayoutParams(dp(112),-2));
        SeekBar slider=new SeekBar(this);slider.setMax(max);
        float[] hsv=new float[3];Color.colorToHSV(selectedLightColor,hsv);
        slider.setProgress(channel==0?Math.round(hsv[0]):Math.round(hsv[channel]*100));
        row.addView(slider,new LinearLayout.LayoutParams(0,dp(34),1));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int value,boolean fromUser){
                if(!fromUser)return;
                float[] current=new float[3];Color.colorToHSV(selectedLightColor,current);
                current[channel]=channel==0?value:value/100f;
                selectedLightColor=Color.HSVToColor(current);lightingBaseColor=selectedLightColor;
                refreshLightPreview();if(selectedLightEffect!=0)startLightingAnimation();
            }
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
        });
        content.addView(row);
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
                selectedLightColor=Color.rgb(r,g,b);lightingBaseColor=selectedLightColor;refreshLightPreview();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar){}
            @Override public void onStopTrackingTouch(SeekBar seekBar){}
        });
        content.addView(row);
    }
    private void addColorPreset(String label,int r,int g,int b){
        secondaryActionButton(content,label,()->{selectedLightColor=Color.rgb(r,g,b);lightingBaseColor=selectedLightColor;refreshLightPreview();if(selectedLightEffect!=0)startLightingAnimation();});
    }
    private void refreshLightPreview(){
        if(lightPreview!=null)lightPreview.setBackground(rounded(selectedLightColor,0xFF344653,dp(14)));
        if(lightValue!=null)lightValue.setText(String.format(Locale.US,"RGB  %d, %d, %d",Color.red(selectedLightColor),Color.green(selectedLightColor),Color.blue(selectedLightColor)));
        if(colorHexInput!=null&&!colorHexInput.hasFocus())colorHexInput.setText(String.format(Locale.US,"#%06X",(0xFFFFFF&selectedLightColor)));
    }
    private void setLightingEffect(int effect){
        selectedLightEffect=effect;
        if(effect==0){
            stopLightingAnimation();
            selectedLightColor=lightingBaseColor;
            refreshLightPreview();
            applyControllerLightColor();
        }else{
            startLightingAnimation();
        }
    }

    private void stopLightingAnimation(){
        lightingAnimationRunning=false;
        Thread old=lightingAnimationThread;
        lightingAnimationThread=null;
        if(old!=null)old.interrupt();
    }

    private void startLightingAnimation(){
        if(connection==null){setStatus("Connect the controller by USB before starting a light effect.");return;}
        stopLightingAnimation();
        final UsbDeviceConnection active=connection;
        final UsbEndpoint endpoint=outputEndpoint;
        final int intf=diagnosticsInterfaceId;
        final int effect=selectedLightEffect;
        lightingAnimationRunning=true;
        lightingAnimationThread=new Thread(()->{
            long started=System.nanoTime();
            long lastPreview=0;
            while(lightingAnimationRunning&&connection==active){
                double t=((System.nanoTime()-started)/1000000000.0)*lightingSpeed;
                int base=lightingBaseColor;
                int color=base;
                float[] hsv=new float[3];
                Color.colorToHSV(base,hsv);
                if(effect==1){
                    hsv[2]*=(float)(0.5+0.5*Math.cos(t*2.0));
                    color=Color.HSVToColor(hsv);
                }else if(effect==2){
                    color=(t%1.0)<0.5?base:Color.BLACK;
                }else if(effect==3){
                    hsv[0]=(float)((t*60.0)%360.0);
                    hsv[1]=1.0f;
                    hsv[2]=Math.max(0.3f,hsv[2]);
                    color=Color.HSVToColor(hsv);
                }
                byte[] report=DualSenseUsbProtocol.buildOutput(color,selectedPlayerLeds,selectedLedBrightness,selectedMuteLedMode,selectedMicMuted,true);
                int sent=-1;
                try{sent=DualSenseUsbProtocol.sendOutput(active,endpoint,intf,report);}catch(Exception ignored){}
                if(sent<0){
                    ui.post(()->setStatus("The controller rejected the light effect output report."));
                    break;
                }
                long now=System.nanoTime();
                if(now-lastPreview>120000000L){
                    final int preview=color;
                    ui.post(()->{if(connection==active){selectedLightColor=preview;refreshLightPreview();}});
                    lastPreview=now;
                }
                try{Thread.sleep(33);}catch(InterruptedException e){Thread.currentThread().interrupt();break;}
            }
            lightingAnimationRunning=false;
        },"DualSense-Light-Effect");
        lightingAnimationThread.start();
        setStatus("USB light effect active.");
    }

    private void applyControllerLightColor(){
        if(connection==null){setStatus("Connect the controller by USB before applying controller output settings.");return;}
        if(selectedLightEffect!=0){startLightingAnimation();return;}
        final UsbDeviceConnection active=connection;
        final UsbEndpoint endpoint=outputEndpoint;
        final int intf=diagnosticsInterfaceId;
        final byte[] report=DualSenseUsbProtocol.buildOutput(selectedLightColor,selectedPlayerLeds,selectedLedBrightness,selectedMuteLedMode,selectedMicMuted,true);
        setStatus("Sending controller output settings over USB…");
        new Thread(()->{
            int sent=-1;
            try{sent=DualSenseUsbProtocol.sendOutput(active,endpoint,intf,report);}catch(Exception ignored){}
            final int result=sent;
            ui.post(()->{
                if(connection!=active)return;
                if(result>=0)setStatus("Controller output report sent over USB. Check the light bar, player LEDs and mute light.");
                else setStatus("Controller rejected the USB output report. Check the HID output endpoint and cable.");
            });
        },"DualSense-USB-Output").start();
    }

    private void showDrawer(){
        if(drawer!=null&&drawer.isShowing()){drawer.dismiss();return;}
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(1);
        panel.setMinimumHeight(getResources().getDisplayMetrics().heightPixels);
        ScrollView drawerScroll=new ScrollView(this);
        drawerScroll.setFillViewport(true);
        drawerScroll.setVerticalScrollBarEnabled(true);
        drawerScroll.setScrollbarFadingEnabled(false);
        drawerScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        drawerScroll.setBackgroundColor(0xFF0E1720);
        panel.setPadding(dp(18),dp(26),dp(18),dp(18));panel.setBackgroundColor(0xFF0E1720);
        applySystemBarInsets(panel,dp(18),dp(26),dp(18),dp(18));
        TextView brand=text("dualtester",25,0xFFF3F6F8,true);panel.addView(brand);
        TextView sub=text("CONTROLLER TESTING LAB",9,0xFF55D99A,true);sub.setLetterSpacing(0.15f);sub.setPadding(0,dp(4),0,dp(18));panel.addView(sub);
        LinearLayout session=new LinearLayout(this);session.setOrientation(1);session.setPadding(dp(13),dp(12),dp(13),dp(12));
        session.setBackground(rounded(0xFF172630,0xFF2C414D,dp(14)));
        TextView state=text(controllerConnected()?"●  CONTROLLER CONNECTED":"○  NO ACTIVE CONTROLLER",11,controllerConnected()?0xFF55D99A:0xFFFFC46B,true);session.addView(state);
        LinearLayout.LayoutParams sl=new LinearLayout.LayoutParams(-1,-2);sl.bottomMargin=dp(22);panel.addView(session,sl);
        TextView group=text("WORKSPACE",9,0xFF718394,true);group.setLetterSpacing(0.14f);group.setPadding(dp(4),0,0,dp(9));panel.addView(group);
        String[] labels={"Overview","Analog sticks","Button tester","Usage & wear","Device information","Diagnostics","Settings"};
        String[] descriptions={"Connection and test shortcuts","Live stick position and calibration","Buttons, D-pad and trigger response","Lifetime use, presses and stick wear","Firmware, factory parts and sensor calibration","USB reports, telemetry and connection quality","Lighting and app preferences"};
        String[] icons={"⌂","◎","✣","◷","▣","▤","⚙"};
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
        View spacer=new View(this);panel.addView(spacer,new LinearLayout.LayoutParams(1,dp(12)));
        View line=new View(this);line.setBackgroundColor(0xFF293743);panel.addView(line,new LinearLayout.LayoutParams(-1,dp(1)));
        TextView actions=text("QUICK ACTIONS",9,0xFF718394,true);actions.setLetterSpacing(0.14f);actions.setPadding(dp(4),dp(16),0,dp(9));panel.addView(actions);
        drawerAction(panel,"＋  Connect via USB",()->{drawer.dismiss();findController();},true);
        TextView foot=text("DUALSENSE  ·  DUALSENSE EDGE",9,0xFF718394,true);foot.setGravity(Gravity.CENTER);foot.setPadding(0,dp(15),0,0);panel.addView(foot);
        int drawerWidth=Math.min(dp(340),getResources().getDisplayMetrics().widthPixels-dp(38));
        drawerScroll.addView(panel,new ScrollView.LayoutParams(-1,-2));
        drawer=new PopupWindow(drawerScroll,drawerWidth,-1,true);drawer.setBackgroundDrawable(new ColorDrawable(0xFF0E1720));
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
    private boolean controllerConnected(){return connection!=null;}
    private void updateDashboard(){
        boolean connected=connection!=null;
        if(dashboardSummary!=null)dashboardSummary.setText(connected
            ?"●  CONNECTED VIA USB\\n"+model.getText()+"\\nInput samples: "+samples
            :"●  DISCONNECTED\\nConnect a DualSense over USB.");
        if(homeControllerView!=null){
            homeControllerView.setButtons(latestSnapshot==null
                ?new boolean[DualSenseUsbProtocol.BUTTON_NAMES.length]:latestSnapshot.buttons);
        }
        if(overviewSummary!=null){
            if(!connected){
                overviewSummary.setText("NO ACTIVE CONTROLLER SESSION\\nConnect your DualSense with a USB-C data cable. This overview will update with live input and controller data.");
            }else{
                String battery=latestSnapshot==null?"Unknown":latestSnapshot.batteryText();
                String use=extractLine(latestDiagnosticsText,"Active use:");
                String wear=extractLine(latestDiagnosticsText,"Highest estimated");
                StringBuilder summary=new StringBuilder();
                summary.append("CONNECTED VIA USB\\n").append(model==null?"DualSense":model.getText()).append("\\n\\n");
                summary.append("STICKS  L ").append(currentLx).append(" / ").append(currentLy)
                    .append("   ·   R ").append(currentRx).append(" / ").append(currentRy).append("\\n");
                summary.append("TRIGGERS  L2 ").append(currentL2).append(" / 255   ·   R2 ").append(currentR2).append(" / 255\\n");
                summary.append("BATTERY  ").append(battery).append("\\n");
                summary.append("INPUT SAMPLES  ").append(samples).append("\\n");
                summary.append("LIFETIME USE  ").append(use==null?"Not reported yet":use).append("\\n");
                summary.append("STICK WEAR  ").append(wear==null?"Not reported by firmware":wear);
                overviewSummary.setText(summary.toString());
            }
        }
    }
    private String extractLine(String source,String prefix){
        if(source==null)return null;
        for(String line:source.split("\\n"))if(line.startsWith(prefix))return line.substring(prefix.length()).trim();
        return null;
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
            setStatus("●  DISCONNECTED\nNo DualSense found. Connect the controller using a USB-C data cable or OTG adapter.");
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
        setStatus("◷  WAITING FOR USB PERMISSION\nApprove the Android USB prompt. The app will connect automatically.");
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
            }else setStatus("●  CONNECTION FAILED\nAndroid granted access but did not release the controller. Unplug and reconnect USB, then retry.");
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
            setStatus("●  UNSUPPORTED USB INTERFACE\nNo HID interrupt input endpoint found.");
            return false;
        }
        if(!c.claimInterface(chosen,true)){
            c.close();
            setStatus("USB interface is not ready yet. Retrying…");
            return false;
        }
        connection=c;
        linkMonitor.reset(SystemClock.elapsedRealtime());
        java.util.Arrays.fill(previousButtons,false);
        connectedUsbDevice=d;
        claimedInterface=chosen;
        inputEndpoint=in;
        outputEndpoint=out;
        diagnosticsInterfaceId=chosen.getId();
        diagnosticsEdge=d.getProductId()==DUALSENSE_EDGE;
        String name=d.getProductName();
        if(name==null)name=diagnosticsEdge?"DualSense Edge":"DualSense";
        model.setText(name+String.format(Locale.US,"  ·  VID %04X / PID %04X",d.getVendorId(),d.getProductId()));
        setStatus("●  CONNECTED\nUSB input stream active.");
        startReader();
        refreshDiagnostics();
        updateDashboard();
        return true;
    }

    private void refreshDiagnostics(){
        if(persistentCalibrationRunning){
            if(diagnostics!=null)diagnostics.setText("Controller calibration is using the USB feature-report channel. Wait until it finishes before refreshing diagnostics.");
            return;
        }
        final UsbDeviceConnection active=connection;
        final int intf=diagnosticsInterfaceId;
        final boolean edge=diagnosticsEdge;
        if(active==null||intf<0){
            if(diagnostics!=null)diagnostics.setText("NO CONTROLLER CONNECTED\\nConnect a DualSense using USB and approve Android USB permission.");
            if(raw!=null)raw.setText("USB HID INPUT REPORT\\nNo report received yet.");
            return;
        }
        if(diagnostics!=null)diagnostics.setText("USB CONNECTED\\nRequesting controller-reported firmware and lifetime data…");
        Thread old=diagnosticsReader;
        if(old!=null&&old.isAlive())old.interrupt();
        diagnosticsReader=new Thread(()->{
            String result=DualSenseDiagnostics.read(active,intf,edge);
            byte[] calibrationBytes=DualSenseUsbProtocol.getFeature(active,intf,0x05,64);
            DualSenseUsbProtocol.Calibration calibration=DualSenseUsbProtocol.parseCalibration(calibrationBytes);
            ui.post(()->{
                if(connection==active){
                    latestDiagnosticsText=result;
                    motionCalibration=calibration;
                    if(diagnostics!=null)diagnostics.setText("USB CONNECTED\\n"+result+"\\n\\nMotion calibration: "+(calibration!=null&&calibration.valid?"valid":"not available / invalid")+".");
                    if(usageDetails!=null)usageDetails.setText(extractUsage(result));
                    if(deviceDetails!=null)deviceDetails.setText(extractDevice(result));
                    if(usageHeatmap!=null)buildUsageHeatmap(result);
                    if(sensorCalibrationDetails!=null)sensorCalibrationDetails.setText(motionCalibrationText());
                    updateDashboard();
                }
            });
        },"DualSense-Diagnostics");
        diagnosticsReader.start();
    }

    private void startReader(){
        reading=true;final UsbDeviceConnection active=connection;final UsbEndpoint endpoint=inputEndpoint;
        reader=new Thread(()->{byte[] packet=new byte[Math.max(64,endpoint.getMaxPacketSize())];while(reading&&connection==active){int n=active.bulkTransfer(endpoint,packet,packet.length,100);if(n>0){byte[] copy=new byte[n];System.arraycopy(packet,0,copy,0,n);ui.post(()->{if(connection==active)parseReport(copy);});}}},"DualSense-Input");reader.start();
    }
    private void parseReport(byte[] b){
        DualSenseUsbProtocol.Snapshot snapshot=DualSenseUsbProtocol.parseInput(b,motionCalibration);
        if(snapshot==null)return;
        latestSnapshot=snapshot;
        linkMonitor.report(SystemClock.elapsedRealtime(),snapshot.sequence);
        for(int i=0;i<snapshot.buttons.length;i++){
            if(snapshot.buttons[i]&&!previousButtons[i])liveButtonPresses[i]++;
            previousButtons[i]=snapshot.buttons[i];
        }
        if(livePressDetails!=null)livePressDetails.setText(livePressText());
        if(connectionQuality!=null)connectionQuality.setText(linkMonitor.summary(SystemClock.elapsedRealtime()));
        if(connectionQualityGraph!=null)connectionQualityGraph.setHistory(linkMonitor.history());
        currentLx=snapshot.lx;currentLy=snapshot.ly;currentRx=snapshot.rx;currentRy=snapshot.ry;
        currentL2=snapshot.l2;currentR2=snapshot.r2;
        currentButtonText=snapshot.pressedButtons();
        boolean mutePressed=snapshot.buttons.length>18&&snapshot.buttons[18];
        if(mutePressed&&!previousMutePressed&&connection!=null){selectedMicMuted=!selectedMicMuted;applyControllerLightColor();}
        previousMutePressed=mutePressed;
        samples++;sumLx+=currentLx;sumLy+=currentLy;sumRx+=currentRx;sumRy+=currentRy;
        if(capturingCenter||capturingRange){
            calibrationCaptureSamples++;
            if(capturingCenter){
                captureLx+=currentLx;captureLy+=currentLy;captureRx+=currentRx;captureRy+=currentRy;
                captureLx2+=(double)currentLx*currentLx;captureLy2+=(double)currentLy*currentLy;
                captureRx2+=(double)currentRx*currentRx;captureRy2+=(double)currentRy*currentRy;
            }else{
                captureMinLx=Math.min(captureMinLx,currentLx);captureMinLy=Math.min(captureMinLy,currentLy);
                captureMinRx=Math.min(captureMinRx,currentRx);captureMinRy=Math.min(captureMinRy,currentRy);
                captureMaxLx=Math.max(captureMaxLx,currentLx);captureMaxLy=Math.max(captureMaxLy,currentLy);
                captureMaxRx=Math.max(captureMaxRx,currentRx);captureMaxRy=Math.max(captureMaxRy,currentRy);
            }
            long elapsed=SystemClock.elapsedRealtime()-calibrationCaptureStart;
            if((capturingCenter&&elapsed>=3000)||(capturingRange&&elapsed>=6000))finishStickCapture();
        }
        refreshStickScreen();
        if(triggers!=null)triggers.setText(String.format(Locale.US,"L2   %3d / 255\nR2   %3d / 255",currentL2,currentR2));
        if(buttons!=null)buttons.setText(currentButtonText);
        if(controllerView!=null)controllerView.setButtons(snapshot.buttons);
        if(batteryTelemetry!=null)batteryTelemetry.setText(snapshot.batteryText());
        if(headsetTelemetry!=null)headsetTelemetry.setText(snapshot.headsetText());
        if(motionTelemetry!=null)motionTelemetry.setText(snapshot.motionText());
        if(touchTelemetry!=null)touchTelemetry.setText(snapshot.touchText());
        if(rawFieldDetails!=null)rawFieldDetails.setText(rawFieldText(snapshot,b.length));
        if(raw!=null&&showRaw)raw.setText("USB HID INPUT REPORT  ·  "+b.length+" BYTES\n"+DualSenseUsbProtocol.hex(b,64));
        if(sensorCalibrationDetails!=null)sensorCalibrationDetails.setText(motionCalibrationText());
        updateDashboard();
    }
    private void setStatus(String s){
        if(s!=null)s=s.replace("\n","  ·  ");
        if(status!=null){
            status.setText(s);
            status.setTextColor(s.toUpperCase(Locale.US).contains("CONNECTED")&&!s.toUpperCase(Locale.US).contains("DISCONNECTED")?0xFF55D99A:s.toUpperCase(Locale.US).contains("FAILED")||s.toUpperCase(Locale.US).contains("DENIED")?0xFFFF7777:0xFFFFC46B);
        }
        if(drawerConnection!=null){drawerConnection.setText(controllerConnected()?"●  CONTROLLER CONNECTED":"○  NO ACTIVE CONTROLLER");drawerConnection.setTextColor(controllerConnected()?0xFF55D99A:0xFFFFC46B);}
    }
    private void closeController(){
        int previousInterfaceId=diagnosticsInterfaceId;
        stopLightingAnimation();reading=false;Thread d=diagnosticsReader;diagnosticsReader=null;if(d!=null)d.interrupt();diagnosticsInterfaceId=-1;
        currentButtonText="No buttons pressed";currentL2=0;currentR2=0;latestSnapshot=null;motionCalibration=null;previousMutePressed=false;
        latestDiagnosticsText="Controller diagnostics have not been read yet.";
        if(connection!=null){
            try{
                byte[] reset=DualSenseUsbProtocol.buildOutput(Color.rgb(0,64,255),0x04,0,0,false,true);
                DualSenseUsbProtocol.sendOutput(connection,outputEndpoint,previousInterfaceId,reset);
            }catch(Exception ignored){}
            try{if(claimedInterface!=null)connection.releaseInterface(claimedInterface);}catch(Exception ignored){}
            try{connection.close();}catch(Exception ignored){}
        }
        selectedLightEffect=0;
        selectedLightColor=Color.rgb(0,64,255);
        lightingBaseColor=selectedLightColor;
        selectedPlayerLeds=0x04;
        selectedLedBrightness=0;
        selectedMuteLedMode=0;
        selectedMicMuted=false;
        connection=null;connectedUsbDevice=null;claimedInterface=null;inputEndpoint=null;outputEndpoint=null;
        capturingCenter=false;capturingRange=false;java.util.Arrays.fill(previousButtons,false);setStatus("●  DISCONNECTED\nNo active USB controller session.");if(model!=null)model.setText("NO CONTROLLER");updateDashboard();
    }
    @Override protected void onDestroy(){stopLightingAnimation();closeController();try{unregisterReceiver(permissionReceiver);}catch(Exception ignored){}super.onDestroy();}
}
