// K8: copied from neev-c5g/new-gen-theme-for-5w 1.3.22 split/hook with the author's permission (2026-12-18).
package kr.blackr.split.hook;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.os.ResultReceiver;
import android.os.SystemClock;
import hmgapi.hook.Bridge;
import hmgapi.hook.LoadedApp;
import hmgapi.hook.MethodHook;
import hmgapi.hook.ModContext;
import java.lang.reflect.Method;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs inside the process that posts one stock notice (DiPO, climate or
 * vehicle settings). The stock post is held back only while a live split host
 * has asked for this kind; the host must confirm a drawn card within the ACK
 * window, otherwise the very same stock Notification is posted again.
 */
final class StockNoticeRelay {
    // K8: the notice host is registered with the K8 home (the old split app has no stock_notice_host).
    static final Uri CONFIG=Uri.parse("content://io.github.k8home.callhost");
    static final long ACK_WINDOW_MS=1500, HOST_FRESH_MS=2200, AUTO_OPEN_GAP_MS=10000;
    private static boolean installed;

    /**
     * Device list (the user 2026-12-16): pressing CarPlay / Android Auto on another phone connects its Bluetooth
     * first. Any intent this process sends toward CarPlay or Android Auto marks that moment, and the next
     * Bluetooth card is held like a known projection phone's.
     */
    static volatile long projectionRequestAt=-1;
    static final long PROJECTION_REQUEST_MS=15000;
    private static void watchProjectionRequests(){
        MethodHook mark=new MethodHook(){@Override protected void beforeHookedMethod(Param p){
            try{
                if(p.args==null)return;
                for(Object a:p.args){
                    if(!(a instanceof android.content.Intent))continue;
                    android.content.Intent i=(android.content.Intent)a;
                    String t=(i.getAction()+" "+i.getPackage()+" "+i.getComponent()+" "+(i.getExtras()==null?"":i.getExtras().keySet())).toLowerCase(java.util.Locale.ROOT);
                    if(t.contains("carplay")||t.contains("dipo")||t.contains("androidauto")||t.contains("android_auto")||t.contains("projection")||t.contains("gpm")){
                        projectionRequestAt=SystemClock.elapsedRealtime();
                        android.util.Log.i("CustomSplitNotice","projection request: "+i.getAction()+" "+i.getComponent());
                    }
                }
            }catch(RuntimeException ignored){}
        }};
        try{
            Class<?> impl=Class.forName("android.app.ContextImpl");
            for(Method m:impl.getDeclaredMethods()){
                String n=m.getName();
                if((n.equals("sendBroadcast")||n.equals("sendBroadcastAsUser")||n.equals("startService")||n.equals("startServiceAsUser")||n.equals("startActivity")||n.equals("startActivityAsUser"))
                        && m.getParameterTypes().length>0 && m.getParameterTypes()[0]==android.content.Intent.class)
                    Bridge.hookMethod(m,mark);
            }
            Bridge.hookMethod(android.app.Activity.class.getDeclaredMethod("startActivityForResult",android.content.Intent.class,int.class,Bundle.class),mark);
        }catch(Exception | LinkageError ignored){}
    }

    /** Hook entry from StockPanelEntry.appLoaded. Never throws. */
    static synchronized void install(final ModContext mod,final LoadedApp app){
        if(installed || mod==null || app==null || app.context==null)return;
        final StockNoticeKind kind=StockNoticeKind.forPackage(app.packageName);
        if(kind==null)return;
        try{
            final java.util.EnumMap<StockNoticeKind,StockNoticeRelay> relays=new java.util.EnumMap<StockNoticeKind,StockNoticeRelay>(StockNoticeKind.class);
            ScheduledExecutorService shared=Executors.newScheduledThreadPool(2);SecureRandom random=new SecureRandom();
            for(StockNoticeKind each:StockNoticeKind.values())
                if(each.packageName.equals(app.packageName))relays.put(each,new StockNoticeRelay(app.context,mod,each,shared,random));
            Method notify=NotificationManager.class.getDeclaredMethod("notify",String.class,Integer.TYPE,Notification.class);
            Method cancel=NotificationManager.class.getDeclaredMethod("cancel",String.class,Integer.TYPE);
            Bridge.hookMethod(notify,new MethodHook(){
                @Override protected void beforeHookedMethod(Param p){
                    try{
                        if(p.args==null || p.args.length!=3 || !(p.thisObject instanceof NotificationManager)
                                || !(p.args[2] instanceof Notification))return;
                        // Built-in cam tag/id not seen in a car log yet (2026-12-16): record every DVRS post.
                        if("com.daudio.app.dvrs".equals(app.packageName))android.util.Log.i("CustomSplitNotice","dvrs post tag="+p.args[0]+" id="+p.args[1]);
                        StockNoticeRelay relay=relays.get(StockNoticeKind.match(app.packageName,p.args[0],p.args[1]));
                        if(relay==null)return;
                        if(relay.onPost((NotificationManager)p.thisObject,(Integer)p.args[1],(Notification)p.args[2]))p.setResult(null);
                    }catch(RuntimeException | LinkageError ignored){}
                }
            });
            Bridge.hookMethod(cancel,new MethodHook(){
                @Override protected void beforeHookedMethod(Param p){
                    try{
                        if(p.args==null || p.args.length!=2)return;
                        StockNoticeRelay relay=relays.get(StockNoticeKind.match(app.packageName,p.args[0],p.args[1]));
                        if(relay!=null)relay.onCancel((Integer)p.args[1]);
                    }catch(RuntimeException | LinkageError ignored){}
                }
            });
            if("com.android.btsettings".equals(app.packageName))watchProjectionRequests();
            installed=true;
        }catch(Exception | LinkageError failure){
            try{mod.log("stock notice relay unavailable: "+kind);}catch(RuntimeException | LinkageError ignored){}
        }
    }

    private final Context context;private final ModContext mod;private final StockNoticeKind kind;
    private final ScheduledExecutorService worker;private final SecureRandom random;
    private final ThreadLocal<Boolean> replay=new ThreadLocal<Boolean>();
    private volatile ResultReceiver host;private volatile long hostAt;private volatile boolean autoOpen;
    private long version,lastAutoOpen=-AUTO_OPEN_GAP_MS;
    private Pending pending,accepted;private long acceptedAt;
    /**
     * The seat (driver position) notice is posted again about once a second while the seat moves and
     * cancelled at the end (car log 2026-12-16 17:05:26..34). Each repost used to cancel the card before it
     * could draw, so nothing showed. For that kind a repost keeps the card and only swaps the stock copy,
     * and the stock cancel leaves a drawn card to close on its own timer.
     */
    private static final long COALESCE_MS=4500;
    private boolean coalesces(){return kind==StockNoticeKind.DRIVER_MEMORY;}

    StockNoticeRelay(Context context,ModContext mod,StockNoticeKind kind,ScheduledExecutorService worker,SecureRandom random){
        if(context==null||mod==null||kind==null||worker==null||random==null)throw new IllegalArgumentException();
        this.context=context;this.mod=mod;this.kind=kind;this.worker=worker;this.random=random;
        worker.scheduleWithFixedDelay(()->refreshHost(),0,1,TimeUnit.SECONDS);
    }
    private void refreshHost(){
        try{
            if(!mod.enabled()){host=null;hostAt=0;autoOpen=false;return;}
            Bundle result=context.getContentResolver().call(CONFIG,"stock_notice_host",null,null);
            ResultReceiver next=result==null?null:(ResultReceiver)result.getParcelable("host");
            autoOpen=result!=null && result.getBoolean("auto_open",false);
            host=next;hostAt=next==null?0:SystemClock.elapsedRealtime();
        }catch(RuntimeException | LinkageError ignored){host=null;hostAt=0;autoOpen=false;}
    }
    private boolean fresh(long now){long at=hostAt;return host!=null && at>0 && now>=at && now-at<=HOST_FRESH_MS;}

    static final class Pending {
        final NotificationManager manager;volatile Notification stock;final ResultReceiver target;
        final int id;final long version,expires;final AtomicBoolean done=new AtomicBoolean();
        volatile byte[] nonce;volatile boolean shown;
        volatile String text;
        Pending(NotificationManager manager,int id,Notification stock,ResultReceiver target,long version,long expires){
            this.manager=manager;this.id=id;this.stock=stock;this.target=target;this.version=version;this.expires=expires;
        }
    }

    /** True when the stock post was taken over and must be skipped now. */
    boolean onPost(NotificationManager manager,int id,Notification stock){
        if(Boolean.TRUE.equals(replay.get()))return false;
        long now=SystemClock.elapsedRealtime();
        if(kind==StockNoticeKind.CARPLAY_CONNECTED)maybeOpenCarPlay(now);
        CharSequence stockTitle=extra(stock,Notification.EXTRA_TITLE),stockText=extra(stock,Notification.EXTRA_TEXT);
        // The seat notice (SmartIMSService) is a RemoteViews layout with no title/text extras either (car 2026-12-16 18:51).
        if((kind==StockNoticeKind.ANDROID_AUTO_OSD||kind==StockNoticeKind.DRIVER_MEMORY||kind==StockNoticeKind.BUILTIN_CAM) && stockTitle==null && stockText==null)stockText=remoteText(stock);
        String body=StockNoticeKind.body(kind,stockTitle,stockText);
        // "USB를 읽고 있습니다 / USB 연결 중" style projection OSDs are not shown at all (the user 2026-12-16).
        if((kind==StockNoticeKind.CARPLAY_STATUS || kind==StockNoticeKind.ANDROID_AUTO_OSD) && body!=null && body.contains("USB")){
            try{if(mod.enabled()){android.util.Log.i("CustomSplitNotice","usb osd hidden: "+body.replace('\n','|'));return true;}}catch(RuntimeException | LinkageError ignored){}
        }
        if(kind==StockNoticeKind.DRIVER_MEMORY)android.util.Log.i("CustomSplitNotice","seat post id="+id+" body="+(body==null?"(none)":body.replace('\n','|'))+" host="+fresh(now));
        Pending next;Pending superseded;
        if(coalesces() && body!=null){
            synchronized(this){
                // Same id, different message ("설정 1로 변경합니다" -> "…일시 정지되었습니다", car 2026-12-18): that is a
                // new notice and must replace the card; only an identical repost is folded into the one on screen.
                if(pending!=null && pending.id==id && !pending.done.get() && body.equals(pending.text)){pending.stock=stock;return true;}
                if(accepted!=null && accepted.id==id && now-acceptedAt<COALESCE_MS && body.equals(accepted.text))return true;
            }
        }
        synchronized(this){
            version++;
            superseded=pending;pending=null;
            ResultReceiver target=host;
            if(manager==null || stock==null || body==null || !mod.enabled() || target==null || !fresh(now)){
                next=null;
            }else{
                next=new Pending(manager,id,stock,target,version,now+ACK_WINDOW_MS);
                next.text=body;
                pending=next;
            }
        }
        // A newer post with the same tag/id replaces whatever is pending; the
        // old card is cancelled and its stock copy is never replayed.
        if(superseded!=null)finish(superseded,Outcome.SUPERSEDED);
        if(next==null)return false;
        final Pending p=next;final String text=body;
        try{
            worker.schedule(()->finish(p,Outcome.TIMEOUT),ACK_WINDOW_MS,TimeUnit.MILLISECONDS);
            worker.execute(()->deliver(p,text));
            return true;
        }catch(RuntimeException rejected){
            synchronized(this){if(pending==p)pending=null;}
            p.done.set(true);p.stock=null;return false;
        }
    }
    void onCancel(int id){
        Pending a,b;
        if(coalesces()){
            synchronized(this){
                if(pending!=null && pending.id==id){pending.stock=null;return;}
                if(accepted!=null && accepted.id==id && SystemClock.elapsedRealtime()-acceptedAt<COALESCE_MS){accepted=null;return;}
            }
        }
        synchronized(this){
            version++;
            a=pending!=null && pending.id==id?pending:null;b=accepted!=null && accepted.id==id?accepted:null;
            if(a!=null)pending=null;if(b!=null)accepted=null;
        }
        if(a!=null)finish(a,Outcome.SUPERSEDED);
        if(b!=null)sendCancel(b);
    }
    /** Text of a RemoteViews-only OSD: inflate it here (the posting app) and join its visible TextViews. */
    private CharSequence remoteText(Notification n){
        try{
            if(n==null || n.contentView==null)return null;
            android.view.View v=n.contentView.apply(context,null);
            StringBuilder out=new StringBuilder();
            collect(v,out);
            return out.length()==0?null:out.toString();
        }catch(RuntimeException | LinkageError failure){return null;}
    }
    private static void collect(android.view.View v,StringBuilder out){
        if(v==null || v.getVisibility()!=android.view.View.VISIBLE)return;
        if(v instanceof android.widget.TextView){
            CharSequence t=((android.widget.TextView)v).getText();
            if(t!=null && t.toString().trim().length()>0 && !"Android Auto".equals(t.toString().trim())){
                if(out.length()>0)out.append('\n');
                out.append(t.toString().trim());
            }
            return;
        }
        if(v instanceof android.view.ViewGroup){
            android.view.ViewGroup g=(android.view.ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++)collect(g.getChildAt(i),out);
        }
    }
    private static CharSequence extra(Notification n,String key){
        Bundle extras=n==null?null:n.extras;
        return extras==null?null:extras.getCharSequence(key);
    }
    private void deliver(final Pending p,String text){
        try{
            if(p.done.get() || !mod.enabled() || !fresh(SystemClock.elapsedRealtime())){finish(p,Outcome.TIMEOUT);return;}
            final byte[] nonce=new byte[16];random.nextBytes(nonce);
            synchronized(p){if(p.done.get())return;p.nonce=nonce;}
            ResultReceiver response=new ResultReceiver(null){@Override protected void onReceiveResult(int code,Bundle data){
                final int uid=Binder.getCallingUid(),pid=Binder.getCallingPid();
                final byte[] received=data==null?null:data.getByteArray("nonce");
                if((code!=0 && code!=1) || received==null || received.length!=16)return;
                final byte[] copy=received.clone();
                try{worker.execute(()->{
                    byte[] expected=p.nonce;
                    if(expected==null || !Arrays.equals(expected,copy) || !splitCaller(uid,pid))return;
                    finish(p,code==1?Outcome.DRAWN:Outcome.TIMEOUT);
                });}catch(RuntimeException ignored){}
            }};
            Bundle payload=new Bundle();
            payload.putString("event",kind.name());payload.putString("text",text);
            payload.putLong("expires",p.expires);
            Notification shown=p.stock;
            if(shown!=null && shown.icon!=0)payload.putInt("icon",shown.icon);payload.putByteArray("nonce",nonce.clone());
            payload.putBoolean("auto_open",kind==StockNoticeKind.CARPLAY_CONNECTED && autoOpen);
            if(kind==StockNoticeKind.BLUETOOTH && projectionRequestAt>0 && SystemClock.elapsedRealtime()-projectionRequestAt<=PROJECTION_REQUEST_MS)
                payload.putBoolean("projection_requested",true);
            payload.putParcelable("reply",remote(response));
            if(!p.done.get())p.target.send(1,payload);
        }catch(RuntimeException | LinkageError failure){finish(p,Outcome.TIMEOUT);}
    }
    enum Outcome { DRAWN, TIMEOUT, SUPERSEDED }
    private void finish(Pending p,Outcome outcome){
        if(!p.done.compareAndSet(false,true))return;
        boolean restore,keep;
        synchronized(this){
            if(pending==p)pending=null;
            boolean current=p.version==version;
            keep=outcome==Outcome.DRAWN && current && SystemClock.elapsedRealtime()<p.expires && mod.enabled();
            restore=!keep && outcome!=Outcome.SUPERSEDED && current;
            if(keep){accepted=p;acceptedAt=SystemClock.elapsedRealtime();}
        }
        if(kind==StockNoticeKind.DRIVER_MEMORY)android.util.Log.i("CustomSplitNotice","seat outcome id="+p.id+" "+outcome+" keep="+keep+" restore="+restore);
        Notification original=p.stock;p.stock=null;
        // Restore first: a stalled Binder cancel must not delay the OEM notice.
        if(restore && original!=null){
            try{replay.set(Boolean.TRUE);p.manager.notify(kind.tag,p.id,original);}
            catch(RuntimeException | LinkageError ignored){}finally{replay.remove();}
        }
        if(!keep)sendCancel(p);
    }
    private void sendCancel(Pending p){
        byte[] nonce;synchronized(p){nonce=p.nonce;}
        if(nonce==null)return;
        try{Bundle cancel=new Bundle();cancel.putByteArray("nonce",nonce.clone());p.target.send(2,cancel);}
        catch(RuntimeException | LinkageError ignored){}
    }
    private boolean splitCaller(int uid,int pid){
        if(uid!=Process.SYSTEM_UID || pid<0)return false;
        // One-way ResultReceiver calls can report PID 0. The nonce was handed only
        // to the host obtained through the process-checked provider.
        if(pid==0)return true;
        try{
            if(context.getPackageManager().getApplicationInfo("com.mobis.splitscreen.right",0).uid!=uid)return false;
            ActivityManager am=(ActivityManager)context.getSystemService(Context.ACTIVITY_SERVICE);
            List<ActivityManager.RunningAppProcessInfo> list=am==null?null:am.getRunningAppProcesses();
            if(list!=null)for(ActivityManager.RunningAppProcessInfo info:list)
                if(info.uid==uid && info.pid==pid && "com.mobis.splitscreen.right".equals(info.processName))return true;
        }catch(Exception | LinkageError ignored){}
        return false;
    }
    /** Option "카플레이 연결 시 카플레이 화면으로 이동". Off keeps stock behaviour. */
    private void maybeOpenCarPlay(long now){
        if(!autoOpen || !mod.enabled())return;
        synchronized(this){if(now-lastAutoOpen<AUTO_OPEN_GAP_MS)return;lastAutoOpen=now;}
        new Handler(Looper.getMainLooper()).post(()->openCarPlay(context));
    }
    static boolean openCarPlay(Context context){
        try{
            Intent launch=context.getPackageManager().getLaunchIntentForPackage("com.daudio.app.dipo");
            if(launch==null){launch=new Intent();launch.setClassName("com.daudio.app.dipo","com.daudio.app.dipo.ui.DipoActivity");}
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            context.startActivity(launch);
            return true;
        }catch(RuntimeException | LinkageError ignored){return false;}
    }
    private static ResultReceiver remote(ResultReceiver receiver){
        Parcel parcel=Parcel.obtain();
        try{receiver.writeToParcel(parcel,0);parcel.setDataPosition(0);return ResultReceiver.CREATOR.createFromParcel(parcel);}
        finally{parcel.recycle();}
    }
}
