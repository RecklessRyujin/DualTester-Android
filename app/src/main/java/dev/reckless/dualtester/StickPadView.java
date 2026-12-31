package dev.reckless.dualtester;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** Live 0–255 analog-stick position plot. Raw values are displayed without a software deadzone. */
public final class StickPadView extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String label;
    private int x=128,y=128;
    private float deadzone=0.08f;
    private final int green=0xFF55D99A, muted=0xFF607383, text=0xFF9AA8B7, panel=0xFF111B24;

    public StickPadView(Context context,String label){super(context);this.label=label;setLayerType(View.LAYER_TYPE_SOFTWARE,null);}
    public String getLabel(){return label;}
    public void setPosition(int x,int y){this.x=Math.max(0,Math.min(255,x));this.y=Math.max(0,Math.min(255,y));invalidate();}
    public void setDeadzone(float value){deadzone=Math.max(0f,Math.min(0.30f,value));invalidate();}
    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        float cx=getWidth()/2f,cy=getHeight()/2f;
        float radius=Math.min(getWidth(),getHeight())*0.37f;
        paint.setStyle(Paint.Style.FILL);paint.setColor(panel);canvas.drawCircle(cx,cy,radius+dp(13),paint);
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1));paint.setColor(muted);canvas.drawCircle(cx,cy,radius,paint);
        paint.setColor(0xFF344957);canvas.drawCircle(cx,cy,radius*0.66f,paint);canvas.drawCircle(cx,cy,radius*0.33f,paint);
        canvas.drawLine(cx-radius,cy,cx+radius,cy,paint);canvas.drawLine(cx,cy-radius,cx,cy+radius,paint);
        if(deadzone>0){
            paint.setStyle(Paint.Style.FILL);paint.setColor(0x183DDC91);canvas.drawCircle(cx,cy,radius*deadzone,paint);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1.5f));paint.setColor(0xCC55D99A);
            canvas.drawCircle(cx,cy,radius*deadzone,paint);
        }
        float px=cx+((x-128)/127f)*radius,py=cy+((y-128)/127f)*radius;
        paint.setStyle(Paint.Style.FILL);paint.setColor(0x4433CC88);canvas.drawCircle(px,py,dp(15),paint);
        paint.setColor(green);canvas.drawCircle(px,py,dp(7),paint);
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2));paint.setColor(0xFFE8FFF2);canvas.drawCircle(px,py,dp(7),paint);
        paint.setStyle(Paint.Style.FILL);paint.setColor(text);paint.setTextSize(dp(9));
        canvas.drawText("−X",cx-radius-dp(9),cy+dp(20),paint);canvas.drawText("+X",cx+radius-dp(8),cy+dp(20),paint);
        canvas.drawText("−Y",cx+dp(8),cy-radius+dp(2),paint);canvas.drawText("+Y",cx+dp(8),cy+radius+dp(12),paint);
        paint.setColor(green);paint.setTextSize(dp(10));paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(x+"  /  "+y,cx,cy+radius+dp(29),paint);
        paint.setTextAlign(Paint.Align.LEFT);
    }
    private float dp(float v){return v*getResources().getDisplayMetrics().density;}
}