package app.uvr.mobile;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

final class Ui {
    static int INK=0xff132F2C, BRAND=0xff103D3A, GREEN=0xff006C59, WHITE=Color.WHITE,
            PAPER=0xffF5F7F5, MUTE=0xff60736F, SUBTLE=0xffBED9D2,
            LINE=0xffDCE5E0, PALE=0xffDFF5EC, MINT=Artwork.MINT, PEACH=Artwork.PEACH;
    static final int W=ViewGroup.LayoutParams.WRAP_CONTENT, F=ViewGroup.LayoutParams.MATCH_PARENT;
    private final Context ctx;
    final float density;
    static int CARD, ON, FILL;
    static boolean dark;
    Ui(Context ctx) {
        this.ctx=ctx;density=ctx.getResources().getDisplayMetrics().density;
        android.content.SharedPreferences p=TrackPair.prefs(ctx);
        int theme=p.getInt("theme",0);
        dark=theme==2 || (theme==0&&(ctx.getResources().getConfiguration().uiMode&48)==32);
        boolean blue=p.getInt("accent",0)==1;
        INK=dark?0xffE9F4F1:0xff132F2C;
        MUTE=dark?0xffAFBFBA:0xff586F69;
        LINE=dark?0xff334841:0xffDCE5E0;
        PAPER=dark?0xff101B1A:0xffF5F7F5;
        CARD=dark?0xff1A2927:WHITE;
        PALE=dark?(blue?0xff243E59:0xff204137):(blue?0xffE2F0FF:0xffDFF5EC);
        GREEN=dark?(blue?0xff9CCEFF:0xff90F2CD):(blue?0xff215AA4:0xff006C59);
        FILL=blue?0xff215AA4:0xff006C59;
        int index=Personal.color(ctx);
        ON=WHITE;BRAND=Personal.dark[index];MINT=Personal.mint[index];
        FILL=Personal.accent[index];GREEN=dark?MINT:FILL;
        if(index>1)PALE=dark?BRAND:Color.rgb((Color.red(MINT)+510)/3,(Color.green(MINT)+510)/3,(Color.blue(MINT)+510)/3);
        if(!p.getString("wall","").isEmpty())CARD=(CARD&0xffffff)|0xe5000000;
    }
    int dp(float n) { return Math.round(n*density); }
    private int dim(int n) { return n<0?n:dp(n); }
    void pad(View v,int x,int y) { v.setPadding(dp(x),dp(y),dp(x),dp(y)); }
    LinearLayout row() {
        LinearLayout box=new LinearLayout(ctx);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBaselineAligned(false);
        return box;
    }
    LinearLayout column() {
        LinearLayout box=new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }
    <T extends View> T add(LinearLayout parent,T v,int w,int h,int top) {
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dim(w),dim(h));
        lp.topMargin=dp(top);
        parent.addView(v,lp);
        return v;
    }
    <T extends View> T add(LinearLayout parent,T v,int top) { return add(parent,v,F,W,top); }
    <T extends View> T flex(LinearLayout parent,T v) {
        parent.addView(v,new LinearLayout.LayoutParams(0,W,1));
        return v;
    }
    void gap(LinearLayout parent,int width) { add(parent,new Space(ctx),width,1,0); }
    void rule(LinearLayout box,int top) {
        View v=add(box,new View(ctx),F,1,top);
        v.getLayoutParams().height=Math.max(1,dp(.7f));
        v.setBackgroundColor(LINE);
    }
    GradientDrawable bg(int fill,int radius,int line) {
        GradientDrawable d=new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radius));
        if (line!=0) d.setStroke(Math.max(1,dp(line==GREEN?1.5f:.85f)),line);
        return d;
    }
    void action(View v,String label, View.OnClickListener click) {
        v.setFocusable(true);
        if (label!=null) v.setContentDescription(label);
        v.setOnClickListener(click);
        Drawable mask=v.getBackground()!=null?v.getBackground().getConstantState().newDrawable().mutate()
                :bg(WHITE,24,0);
        v.setForeground(new RippleDrawable(ColorStateList.valueOf(0x25107662),null,mask));
    }
    TextView txt(String s,int sp,int color,boolean bold) {
        TextView text=new TextView(ctx);
        text.setText(s);
        text.setTextColor(color);
        text.setTextSize(sp);
        text.setIncludeFontPadding(false);
        text.setGravity(Gravity.CENTER_VERTICAL);
        if (bold) text.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
        text.setLineSpacing(0,1.08f);
        return text;
    }
    TextView single(TextView text) {
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        return text;
    }
    TextView center(TextView text) { text.setGravity(Gravity.CENTER); return text; }
    Artwork icon(String shape,int color) { return new Artwork(ctx,shape,color); }
    LinearLayout iconButton(String shape,int tint,String label,View.OnClickListener click) {
        LinearLayout r=row();
        r.setGravity(Gravity.CENTER);
        r.setMinimumHeight(dp(46));
        r.setMinimumWidth(dp(46));
        add(r,icon(shape,tint),23,23,0);
        action(r,label,click);
        return r;
    }
    LinearLayout button(String label,String symbol,int fill,int tint, View.OnClickListener click) {
        LinearLayout b=row();
        b.setGravity(Gravity.CENTER);
        b.setMinimumHeight(dp(54));
        pad(b,12,11);
        b.setBackground(bg(fill,16,fill==CARD?LINE:0));
        if (symbol!=null) {
            add(b,icon(symbol,tint),21,21,0);
            gap(b,7);
        }
        add(b,txt(label,16,tint,true),W,W,0);
        action(b,label,click);
        return b;
    }
    LinearLayout hero(LinearLayout body) {
        LinearLayout hero=add(body,column(),12);
        GradientDrawable shade=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{BRAND,FILL,BRAND});
        shade.setCornerRadius(dp(26));
        hero.setBackground(shade);
        return hero;
    }
    LinearLayout white(LinearLayout body,int margin) {
        LinearLayout box=add(body,column(),margin);
        box.setBackground(bg(CARD,19,LINE));
        return box;
    }
    TextView section(LinearLayout body,String s) {
        return add(body,txt(s,18,INK,true),24);
    }
    LinearLayout badge(String icon,int tint,int fill) {
        LinearLayout box=row();
        box.setGravity(Gravity.CENTER);
        box.setBackground(bg(fill,13,0));
        add(box,icon(icon,tint),22,22,0);
        return box;
    }
}
