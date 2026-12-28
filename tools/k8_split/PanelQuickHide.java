package kr.blackr.split.hook;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/**
 * 1.0.91: hides the split windows without the split app's UI thread. While the home comes up, stock runs onActivityResume and
 * page work on that thread (car 0.1-0.5 s), so an alpha=0 set there reaches the screen late and the panel stays over the home.
 * The home's phase signal is received here on an own thread, and the window manager is asked directly (same process, same window
 * session). The UI thread still does the normal masking afterwards; showing is only ever done by the UI thread.
 */
final class PanelQuickHide {
    private static final class Target {
        final View view; final Object window; final int seq, width, height; final WindowManager.LayoutParams params;
        Target(View view,Object window,int seq,WindowManager.LayoutParams params){
            this.view=view;this.window=window;this.seq=seq;width=view.getWidth();height=view.getHeight();this.params=params;
        }
        boolean same(View v,int s,WindowManager.LayoutParams p){
            return v==view && s==seq && v.getWidth()==width && v.getHeight()==height && p.x==params.x && p.y==params.y
                    && p.width==params.width && p.height==params.height && p.flags==params.flags && p.type==params.type
                    && p.gravity==params.gravity && p.format==params.format && p.systemUiVisibility==params.systemUiVisibility;
        }
    }
    // A frame the UI thread had already started may send alpha 1 once more, so repeat until it has handled the signal itself.
    private static final long AGAIN_MS=150L;
    private static final int MAX_CALLS=24;
    private int calls;
    private long signalAt;
    private Handler worker;
    private Context context;
    private volatile Target[] targets=new Target[0];
    private volatile boolean allowed;       // UI thread: module on, no call/climate popup that must stay visible
    private volatile boolean forced;        // the server's alpha is 0 although the UI thread's copy may still say 1
    // Last signal each thread has handled. Different = the UI thread is behind, so its idea of "shown" is out of date.
    private volatile String received="", applied="";
    private Object session;
    private Method relayout;
    private java.lang.reflect.Constructor<Surface> newSurface;
    private Field rootWindow,rootSeq;
    private volatile boolean broken;
    private Handler ui;
    private Runnable afterHide;

    /** after: runs on the UI thread once the calls have landed, to put back a panel that became wanted meanwhile. */
    void start(Context c,String action,Handler ui,Runnable after){
        if(worker!=null || c==null || ui==null)return;
        context=c;this.ui=ui;afterHide=after;
        HandlerThread t=new HandlerThread("k8-split-hide",android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
        t.start();worker=new Handler(t.getLooper());
        try{c.registerReceiver(receiver,new IntentFilter(action),null,worker);}
        catch(RuntimeException e){broken=true;}
    }
    private final BroadcastReceiver receiver=new BroadcastReceiver(){
        public void onReceive(Context c,Intent i){
            int phase=i.getIntExtra("nav_phase",-1);
            received=key(i);
            long start=i.getLongExtra("nav_start",0),duration=Math.min(10000L,Math.max(0L,i.getLongExtra("nav_duration",0)));
            // The sticky copy delivered on registration belongs to a past transition.
            if(isInitialStickyBroadcast())return;
            Handler w=worker;if(w==null)return;
            w.removeCallbacks(hide);
            if(phase!=PanelEdgeHandle.HOLD && phase!=PanelEdgeHandle.LEAVE && phase!=PanelEdgeHandle.OFF)return;
            long now=SystemClock.uptimeMillis();
            long hideAt=phase==PanelEdgeHandle.OFF?now:Math.max(now,Math.min(start,now)+duration);
            calls=0;signalAt=now;
            w.postAtTime(hide,hideAt);
        }
    };
    private final Runnable hide=new Runnable(){public void run(){
        Target[] now=targets;
        if(broken || !allowed || now.length==0)return;
        forced=true;
        for(int i=0;i<now.length;i++)hide(now[i]);
        forced=true;                        // again: the UI thread may have cleared it before the calls above landed
        ui.removeCallbacks(afterHide);ui.post(afterHide);
        boolean behind=!applied.equals(received);
        if(calls++==0)android.util.Log.i("K8Split","quick hide +"+(SystemClock.uptimeMillis()-signalAt)+"ms windows="+now.length+" ui="+(behind?"behind":"ok"));
        else if(!behind)android.util.Log.i("K8Split","quick hide done calls="+calls+" +"+(SystemClock.uptimeMillis()-signalAt)+"ms");
        Handler w=worker;
        if(w!=null && calls<MAX_CALLS && (behind || calls<2))w.postDelayed(this,AGAIN_MS);
    }};

    private static String key(Intent i){
        return i.getIntExtra("nav_phase",-1)+":"+i.getLongExtra("nav_start",0)+":"+i.getLongExtra("nav_duration",0)+":"+i.getIntExtra("pid",0);
    }
    /** UI thread: this signal has been taken into account there too. */
    void applied(Intent i){
        if(i!=null){applied=key(i);return;}
        // The home process is gone: no signal is valid any more, on either thread.
        Handler w=worker;if(w!=null)w.removeCallbacks(hide);
        applied=received;
    }
    /** UI thread: false while a call or climate popup must stay visible, or the module is off. */
    void allow(boolean on){allowed=on;}
    /** UI thread: true once after a direct hide when the panel is really meant to be visible, so that its alpha is sent again. */
    boolean takeForced(){
        if(!forced || !applied.equals(received))return false;
        forced=false;return true;
    }
    /** UI thread, module off: nothing may stay hidden, whatever the signals say. */
    boolean release(){
        allowed=false;
        Handler w=worker;if(w!=null)w.removeCallbacks(hide);
        boolean was=forced;forced=false;return was;
    }
    /** UI thread, after each window discovery. Copies only what the other thread needs, and only when it changed. */
    void publish(List<View> panels,List<View> buttons){
        if(broken || worker==null)return;
        Target[] old=targets;int n=panels.size()+buttons.size(),used=0;
        Target[] next=new Target[n];boolean changed=false;
        for(int i=0;i<n;i++){
            Target t=target(i<panels.size()?panels.get(i):buttons.get(i-panels.size()),i<old.length?old[i]:null);
            if(t==null)continue;
            if(used>=old.length || old[used]!=t)changed=true;
            next[used++]=t;
        }
        if(!changed && used==old.length)return;
        if(used!=n){Target[] cut=new Target[used];System.arraycopy(next,0,cut,0,used);next=cut;}
        targets=next;
    }
    private Target target(View v,Target old){
        try{
            Object root=v.getParent();
            if(root==null || v.getWindowToken()==null || v.getVisibility()!=View.VISIBLE || v.getWidth()<=0 || v.getHeight()<=0)return null;
            if(rootWindow==null){
                Field w=root.getClass().getDeclaredField("mWindow"),s=root.getClass().getDeclaredField("mSeq"),a=root.getClass().getDeclaredField("mWindowSession");
                w.setAccessible(true);s.setAccessible(true);a.setAccessible(true);
                session=a.get(root);rootSeq=s;rootWindow=w;
            }
            WindowManager.LayoutParams from=(WindowManager.LayoutParams)v.getLayoutParams();
            int seq=rootSeq.getInt(root);
            if(old!=null && old.same(v,seq,from))return old;
            WindowManager.LayoutParams p=new WindowManager.LayoutParams();
            p.copyFrom(from);
            return new Target(v,rootWindow.get(root),seq,p);
        }catch(Exception e){fail(e);return null;}
    }
    private void hide(Target t){
        // Closed or taken away by stock since the last discovery: leave it alone.
        if(t.view.getVisibility()!=View.VISIBLE || t.view.getWindowToken()==null)return;
        Surface unused=null;
        try{
            // Out parameter only: a second handle to the same surface, released right away. The app's own Surface is untouched.
            if(newSurface==null){newSurface=Surface.class.getDeclaredConstructor();newSurface.setAccessible(true);}
            unused=newSurface.newInstance();
            if(relayout==null)for(Method m:Class.forName("android.view.IWindowSession").getMethods())
                if("relayout".equals(m.getName()) && m.getParameterTypes().length==13)relayout=m;
            if(relayout==null)throw new NoSuchMethodException("relayout");
            WindowManager.LayoutParams p=new WindowManager.LayoutParams();
            p.copyFrom(t.params);
            p.alpha=0f;p.flags|=WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            relayout.invoke(session,t.window,t.seq,p,t.width,t.height,View.VISIBLE,0,
                    new Rect(),new Rect(),new Rect(),new Rect(),new Configuration(),unused);
        }catch(java.lang.reflect.InvocationTargetException gone){   // this one call failed (window just removed); the next may work
        }catch(Exception e){fail(e);
        }finally{if(unused!=null)unused.release();}
    }
    private void fail(Exception e){
        if(broken)return;
        broken=true;
        android.util.Log.w("K8Split","quick hide off: "+e);
    }
}
