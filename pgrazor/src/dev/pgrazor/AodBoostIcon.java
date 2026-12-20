package dev.pgrazor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Shared 24-unit artwork for the bag and the pinned active items. */
final class AodBoostIcon extends View {
    private static final int[] COLORS={0xffffd674,0xffff8aba,0xff64e0ac,0xff76caff};
    private final int item;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape=new Path();

    AodBoostIcon(Context context,int item){
        super(context);
        this.item=item;
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeWidth(1.7f);
        if(item==0){
            shape.moveTo(12,2);
            shape.cubicTo(5,2,0,22,12,22);
            shape.cubicTo(24,22,19,2,12,2);
        }else if(item==1){
            for(int i=0;i<10;i++){
                double angle=i*Math.PI/5-Math.PI/2;
                float radius=i%2==0?11:5.4f;
                float x=12+radius*(float)Math.cos(angle),y=12+radius*(float)Math.sin(angle);
                if(i==0)shape.moveTo(x,y);else shape.lineTo(x,y);
            }
            shape.close();
        }else{
            shape.addRoundRect(3,10,21,22,6,6,Path.Direction.CW);
        }
    }

    @Override protected void onDraw(Canvas canvas){
        float scale=Math.min(getWidth(),getHeight())/24f;
        canvas.save();
        canvas.translate(getWidth()/2f-12*scale,getHeight()/2f-12*scale);
        canvas.scale(scale,scale);
        p.setColor(COLORS[item]);
        p.setStyle(Paint.Style.FILL);
        canvas.drawPath(shape,p);
        p.setColor(0xff15212b);
        if(item==0){
            canvas.drawCircle(10,10,1.6f,p);
            canvas.drawCircle(15,14,2,p);
            canvas.drawCircle(9,17,1.4f,p);
        }else if(item==1){
            canvas.drawCircle(12,12,2.2f,p);
        }else{
            p.setStyle(Paint.Style.STROKE);
            canvas.drawLine(4,16,20,16,p);
            p.setColor(COLORS[item]);
            if(item==2){
                canvas.drawArc(7,2,13,7,270,180,false,p);
                canvas.drawArc(10,7,16,12,90,180,false,p);
            }else{
                canvas.drawCircle(12,5,3.6f,p);
                canvas.drawLine(12,3.5f,12,5,p);
                canvas.drawLine(12,5,13.3f,5.8f,p);
            }
        }
        canvas.restore();
    }
}
