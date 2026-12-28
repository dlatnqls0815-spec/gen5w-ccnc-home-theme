package kr.blackr.split.hook;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import hmgapi.hook.ModContext;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * Port of upstream ccnc-theme-for-5w 1.0.4 EdgeHandle into the K8 split module.
 * Hides the stock SS_Button_Window triangle ImageButtons (alpha=0) and scrollBtnLayer,
 * replacing them with the auto-fading thin swipe bar using the stock touch listeners.
 */
final class PanelEdgeHandle {
    private Handler ui;
    private ModContext mod;
    private FrameLayout root;
    private View first, second;
    private float firstAlpha, secondAlpha;
    private Handle handle;
    private View scrollGuide;
    private float guideAlpha;
    private int originalX;
    private int scrollGuideId;
    private final int[] panelLoc = new int[2];
    private final ArrayList<View> scannedButtons = new ArrayList<View>(2);
    private final ArrayList<View> scannedPanels = new ArrayList<View>(2);
    // Wire values from NavBarService. Negative = legacy foreground fallback.
    static final int OFF=0, PREPARE=1, ENTER=2, HOLD=3, LEAVE=4, SHOWN=5;
    private int phase=SHOWN;
    private long start,duration;
    private float from;
    private boolean framePending, revealHandle, forceMaskButton;
    final PanelQuickHide quick=new PanelQuickHide();
    static int resolvePhase(int phase,boolean blocked,boolean priority,Boolean navFg,
                            long awayMs,long elapsed,long duration){
        if(blocked)return OFF;
        if(priority)return SHOWN;
        if(phase<0)return Boolean.FALSE.equals(navFg)?OFF:SHOWN;
        if(phase==HOLD || phase==LEAVE)return elapsed>=duration?OFF:phase;
        // A stale foreground poll must not override a new entry. A sustained foreign
        // foreground still wins if the service failed to detach.
        return awayMs>=1000L?OFF:phase;
    }
    static boolean shouldMaskButton(int homePhase,boolean blocked,boolean priority,int resolvedPhase){
        return resolvedPhase!=SHOWN || (!blocked && priority && homePhase==OFF);
    }
    static float alphaAt(int phase,long elapsed,long duration,float from){
        if(phase==OFF || phase==PREPARE)return 0f;
        if(phase==HOLD)return elapsed<duration?from:0f;
        if(phase==SHOWN)return 1f;
        float left=elapsed>=duration || duration<=0 ? 0f : 1f-(float)Math.max(0L,elapsed)/duration;
        return phase==LEAVE ? from*left*left : 1f-left*left;
    }
    private final MultiWindowMask buttonMasks=new MultiWindowMask(), panelMasks=new MultiWindowMask();

    // Mask every matching split window (including duplicates). Detaching the widget cover alone
    // reveals the factory panel. Don't toggle the car's saved split switch.
    static final class WindowMask {
        View view;
        private float alpha;
        private int added;
        void mask(View next,float factor,boolean block) {
            if(view!=null && view!=next){
                update(view,1f,false);
                view=null;
            }
            if(next!=null)update(next,factor,block);
        }
        private void update(View v,float factor,boolean block){
            if(!(v.getLayoutParams() instanceof WindowManager.LayoutParams))return;
            boolean attached=v.getWindowToken()!=null;
            if(!attached && view==null)return;
            WindowManager.LayoutParams p=(WindowManager.LayoutParams)v.getLayoutParams();
            int bit=WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            if(view==null){
                view=v;
                alpha=p.alpha;
                added=bit & ~p.flags;
            }
            float target=alpha*factor;
            int flags=block?p.flags|bit:p.flags & ~added;
            if(p.alpha==target && p.flags==flags)return;
            float oldAlpha=p.alpha;int oldFlags=p.flags;
            p.alpha=target;p.flags=flags;
            if(!attached)return; // Restore reused LayoutParams even after removeView.
            try{
                ((WindowManager)v.getContext().getSystemService(Context.WINDOW_SERVICE)).updateViewLayout(v,p);
            }catch(RuntimeException e){p.alpha=oldAlpha;p.flags=oldFlags;throw e;}
        }
    }
    static final class MultiWindowMask {
        private final ArrayList<WindowMask> items=new ArrayList<WindowMask>(2);
        void mask(List<View> targets,float factor,boolean block){
            if(targets==null || targets.isEmpty()){
                for(int i=items.size()-1;i>=0;i--){
                    try{items.get(i).mask(null,1f,false);}catch(RuntimeException ignored){}
                    items.remove(i);
                }
                return;
            }
            for(int i=items.size()-1;i>=0;i--){
                WindowMask m=items.get(i);
                if(m.view==null || !targets.contains(m.view)){
                    try{m.mask(null,1f,false);}catch(RuntimeException ignored){}
                    items.remove(i);
                }
            }
            for(int i=0;i<targets.size();i++){
                View v=targets.get(i);
                if(v==null)continue;
                WindowMask found=null;
                for(int j=0;j<items.size();j++){
                    if(items.get(j).view==v){found=items.get(j);break;}
                }
                if(found==null){found=new WindowMask();items.add(found);}
                try{found.mask(v,factor,block);}catch(RuntimeException ignored){}
            }
        }
    }
    // The cover is a child of the stock panel. Fade its window once, never the child too.
    private void applyFrame(long now){
        long elapsed=now-start;
        float a=alphaAt(phase,elapsed,duration,from);
        boolean block=phase==HOLD || phase==LEAVE || a<=0f;
        boolean restore=a==1f && !block;
        if(forceMaskButton)buttonMasks.mask(scannedButtons,0f,true);
        else buttonMasks.mask(restore?null:scannedButtons,a,block);
        panelMasks.mask(restore?null:scannedPanels,a,block);
        if(a>0f && quick.takeForced()){resend(scannedPanels);resend(scannedButtons);}
        if(!framePending && (phase==ENTER || phase==LEAVE) && elapsed<duration){
            framePending=true;
            android.view.Choreographer.getInstance().postFrameCallback(frame);
        }
    }
    private final android.view.Choreographer.FrameCallback frame=new android.view.Choreographer.FrameCallback(){
        public void doFrame(long nanos){
            framePending=false;
            // A stock window may be created or duplicated between PREPARE and the next 250 ms
            // discovery pass. Rescan when either bucket is empty or has a detached root.
            if(needsRescan(scannedButtons) || needsRescan(scannedPanels)){
                try{scanWindows(scannedButtons,scannedPanels);}catch(Exception ignored){}
            }
            applyFrame(nanos/1000000L);
        }
    };
    private final Runnable afterQuickHide=new Runnable(){public void run(){
        if(mod==null || !mod.enabled())unmask();
        else applyFrame(SystemClock.uptimeMillis());
    }};
    void startQuickHide(Context c,String action){quick.start(c,action,ui,afterQuickHide);}
    // The window manager still has alpha 0 from the direct hide while this side's copy never changed: send it once more.
    private static void resend(List<View> list){
        for(int i=0;i<list.size();i++){
            View v=list.get(i);
            if(v.getWindowToken()==null || !(v.getLayoutParams() instanceof WindowManager.LayoutParams))continue;
            try{((WindowManager)v.getContext().getSystemService(Context.WINDOW_SERVICE)).updateViewLayout(v,v.getLayoutParams());}
            catch(RuntimeException ignored){}
        }
    }
    private static boolean needsRescan(List<View> list){
        if(list.isEmpty())return true;
        for(int i=0;i<list.size();i++)if(list.get(i).getWindowToken()==null)return true;
        return false;
    }
    private void cancelFrame(){
        if(framePending)android.view.Choreographer.getInstance().removeFrameCallback(frame);
        framePending=false;
    }
    void transition(int next,long at,long ms,float initial){
        transition(next,at,ms,initial,false);
    }
    void transition(int next,long at,long ms,float initial,boolean maskButtonOnly){
        if(ui==null || mod==null || !mod.enabled())return;
        if(phase==next && start==at && duration==ms && from==initial && forceMaskButton==maskButtonOnly)return;
        cancelFrame();
        if(next==SHOWN && (phase==HOLD || phase==LEAVE) && handle!=null)handle.showWithWindow();
        phase=next;start=at;duration=ms;from=initial;forceMaskButton=maskButtonOnly;
        revealHandle=next==ENTER && SystemClock.uptimeMillis()-at<ms+250L;
        if((next==HOLD || next==LEAVE) && handle!=null)handle.cancelFade();
        // Already on the split UI thread. Mask before a cover release can expose stock.
        ui.removeCallbacks(scan);
        scan.run();
    }
    private void unmask(){
        cancelFrame();
        if(quick.release()){
            try{scanWindows(scannedButtons,scannedPanels);}catch(Exception ignored){}
            resend(scannedPanels);resend(scannedButtons);
        }
        phase=SHOWN;start=duration=0;from=0;revealHandle=false;forceMaskButton=false;
        scannedButtons.clear();scannedPanels.clear();
        buttonMasks.mask(null,1f,false);
        panelMasks.mask(null,1f,false);
    }
    private static Object wmgInstance;
    private static Field wmgViewsField;

    private final Runnable scan = new Runnable() {
        @Override public void run() {
            if (mod == null || !mod.enabled()) {
                unmask();
                remove();
                return;
            }
            try {
                scanWindows(scannedButtons, scannedPanels);
                View firstBtn = scannedButtons.isEmpty() ? null : scannedButtons.get(0);
                FrameLayout current = firstBtn instanceof FrameLayout ? (FrameLayout) firstBtn : null;
                View panel = scannedPanels.isEmpty() ? null : scannedPanels.get(0);
                quick.publish(scannedPanels, scannedButtons);
                applyFrame(SystemClock.uptimeMillis());
                if (current != root) {
                    remove();
                    if (current != null) install(current);
                }
                position(panel);
                if(revealHandle && handle!=null){
                    revealHandle=false;
                    handle.showWithWindow();
                }
                hideGuide(panel);
            } catch (Exception ignored) { }
            if (ui != null) ui.postDelayed(this, 250);
        }
    };

    void start(ModContext m) {
        mod = m;
        if (ui == null) ui = new Handler(Looper.getMainLooper());
        ui.removeCallbacks(scan);
        ui.post(scan);
    }

    void nudge() {
        if (ui == null || mod == null || !mod.enabled()) return;
        ui.removeCallbacks(scan);
        ui.post(scan);
    }

    void setEnabled(ModContext m, boolean enabled) {
        if (mod == null) mod = m;
        if (ui == null) return;
        ui.removeCallbacks(scan);
        if (enabled) ui.post(scan);
        else ui.post(new Runnable() { @Override public void run() { unmask();remove(); } });
    }

    private static void scanWindows(List<View> buttons, List<View> panels) throws Exception {
        buttons.clear();
        panels.clear();
        if (wmgViewsField == null) {
            Class<?> cls = Class.forName("android.view.WindowManagerGlobal");
            wmgInstance = cls.getMethod("getInstance").invoke(null);
            Field field = cls.getDeclaredField("mViews");
            field.setAccessible(true);
            wmgViewsField = field;
        }
        Object views = wmgViewsField.get(wmgInstance);
        int count = views instanceof List ? ((List<?>) views).size() : Array.getLength(views);
        for (int i = 0; i < count; i++) {
            Object item = views instanceof List ? ((List<?>) views).get(i) : Array.get(views, i);
            if (!(item instanceof View)) continue;
            View v = (View) item;
            ViewGroup.LayoutParams p = v.getLayoutParams();
            if (p instanceof WindowManager.LayoutParams) {
                WindowManager.LayoutParams w = (WindowManager.LayoutParams) p;
                CharSequence t = w.getTitle();
                if ("SS_Button_Window".contentEquals(t)) {
                    buttons.add(v);
                } else if ("com.mobis.splitscreen.right".contentEquals(t)
                        || (w.type == 2045 && v.getWidth() > 0)) {
                    panels.add(v);
                }
            }
        }
    }

    private void hideGuide(View panel) throws Exception {
        View candidate = null;
        if (panel != null) {
            if (scrollGuideId == 0) {
                scrollGuideId = panel.getResources().getIdentifier("scrollBtnLayer", "id", "com.mobis.splitscreen.right");
            }
            if (scrollGuideId != 0) candidate = panel.findViewById(scrollGuideId);
        }
        if (candidate != scrollGuide) {
            if (scrollGuide != null) scrollGuide.setAlpha(guideAlpha);
            scrollGuide = candidate;
            if (candidate != null) guideAlpha = candidate.getAlpha();
        }
        if (scrollGuide != null && scrollGuide.getAlpha() != 0f) scrollGuide.setAlpha(0f);
    }

    private void install(FrameLayout v) {
        if (v.getChildCount() != 2 || v.getWidth() != 80 || v.getHeight() != 192
                || !(v.getChildAt(0) instanceof ImageButton)
                || !(v.getChildAt(1) instanceof ImageButton)) return;
        root = v;
        first = v.getChildAt(0);
        second = v.getChildAt(1);
        firstAlpha = first.getAlpha();
        secondAlpha = second.getAlpha();
        int lpX = ((WindowManager.LayoutParams) v.getLayoutParams()).x;
        int state = Settings.System.getInt(v.getContext().getContentResolver(), "split_screen_status", -1);
        if (state == 1 && lpX < 1800) {
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            ((WindowManager) v.getContext().getSystemService(Context.WINDOW_SERVICE))
                    .getDefaultDisplay().getRealMetrics(dm);
            originalX = Math.max(0, dm.widthPixels - v.getWidth());
        } else {
            originalX = lpX;
        }
        first.setAlpha(0f);
        second.setAlpha(0f);
        handle = new Handle(v.getContext());
        v.addView(handle, new FrameLayout.LayoutParams(80, 192));
    }

    private void position(View panel) throws Exception {
        if (root == null || handle == null) return;
        if (first != null && first.getAlpha() != 0f) first.setAlpha(0f);
        if (second != null && second.getAlpha() != 0f) second.setAlpha(0f);
        int state = Settings.System.getInt(root.getContext().getContentResolver(), "split_screen_status", -1);
        if (state != 0 && state != 1) {
            handle.setVisibility(View.INVISIBLE);
            return;
        }
        handle.stateChanged(state);
        int x = originalX;
        if (state == 1) {
            if (panel == null || !panel.isShown() || panel.getWidth() <= 0) {
                handle.setVisibility(View.INVISIBLE);
                return;
            }
            panel.getLocationOnScreen(panelLoc);
            x = Math.max(0, panelLoc[0] - 80);
        }
        WindowManager.LayoutParams p = (WindowManager.LayoutParams) root.getLayoutParams();
        if (p.x != x) {
            p.x = x;
            ((WindowManager) root.getContext().getSystemService(Context.WINDOW_SERVICE)).updateViewLayout(root, p);
        }
        handle.setVisibility(View.VISIBLE);
    }

    private void remove() {
        if (scrollGuide != null) {
            scrollGuide.setAlpha(guideAlpha);
            scrollGuide = null;
        }
        if (root != null) {
            try {
                WindowManager.LayoutParams p = (WindowManager.LayoutParams) root.getLayoutParams();
                if (p.x != originalX) {
                    p.x = originalX;
                    ((WindowManager) root.getContext().getSystemService(Context.WINDOW_SERVICE)).updateViewLayout(root, p);
                }
            } catch (RuntimeException ignored) { }
        }
        if (handle != null) handle.cancelFade();
        if (root != null && handle != null) root.removeView(handle);
        if (first != null) first.setAlpha(firstAlpha);
        if (second != null) second.setAlpha(secondAlpha);
        root = null;
        handle = null;
        first = null;
        second = null;
    }

    private final class Handle extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF barRect = new RectF();
        private float x, y;
        private int pointer = -1;
        private int lastState = -1;
        private final Runnable hideBar = new Runnable() {
            @Override public void run() {
                animate().cancel();
                animate().alpha(0f).setDuration(220).start();
            }
        };

        Handle(Context c) {
            super(c);
            setContentDescription("오른쪽 창 열기 또는 닫기");
            setClickable(true);
            setAlpha(0f);
        }

        void cancelFade() {
            removeCallbacks(hideBar);
            animate().cancel();
        }

        void stateChanged(int state) {
            if (state != lastState) {
                lastState = state;
                if(phase==ENTER && SystemClock.uptimeMillis()-start<duration)showWithWindow();
                else showBar();
            }
        }

        void showWithWindow() {
            cancelFade();
            setAlpha(1f);
            postDelayed(hideBar,2000);
        }

        void showBar() {
            animate().cancel();
            animate().alpha(1f).setDuration(220).start();
            removeCallbacks(hideBar);
            postDelayed(hideBar, 2000);
        }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            paint.setColor(0xffb5b8ba);
            float cx = getWidth() * 0.88f;
            float top = getHeight() * 0.06f;
            float bottom = getHeight() * 0.94f;
            barRect.set(cx - 3f, top, cx + 3f, bottom);
            c.drawRoundRect(barRect, 3f, 3f, paint);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pointer = e.getPointerId(0);
                    x = e.getX();
                    y = e.getY();
                    showBar();
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_CANCEL:
                    pointer = -1;
                    showBar();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    return true;
                case MotionEvent.ACTION_UP:
                    if (pointer == e.getPointerId(0) && mod != null && mod.enabled()) {
                        float dx = e.getX() - x, dy = e.getY() - y;
                        int state = Settings.System.getInt(getContext().getContentResolver(), "split_screen_status", -1);
                        boolean swipe = Math.abs(dx) >= (state == 1 ? 36 : 24) && Math.abs(dx) > Math.abs(dy) * 1.5f
                                && ((state == 0 && dx < 0) || (state == 1 && dx > 0));
                        // K8 1.0.65: closing uses 36 px (64 px was too wide on the 80 px handle window).
                        if (swipe) { android.util.Log.i("K8Split", (state == 1 ? "close" : "open") + ": edge swipe"); stockPress(); }
                    }
                    pointer = -1;
                    showBar();
                    return true;
                default:
                    return true;
            }
        }

        private void stockPress() {
            View target = first != null && first.getVisibility() == View.VISIBLE ? first
                    : second != null && second.getVisibility() == View.VISIBLE ? second : null;
            if (target == null || !target.isShown()) return;
            long t = SystemClock.uptimeMillis();
            float px = target.getWidth() / 2f, py = target.getHeight() / 2f;
            MotionEvent down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, px, py, 0);
            MotionEvent up = MotionEvent.obtain(t, t + 30, MotionEvent.ACTION_UP, px, py, 0);
            try {
                target.dispatchTouchEvent(down);
                target.dispatchTouchEvent(up);
            } finally {
                down.recycle();
                up.recycle();
            }
        }
    }
}
