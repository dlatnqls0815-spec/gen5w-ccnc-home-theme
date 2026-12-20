package io.github.k8widgettest;

import android.app.Activity;
import android.graphics.*;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.*;
import dalvik.system.DexClassLoader;
import java.io.*;
import java.util.*;
import kr.blackr.split.addons.*;
import kr.blackr.split.climate.ClimateCard;
import kr.blackr.split.hook.StockPanelCover;
import kr.blackr.split.media.MediaCard;
import kr.blackr.split.phone.PhoneCard;

/** KitKat-only integration test. No vehicle bindings, no enabled vehicle actions. */
public final class Bench extends Activity implements AddonPager.Listener {
    static final String TAG="K8Bench";
    final Handler handler = new Handler();
    final StockPanelCover cover = new StockPanelCover();
    FrameLayout root, panel, host;
    PageSwipeFrame gesture;
    AddonPager pager;
    View bar;
    int errors, step, count, rounds;
    long start, pageSince;
    boolean light;
    final String[] names={"lyrics","hybrid","weather","analog","media","climate","incoming","active","digital","radio","off","waiting"};
    final Runnable noop=new Runnable(){public void run(){}};

    void verify(boolean good,String label) {
        if (!good) { errors++; Log.e(TAG,"FAIL "+step+" "+label); }
    }
    void save(View v,String file) {
        try {
            Bitmap b=Bitmap.createBitmap(v.getWidth(),v.getHeight(),Bitmap.Config.ARGB_8888);
            v.draw(new Canvas(b));
            FileOutputStream out=openFileOutput(file+".png",MODE_PRIVATE);
            try { b.compress(Bitmap.CompressFormat.PNG,100,out); }
            finally {out.close(); b.recycle();}
        } catch(Exception ex){throw new IllegalStateException(ex);}
    }
    void inspect(View v,int width,int height) {
        if(v.getVisibility()!=View.VISIBLE)return;
        int l=Math.round(v.getX()),t=Math.round(v.getY());
        String name=v.getClass().getSimpleName()+" "+v.getTag()+" "+v.getContentDescription();
        verify(l>=0 && t>=0 && l+v.getWidth()<=width && t+v.getHeight()<=height,
            name+" "+l+","+t+" "+v.getWidth()+"x"+v.getHeight()+" parent "+width+"x"+height);
        if(v.isClickable() || v instanceof ImageView)
            verify(v.getHeight()>0 && v.getWidth()>0,name+" empty");
        if(v instanceof TextView) {
            TextView text=(TextView)v;
            if(text.length()>0 && text.getLayout()!=null) {
                verify(text.getLayout().getHeight()<=text.getHeight()+1,name+" text "+text.getLayout().getHeight()+"/"+text.getHeight());
                if(text instanceof Button && v.getClass().getSimpleName().equals("CenteredIconButton")){
                    android.graphics.drawable.Drawable icon=text.getCompoundDrawables()[0];
                    float need=text.getPaint().measureText(text.getText().toString())+
                        (icon==null?0:icon.getBounds().width()+12);
                    verify(need<=v.getWidth(),name+" needs "+need+" / "+v.getWidth());
                }
                if(v.getId()==getResources().getIdentifier("clock_time","id",getPackageName())
                        && v.getId()!=0) {
                    float need=text.getPaint().measureText("오후 12:58");
                    verify(need<=v.getWidth(),name+" clock needs "+need+" / "+v.getWidth());
                }
            }
        }
        if(v instanceof ViewGroup){
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++)inspect(g.getChildAt(i),g.getWidth(),g.getHeight());
        }
    }
    View bar() throws Exception {
        File jar=new File(getFilesDir(),"bar.jar");
        InputStream src=getAssets().open("bar.jar");
        OutputStream dst=new FileOutputStream(jar);
        try{byte[] bytes=new byte[8192];int n;while((n=src.read(bytes))>0)dst.write(bytes,0,n);}
        finally{src.close();dst.close();}
        ClassLoader loader=new DexClassLoader(jar.getAbsolutePath(),getDir("bar",0).getAbsolutePath(),null,getClassLoader());
        Class<?> cls=loader.loadClass("dev.neev.ccnc_media.BottomMediaView");
        java.lang.reflect.Constructor<?> ctor=cls.getDeclaredConstructor(android.content.Context.class);
        ctor.setAccessible(true);
        View view=(View)ctor.newInstance(this);
        java.lang.reflect.Method metadata=cls.getDeclaredMethod("setMetadata",String.class,String.class,Bitmap.class);
        metadata.setAccessible(true);
        metadata.invoke(view,"함께 걷는 길","음악 재생",null);
        return view;
    }
    Object field(Object v,String name)throws Exception{
        java.lang.reflect.Field f=v.getClass().getDeclaredField(name);
        f.setAccessible(true);return f.get(v);
    }
    void mediaSwipe()throws Exception{
        java.lang.reflect.Field f=bar.getClass().getDeclaredField("controls");
        f.setAccessible(true);
        Object saved=f.get(bar);
        final ArrayList<String> events=new ArrayList<>();
        Object fake=java.lang.reflect.Proxy.newProxyInstance(f.getType().getClassLoader(),
            new Class[]{f.getType()},new java.lang.reflect.InvocationHandler(){
                public Object invoke(Object proxy,java.lang.reflect.Method m,Object[] args){
                    events.add(m.getName());return null;
                }
            });
        f.set(bar,fake);
        long now=SystemClock.uptimeMillis();
        try{
            for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP}){
                MotionEvent e=MotionEvent.obtain(now,now+action*20,action,action==0?1800:1510,42,0);
                bar.onTouchEvent(e);e.recycle();
            }
            verify(events.equals(Collections.singletonList("next")),"media swipe "+events);
        }finally{f.set(bar,saved);}
    }
    void routeOptions()throws Exception{
        Object route=field(bar,"routeBar");
        Class<?> cls=route.getClass();
        Class<?> type=cls.getClassLoader().loadClass(cls.getName()+"$Placement");
        java.lang.reflect.Method configure=cls.getDeclaredMethod("configure",type,int.class,String.class);
        java.lang.reflect.Method show=cls.getDeclaredMethod("showRoute",boolean.class,String.class,
            String.class,boolean.class,boolean.class);
        configure.setAccessible(true);show.setAccessible(true);
        Object original=field(route,"placement");
        verify(type.getEnumConstants().length==4,"route options");
        for(Object choice:type.getEnumConstants()){
            configure.invoke(route,choice,7,"설정");
            verify(field(route,"placement")==choice,"route option "+choice);
        }
        configure.invoke(route,original,7,"");
        show.invoke(route,true,"70%　8분","시험 목적지",true,false);
        verify("8분".equals(((TextView)field(route,"info")).getText().toString()),"route SOC");
        show.invoke(route,false,"","",false,false);
    }
    void testMedia()throws Exception{
        Class<?> cls=bar.getClass();
        Class<?> helper=cls.getClassLoader().loadClass("dev.neev.ccnc_media.K8Media");
        java.lang.reflect.Method meta=cls.getDeclaredMethod("setMetadata",String.class,String.class,Bitmap.class);
        java.lang.reflect.Method time=cls.getDeclaredMethod("setProgress",Long.class,Long.class);
        java.lang.reflect.Field mode=cls.getDeclaredField("currentMode");
        meta.setAccessible(true);time.setAccessible(true);mode.setAccessible(true);
        int before=mode.getInt(bar);
        try {
            mode.setInt(bar,54);
            verify(bar.getTag(0x7e4b3831)!=null,"media attached");
            meta.invoke(bar,"첫 곡","첫 가수",null);
            time.invoke(bar,15000L,30000L);time.invoke(bar,null,null);
            verify(Float.valueOf(.5f).equals(field(bar,"progress")),"progress hold");
            mediaSwipe();
            meta.invoke(bar,"두 번째 곡","다음 가수",null);
            meta.invoke(bar,"첫 곡","늦게 도착",null);
            verify("두 번째 곡".equals(((TextView)field(bar,"title")).getText().toString()),"late metadata");
            verify(((View)field(bar,"artwork")).getTranslationX()>0,"slide");
            routeOptions();
            android.content.BroadcastReceiver camera=(android.content.BroadcastReceiver)bar.getTag(0x7e4b3831);
            android.content.Intent event=new android.content.Intent("dev.blackr.ccnc.shortcuts.CAMERA_VISIBILITY");
            long now=SystemClock.elapsedRealtime();
            camera.onReceive(this,event.putExtra("known",true).putExtra("visible",true).putExtra("time",now-1));
            verify(bar.getAlpha()==0,"camera");
            camera.onReceive(this,event.putExtra("visible",false).putExtra("time",now));
            verify(bar.getAlpha()==1,"camera exit");
            MediaCard m=media(54);
            m.setTimes(-1,-1);
            verify("1:01".equals(((TextView)field(m,"elapsed")).getText().toString()),"card time");
            for(int source:new int[]{49,2,54}){
                m.setSourceMode(source,false);
                verify("--:--".equals(((TextView)field(m,"elapsed")).getText().toString()),"source reset");
                m.setTimes(61000,211000);
            }
        }finally{mode.setInt(bar,before);helper.getMethod("reset",View.class).invoke(null,bar);}
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if(!Build.HARDWARE.matches("goldfish|ranchu")) { finish(); return; }
        start=SystemClock.elapsedRealtime();
        rounds=getIntent().getIntExtra("cycles",0);
        LeaseTest.check(this);
        root=new FrameLayout(this);
        setContentView(root);
        root.addView(new FakeMap(this),1920,720);
        panel=new FrameLayout(this);
        panel.setLayerType(View.LAYER_TYPE_SOFTWARE,null);
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(476,635);
        p.leftMargin=1444;root.addView(panel,p);
        try{
            bar=bar();
            FrameLayout.LayoutParams b=new FrameLayout.LayoutParams(1920,85);b.topMargin=635;
            root.addView(bar,b);
        } catch(Throwable ex){errors++;Log.e(TAG,"bar load",ex);}
        host=new FrameLayout(this);
        gesture=new PageSwipeFrame(this);
        gesture.addView(host,new FrameLayout.LayoutParams(-1,-1));
        gesture.setOnPage(new PageSwipeFrame.OnPage(){
            public boolean onMove(int delta){return pager.move(delta);}
        });
        root.post(new Runnable(){public void run(){
            try{testMedia();}catch(Throwable ex){errors++;Log.e(TAG,"media check",ex);}
            verify(cover.attach(panel,gesture,new StockPanelCover.Listener(){public void close(){}}),"cover");
            next();
        }});
    }
    MediaCard media(int mode) {
        MediaCard m=new MediaCard(this,light);
        m.setSourceMode(mode,mode==0);
        if(mode!=0){
            m.render(mode==2?"FM 95.9 MHz":"함께 걷는 길 · 긴 노래 제목 표시 시험","음악 재생",MediaCard.Playback.PLAYING);
            m.setTimes(61000,211000);m.setAvailable(true,true,true);
        }
        return m;
    }
    ClimateCard climate(boolean valid) {
        ClimateCard c=new ClimateCard(this,light,new ClimateCard.Actions(){public void request(int id){}});
        if(valid)c.render(new int[]{6,6,8,4,1,1,0,1,6,6,6,5});
        return c;
    }
    PhoneCard phone(boolean active){
        PhoneCard p=new PhoneCard(this,light);
        p.render(active?PhoneCard.CallState.ACTIVE:PhoneCard.CallState.INCOMING,
             "테스트 연락처 이름 길이 확인","03:15",false,noop,noop,noop,noop,noop);
        return p;
    }
    void setup(){
        if(pager!=null)pager.close();
        pager=new AddonPager(this,host,this);
        pager.setLightTheme(light);
        ArrayList<AddonDiscovery.Addon> pages=new ArrayList<AddonDiscovery.Addon>();
        for(String id:new String[]{"k8.lyrics","k8.hybrid","k8.weather","clock"})
            for(AddonDiscovery.Addon a:AddonDiscovery.find(this))
                if(a.widgetId.equals(id) && a.component.getPackageName().equals(id.equals("clock")?getPackageName():"io.github.k8home"))pages.add(a);
        verify(pages.size()==4,"addon discovery "+pages.size());
        pager.setPages(pages);
        for(View v:new View[]{media(49),climate(true),phone(false),phone(true),media(2),media(0),climate(false)}) {
            v.setTag("extra"+count++);pager.addExtraPage(v,"");
        }
        pager.setVisible(true);
    }
    void next(){
        int i=step%names.length;
        light=(step/names.length)%2==1;
        if(i==0){
            getSharedPreferences("split-widgets",0).edit().putString("clock-style","analog").apply();
            setup();
        } else if(i==8){
            getSharedPreferences("split-widgets",0).edit().putString("clock-style","digital").apply();
            for(int j=0;j<4;j++)verify(pager.move(-1),"back");
        } else if(i==9){
            for(int j=0;j<5;j++)verify(pager.move(1),"forward");
        } else {
            String was=pager.selectedKey();
            long t=SystemClock.uptimeMillis();
            for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP}){
                MotionEvent event=MotionEvent.obtain(t,t,action,210,action==0?405:150,0);
                gesture.dispatchTouchEvent(event);
                event.recycle();
            }
            verify(!was.equals(pager.selectedKey()),"vertical swipe");
        }
        pageSince=SystemClock.elapsedRealtime();
        handler.postDelayed(check,step<24?((i<4||i==8)?1000:450):((i<4||i==8)?400:260));
    }
    public void onPage(int current,int total,String title){verify(total==11,"total "+total);}
    public void onStatus(String text){
        if(!text.isEmpty()&&!text.startsWith("연결 중"))verify(false,text);
    }
    final Runnable check=new Runnable(){public void run(){
        int i=step%names.length;
        String key=(light?"light-":"dark-")+names[i];
        if((host.getChildCount()==0 || host.getChildAt(0).getHeight()==0 || host.getTranslationY()!=0)
                && SystemClock.elapsedRealtime()-pageSince<5000){handler.postDelayed(this,180);return;}
        verify(root.getWidth()==1920 && root.getChildAt(0).getWidth()==1920 && panel.getLeft()==1444
            && host.getWidth()==452 && host.getHeight()==540 && gesture.getTop()==83,"geometry");
        if(bar instanceof ViewGroup){
            ViewGroup row=(ViewGroup)bar;
            boolean aligned=false;
            for(int j=0;j<row.getChildCount();j++){
                View child=row.getChildAt(j);
                if(child.getClass().getSimpleName().equals("RouteBarView"))
                    aligned=child.getLeft()==0 && child.getRight()==1444;
            }
            verify(row.getWidth()==1920 && row.getTop()==635 && aligned,"actual bar boundary");
        }
        verify(host.getChildCount()==1,"page missing "+key);
        if(host.getChildCount()>0){
            View page=host.getChildAt(0);
            inspect(page,452,540);
            if(i==3||i==8)verify(page.findViewById(getResources().getIdentifier(i==3?"clock_face":"clock_time","id",getPackageName())).getVisibility()==View.VISIBLE,"clock style");
        }
        if(step<24)save(root,key);
        Log.i(TAG,"step="+step+" "+key+" errors="+errors);
        step++;
        if(step%12==0){
            verify(!pager.move(1),"last page");
            String before=pager.selectedKey();
            pager.setVisible(false);
            verify(host.getChildCount()==0,"close");
            verify(cover.showStock(),"stock");
            cover.showCustom();pager.setVisible(true);
            verify(before.equals(pager.selectedKey()),"reopen");
            LeaseTest.check(Bench.this);
            if(step%168==0 || step==24){
                Runtime rt=Runtime.getRuntime();rt.gc();
                Log.i(TAG,"heapKiB="+((rt.totalMemory()-rt.freeMemory())/1024)+" steps="+step);
            }
        }
        if(step>=Math.max(2,rounds)*12){
            Log.i(TAG,"DONE steps="+step+" errors="+errors+" elapsed="+(SystemClock.elapsedRealtime()-start));
            return;
        }
        next();
    }};
    @Override protected void onDestroy(){
        handler.removeCallbacksAndMessages(null);
        if(pager!=null)pager.close();
        cover.release();
        super.onDestroy();
    }
}
