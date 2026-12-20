package dev.neev.ccnc_media;

import android.content.*;
import android.app.Activity;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.text.*;
import android.view.View;
import android.widget.*;
import java.lang.reflect.Field;

/** UI state belongs to the actual bar instance, never to an Activity singleton. */
public final class K8Media extends BroadcastReceiver implements TextWatcher {
    private static final int TAG=0x7e4b3831;
    private static final String CAMERA="dev.blackr.ccnc.shortcuts.CAMERA_VISIBILITY";
    private static final String CHECK="io.github.k8home.CHECK_MAP_LAYOUT";
    private static final String READY="io.github.k8home.MAP_LAYOUT_READY";
    private final View bar;
    private final TextView title;
    private final View[] media;
    private final Field mode,progress,generation;
    private int direction;
    private String last="",previous="";
    private long changed,validProgress,validPlaying,cameraTime=-1;
    private boolean hidden,registered;
    private float alpha;

    private Field field(String name)throws Exception{
        Field f=bar.getClass().getDeclaredField(name);f.setAccessible(true);return f;
    }
    private K8Media(View view)throws Exception{
        bar=view;
        title=(TextView)field("title").get(view);
        media=new View[]{title,(View)field("artist").get(view),(View)field("artwork").get(view)};
        mode=field("currentMode");progress=field("progress");generation=field("artworkGeneration");
        last=title.getText().toString();
    }
    private static K8Media state(View v){return (K8Media)v.getTag(TAG);}
    public static void attach(View v){
        if(state(v)!=null)return;
        try{
            K8Media s=new K8Media(v);
            v.setTag(TAG,s);s.title.addTextChangedListener(s);
            IntentFilter events=new IntentFilter(CAMERA);
            events.addAction(CHECK);
            v.getContext().registerReceiver(s,events);
            s.registered=true;
        }catch(Exception e){android.util.Log.w("K8Media","Bar integration unavailable",e);}
    }
    public static void detach(View v){
        K8Media s=state(v);if(s==null)return;
        s.title.removeTextChangedListener(s);
        if(s.registered)try{v.getContext().unregisterReceiver(s);}catch(RuntimeException ignored){}
        s.reveal();s.cancel();v.setTag(TAG,null);
    }
    // The stock observer targets the panel only. Mirror its read-only visibility
    // notification to the navigation process, never camera controls.
    public static void camera(Intent event,Context context){
        if(CAMERA.equals(event.getAction()))
            context.sendBroadcast(new Intent(event).setPackage("com.mnsoft.navi"));
    }
    @Override public void onReceive(Context c,Intent e){
        if(CHECK.equals(e.getAction())){
            if(hidden || !bar.isShown() || bar.getWidth()!=1920 ||
                    !(bar.getContext() instanceof Activity))return;
            Activity a=(Activity)bar.getContext();
            View decor=a.getWindow().getDecorView();
            if(!"com.mnsoft.navi.NaviApp".equals(a.getComponentName().getClassName()) ||
                    a.isFinishing() || !decor.hasWindowFocus() ||
                    decor.getWidth()!=1920 || decor.getHeight()!=720)return;
            long request=e.getLongExtra("request",-1);
            long age=SystemClock.elapsedRealtime()-request;
            if(request>0 && age>=0 && age<1500)
                c.sendBroadcast(new Intent(READY).setPackage("com.mobis.splitscreen.right")
                    .putExtra("request",request));
            return;
        }
        if(!CAMERA.equals(e.getAction()))return;
        long at=e.getLongExtra("time",-1),age=SystemClock.elapsedRealtime()-at;
        if(age<0||age>1800||at<=cameraTime||!e.getBooleanExtra("known",false))return;
        cameraTime=at;
        if(e.getBooleanExtra("visible",false)){
            if(!hidden){hidden=true;alpha=bar.getAlpha();}
            bar.setAlpha(0);
        }else reveal();
    }
    private void reveal(){if(hidden){hidden=false;bar.setAlpha(alpha);}}
    public static String route(String pair,String place,boolean alternate){
        if(!alternate||pair==null)return pair;
        int gap=pair.indexOf('　');
        return gap<0?"":pair.substring(gap+1);
    }
    private boolean bluetooth(){
        try{return mode.getInt(bar)==54;}catch(Exception ignored){return false;}
    }
    public static void reset(View view){
        K8Media s=state(view);if(s==null)return;
        s.cancel();s.last=s.previous="";s.validProgress=s.validPlaying=s.changed=0;
        // Clear artwork and metadata on source changes, including entering BT.
        try{
            for(String key:new String[]{"cachedTitle","cachedArtist","cachedArt"})
                s.field(key).set(view,null);
            if(s.bluetooth()){
                s.title.setText("");
                ((TextView)s.media[1]).setText("");
            }
        }catch(Exception ignored){}
    }
    public static boolean setMetadata(View v,String song,String artist,Bitmap cover){
        K8Media s=state(v);if(s==null||!s.bluetooth())return false;
        long age=SystemClock.uptimeMillis()-s.changed;
        String key=song==null?"":song.trim();
        if(key.isEmpty() && !s.last.isEmpty() && (s.direction!=0 || age<1200))return true;
        // Discard a delayed duplicate of the outgoing track, but permit manual back.
        if(s.direction==0 && age<650 && key.equals(s.previous) && !key.isEmpty())return true;
        return false;
    }
    public static boolean setProgress(View v,Long position,Long duration){
        K8Media s=state(v);if(s==null||!s.bluetooth())return false;
        long now=SystemClock.uptimeMillis();
        if(position!=null&&duration!=null&&position>=0&&duration>0&&position<=duration){
            s.validProgress=now;return false;
        }
        return s.validProgress!=0&&now-s.validProgress<1500;
    }
    public static boolean setPlaying(View v,Boolean playing){
        K8Media s=state(v);if(s==null||!s.bluetooth())return false;
        long now=SystemClock.uptimeMillis();
        if(playing!=null){s.validPlaying=now;return false;}
        return s.validPlaying!=0&&now-s.validPlaying<1500;
    }
    private void cancel(){
        bar.removeCallbacks(timeout);direction=0;
        for(View child:media){child.animate().cancel();child.setTranslationX(0);child.setAlpha(1);}
    }
    private final Runnable timeout=new Runnable(){public void run(){enter(0);}};
    private void slide(int sign){
        cancel();direction=sign;
        for(View child:media)child.animate().translationX(sign*36).alpha(.25f).setDuration(140).start();
        bar.postDelayed(timeout,1100);
    }
    private void enter(int sign){
        bar.removeCallbacks(timeout);direction=0;
        for(View child:media){
            child.animate().cancel();
            if(sign!=0){child.setTranslationX(-sign*44);child.setAlpha(.15f);}
            child.animate().translationX(0).alpha(1).setDuration(190).start();
        }
    }
    public static void next(View v){K8Media s=state(v);if(s!=null)s.slide(-1);}
    public static void previous(View v){K8Media s=state(v);if(s!=null)s.slide(1);}
    public void beforeTextChanged(CharSequence s,int start,int count,int after){}
    public void afterTextChanged(Editable e){}
    public void onTextChanged(CharSequence value,int start,int before,int count){
        String key=value.toString().trim();
        if(key.equals(last))return;
        previous=last;last=key;changed=SystemClock.uptimeMillis();
        validProgress=validPlaying=0;
        if(bluetooth())try{
            progress.setFloat(bar,-1);
            generation.setLong(bar,generation.getLong(bar)+1);
        }catch(Exception ignored){}
        if(direction!=0)enter(direction);
    }
    // K8 diagnostics for the custom split bar acknowledgement (logged on change only).
    private static String lastBar="", lastAck="";
    private static Object k8field(Object o,String name){
        for(Class<?> c=o.getClass();c!=null;c=c.getSuperclass())
            try{java.lang.reflect.Field f=c.getDeclaredField(name);f.setAccessible(true);return f.get(o);}catch(Exception ignored){}
        return "?";
    }
    public static void barCheck(Object surface){
        StringBuilder b=new StringBuilder();
        try{
            b.append("wanted=").append(k8field(surface,"wanted")).append(" attached=").append(k8field(surface,"attached"))
             .append(" screen=").append(k8field(surface,"navigationScreenAllowed")).append(" preserved=").append(k8field(surface,"customSplitPreserved"));
            Object host=k8field(surface,"host");
            if(host!=null && !"?".equals(host)){
                b.append(" system=").append(k8field(host,"systemWindow"));
                Object v=k8field(host,"view");
                if(v instanceof View){
                    View w=(View)v;android.graphics.Rect r=new android.graphics.Rect();boolean vis=w.getGlobalVisibleRect(r);
                    Object lp=w.getLayoutParams();
                    b.append(" type=").append(lp instanceof android.view.WindowManager.LayoutParams?((android.view.WindowManager.LayoutParams)lp).type:-1)
                     .append(" token=").append(w.getWindowToken()!=null).append(" shown=").append(w.isShown())
                     .append(" rect=").append(vis?r.toShortString():"none");
                }else b.append(" view=").append(v);
            }
        }catch(Throwable t){b.append(" err=").append(t);}
        String now=b.toString();
        if(!now.equals(lastBar)){lastBar=now;android.util.Log.i("K8Bar","bar "+now);}
    }
    /** Replaces upstream isCustomSplitBarVisible: same conditions, but screen coordinates.
     *  K8 places the bar in its own 1920x85 window at y=635, so window-relative rects start at 0. */
    public static boolean barVisible(Object surface){
        barCheck(surface);
        try{
            if(!Boolean.TRUE.equals(k8field(surface,"wanted"))||!Boolean.TRUE.equals(k8field(surface,"attached"))
                    ||!Boolean.TRUE.equals(k8field(surface,"navigationScreenAllowed"))||!Boolean.TRUE.equals(k8field(surface,"customSplitPreserved")))return false;
            Object host=k8field(surface,"host");
            if(host==null||!Boolean.TRUE.equals(k8field(host,"systemWindow")))return false;
            Object v=k8field(host,"view");
            if(!(v instanceof View))return false;
            View bar=(View)v;Object lp=bar.getLayoutParams();
            if(!(lp instanceof android.view.WindowManager.LayoutParams)
                    ||((android.view.WindowManager.LayoutParams)lp).type!=android.view.WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
                    ||bar.getWindowToken()==null||!bar.isShown())return false;
            android.graphics.Rect r=new android.graphics.Rect();
            if(!bar.getGlobalVisibleRect(r)||r.width()<=0)return false;
            // getGlobalVisibleRect is window-relative; translate by the window origin on screen.
            View root=bar.getRootView();int[] origin=new int[2];if(root!=null)root.getLocationOnScreen(origin);
            int left=origin[0]+r.left,top=origin[1]+r.top;
            boolean ok=top==635&&top+r.height()==720&&left==0&&left+r.width()==1920;
            ack(null,ok);
            return ok;
        }catch(Throwable t){return false;}
    }
    public static void ack(Context c,boolean visible){
        String now="ack visible="+visible;
        if(!now.equals(lastAck)){lastAck=now;android.util.Log.i("K8Bar",now);}
    }

    // K8 diagnostics for map point actions (the bar's 목적지 설정/경유지 추가 keys). Called on the
    // navi GL thread from MapPointActions.sample(); cheap and logged on change or every 2 s at most.
    private static String lastMap="";private static long mapAt,scoreAt;
    private static Field mapField(String cls,String name)throws Exception{
        Field f=Class.forName("dev.neev.ccnc_media."+cls).getDeclaredField(name);f.setAccessible(true);return f;
    }
    private static Field mapOwner,mapRoute,mapPixels,mapViewport,mapPairs;
    public static void mapProbe(){
        long now=SystemClock.uptimeMillis();
        if(now-mapAt<1000)return;
        mapAt=now;
        StringBuilder b=new StringBuilder("probe");
        try{
            if(mapOwner==null){mapOwner=mapField("MapPointActions","owner");mapRoute=mapField("MapPointActions","routeScreen");}
            b.append(" owner=").append(mapOwner.get(null)!=null).append(" route=").append(mapRoute.get(null));
            b.append(" ctx=").append(!android.opengl.EGL14.EGL_NO_CONTEXT.equals(android.opengl.EGL14.eglGetCurrentContext()));
            int[] vp=new int[4];android.opengl.GLES20.glGetIntegerv(android.opengl.GLES20.GL_VIEWPORT,vp,0);
            b.append(" viewport=").append(vp[0]).append(',').append(vp[1]).append(',').append(vp[2]).append(',').append(vp[3]);
        }catch(Throwable t){b.append(" err=").append(t);}
        String s=b.toString();
        if(!s.equals(lastMap)){lastMap=s;android.util.Log.i("K8Map",s);}
    }
    private static String lastFound="";
    public static void mapFound(Object row){
        String s="found="+(row==null?"none":"row");
        long now=SystemClock.uptimeMillis();
        if(row!=null){Object c=k8field(row,"count"),w=k8field(row,"width");s+=" count="+c+" width="+w;}
        if(!s.equals(lastFound)){lastFound=s;android.util.Log.i("K8Map",s);}
        if(row!=null||now-scoreAt<2000)return;
        scoreAt=now;
        try{
            if(mapPixels==null){mapPixels=mapField("MapPointActions","pixels");mapViewport=mapField("MapPointActions","viewport");mapPairs=mapField("MapLabelSamples","PAIRS");}
            java.nio.ByteBuffer px=(java.nio.ByteBuffer)mapPixels.get(null);
            int stride=((int[])mapViewport.get(null))[2];
            byte[][] pairs=(byte[][])mapPairs.get(null);
            StringBuilder b=new StringBuilder("scores stride="+stride);
            for(int width:new int[]{stride,1280}){
                if(width>stride)continue;
                b.append(" w").append(width).append('=');
                for(int count=4;count>=3;count--){
                    for(int slot=0;slot<count;slot++){
                        int label=count==3&&slot>0?slot+1:slot,centre=(2*slot+1)*width/(2*count),best=0;
                        byte[] p=pairs[label];
                        for(int dy=-4;dy<=4;dy++)for(int dx=-5;dx<=5;dx++){
                            int score=0;
                            for(int i=0;i<p.length;i+=4){
                                int x=centre+dx+p[i],y=674+dy+p[i+1];
                                int d=mapValue(px,stride,x,y)-mapValue(px,stride,x+p[i+2],y+p[i+3]);
                                if(d>=7)score++;else if(d<=-7)score--;
                            }
                            best=Math.max(best,Math.abs(score));
                        }
                        b.append(best).append(slot+1<count?",":"");
                    }
                    b.append(count==4?"/":"");
                }
            }
            android.util.Log.i("K8Map",b.toString());
        }catch(Throwable t){android.util.Log.i("K8Map","scores err="+t);}
    }
    private static int mapValue(java.nio.ByteBuffer px,int stride,int x,int y){
        int i=((653+43-1-y)*stride+x)*4+1;
        return i<0||i>=px.capacity()?0:px.get(i)&255;
    }
}
