// K8: copied from neev-c5g/new-gen-theme-for-5w 1.3.22 split/hook with the author's permission (2026-12-18).
package kr.blackr.split.hook;

import android.content.Context;
import android.graphics.PixelFormat;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/** Detached window candidate. Call only after live priority/configuration validation. */
final class BluetoothNoticeWindow implements BluetoothConnectionNotice.WindowPort {
    private static final int VEHICLE_OSD_TYPE=2046;
    private final WindowManager manager;
    private View owned;
    BluetoothNoticeWindow(Context context){
        Object service=context==null?null:context.getSystemService(Context.WINDOW_SERVICE);
        manager=service instanceof WindowManager?(WindowManager)service:null;
    }
    private BluetoothNoticeWindow(WindowManager manager){this.manager=manager;}
    @Override public BluetoothConnectionNotice.WindowPort another(){return manager==null?null:new BluetoothNoticeWindow(manager);}
    /** Slides the card window to y; stays inside the right area. */
    @Override public void move(final View root,final int y){
        if(manager==null || root==null || owned!=root || y<0 || y+root.getHeight()>720)return;
        final WindowManager.LayoutParams p=(WindowManager.LayoutParams)root.getLayoutParams();
        if(p==null || p.y==y)return;
        android.animation.ValueAnimator a=android.animation.ValueAnimator.ofInt(p.y,y);a.setDuration(200);
        a.addUpdateListener(v->{if(owned!=root)return;p.y=(Integer)v.getAnimatedValue();
            try{manager.updateViewLayout(root,p);}catch(RuntimeException | LinkageError ignored){}});
        a.start();
    }
    @Override public boolean attach(View root){
        if(manager==null || root==null || owned!=null)return false;
        WindowManager.LayoutParams p=new WindowManager.LayoutParams(640,720,VEHICLE_OSD_TYPE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        p.gravity=Gravity.TOP|Gravity.LEFT;p.x=1280;p.y=0;p.setTitle("CustomSplitBluetoothNotice");
        try{manager.addView(root,p);owned=root;return true;}
        catch(RuntimeException | LinkageError failure){
            try{manager.removeViewImmediate(root);}catch(RuntimeException | LinkageError ignored){}
            return false;
        }
    }
    /** Card-sized touchable window; touches outside it reach the apps below. */
    @Override public boolean attachTouchable(View root,int x,int y,int width,int height){
        if(manager==null || root==null || owned!=null || width<=0 || height<=0
                || x<1280 || x+width>1920 || y<0 || y+height>720)return false;
        WindowManager.LayoutParams p=new WindowManager.LayoutParams(width,height,VEHICLE_OSD_TYPE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        p.gravity=Gravity.TOP|Gravity.LEFT;p.x=x;p.y=y;p.setTitle("CustomSplitStockNotice");
        try{manager.addView(root,p);owned=root;return true;}
        catch(RuntimeException | LinkageError failure){
            try{manager.removeViewImmediate(root);}catch(RuntimeException | LinkageError ignored){}
            return false;
        }
    }
    /** Card-sized window that never takes input (restyled stock OSD: the stock owner keeps dismissal). */
    boolean attachPassive(View root,int x,int y,int width,int height){
        if(manager==null || root==null || owned!=null || width<=0 || height<=0
                || x<1280 || x+width>1920 || y<0 || y+height>720)return false;
        WindowManager.LayoutParams p=new WindowManager.LayoutParams(width,height,VEHICLE_OSD_TYPE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        p.gravity=Gravity.TOP|Gravity.LEFT;p.x=x;p.y=y;p.setTitle("CustomSplitAirNotice");
        try{manager.addView(root,p);owned=root;return true;}
        catch(RuntimeException | LinkageError failure){
            try{manager.removeViewImmediate(root);}catch(RuntimeException | LinkageError ignored){}
            return false;
        }
    }
    @Override public void remove(View root){
        if(root==null || owned!=root || manager==null)return;
        owned=null;
        try{manager.removeViewImmediate(root);}catch(RuntimeException | LinkageError ignored){}
    }
}
