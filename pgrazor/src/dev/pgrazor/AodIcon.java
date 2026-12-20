package dev.pgrazor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import android.widget.Button;

/** Matched outline icons on 48 dp touch targets. */
final class AodIcon extends View {
    enum Symbol { SETTINGS, MAP, DASHBOARD }
    private final Symbol symbol;
    private final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path=new Path();
    AodIcon(Context context,Symbol symbol,String description){
        super(context);
        this.symbol=symbol;
        setContentDescription(description);
        setFocusable(true);
        setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x335ed6ae),null,Theme.shape(context,0xffffffff,0,24)));
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setStrokeJoin(Paint.Join.ROUND);
        ink.setStrokeWidth(1.7f);
        ink.setColor(symbol==Symbol.SETTINGS?0xffeeeeee:0xff5ed6ae);
        if(symbol==Symbol.MAP){
            path.moveTo(2,5);path.lineTo(9,2.5f);path.lineTo(15,5);path.lineTo(22,2.5f);
            path.lineTo(22,19);path.lineTo(15,21.5f);path.lineTo(9,19);path.lineTo(2,21.5f);path.close();
            path.moveTo(9,3);path.lineTo(9,19);path.moveTo(15,5);path.lineTo(15,21);
        }else if(symbol==Symbol.SETTINGS){
            for(int i=0;i<32;i++){
                double angle=Math.PI*(i-0.5)/16;
                float radius=i%4<2?10:7.8f;
                float x=12+radius*(float)Math.cos(angle),y=12+radius*(float)Math.sin(angle);
                if(i==0)path.moveTo(x,y);else path.lineTo(x,y);
            }
            path.close();
            path.addCircle(12,12,3.3f,Path.Direction.CW);
        }else{
            path.addRoundRect(2,3,22,10,2,2,Path.Direction.CW);
            path.addRoundRect(2,14,10,21,2,2,Path.Direction.CW);
            path.addRoundRect(14,14,22,21,2,2,Path.Direction.CW);
        }
    }
    @Override public CharSequence getAccessibilityClassName(){return Button.class.getName();}
    @Override protected void onDraw(Canvas canvas){
        canvas.save();
        canvas.translate(getWidth()/4f,getHeight()/4f);
        canvas.scale(getWidth()/48f,getHeight()/48f);
        canvas.drawPath(path,ink);canvas.restore();
    }
}
