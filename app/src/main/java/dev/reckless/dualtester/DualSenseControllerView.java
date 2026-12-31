package dev.reckless.dualtester;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Live native diagram of the DualSense controls. */
public final class DualSenseControllerView extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean[] pressed=new boolean[DualSenseUsbProtocol.BUTTON_NAMES.length];
    private final RectF rect=new RectF();

    public DualSenseControllerView(Context context){super(context);setLayerType(View.LAYER_TYPE_SOFTWARE,null);}

    public void setButtons(boolean[] state){
        if(state!=null)System.arraycopy(state,0,pressed,0,Math.min(state.length,pressed.length));
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        float w=getWidth(),h=getHeight();
        if(w<=0||h<=0)return;
        canvas.save();
        canvas.scale(w/360f,h/190f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF111A23);
        Path body=new Path();
        body.moveTo(70,45);body.quadTo(180,18,290,45);
        body.quadTo(324,53,331,95);body.lineTo(344,158);
        body.quadTo(346,177,329,177);body.quadTo(311,177,299,157);
        body.lineTo(276,128);body.quadTo(180,148,84,128);
        body.lineTo(61,157);body.quadTo(49,177,31,177);
        body.quadTo(14,177,16,158);body.lineTo(29,95);
        body.quadTo(36,53,70,45);body.close();
        canvas.drawPath(body,paint);
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(2);paint.setColor(0xFF405363);
        canvas.drawPath(body,paint);
        paint.setStyle(Paint.Style.FILL);

        drawRound(canvas,145,45,215,98,8,0xFF202D38,0);
        drawRound(canvas,154,52,206,88,5,0xFF0A1118,pressed[17]?0xFF1AAE66:0);
        drawText(canvas,"DUALSENSE",180,73,7,0xFF657989);
        drawCircle(canvas,180,112,8,pressed[16]?0xFF1AAE66:0xFF273846);
        drawText(canvas,"PS",180,114,6,0xFFE4EBF0);

        drawRound(canvas,80,42,116,53,5,pressed[8]?0xFF1AAE66:0xFF263744,0xFF526777);
        drawRound(canvas,244,42,280,53,5,pressed[9]?0xFF1AAE66:0xFF263744,0xFF526777);
        drawText(canvas,"L1",98,50,7,0xFFEAF0F4);drawText(canvas,"R1",262,50,7,0xFFEAF0F4);
        drawRound(canvas,48,31,112,43,5,pressed[10]?0xFF1AAE66:0xFF202D38,0xFF526777);
        drawRound(canvas,248,31,312,43,5,pressed[11]?0xFF1AAE66:0xFF202D38,0xFF526777);
        drawText(canvas,"L2",80,39,7,0xFFB7C4D0);drawText(canvas,"R2",280,39,7,0xFFB7C4D0);

        // D-pad
        drawRound(canvas,65,75,83,111,4,pressed[0]?0xFF1AAE66:0xFF354755,0);
        drawRound(canvas,47,84,101,102,4,pressed[3]?0xFF1AAE66:0xFF354755,0);
        drawRound(canvas,65,75,83,111,4,pressed[2]?0xFF1AAE66:0xFF354755,0);
        drawRound(canvas,47,84,101,102,4,pressed[1]?0xFF1AAE66:0xFF354755,0);
        drawText(canvas,"▲",74,87,8,0xFFEAF0F4);
        drawText(canvas,"▼",74,107,8,0xFFEAF0F4);
        drawText(canvas,"◀",55,97,8,0xFFEAF0F4);
        drawText(canvas,"▶",93,97,8,0xFFEAF0F4);

        // Face buttons
        drawFace(canvas,280,83,"△",7,0xFF55D99A);
        drawFace(canvas,298,101,"○",6,0xFFFF7D9A);
        drawFace(canvas,280,119,"×",5,0xFF55A7FF);
        drawFace(canvas,262,101,"□",4,0xFFB58CFF);

        // Analog sticks and clicks
        drawCircle(canvas,135,119,22,0xFF0C131A);
        drawCircle(canvas,135,119,16,pressed[14]?0xFF1AAE66:0xFF425665);
        drawCircle(canvas,225,119,22,0xFF0C131A);
        drawCircle(canvas,225,119,16,pressed[15]?0xFF1AAE66:0xFF425665);
        drawText(canvas,"L3",135,122,8,0xFFEAF0F4);
        drawText(canvas,"R3",225,122,8,0xFFEAF0F4);

        // Create / Options and mute/touchpad indicators
        drawRound(canvas,143,100,163,108,3,pressed[12]?0xFF1AAE66:0xFF3B4D5A,0);
        drawRound(canvas,197,100,217,108,3,pressed[13]?0xFF1AAE66:0xFF3B4D5A,0);
        drawText(canvas,"CREATE",153,106,5,0xFFDCE5EC);
        drawText(canvas,"OPTIONS",207,106,5,0xFFDCE5EC);
        drawCircle(canvas,180,95,3,pressed[18]?0xFF1AAE66:0xFF657989);
        drawText(canvas,"MUTE",180,91,5,0xFF91A2B2);

        drawText(canvas,"WIRED USB INPUT",180,185,7,0xFF55D99A);
        canvas.restore();
    }

    private void drawFace(Canvas c,float x,float y,String label,int index,int accent){
        drawCircle(c,x,y,11,pressed[index]?0xFF1AAE66:0xFF253541);
        drawCircleStroke(c,x,y,11,0xFF5A6D7A);
        drawText(c,label,x,y+3,12,pressed[index]?0xFFFFFFFF:accent);
    }
    private void drawCircle(Canvas c,float x,float y,float radius,int color){
        paint.setStyle(Paint.Style.FILL);paint.setColor(color);c.drawCircle(x,y,radius,paint);
    }
    private void drawCircleStroke(Canvas c,float x,float y,float radius,int color){
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.5f);paint.setColor(color);c.drawCircle(x,y,radius,paint);paint.setStyle(Paint.Style.FILL);
    }
    private void drawRound(Canvas c,float l,float t,float r,float b,float radius,int fill,int stroke){
        rect.set(l,t,r,b);paint.setStyle(Paint.Style.FILL);paint.setColor(fill);c.drawRoundRect(rect,radius,radius,paint);
        if(stroke!=0){paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1);paint.setColor(stroke);c.drawRoundRect(rect,radius,radius,paint);paint.setStyle(Paint.Style.FILL);}
    }
    private void drawText(Canvas c,String value,float x,float y,float size,int color){
        paint.setStyle(Paint.Style.FILL);paint.setTextAlign(Paint.Align.CENTER);paint.setTextSize(size);paint.setFakeBoldText(true);paint.setColor(color);c.drawText(value,x,y,paint);paint.setFakeBoldText(false);
    }
}
