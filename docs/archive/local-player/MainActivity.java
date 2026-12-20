// SPDX-License-Identifier: GPL-3.0-only
package com.nuviofold.lab;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

/** Standalone Alpha 1. Only Android's document picker grants access to a video. */
public final class MainActivity extends Activity {
    private static final int MATCH=-1, WRAP=-2, PICK=7;
    private static final int MINT=0xff9ff2d9, INK=0xff0a191b, LIGHT=0xfff1faf7, DIM=0xffb3c5c8;
    private static final String[] MODES={"Open","Tabletop","Book"};
    private final TextView[] tabs=new TextView[3];
    private TextView caption;
    private Landscape art;
    private int mode;

    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private GradientDrawable fill(int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
    private TextView text(String s,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);
        t.setGravity(Gravity.CENTER);t.setTypeface(Typeface.create(bold?"sans-serif-medium":"sans-serif",0));
        return t;
    }
    private void add(LinearLayout col, View child,int top,int height){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(MATCH,height>0?dp(height):WRAP);
        p.topMargin=dp(top);col.addView(child,p);
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().setStatusBarColor(INK);getWindow().setNavigationBarColor(INK);
        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xff10282b,0xff091114,0xff091114}));
        LinearLayout col=new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);col.setGravity(Gravity.CENTER);
        scroll.addView(col,new FrameLayout.LayoutParams(MATCH,WRAP));
        scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int inset=Math.max(dp(22),(r-l-dp(480))/2);
            if(col.getPaddingLeft()!=inset)col.setPadding(inset,dp(28),inset,dp(26));
        });
        if(Build.VERSION.SDK_INT>=30)scroll.setOnApplyWindowInsetsListener((v,i)->{
            android.graphics.Insets a=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(a.left,a.top,a.right,a.bottom);return i;
        });
        TextView eyebrow=text("ALPHA  01     /     LOCAL PLAYER",11,MINT,true);
        eyebrow.setLetterSpacing(.13f);add(col,eyebrow,0,0);
        TextView title=text("Nuvio Fold",44,LIGHT,true);title.setLetterSpacing(-.045f);
        add(col,title,6,0);
        art=new Landscape();art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        add(col,art,22,204);
        LinearLayout row=new LinearLayout(this);row.setBackground(fill(0xff152326,30));
        row.setPadding(dp(4),dp(4),dp(4),dp(4));
        for(int i=0;i<3;i++){
            final int n=i;tabs[i]=text(MODES[i],14,DIM,true);
            tabs[i].setOnClickListener(v->select(n));tabs[i].setFocusable(true);
            row.addView(tabs[i],new LinearLayout.LayoutParams(0,dp(48),1));
        }
        add(col,row,20,0);
        caption=text("",15,DIM,false);caption.setMinLines(2);caption.setGravity(Gravity.CENTER);
        add(col,caption,12,0);
        TextView open=text("Open a video",18,INK,true);open.setBackground(fill(MINT,18));
        open.setOnClickListener(v->choose());open.setFocusable(true);add(col,open,20,60);
        add(col,text("Choose a file from your device.\nYour video stays on your device.",13,DIM,false),17,0);
        setContentView(scroll);
        select(state==null?0:state.getInt("mode",0));
    }
    private void select(int n){
        mode=n;
        for(int i=0;i<3;i++){
            tabs[i].setSelected(i==mode);tabs[i].setTextColor(i==mode?MINT:DIM);
            tabs[i].setBackground(fill(i==mode?0xff284848:Color.TRANSPARENT,26));
        }
        caption.setText(new String[]{"Full screen with controls over the video.",
            "Video above the fold, controls below.","Video on the left, controls on the right."}[mode]);
        art.invalidate();
    }
    private void choose(){
        try{
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("video/*")
                .addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),PICK);
        }catch(ActivityNotFoundException unavailable){
            Toast.makeText(this,"No document picker is available.",Toast.LENGTH_LONG).show();
        }
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=PICK||result!=RESULT_OK||data==null)return;
        Uri video=data.getData();
        if(video==null||!"content".equals(video.getScheme()))return;
        startActivity(new Intent(this,PlayerActivity.class).setData(video)
                .putExtra("mode",new String[]{"open","table","book"}[mode])
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }
    @Override protected void onSaveInstanceState(Bundle out){
        out.putInt("mode",mode);super.onSaveInstanceState(out);
    }

    /** A small drawn landscape also demonstrates control placement before picking a file. */
    final class Landscape extends View{
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Landscape(){super(MainActivity.this);}
        void shape(Canvas c,int color,float... pts){
            Path path=new Path();path.moveTo(pts[0],pts[1]);
            for(int i=2;i<pts.length;i+=2)path.lineTo(pts[i],pts[i+1]);
            path.close();p.setColor(color);c.drawPath(path,p);
        }
        @Override protected void onDraw(Canvas c){
            float w=getWidth(),h=getHeight(),r=dp(22);
            RectF box=new RectF(0,0,w,h);Path mask=new Path();
            mask.addRoundRect(box,r,r,Path.Direction.CW);c.clipPath(mask);c.drawColor(0xff182c30);
            float vw=mode==2?w/2-dp(3):w,vh=mode==1?h/2-dp(3):h;
            c.save();c.clipRect(0,0,vw,vh);float s=Math.max(vw/480f,vh/240f);
            c.translate((vw-480*s)*.5f,(vh-240*s)*.5f);c.scale(s,s);
            p.setShader(new LinearGradient(0,0,0,240,new int[]{0xff264862,0xffa27f8a,0xffffb36a,0xff527885,0xff112c39},
                new float[]{0,.36f,.59f,.61f,1},Shader.TileMode.CLAMP));
            c.drawRect(0,0,480,240,p);p.setShader(null);p.setColor(0xffffe5a7);c.drawCircle(298,107,38,p);
            shape(c,0xff78677b,0,42,88,102,136,84,216,133,260,145,0,145);
            shape(c,0xff374f64,480,65,420,98,373,96,310,140,273,145,480,145);
            shape(c,0xff173a49,0,88,77,112,130,147,198,156,125,172,0,170);
            shape(c,0xff0c2936,480,126,394,137,375,156,330,179,480,196);
            p.setColor(0x99ffcc82);
            for(int j=0;j<14;j++){float x=286+8*(float)Math.cos(j*1.67);c.drawRect(x,148+3*j,x+16+(j%4)*5,149+3*j,p);}
            shape(c,0xff0b232f,0,144,107,192,165,215,260,240,0,240);
            c.restore();
            float cx=mode==2?w*.75f:w*.5f,cy=mode==1?h*.75f:mode==2?h*.5f:h*.78f;
            float u=dp(1);p.setColor(MINT);c.drawCircle(cx,cy,19*u,p);
            shape(c,INK,cx-4*u,cy-7*u,cx+7*u,cy,cx-4*u,cy+7*u);
            p.setColor(0xbbf0f9f5);c.drawCircle(cx-38*u,cy,3*u,p);c.drawCircle(cx+38*u,cy,3*u,p);
            float len=mode==2?w*.17f:w*.34f;float y=cy+29*u;
            p.setColor(0x55ffffff);c.drawRoundRect(cx-len,y,cx+len,y+3*u,u,u,p);
            p.setColor(MINT);c.drawRoundRect(cx-len,y,cx-len*.24f,y+3*u,u,u,p);
        }
    }
}
