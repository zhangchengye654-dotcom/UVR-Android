package app.uvr.mobile;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Line icons and the decorative illustration for the source card. */
final class Artwork extends View {
    static final int MINT=0xff90F2CD, PEACH=0xffFFB587;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String icon;
    private final int color;
    Artwork(Context c,String icon,int color) {
        super(c);
        this.icon=icon;
        this.color=color;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private void line(Canvas c,float... xy) {
        Path path=new Path();
        path.moveTo(xy[0],xy[1]);
        for(int i=2;i<xy.length;i+=2) path.lineTo(xy[i],xy[i+1]);
        c.drawPath(path,p);
    }
    private void dot(Canvas c,float x,float y,float radius) {
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(x,y,radius,p);
        p.setStyle(Paint.Style.STROKE);
    }
    @Override protected void onDraw(Canvas c) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(color);
        p.setStrokeWidth(1.9f);
        if (icon.equals("wave")) { wave(c); return; }
        float scale=Math.min(getWidth(),getHeight())/24f;
        c.translate((getWidth()-24*scale)/2,(getHeight()-24*scale)/2);
        c.scale(scale,scale);
        switch (icon) {
            case "house":line(c,3,11,12,3,21,11,21,21,14,21,14,14,10,14,10,21,3,21,3,11);break;
            case "download":line(c,12,3,12,15);line(c,6,10,12,16,18,10);line(c,3,15,3,21,21,21,21,15);break;
            case "mark":
                p.setStyle(Paint.Style.FILL);
                c.drawRoundRect(0,0,24,24,7,7,p);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.75f);
                p.setColor(MINT);
                line(c,4.5f,11,4.5f,13); line(c,7.5f,8.7f,7.5f,15.3f);
                line(c,10.5f,6,10.5f,18); line(c,13.5f,8,13.5f,11);
                line(c,16.5f,6,16.5f,9); line(c,19.5f,7,19.5f,8);
                p.setColor(PEACH);
                line(c,13.5f,14,13.5f,15); line(c,16.5f,14,16.5f,18);
                line(c,19.5f,15,19.5f,16); break;
            case "history":
                c.drawArc(3,3,21,21,-153,299,false,p);
                line(c,2.4f,3.8f,2.4f,8.5f,7,8.5f); line(c,12,7,12,12,15.5f,14); break;
            case "settings":
                line(c,3,6,8,6);line(c,13,6,21,6);c.drawCircle(10.5f,6,2.5f,p);
                line(c,3,17,13,17);line(c,18,17,21,17);c.drawCircle(15.5f,17,2.5f,p);break;
            case "info":
                c.drawCircle(12,12,9,p); dot(c,12,8,1.15f); line(c,12,11,12,16); break;
            case "plus": line(c,12,5,12,19); line(c,5,12,19,12); break;
            case "split":
                p.setStrokeWidth(2.15f);
                line(c,3,10,3,14); line(c,7,6,7,18); line(c,11,3,11,21);
                line(c,15,6,15,10); line(c,19,4,19,8);
                line(c,15,14,15,17); line(c,19,14,19,20); break;
            case "ok":
                p.setStyle(Paint.Style.FILL); c.drawCircle(12,12,10,p);
                p.setColor(Color.WHITE); p.setStyle(Paint.Style.STROKE);
                line(c,7.6f,12,10.5f,15,16.8f,8.8f); break;
            case "empty": c.drawCircle(12,12,9,p); break;
            case "bolt":
                line(c,13.9f,2,4,14,11,14,10,22,20,9.5f,13,9.5f,13.9f,2); break;
            case "layers":
                line(c,2,7,12,2,22,7,12,12,2,7);
                line(c,2,12,12,17,22,12); line(c,2,17,12,22,22,17); break;
            case "mic":
                c.drawRoundRect(8.5f,2,15.5f,15,4,4,p);
                c.drawArc(5,4.5f,19,18.5f,0,180,false,p);
                line(c,12,19,12,22); line(c,9,22,15,22); break;
            case "notes":
                line(c,8,17,8,6,20,3,20,14); line(c,8,10,20,7);
                c.drawOval(2,15,8,20.4f,p); c.drawOval(14,12,20,17.4f,p); break;
            case "shield":
                Path path=new Path(); path.moveTo(12,2); path.lineTo(20,5);
                path.lineTo(20,11); path.quadTo(20,17.5f,12,22);
                path.quadTo(4,17.5f,4,11); path.lineTo(4,5); path.close();
                c.drawPath(path,p); line(c,8.5f,11.7f,11,14,15.7f,9); break;
            case "folder":
                Path f=new Path(); f.moveTo(2,7); f.quadTo(2,4,5,4); f.lineTo(10,4);
                f.lineTo(12,7); f.lineTo(19,7); f.quadTo(22,7,22,10); f.lineTo(22,17);
                f.quadTo(22,20,19,20); f.lineTo(5,20); f.quadTo(2,20,2,17);
                f.close(); c.drawPath(f,p); line(c,2,10,22,10); break;
            case "share":
                c.drawCircle(5,12,2.6f,p); c.drawCircle(18,5,2.6f,p);
                c.drawCircle(18,19,2.6f,p); line(c,7.5f,10.6f,15.5f,6.4f);
                line(c,7.5f,13.4f,15.5f,17.6f); break;
            case "change":
                line(c,3,8,20,8,16,4); line(c,21,16,4,16,8,20); break;
            case "play":
                p.setStyle(Paint.Style.FILL);
                line(c,6,4.7f,6,19.3f,19,12,6,4.7f); break;
            case "pause":
                p.setStrokeWidth(3.8f); line(c,8.5f,5.7f,8.5f,18.3f);
                line(c,15.5f,5.7f,15.5f,18.3f); break;
            case "next": line(c,9,6,15,12,9,18); break;
        }
    }

    // One source separates into two differently coloured bands.
    private void wave(Canvas c) {
        float w=getWidth(), h=getHeight(), density=getResources().getDisplayMetrics().density;
        int style=Routes.prefs(getContext()).getInt("wave",0);
        if(style==1){
            p.setStrokeWidth(2*density);
            for(int j=0;j<2;j++){
                Path path=new Path();p.setColor(j==0?color:PEACH);
                for(int i=0;i<=100;i++){
                    float y=h*(.5f+(float)(Math.sin(i*.18+j*2)*Math.sin(i*Math.PI/100)*.34));
                    if(i==0)path.moveTo(0,y);else path.lineTo(i*w/100,y);
                }c.drawPath(path,p);
            }return;
        }
        float step=Math.max(3.7f*density,w/93);
        p.setStrokeWidth(step*.55f);
        for (float x=step/2;x<w;x+=step) {
            double r=x/w;
            double fork=Math.max(0,Math.min(1,(r-.32)/.25));
            fork=fork*fork*(3-2*fork);
            for (int band=0;band<2;band++) {
                double rnd=(1+Math.sin(315*r+band*8)*Math.cos(126*r+band))*.5;
                double smooth=.55+.45*Math.cos((band==0?32:42)*r+band);
                double peak=Math.exp(-Math.pow((r-.215)*10,2));
                double factor=band==0?1:fork;
                float mid=(float)(h*(.5+(band==0?-.217:.217)*fork));
                float height=(float)(h*(.018+(.1+.31*peak+.097*smooth)*(.2+.8*rnd))*
                        (.7+.3*smooth)*factor);
                if (factor<=0) continue;
                p.setColor(band==0?color:PEACH);if(style==2){mid=h*.52f; height*=1.35f;if(band==1)continue;}
                p.setAlpha((int)(245*Math.min(1,Math.min(r,1-r)*10)*factor));
                c.drawLine(x,mid-height,x,mid+height,p);
            }
        }
    }
}
