// K8: copied from neev-c5g/new-gen-theme-for-5w 1.3.22 split/hook with the author's permission (2026-12-18).
package kr.blackr.split.hook;

import hmgapi.hook.Bridge;
import hmgapi.hook.LoadedApp;
import hmgapi.hook.MethodHook;
import hmgapi.hook.ModContext;
import java.lang.reflect.Method;

/**
 * Right-hand "CarPlay connected / 카플레이로 이동" OSD. DiPO does not post a
 * Notification for it: it calls the split service (ISplitServiceManager,
 * showConnectedOSDType(type,name)) in com.mobis.splitscreen.right, the same
 * process as the panel. The call is held back only when the panel can draw the
 * card at once; otherwise, or when the card fails, the stock method runs.
 */
final class ConnectedOsdHook {
    interface Target {
        /** Binder thread. True when this OSD may be taken over now. */
        boolean wanted(int type);
        /** UI thread. Shows the card; calls fallback if it cannot be drawn. */
        void show(int type,String name,Runnable fallback);
        /** UI thread. Stock cancel for the same type. */
        void cancel(int type);
    }
    static final int CARPLAY=1;
    /** Android Auto connected (stock split RightSideOsd pp_connected_osd_mode, type 2; car log 2026-12-16 18:18:26). */
    static final int ANDROID_AUTO=2;
    static final String SERVICE="com.mobis.splitscreen.right.k.w";
    private static final ThreadLocal<Boolean> REPLAY=new ThreadLocal<Boolean>();

    /** Never throws; logs and keeps stock behaviour when the class differs. */
    static boolean install(ModContext mod,LoadedApp app,final android.os.Handler ui,final Target target){
        if(mod==null || app==null || app.context==null || ui==null || target==null)return false;
        try{
            ClassLoader loader=app.context.getClassLoader();
            Class<?> service=Class.forName(SERVICE,false,loader);
            Class<?> stub=Class.forName("com.hkmc.splitaidl.ISplitServiceManager$Stub",false,loader);
            if(!stub.isAssignableFrom(service))throw new IllegalStateException("split service class changed");
            final Method show=service.getDeclaredMethod("showConnectedOSDType",Integer.TYPE,String.class);
            Method cancel=service.getDeclaredMethod("cancelConnectedOSDType",Integer.TYPE);
            Bridge.hookMethod(show,new MethodHook(){
                @Override protected void beforeHookedMethod(final Param p){
                    try{
                        if(Boolean.TRUE.equals(REPLAY.get()) || p.args==null || p.args.length!=2 || !(p.args[0] instanceof Integer))return;
                        final int type=(Integer)p.args[0];
                        final String name=p.args[1] instanceof String?(String)p.args[1]:null;
                        if(!target.wanted(type))return;
                        final Object self=p.thisObject;
                        Runnable fallback=()->replay(show,self,type,name);
                        if(!ui.post(()->{try{target.show(type,name,fallback);}catch(RuntimeException | LinkageError e){fallback.run();}}))return;
                        p.setResult(null);
                    }catch(RuntimeException | LinkageError ignored){}
                }
            });
            Bridge.hookMethod(cancel,new MethodHook(){
                @Override protected void beforeHookedMethod(Param p){
                    try{
                        if(p.args==null || p.args.length!=1 || !(p.args[0] instanceof Integer))return;
                        final int type=(Integer)p.args[0];
                        ui.post(()->{try{target.cancel(type);}catch(RuntimeException | LinkageError ignored){}});
                    }catch(RuntimeException | LinkageError ignored){}
                }
            });
            return true;
        }catch(Exception | LinkageError failure){
            try{mod.log("connected OSD hook unavailable: "+failure);}catch(RuntimeException | LinkageError ignored){}
            return false;
        }
    }
    private static void replay(Method show,Object self,int type,String name){
        try{REPLAY.set(Boolean.TRUE);show.setAccessible(true);show.invoke(self,type,name);}
        catch(Exception | LinkageError ignored){}
        finally{REPLAY.remove();}
    }
}
