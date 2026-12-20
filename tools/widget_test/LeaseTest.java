package io.github.k8widgettest;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;
import java.lang.reflect.*;
import kr.blackr.split.hook.PanelHeightLease;

/** Exercise the K8 Blackr lease only on an unattached dummy view. */
final class LeaseTest {
    static void check(final Activity activity) {
        WindowManager wm = (WindowManager) Proxy.newProxyInstance(activity.getClassLoader(),
                new Class<?>[]{WindowManager.class}, new InvocationHandler() {
            public Object invoke(Object proxy, Method m, Object[] args) {
                if ("getDefaultDisplay".equals(m.getName())) return activity.getWindowManager().getDefaultDisplay();
                if ("updateViewLayout".equals(m.getName())) {
                    View view = (View)args[0];
                    if (view.getParent()!=null || view.getWindowToken()!=null) throw new AssertionError();
                    view.setLayoutParams((LayoutParams)args[1]);
                    return null;
                }
                throw new AssertionError(m.getName());
            }
        });
        PanelHeightLease lease = new PanelHeightLease(wm);
        View v = new View(activity);
        LayoutParams p = new LayoutParams();
        p.type=2045; p.x=1280; p.width=640; p.height=-1; p.gravity=Gravity.LEFT;
        p.setTitle("com.mobis.splitscreen.right");
        v.setLayoutParams(p);
        v.layout(0,0,640,720);
        if (lease.acquire(v,625)) throw new AssertionError("wrong height");
        p.type=2046;
        if (lease.acquire(v,626)) throw new AssertionError("OSD");
        p.type=2045; p.x=1276;
        if (lease.acquire(v,626)) throw new AssertionError("wrong x");
        p.x=1280;
        if (!lease.acquire(v,626) || lease.acquire(v,626)) throw new AssertionError("acquire");
        LayoutParams now=(LayoutParams)v.getLayoutParams();
        if (now.x!=1280 || now.y!=0 || now.width!=640 || now.height!=626)
            throw new AssertionError("panel");
        if (!lease.release() || lease.release()) throw new AssertionError("release");
        now=(LayoutParams)v.getLayoutParams();
        if (now.x!=1280 || now.width!=640 || now.height!=-1 || now.gravity!=Gravity.LEFT)
            throw new AssertionError("restore");
        if (!lease.acquire(v,626)) throw new AssertionError("reopen");
        now=(LayoutParams)v.getLayoutParams();
        now.height=600;
        if (!lease.release()) throw new AssertionError("release changed height");
        now=(LayoutParams)v.getLayoutParams();
        if (now.x!=1280 || now.width!=640 || now.height!=600) throw new AssertionError("stale");
        android.util.Log.i("K8Preview","K8_LEASE_OK");
    }
}
