package dev.reckless.dualtester;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.*;
import android.hardware.usb.*;
import android.os.*;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.HashMap;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int SONY=0x054C, DUALSENSE=0x0CE6, DUALSENSE_EDGE=0x0DF2;
    private static final String ACTION_USB_PERMISSION="dev.reckless.dualtester.USB_PERMISSION";
    private UsbManager usbManager;
    private UsbDeviceConnection connection;
    private UsbEndpoint inputEndpoint;
    private UsbInterface claimedInterface;
    private volatile boolean reading;
    private Thread reader, diagnosticsReader;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private LinearLayout content, nav;
    private TextView status, model, dashboardSummary, sticks, drift, triggers, buttons, raw, diagnostics, stickHint;
    private Button[] navButtons=new Button[5];
    private int activeTab=0, diagnosticsInterfaceId=-1;
    private boolean diagnosticsEdge=false, showRaw=true;
    private int samples=0;
    private double sumLx=0,sumLy=0,sumRx=0,sumRy=0;
    private final String[] tabNames={"HOME","STICKS","BUTTONS","DIAGNOSTICS","SETTINGS"};
    private final String[] buttonNames={"D-pad Up","D-pad Right","D-pad Down","D-pad Left","Square","Cross","Circle","Triangle","L1","R1","L2","R2","Create","Options","L3","R3","PS","Touchpad","Mute"};
    private final BroadcastReceiver permissionReceiver=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            if(ACTION_USB_PERMISSION.equals(i.getAction())){
                UsbDevice d=i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if(i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED,false)&&d!=null) openDevice(d);
                else setStatus("USB permission denied. Tap Connect to try again.");
            }
        }
    };

    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        getWindow().setStatusBarColor(0xFF10151C);
        getWindow().setNavigationBarColor(0xFF10151C);
        usbManager=(UsbManager)getSystemService(USB_SERVICE);
        IntentFilter filter=new IntentFilter(ACTION_USB_PERMISSION);
        if(Build.VERSION.SDK_INT>=33) registerReceiver(permissionReceiver,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(permissionReceiver,filter);
        buildShell();
        showTab(0);
        findController();
    }

    private void buildShell(){
        LinearLayout root=new LinearLayout(this); root.setOrientation(1); root.setBackgroundColor(0xFF10151C);
        LinearLayout header=new LinearLayout(this); header.setOrientation(1); header.setPadding(dp(20),dp(14),dp(20),dp(12));
        TextView brand=text("DUALTESTER",24,0xFFFFFFFF,true); header.addView(brand);
        TextView sub=text("CONTROLLER LAB  /  ANDROID",10,0xFF8FA0B1,true); header.addView(sub);
        status=card(header,"●  DISCONNECTED\nConnect a DualSense controller over USB.",0xFFFFC46B);
        model=text("NO CONTROLLER",12,0xFF9AA8B7,true); model.setPadding(0,dp(8),0,0); header.addView(model);
        root.addView(header);
        nav=new LinearLayout(this); nav.setOrientation(0); nav.setPadding(dp(6),dp(5),dp(6),dp(5)); nav.setBackgroundColor(0xFF151D26);
        for(int i=0;i<5;i++){ final int index=i; Button b=new Button(this); b.setText(tabNames[i]); b.setTextSize(9); b.setAllCaps(false); b.setPadding(dp(2),0,dp(2),0); b.setMinHeight(dp(46)); b.setMinimumHeight(dp(46)); b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF202B36)); b.setTextColor(0xFF9AA8B7); LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(46),1); p.setMargins(dp(2),0,dp(2),0); nav.addView(b,p); b.setOnClickListener(v->showTab(index)); navButtons[i]=b; }
        root.addView(nav);
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true);
        content=new LinearLayout(this); content.setOrientation(1); content.setPadding(dp(18),dp(16),dp(18),dp(30)); scroll.addView(content);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(root);
    }

    private void showTab(int index){
        activeTab=index; content.removeAllViews();
        for(int i=0;i<navButtons.length;i++){boolean selected=i==index; navButtons[i].setTextColor(selected?0xFFFFFFFF:0xFF9AA8B7); navButtons[i].setBackgroundTintList(android.content.res.ColorStateList.valueOf(selected?0xFF1AAE66:0xFF202B36));}
        if(index==0) buildHome(); else if(index==1) buildSticks(); else if(index==2) buildButtons(); else if(index==3) { buildDiagnostics(); refreshDiagnostics(); } else buildSettings();
    }

    private void buildHome(){
        heading("OVERVIEW","Your controller at a glance");
        dashboardSummary=card(content,"Waiting for controller connection.",0xFFFFFFFF);
        actionButton(content,"CONNECT CONTROLLER",()->findController());
        actionButton(content,"DISCONNECT",()->closeController());
        section("QUICK TESTS");
        infoCard("ANALOG STICKS","Open Sticks to inspect live axes and resting positions.");
        infoCard("BUTTON INPUT","Open Buttons to see each control respond in real time.");
        infoCard("LIFETIME DATA","Open Diagnostics to request controller-stored usage statistics.");
        section("CONNECTION");
        infoCard("USB MODE","Use a USB-C data cable. Charging-only cables will not work.");
        updateDashboard();
    }

    private void buildSticks(){
        heading("ANALOG STICKS","Live input and resting-position inspection");
        sticks=card(content,"LEFT STICK\nX  128       Y  128\n\nRIGHT STICK\nX  128       Y  128",0xFFFFFFFF);
        section("CENTERING / DRIFT CHECK");
        drift=card(content,"Move both sticks through their range, then release them. Resting offsets will be shown here.",0xFFB9C5D1);
        section("SAMPLE STATISTICS");
        stickHint=card(content,"Samples: 0\nAverage position: waiting for input",0xFF9AA8B7);
        actionButton(content,"RESET SAMPLE AVERAGES",()->{samples=0;sumLx=sumLy=sumRx=sumRy=0;if(stickHint!=null)stickHint.setText("Samples: 0\nAverage position: waiting for input");});
        infoCard("HOW TO TEST","Release each stick without touching it. A persistent non-zero offset can indicate centering error, but this raw test alone cannot confirm physical stick drift.");
    }

    private void buildButtons(){
        heading("BUTTON TESTER","Live button and trigger activity");
        buttons=card(content,"No buttons pressed",0xFFFFFFFF);
        section("ANALOG TRIGGERS");
        triggers=card(content,"L2   0 / 255\nR2   0 / 255",0xFFFFFFFF);
        section("TEST INSTRUCTIONS");
        infoCard("BUTTONS","Press each button and verify its name appears in the live input panel. Test D-pad directions individually.");
        infoCard("TRIGGERS","Squeeze L2 and R2 slowly. Values should move smoothly from 0 to 255.");
        infoCard("STICK CLICKS","Press L3 and R3 while watching the button state list.");
    }

    private void buildDiagnostics(){
        heading("DIAGNOSTICS","Firmware and controller-reported statistics");
        actionButton(content,"REFRESH LIFETIME DATA",()->refreshDiagnostics());
        diagnostics=card(content,"Connect a DualSense over USB to request available firmware and lifetime information.",0xFFFFFFFF);
        section("RAW USB INPUT");
        raw=card(content,"Waiting for input reports…",0xFF9AA8B7); raw.setVisibility(showRaw?View.VISIBLE:View.GONE);
        infoCard("DATA NOTE","Lifetime counters are supplied by controller firmware. Some firmware revisions do not expose every counter. This app does not infer battery health, stick wear, or a definitive drift diagnosis from unavailable data.");
    }

    private void buildSettings(){
        heading("SETTINGS","Connection and display preferences");
        actionButton(content,"CONNECT CONTROLLER",()->findController());
        actionButton(content,"DISCONNECT CONTROLLER",()->closeController());
        section("DISPLAY");
        Switch rawSwitch=new Switch(this); rawSwitch.setText("Show raw USB report"); rawSwitch.setTextColor(0xFFFFFFFF); rawSwitch.setChecked(showRaw); content.addView(rawSwitch); rawSwitch.setOnCheckedChangeListener((v,checked)->{showRaw=checked;if(raw!=null)raw.setVisibility(checked?View.VISIBLE:View.GONE);});
        section("ABOUT");
        infoCard("DUALTESTER ANDROID","Native Android USB controller tester. Designed for Sony DualSense and DualSense Edge controllers.");
        infoCard("SUPPORTED CONNECTION","USB wired connection. Wireless Bluetooth testing is not currently implemented.");
        infoCard("LIMITATIONS","Adaptive trigger effect control, haptic output tests, gyro/accelerometer visualization, touchpad gesture visualization, battery telemetry, and Bluetooth mode are not yet implemented. These require separate output/report handling and are not claimed as supported.");
    }

    private void heading(String title,String subtitle){TextView t=text(title,22,0xFFFFFFFF,true);content.addView(t);TextView s=text(subtitle,13,0xFF9AA8B7,false);s.setPadding(0,dp(4),0,dp(14));content.addView(s);}
    private void section(String s){TextView t=text(s,11,0xFF1AAE66,true);t.setPadding(0,dp(17),0,dp(6));content.addView(t);}
    private void infoCard(String title,String body){LinearLayout box=new LinearLayout(this);box.setOrientation(1);box.setPadding(dp(14),dp(12),dp(14),dp(12));box.setBackgroundColor(0xFF1A232D);TextView a=text(title,11,0xFF1AAE66,true);box.addView(a);TextView b=text(body,14,0xFFE1E7ED,false);b.setPadding(0,dp(5),0,0);box.addView(b);addCard(box);}
    private TextView card(LinearLayout parent,String value,int color){TextView t=text(value,14,color,false);t.setPadding(dp(15),dp(14),dp(15),dp(14));t.setBackgroundColor(0xFF1A232D);addCardTo(parent,t);return t;}
    private void addCard(View v){addCardTo(content,v);}
    private void addCardTo(LinearLayout p,View v){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(9);p.addView(v,lp);}
    private void actionButton(LinearLayout p,String label,Runnable action){Button b=new Button(this);b.setText(label);b.setTextSize(12);b.setTextColor(0xFFFFFFFF);b.setAllCaps(false);b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF1AAE66));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(48));lp.bottomMargin=dp(8);p.addView(b,lp);b.setOnClickListener(v->action.run());}
    private TextView text(String s,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;}
    private int dp(int n){return (int)(n*getResources().getDisplayMetrics().density+0.5f);}
    private void updateDashboard(){if(dashboardSummary!=null)dashboardSummary.setText(connection==null?"●  DISCONNECTED\nNo active USB controller session.":"●  CONNECTED\n"+model.getText()+"\nInput samples: "+samples);}

    private void findController(){HashMap<String,UsbDevice> devices=usbManager.getDeviceList();for(UsbDevice d:devices.values())if(d.getVendorId()==SONY&&(d.getProductId()==DUALSENSE||d.getProductId()==DUALSENSE_EDGE)){if(usbManager.hasPermission(d))openDevice(d);else requestPermission(d);return;}setStatus("●  DISCONNECTED\nNo DualSense found. Check the USB-C data cable.");}
    private void requestPermission(UsbDevice d){Intent i=new Intent(ACTION_USB_PERMISSION);int flags=PendingIntent.FLAG_UPDATE_CURRENT;if(Build.VERSION.SDK_INT>=23)flags|=PendingIntent.FLAG_IMMUTABLE;usbManager.requestPermission(d,PendingIntent.getBroadcast(this,0,i,flags));setStatus("◷  WAITING FOR USB PERMISSION\nApprove the Android USB prompt.");}
    private void openDevice(UsbDevice d){
        closeController();UsbDeviceConnection c=usbManager.openDevice(d);if(c==null){setStatus("●  CONNECTION FAILED\nAndroid could not open this controller.");return;}
        UsbInterface chosen=null;UsbEndpoint in=null;
        for(int i=0;i<d.getInterfaceCount();i++){UsbInterface it=d.getInterface(i);if(it.getInterfaceClass()!=UsbConstants.USB_CLASS_HID)continue;for(int e=0;e<it.getEndpointCount();e++){UsbEndpoint ep=it.getEndpoint(e);if(ep.getDirection()==UsbConstants.USB_DIR_IN&&ep.getType()==UsbConstants.USB_ENDPOINT_XFER_INT){chosen=it;in=ep;break;}}if(chosen!=null)break;}
        if(chosen==null||in==null){c.close();setStatus("●  UNSUPPORTED USB INTERFACE\nNo HID interrupt input endpoint found.");return;}
        if(!c.claimInterface(chosen,true)){c.close();setStatus("●  USB INTERFACE BUSY\nClose other controller apps and retry.");return;}
        connection=c;claimedInterface=chosen;inputEndpoint=in;diagnosticsInterfaceId=chosen.getId();diagnosticsEdge=d.getProductId()==DUALSENSE_EDGE;
        String name=d.getProductName();if(name==null)name=diagnosticsEdge?"DualSense Edge":"DualSense";
        model.setText(name+String.format(Locale.US,"  ·  VID %04X / PID %04X",d.getVendorId(),d.getProductId()));
        setStatus("●  CONNECTED\nUSB input stream active.");startReader();refreshDiagnostics();updateDashboard();
    }
    private void refreshDiagnostics(){
        final UsbDeviceConnection active=connection;final int intf=diagnosticsInterfaceId;final boolean edge=diagnosticsEdge;
        if(active==null||intf<0){if(diagnostics!=null)diagnostics.setText("Connect a controller first.");return;}
        if(diagnostics!=null)diagnostics.setText("Requesting controller data…");
        Thread old=diagnosticsReader;if(old!=null&&old.isAlive())old.interrupt();
        diagnosticsReader=new Thread(()->{String result=DualSenseDiagnostics.read(active,intf,edge);ui.post(()->{if(connection==active&&diagnostics!=null)diagnostics.setText(result);});},"DualSense-Diagnostics");diagnosticsReader.start();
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
        samples++;sumLx+=lx;sumLy+=ly;sumRx+=rx;sumRy+=ry;
        if(sticks!=null)sticks.setText(String.format(Locale.US,"LEFT STICK\nX  %3d       Y  %3d\n\nRIGHT STICK\nX  %3d       Y  %3d",lx,ly,rx,ry));
        if(triggers!=null)triggers.setText(String.format(Locale.US,"L2   %3d / 255\nR2   %3d / 255",l2,r2));
        if(buttons!=null)buttons.setText(pressed.length()==0?"No buttons pressed":pressed.toString());
        if(drift!=null)drift.setText(String.format(Locale.US,"RESTING OFFSET (CENTER = 128)\nLeft  X %+.3f  ·  Y %+.3f\nRight X %+.3f  ·  Y %+.3f\n\nRelease the sticks to inspect their resting position.",(lx-128)/127.0,(ly-128)/127.0,(rx-128)/127.0,(ry-128)/127.0));
        if(stickHint!=null)stickHint.setText(String.format(Locale.US,"Samples: %d\nAverage raw position\nLeft  X %.1f  Y %.1f\nRight X %.1f  Y %.1f",samples,sumLx/samples,sumLy/samples,sumRx/samples,sumRy/samples));
        if(raw!=null&&showRaw){StringBuilder hex=new StringBuilder();for(int i=0;i<Math.min(32,b.length);i++)hex.append(String.format(Locale.US,"%02X ",u(b,i)));raw.setText("Report length: "+b.length+" bytes\n"+hex.toString().trim());}
        updateDashboard();
    }
    private int u(byte[] b,int i){return b[i]&255;}
    private void setStatus(String s){if(status!=null)status.setText(s);}
    private void closeController(){
        reading=false;Thread d=diagnosticsReader;diagnosticsReader=null;if(d!=null)d.interrupt();diagnosticsInterfaceId=-1;
        if(connection!=null){try{if(claimedInterface!=null)connection.releaseInterface(claimedInterface);}catch(Exception ignored){}try{connection.close();}catch(Exception ignored){}}
        connection=null;claimedInterface=null;inputEndpoint=null;setStatus("●  DISCONNECTED\nNo active USB controller session.");if(model!=null)model.setText("NO CONTROLLER");updateDashboard();
    }
    @Override protected void onDestroy(){closeController();try{unregisterReceiver(permissionReceiver);}catch(Exception ignored){}super.onDestroy();}
}
