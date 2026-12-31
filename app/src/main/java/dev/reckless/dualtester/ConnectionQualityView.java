package dev.reckless.dualtester;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Rolling 90-second view of the largest gap between consecutive USB input reports. */
public final class ConnectionQualityView extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private long[] values=new long[0];
    private final int green=0xFF55D99A,yellow=0xFFFFC46B,red=0xFFFF7777,muted=0xFF657989;

    public ConnectionQualityView(Context context){super(context);}
    public void setHistory(long[] history){values=history==null?new long[0]:history.clone();invalidate();}

    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        float w=getWidth(),h=getHeight(),pad=dp(8),base=h-dp(18),top=dp(8);
        if(w<=pad*2||h<=dp(30))return;
        paint.setStrokeWidth(dp(1));paint.setColor(0xFF344957);
        canvas.drawLine(pad,base,w-pad,base,paint);
        float plotW=w-pad*2,plotH=base-top;
        int count=values.length;
        if(count>0){
            float slot=plotW/90f,bar=Math.max(dp(1),slot-dp(1));
            for(int i=0;i<count;i++){
                long ms=values[i];
                float bh=Math.min(plotH,plotH*(Math.min(250,ms)/250f));
                paint.setColor(ms>250?red:ms>45?yellow:green);
                float x=pad+(90-count+i)*slot;
                canvas.drawRect(x,base-bh,x+bar,base,paint);
            }
        }
        paint.setColor(muted);paint.setTextSize(dp(9));
        canvas.drawText("90 SEC AGO",pad, h-dp(4),paint);
        paint.setTextAlign(Paint.Align.RIGHT);canvas.drawText("NOW",w-pad,h-dp(4),paint);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setColor(0xFF91A2B2);paint.setTextSize(dp(8));
        canvas.drawText("45 ms threshold",pad+dp(3),top+dp(9),paint);
        paint.setColor(0xFF526675);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1));
        float threshold=base-plotH*(45f/250f);
        canvas.drawLine(pad,threshold,w-pad,threshold,paint);paint.setStyle(Paint.Style.FILL);
    }
    private float dp(float v){return v*getResources().getDisplayMetrics().density;}
}
