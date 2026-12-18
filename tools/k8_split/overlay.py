"""Build the Blackr panel from pinned Java inputs. Never hook display policy."""
from pathlib import Path
import hashlib
import re

HERE = Path(__file__).resolve().parent
PRIVATE = HERE.parents[1]/'private'
SPLIT = PRIVATE/'blackr-split'
THEME = PRIVATE/'blackr-theme'
HOOK = SPLIT/'hook/src/kr/blackr/split/hook'
SOURCE_HASH = 'e4c12bc818cdb8b4a7c775f82f6e30424efb9713833a39dc4f8b6698b63dd7c0'


def edited(src, folder, replacements):
    code = src.read_text(encoding='utf8')
    for before, after in replacements:
        if code.count(before) != 1:
            raise ValueError('unrecognized ' + src.name + ': ' + before)
        code = code.replace(before, after)
    target = folder/src.name
    target.write_text(code,encoding='utf8')
    return target


def cover(folder):
    # CLEAR is confined to the original panel window. Keep upstream INSET=12 on all sides (no PanelClock).
    return edited(HOOK/'StockPanelCover.java', folder, [
        ('cover = next;', '''cover = next;
            next.slide(54f,0f,190);'''),
        ('if (close) listener.close();','if (close) slideOut();'),
        ('void cancelGesture() {', '''private boolean exiting;
        private final Runnable finishExit=new Runnable(){public void run(){
            if(getParent()!=null && isShown())listener.close();
            exiting=false;
            clearAnimation();
        }};
        // Move the drawing, keeping the full input region in place.
        void slide(float from,float to,int ms){
            android.view.animation.TranslateAnimation motion=
                new android.view.animation.TranslateAnimation(from,to,0,0);
            motion.setDuration(ms);
            motion.setInterpolator(new android.view.animation.DecelerateInterpolator());
            startAnimation(motion);
        }
        void slideOut(){
            if(exiting)return;
            exiting=true;
            slide(0,54f,140);
            postDelayed(finishExit,150);
        }
        void cancelGesture() {'''),
        ('boolean handled = super.dispatchTouchEvent(event);',
         'if(!exiting)super.dispatchTouchEvent(event);'),
        ('return handled;', 'return true;'),
        ('view.cancelGesture();','''view.removeCallbacks(view.finishExit);
            view.clearAnimation();view.cancelGesture();'''),
        # 1.0.51(K8 home 1.0.89): 홈 사이드 공조바(오른쪽 94px) 앞에서 카드가 끝나게 오른쪽만 줄인다(깃허브 rail_width 방식).
        # 1.0.52(K8 home 1.0.91): 매 프레임 640x626 clipPath+EVEN_ODD CLEAR 제거 → hardware clipRect + 4개 직사각형 + 28x28 모서리 4개로 128배 경량화.
        ('clearEdge.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));',
         '''clearEdge.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
            clearRect.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));'''),
        ('setClickable(true);', '''setClickable(true);
            rail=railFromHome(root.getContext());'''),
        ('public void setWarmerDimmed(boolean dimmed) {',
         '''public void refreshRail() {
        if (cover != null) cover.checkRailOwner();
    }
    public void setWarmerDimmed(boolean dimmed) {'''),
        ('private final android.graphics.Path outline = new android.graphics.Path();\n        private static final int INSET=12;\n        private boolean rounded;\n        private final android.graphics.Path outside=new android.graphics.Path();\n        private final android.graphics.Paint clearEdge=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);',
         '''private final android.graphics.Path cTL=new android.graphics.Path(),cTR=new android.graphics.Path(),cBR=new android.graphics.Path(),cBL=new android.graphics.Path();
        private final android.graphics.Paint clearRect=new android.graphics.Paint();
        private int cL,cT,cR,cB;
        private static final int INSET=12;
        private int rail,railPid;
        private static final String RAIL_ACTION="io.github.k8home.SIDE_CLIMATE_RAIL";
        private android.content.BroadcastReceiver railReceiver;
        private boolean isHomeInstalled(android.content.Context c){
            try{c.getPackageManager().getPackageInfo("io.github.k8home",0);return true;}
            catch(Exception missing){return false;}
        }
        private int resolveRail(android.content.Context c,android.content.Intent i){
            if(i==null){railPid=0;return 0;}
            int r=Math.max(0,Math.min(200,i.getIntExtra("rail",0)));
            int p=i.getIntExtra("pid",0);
            railPid=p;
            if(r<=0)return 0;
            if(p>0)return new java.io.File("/proc/"+p).isDirectory()?r:0;
            return isHomeInstalled(c)?r:0;
        }
        private int railFromHome(android.content.Context c){
            try{
                android.content.Intent last=c.getApplicationContext().registerReceiver(null,new android.content.IntentFilter(RAIL_ACTION));
                return resolveRail(c,last);
            }catch(RuntimeException e){railPid=0;return 0;}
        }
        void checkRailOwner(){
            if(rail<=0)return;
            boolean alive=railPid>0?new java.io.File("/proc/"+railPid).isDirectory():isHomeInstalled(getContext());
            if(!alive){rail=0;railPid=0;applyInset();}
        }
        private void applyInset(){
            int inset = rounded ? INSET : 0;
            setPadding(inset,inset,inset+rail,inset);
            updateOutline(getWidth(),getHeight());
            invalidate();
        }
        @Override protected void onAttachedToWindow(){
            super.onAttachedToWindow();
            if(railReceiver!=null)return;
            railReceiver=new android.content.BroadcastReceiver(){public void onReceive(android.content.Context c,android.content.Intent i){
                int next=resolveRail(c,i);
                if(next!=rail){rail=next;applyInset();}
            }};
            try{
                android.content.Intent last=getContext().getApplicationContext().registerReceiver(railReceiver,new android.content.IntentFilter(RAIL_ACTION));
                int next=resolveRail(getContext(),last);
                if(next!=rail){rail=next;applyInset();}
            }catch(RuntimeException e){railReceiver=null;}
        }
        private boolean rounded;
        private final android.graphics.Paint clearEdge=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);'''),
        ('''            int inset = rounded ? INSET : 0;
            setPadding(inset,inset,inset,inset);
            updateOutline(getWidth(),getHeight());
            invalidate();''', '''            applyInset();'''),
        ('''        private void updateOutline(int w,int h) {
            outline.reset();
            if (rounded && w > 2*INSET && h > 2*INSET) {
                outline.addRoundRect(new android.graphics.RectF(INSET, INSET, w-INSET, h-INSET),
                        28, 28, android.graphics.Path.Direction.CW);
            } else {
                outline.addRect(0,0,w,h,android.graphics.Path.Direction.CW);
            }
            outside.reset();
            outside.setFillType(android.graphics.Path.FillType.EVEN_ODD);
            outside.addRect(0,0,w,h,android.graphics.Path.Direction.CW);
            outside.addPath(outline);
        }
        @Override public void draw(android.graphics.Canvas canvas) {
            canvas.drawPath(outside,clearEdge);
            int save=canvas.save();
            canvas.clipPath(outline);
            super.draw(canvas);
            if (warmerDimmed) canvas.drawColor(0x99000000);
            canvas.restoreToCount(save);
        }''', '''        private void updateOutline(int w,int h) {
            cTL.reset();cTR.reset();cBR.reset();cBL.reset();
            if (rounded && w > 2*INSET+rail && h > 2*INSET) {
                cL=INSET;cT=INSET;cR=w-INSET-rail;cB=h-INSET;
                float r=28f;
                cTL.moveTo(cL,cT);cTL.lineTo(cL+r,cT);cTL.arcTo(new android.graphics.RectF(cL,cT,cL+2*r,cT+2*r),270f,-90f,false);cTL.close();
                cTR.moveTo(cR,cT);cTR.lineTo(cR,cT+r);cTR.arcTo(new android.graphics.RectF(cR-2*r,cT,cR,cT+2*r),0f,-90f,false);cTR.close();
                cBR.moveTo(cR,cB);cBR.lineTo(cR-r,cB);cBR.arcTo(new android.graphics.RectF(cR-2*r,cB-2*r,cR,cB),90f,-90f,false);cBR.close();
                cBL.moveTo(cL,cB);cBL.lineTo(cL,cB-r);cBL.arcTo(new android.graphics.RectF(cL,cB-2*r,cL+2*r,cB),180f,-90f,false);cBL.close();
            } else {
                cL=0;cT=0;cR=Math.max(0,w-rail);cB=h;
            }
        }
        @Override public void draw(android.graphics.Canvas canvas) {
            int w=getWidth(),h=getHeight();
            int save=canvas.save();
            canvas.clipRect(cL,cT,cR,cB);
            super.draw(canvas);
            if (warmerDimmed) canvas.drawColor(0x99000000);
            canvas.restoreToCount(save);
            if(cL>0)canvas.drawRect(0,0,cL,h,clearRect);
            if(cR<w)canvas.drawRect(cR,0,w,h,clearRect);
            if(cT>0)canvas.drawRect(cL,0,cR,cT,clearRect);
            if(cB<h)canvas.drawRect(cL,cB,cR,h,clearRect);
            if(!cTL.isEmpty()){
                canvas.drawPath(cTL,clearEdge);
                canvas.drawPath(cTR,clearEdge);
                canvas.drawPath(cBR,clearEdge);
                canvas.drawPath(cBL,clearEdge);
            }
        }'''),
        ('''            cancelGesture(); super.onDetachedFromWindow();''', '''            if(railReceiver!=null){
                try{getContext().getApplicationContext().unregisterReceiver(railReceiver);}catch(RuntimeException ignored){}
                railReceiver=null;
            }
            cancelGesture(); super.onDetachedFromWindow();'''),
    ])


def lease(folder):
    return edited(HOOK/'PanelHeightLease.java', folder, [
        ('p.x!=1276', 'p.x!=1280'),
        ('p.width!=644','p.width!=640'),
        ('target.getWidth()!=644','target.getWidth()!=640'),
        ('WindowManager.LayoutParams old=', '''if((p.gravity & android.view.Gravity.HORIZONTAL_GRAVITY_MASK)!=android.view.Gravity.LEFT)return false;
        android.view.Display d = wm.getDefaultDisplay();
        android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
        d.getRealMetrics(metrics);
        if(d.getDisplayId()!=0 || metrics.widthPixels!=1920 || metrics.heightPixels!=720 ||
                metrics.densityDpi!=240)return false;
        // K8: the stock panel's in-process title is empty (window list shows the package).
        CharSequence title=p.getTitle();
        if(title!=null && title.length()>0 && !"com.mobis.splitscreen.right".contentEquals(title))return false;
        WindowManager.LayoutParams old='''),
        # K8: keep the stock 1280/640 slot; stop above the K8 home bar (720-94).
        ('static final int BAR_TOP = 635;', 'static final int BAR_TOP = 626;'),
        ('// Restore only the height we own, preserving newer stock changes to all other fields.',
         '// Restore only fields still matching the geometry we supplied.'),
        ('if(now.type!=ours.type||now.height!=ours.height)', 'if(now.type!=ours.type || !ours.getTitle().equals(now.getTitle()))'),
        ('restored.height=saved.height;', '''if(now.height==ours.height)restored.height=saved.height;
        if(now.x==ours.x)restored.x=saved.x;
        if(now.width==ours.width)restored.width=saved.width;''')
    ])


def entry(folder):
    # Acknowledgement from the original bar requires a preserved 1920 viewport.
    # Give it time to arrive, then restore the original window on mismatch.
    return edited(HOOK/'StockPanelEntry.java', folder, [
        # K8 1.0.56: stock voice recognition restyled (VoiceSkin from new-gen-theme-for-5w, author's permission).
        # Hooked in the zygote like upstream (the voice app's own appLoaded sometimes came too late).
        ('''    @Override public void appLoaded(ModContext m, LoadedApp app) {
        if(app==null)return;''', '''    @Override public void zygoteInit(ModContext m) {
        VoiceSkin.install(m,null);
        // K8 1.0.59: stock volume toast replaced by the new-gen-theme panel (system_server, MicomVolumePanel).
        new VolumePanelHook(m).install();
    }
    @Override public void appLoaded(ModContext m, LoadedApp app) {
        if(app==null)return;
        // K8 1.0.58: stock notices relayed to the new-gen-theme banner (K8NoticeBridge); every posting app.
        if("com.daudio.app.dipo".equals(app.packageName)||"com.hkmc.telematics.service.apps.climate".equals(app.packageName)
                ||"com.android.vehiclesettings".equals(app.packageName)||"com.android.btsettings".equals(app.packageName)
                ||"com.daudio.app.dvrs".equals(app.packageName)||"com.google.android.projection.sink".equals(app.packageName)
                ||VoiceSkin.PACKAGE.equals(app.packageName)||"com.hkmc.bluetooth".equals(app.packageName))
            K8NoticeBridge.relay(m,app);
        if(VoiceSkin.PACKAGE.equals(app.packageName)){
            VoiceSkin.install(m,app);
            return;
        }
        // K8 1.0.57: stock popups held back at the source (K8PopupGuard, upstream UniversalEntry hooks).
        if("com.daudio.app.dipo".equals(app.packageName)){K8PopupGuard.dipo(m,app);return;}
        if("com.android.systemui".equals(app.packageName)){K8PopupGuard.systemUi(m,app);return;}
        if("com.mobis.splitscreen.right".equals(app.packageName)){K8PopupGuard.split(m,app);K8NoticeBridge.split(m,app);}'''),
        ('private View reservedRoot;', '''private View reservedRoot;
    private View rejectedRoot;
    private long lastFullBar, widgetWaiting;
    private boolean mapReady,cameraRegistered;
    private static final String MAP_CHECK="io.github.k8home.CHECK_MAP_LAYOUT";
    private static final String MAP_READY="io.github.k8home.MAP_LAYOUT_READY";
    private static final String NAVI_DAYNIGHT="com.mnsoft.navi.action.DAYNIGHT_CHANGED";
    private int naviNight=-1;
    private long requestedLayout,confirmedLayout,firstLayoutCheck;
    private boolean mapLayoutReady(int state,boolean priority){
        if(!mapReady || restore.blocked() || priority){
            firstLayoutCheck=confirmedLayout=requestedLayout=0;
            return false;
        }
        return true;
    }
    private final PanelRestore restore=new PanelRestore();
    private android.content.SharedPreferences pages(){
        return context.getSharedPreferences("custom_split_pages",0);
    }
    private void saveOpen(){
        if(pages().getBoolean("k8_open",false)!=restore.saved())
            pages().edit().putBoolean("k8_open",restore.saved()).apply();
    }
    private final android.content.BroadcastReceiver cameraReceiver=new android.content.BroadcastReceiver(){
        public void onReceive(android.content.Context c,android.content.Intent i){
            if(NAVI_DAYNIGHT.equals(i.getAction())){
                android.os.Bundle ex=i.getExtras();
                Object raw=ex==null?null:ex.get("daynight_status");
                if(raw!=null){
                    String s=String.valueOf(raw).trim().toLowerCase(java.util.Locale.ROOT);
                    int next=("true".equals(s)||"2".equals(s))?1:("false".equals(s)||"1".equals(s)||"0".equals(s))?0:-1;
                    if(next>=0 && next!=naviNight){
                        naviNight=next;
                        boolean nextLight=naviNight==0;
                        if(nextLight!=lightTheme){lightTheme=nextLight;detach();}
                    }
                }
                return;
            }
            if(MAP_READY.equals(i.getAction())){
                if(requestedLayout>0 && i.getLongExtra("request",-1)==requestedLayout)
                    confirmedLayout=requestedLayout;
                return;
            }
            if(restore.camera(SystemClock.elapsedRealtime(),i.getLongExtra("time",-1),
                    i.getBooleanExtra("known",false),i.getBooleanExtra("visible",false))){
                firstLayoutCheck=requestedLayout=confirmedLayout=0;detach();
            }
        }
    };
    private void setCameraReceiver(boolean enabled){
        if(context==null || enabled==cameraRegistered)return;
        try{
            if(enabled){
                android.content.IntentFilter events=new android.content.IntentFilter(
                    "dev.blackr.ccnc.shortcuts.CAMERA_VISIBILITY");
                events.addAction(MAP_READY);
                events.addAction(NAVI_DAYNIGHT);
                context.registerReceiver(cameraReceiver,events,null,ui);
            }
            else context.unregisterReceiver(cameraReceiver);
            cameraRegistered=enabled;
        }catch(RuntimeException ignored){}
    }
    private void manualClose(){
        if(restore.blocked())return;
        if(Settings.System.getInt(context.getContentResolver(),"split_screen_status",-1)==1 && stockClose()){
            restore.close();saveOpen();
        }
    }'''),
        ('if(pickerHost==null)pickerHost=', 'edgeHandle.start(m);setCameraReceiver(m.enabled());if(pickerHost==null)pickerHost='),
        ('void onEnabled(ModContext m, boolean enabled) {',
         'void onEnabled(ModContext m, boolean enabled) { edgeHandle.setEnabled(m, enabled); setCameraReceiver(enabled);'),
        ('warmerShowing=warmer;', '''mapReady=top!=null && "com.mnsoft.navi.NaviApp".equals(top.getClassName());
            restore.foreground(top!=null && "com.hkmc.system.app.rearcamera".equals(top.getPackageName()),top!=null);
            warmerShowing=warmer;'''),
        ('isNewBoot=newBoot.booleanValue();','''isNewBoot=newBoot.booleanValue();
                restore.begin(isNewBoot,pages().getBoolean("k8_open",false));'''),
        ('if (mod == null || !mod.enabled() || !active || callGuard == null',
         'if (restore.blocked() || mod == null || !mod.enabled() || !active || callGuard == null'),
        ('if(wanted && climateHostReady', 'if(!restore.blocked() && wanted && climateHostReady'),
        ('if(Settings.System.getInt(context.getContentResolver(),"split_screen_status",-1)==1)stockClose();',
         'manualClose();'),
        ('public void close() { stockClose(); }','public void close() { manualClose(); }'),
        ('if(incoming&&state==0', '''boolean priority=incoming || activePhone || climateRequest!=0 || warmerShowing;
                if(restore.sample(SystemClock.elapsedRealtime(),state,
                    mapLayoutReady(state,priority),priority)){
                    // The stock handle toggles. Never toggle an already-open panel.
                    if(Settings.System.getInt(context.getContentResolver(),"split_screen_status",-1)==0)
                        stockClose();
                }
                if(bootStateReady)saveOpen();
                if(incoming&&state==0'''),
        ('(bootStateReady&&closePolicy.onBoot(isNewBoot,open,false)) || ', ''),
        ('public void onStatus(String value) { status.setText(value);',
         '''public void onStatus(String value) {
                if(value.isEmpty())widgetWaiting=0;
                else if(widgetWaiting==0)widgetWaiting=SystemClock.elapsedRealtime();
                status.setText(value);'''),
        ('private void detach() {', 'private void detach() { widgetWaiting=0;'),
        ('updateReservation(root);', '''if(widgetWaiting!=0 && !displayingPhone && !displayingClimate &&
                            SystemClock.elapsedRealtime()-widgetWaiting>=4000L){
                        rejectedRoot=root;detach();ui.postDelayed(this,250);return;
                    }
                    updateReservation(root);
                    if(parent==null){ui.postDelayed(this,250);return;}'''),
        ('if (state != 1 || root == null', '''if (state != 1 || root == null) rejectedRoot=null;
                if (state != 1 || root == null || root==rejectedRoot'''),
        ('if(!themeEnabled||!mediaBottom||cover.showingStock())', '''if(cover.showingStock()||!Boolean.TRUE.equals(navigationForeground))'''),
        ('if(heightLease.acquire(root,PanelHeightLease.BAR_TOP))reservedRoot=root;return;',
         '''if(heightLease.acquire(root,PanelHeightLease.BAR_TOP)){
            reservedRoot=root;
        }else{rejectedRoot=root;detach();}return;'''),
        ('location[0]==1276','location[0]==1280'),
        ('root.getWidth()==644','root.getWidth()==640'),
        ('if(safe!=geometrySafe)', '''safe=safe && parent!=null && parent.getWidth()==640 && parent.getHeight()==PanelHeightLease.BAR_TOP;
        if(safe){parent.getLocationOnScreen(location);safe=location[0]==1280 && location[1]==0;}
        if(safe!=geometrySafe)gate("geometry safe="+safe+" parent="+(parent==null?"null":parent.getWidth()+"x"+parent.getHeight())+" root="+leaseInfo(root));
        if(safe!=geometrySafe)'''),
        # K8 diagnostics: log once per change which condition keeps the stock panel.
        ('private final PanelRestore restore=new PanelRestore();', '''private final PanelRestore restore=new PanelRestore();
    private final PanelEdgeHandle edgeHandle=new PanelEdgeHandle();
    private String k8Gate="";
    private void gate(String g){if(!g.equals(k8Gate)){k8Gate=g;android.util.Log.i("K8Split","gate "+g);}}
    private static String leaseInfo(View r){
        if(r==null)return "null";
        ViewGroup.LayoutParams p=r.getLayoutParams();
        if(!(p instanceof WindowManager.LayoutParams))return "no-lp";
        WindowManager.LayoutParams w=(WindowManager.LayoutParams)p;
        return w.type+" "+w.x+","+w.y+" "+w.width+"x"+w.height+" g"+w.gravity+" view "+r.getWidth()+"x"+r.getHeight()+" "+w.getTitle();
    }'''),
        ('ui.removeCallbacks(scan); ui.post(scan);', 'gate("loaded");ui.removeCallbacks(scan); ui.post(scan);'),
        ('''                detach();
            } else {
                View root = window(''', '''                gate(restore.blocked()?"camera":mod==null?"no-mod":!mod.enabled()?"mod-off":!active?"inactive"
                    :callGuard==null?"no-guard":callGuard.stockRequired()?"call":"stale-config");
                detach();
            } else {
                View root = window('''),
        ('if(close){stockClose();detach();ui.postDelayed(this,250);return;}',
         'if(close){gate("policy-close");stockClose();detach();ui.postDelayed(this,250);return;}'),
        (' || candidate.getHeight() <= 0) detach();', ''' || candidate.getHeight() <= 0) {
                    gate(state!=1?"closed "+state:root==null?"no-window":root==rejectedRoot?"rejected"
                        :"panel-view "+leaseInfo(root));
                    detach();
                }'''),
        ('SystemClock.elapsedRealtime()-widgetWaiting>=4000L){', 'SystemClock.elapsedRealtime()-widgetWaiting>=4000L){gate("widget-timeout");'),
        ('if(parent==null){ui.postDelayed(this,250);return;}', '''if(parent==null){gate("attach-failed");ui.postDelayed(this,250);return;}
                    gate("attached safe="+geometrySafe+" bar="+themeBarVisible);'''),
        ('boolean nextLight=(context.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_NO;',
         'boolean uiLight=(context.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_NO; boolean nextLight=naviNight>=0?(naviNight==0):uiLight;'),
        ('layout.setBackgroundColor(lightTheme ? 0xff45545f : 0xff20242b);',
         'layout.setBackgroundColor(lightTheme ? 0xff686765 : 0xff1b1a1b);'),
        ('status.setVisibility(View.GONE); layout.addView(status, new LinearLayout.LayoutParams(-1, 40));',
         'status.setVisibility(View.GONE);'),
        ('surface.addView(title,new FrameLayout.LayoutParams(-1,48,Gravity.TOP));',
         'surface.addView(title,new FrameLayout.LayoutParams(-1,48,Gravity.TOP));surface.addView(status,new FrameLayout.LayoutParams(-1,40,Gravity.TOP));'),
        ('''                indicator.removeAllViews();
                for (int i=1;i<=count;i++) { View dot=new View(context);
                    android.graphics.drawable.GradientDrawable circle=new android.graphics.drawable.GradientDrawable();
                    circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                    circle.setColor(i==current?(lightTheme?0xff007e70:0xff7fe4d0):(lightTheme?0xff93a4a6:0xff657680));
                    dot.setBackground(circle);
                    LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(6,6);size.setMargins(0,7,0,7);
                    indicator.addView(dot,size); }''',
         '''                int onCol=lightTheme?0xff007e70:0xff7fe4d0,offCol=lightTheme?0xff93a4a6:0xff657680;
                if(indicator.getChildCount()!=count){
                    indicator.removeAllViews();
                    for(int i=1;i<=count;i++){
                        View dot=new View(context);
                        android.graphics.drawable.GradientDrawable circle=new android.graphics.drawable.GradientDrawable();
                        circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                        circle.setColor(i==current?onCol:offCol);
                        dot.setBackground(circle);
                        LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(6,6);size.setMargins(0,7,0,7);
                        indicator.addView(dot,size);
                    }
                }else{
                    for(int i=0;i<count;i++){
                        android.graphics.drawable.Drawable bg=indicator.getChildAt(i).getBackground();
                        if(bg instanceof android.graphics.drawable.GradientDrawable)
                            ((android.graphics.drawable.GradientDrawable)bg).setColor((i+1)==current?onCol:offCol);
                    }
                }'''),
        ('cover.setWarmerDimmed(warmerShowing);', 'cover.setWarmerDimmed(warmerShowing);cover.refreshRail();'),
        ('}else{rejectedRoot=root;detach();}return;', '}else{gate("lease "+leaseInfo(root));rejectedRoot=root;detach();}return;'),
    ])


def cards(folder):
    base = SPLIT/'app/src/kr/blackr/split'
    # K8 card is 616 x 602 (stock 640 slot, upstream INSET=12): behaviour fixes + navbar day/night background sync.
    media = edited(base/'media/MediaCard.java', folder, [
        ('setBackgroundColor(light?0xff45545f:0xff20242b);',
         'setBackgroundColor(light?0xff686765:0xff1b1a1b);'),
        ('public void setSourceMode(int mode,boolean avOff)', '''private int sourceId=Integer.MIN_VALUE;
 private long lastValidTime;
 public void setSourceMode(int mode,boolean avOff)'''),
        ('if (nextSource == source) return;', 'if (nextSource == source && mode==sourceId) return;'),
        ('if(source==Source.OFF || avOff)clear();','sourceId=mode;clear();'),
        ('artRevision++; panelImage=null;', 'lastValidTime=0;artRevision++; panelImage=null;'),
        ('elapsed.setText(clock(positionMs));', '''long now=android.os.SystemClock.uptimeMillis();
  if(durationMs<=0 || positionMs<0 || positionMs>durationMs){
   if(lastValidTime!=0 && now-lastValidTime<1500)return;
   positionMs=durationMs=-1;
  }else lastValidTime=now;
  elapsed.setText(clock(positionMs));''')
    ])
    climate = edited(base/'climate/ClimateCard.java', folder, [
        ('setBackgroundColor(light ? 0xff45545f : 0xff20242b);',
         'setBackgroundColor(light ? 0xff686765 : 0xff1b1a1b);'),
        ('int background = light?0xff50616d:0xff354651;',
         'int background = light?0xff525150:0xff2f2e2d;'),
        ('paint.setColor(isPressed()?0xff283840:background);',
         'paint.setColor(isPressed()?0xff3c3b3a:background);'),
        # 1.0.54: 602px 카드에서 뒷좌석 통풍까지 5줄 + 연결 중 문구가 모두 표시될 때 세로 21~53px 잘림 방지(합계 587px <= 602px).
        ('addView(title, new LayoutParams(-1, 102));',
         'addView(title, new LayoutParams(-1, 84));'),
        ('LayoutParams p=new LayoutParams(0,76,1-2*side);p.setMargins(0,6,0,6);cell.addView(tile,p);',
         'LayoutParams p=new LayoutParams(0,70,1-2*side);p.setMargins(0,4,0,4);cell.addView(tile,p);'),
    ])
    phone = edited(base/'phone/PhoneCard.java', folder, [
        ('setBackgroundColor(light?0xfff5f2f0:0xff20242b);',
         'setBackgroundColor(light?0xfff5f2f0:0xff1b1a1b);'),
    ])
    return [media, climate, phone]


def addon_session(folder):
    base = SPLIT/'app/src/kr/blackr/split'
    return edited(base/'addons/AddonSession.java', folder, [
        ('''            if(!context.getPackageName().equals(views.getPackage()) && !"kr.blackr.customsplit".equals(views.getPackage())){
                View page=host.getChildAt(0);
                page.setBackgroundColor(android.graphics.Color.TRANSPARENT);
                // The parent already measures to the visible panel bounds.
                page.setPadding(0,0,0,0);
            }''',
         '''            if(!context.getPackageName().equals(views.getPackage())){
                View page=host.getChildAt(0);
                page.setBackgroundColor(android.graphics.Color.TRANSPARENT);
                if(!"kr.blackr.customsplit".equals(views.getPackage())) page.setPadding(0,0,0,0);
            }'''),
    ])


def page_swipe(folder):
    # 1.0.52: 드래그·전환 중 하드웨어 레이어(GPU 텍스처 이동) + DecelerateInterpolator(180ms)로 부드러운 전환.
    base = SPLIT/'app/src/kr/blackr/split'
    return edited(base/'addons/PageSwipeFrame.java', folder, [
        ('private final float slop; private OnPage listener;private float x,y;private int pointer=-1;private boolean intercept;',
         '''private final float slop; private OnPage listener;private float x,y;private int pointer=-1;private boolean intercept;
    private final android.view.animation.DecelerateInterpolator decel=new android.view.animation.DecelerateInterpolator(1.5f);
    private void setDragLayer(android.view.View v,boolean on){
        if(v==null)return;
        int want=(on && isHardwareAccelerated())?android.view.View.LAYER_TYPE_HARDWARE:android.view.View.LAYER_TYPE_NONE;
        if(v.getLayerType()!=want)v.setLayerType(want,null);
    }'''),
        ('private void drag(float dy){if(getChildCount()>0){android.view.View child=getChildAt(0);child.animate().cancel();child.setTranslationY(Math.max(-getHeight(),Math.min(getHeight(),dy)));}}',
         '''private void drag(float dy){if(getChildCount()>0){android.view.View child=getChildAt(0);child.animate().cancel();setDragLayer(child,true);child.setTranslationY(Math.max(-getHeight(),Math.min(getHeight(),dy)));}}'''),
        ('if(e.getActionMasked()==MotionEvent.ACTION_UP){int i=e.findPointerIndex(pointer);float dy=i>=0?e.getY(i)-y:0;boolean changed=listener!=null&&Math.abs(dy)>=slop&&listener.onMove(dy<0?1:-1);android.view.View child=getChildCount()>0?getChildAt(0):null;if(child!=null){child.animate().cancel();if(changed)child.setTranslationY(dy<0?Math.max(1,getHeight()) : -Math.max(1,getHeight()));child.animate().translationY(0).setDuration(220).start();}pointer=-1;intercept=false;return true;}',
         '''if(e.getActionMasked()==MotionEvent.ACTION_UP){int i=e.findPointerIndex(pointer);float dy=i>=0?e.getY(i)-y:0;boolean changed=listener!=null&&Math.abs(dy)>=slop&&listener.onMove(dy<0?1:-1);final android.view.View child=getChildCount()>0?getChildAt(0):null;if(child!=null){child.animate().cancel();setDragLayer(child,true);if(changed){float startY=Math.max(1f,getHeight()*0.55f);child.setTranslationY(dy<0?startY:-startY);}child.animate().translationY(0f).setDuration(180).setInterpolator(decel).withEndAction(new Runnable(){public void run(){setDragLayer(child,false);}}).start();}pointer=-1;intercept=false;return true;}'''),
        ('if(e.getActionMasked()==MotionEvent.ACTION_CANCEL||e.getActionMasked()==MotionEvent.ACTION_POINTER_DOWN){if(getChildCount()>0)getChildAt(0).animate().translationY(0).setDuration(160).start();pointer=-1;intercept=false;return true;}',
         '''if(e.getActionMasked()==MotionEvent.ACTION_CANCEL||e.getActionMasked()==MotionEvent.ACTION_POINTER_DOWN){if(getChildCount()>0){final android.view.View child=getChildAt(0);child.animate().translationY(0f).setDuration(150).setInterpolator(decel).withEndAction(new Runnable(){public void run(){setDragLayer(child,false);}}).start();}pointer=-1;intercept=false;return true;}'''),
    ])


def addon_pager(folder):
    # 1.0.52: PageSwipeFrame 이중 애니메이션 충돌 제거 + "연결 중" 350ms 유예로 빠른 위젯 전환 시 깜빡임·레이아웃 점프 제거.
    base = SPLIT/'app/src/kr/blackr/split'
    return edited(base/'addons/AddonPager.java', folder, [
        ('private Runnable retry;private int generation,retries;',
         'private Runnable retry,connectingStatus;private int generation,retries;'),
        ('''        retries=0;
        index=next;
        show();
        int height=host.getHeight();
        if(height>0){
            host.setTranslationY(delta>0 ? height : -height);
            host.animate().translationY(0f).setDuration(220).start();
        }''',
         '''        boolean fromDrag=host.getTranslationY()!=0f;
        retries=0;
        index=next;
        show();
        if(!fromDrag){
            int height=host.getHeight();
            if(height>0){
                host.setTranslationY(delta>0 ? height*0.55f : -height*0.55f);
                host.animate().translationY(0f).setDuration(180).setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f)).start();
            }
        }'''),
        ('''        AddonDiscovery.Addon a=pages.get(index);listener.onPage(index+1,pageCount(),a.showTitle ? a.title : "");listener.onStatus("연결 중");
        final int attempt=generation;
        session=new AddonSession(context,a,host,new AddonSession.Listener(){public void onStatus(String value){
            if(!visible||attempt!=generation)return;
            listener.onStatus(value);
            if(value.isEmpty()){retries=0;cancelRetry();}
            else if(!"연결 중".equals(value))scheduleRetry(attempt);
        }});''',
         '''        AddonDiscovery.Addon a=pages.get(index);listener.onPage(index+1,pageCount(),a.showTitle ? a.title : "");listener.onStatus("");
        final int attempt=generation;
        connectingStatus=new Runnable(){public void run(){connectingStatus=null;if(visible&&attempt==generation&&session!=null)listener.onStatus("연결 중");}};
        ui.postDelayed(connectingStatus,350L);
        session=new AddonSession(context,a,host,new AddonSession.Listener(){public void onStatus(String value){
            if(!visible||attempt!=generation)return;
            if(connectingStatus!=null){ui.removeCallbacks(connectingStatus);connectingStatus=null;}
            listener.onStatus(value);
            if(value.isEmpty()){retries=0;cancelRetry();}
            else if(!"연결 중".equals(value))scheduleRetry(attempt);
        }});'''),
        ('private void closeSession(){host.animate().cancel();host.setTranslationY(0f);generation++;cancelRetry();',
         'private void closeSession(){if(connectingStatus!=null){ui.removeCallbacks(connectingStatus);connectingStatus=null;}host.animate().cancel();host.setTranslationY(0f);generation++;cancelRetry();'),
    ])


def phone_probe(folder):
    # K8 1.0.55: the K8 home also hosts incoming calls. While the home is in front it answers
    # hide=true (content://io.github.k8home.callhost), so the stock popup is hidden the same reversible
    # way as for the panel PhoneCard, and the home banner's answer/reject press the stock buttons.
    # When the home leaves (navigation etc.) hide=false and the stock popup comes back unless the panel is ready.
    return edited(HOOK/'StockPhoneUiProbe.java', folder, [
        ('private static final Uri CONFIG=Uri.parse("content://kr.blackr.customsplit.config");',
         'private static final Uri CONFIG=Uri.parse("content://kr.blackr.customsplit.config");'
         'private static final Uri HOME=Uri.parse("content://io.github.k8home.callhost");'),
        ('final Bundle received=response;',
         'Bundle homeReply=null;try{Bundle ask=new Bundle();ask.putInt("capabilities",current.mask);ask.putLong("session",current.session);'
         'homeReply=context.getContentResolver().call(HOME,"phone_popup",null,ask);}catch(RuntimeException ignored){}'
         'final boolean homeHide=homeReply!=null&&homeReply.getBoolean("hide",false);'
         'final int homeCommand=homeReply==null?0:homeReply.getInt("command",0);'
         'final Bundle received=response;'),
        ('hostAvailable=received!=null&&received.getBoolean("host_available",false);',
         'hostAvailable=(received!=null&&received.getBoolean("host_available",false))||homeHide;'),
        ('if(ready)actions.setHidden(true);else if(!actions.provisional())actions.setHidden(false);'
         'int command=received==null?0:received.getInt("command",0);'
         'if(ready&&command>=1&&command<=4)',
         'boolean homeReady=!ready&&homeHide&&SystemClock.elapsedRealtime()-observed<1000&&responseSession>0'
         '&&snapshot.session==responseSession&&snapshot.mask!=0;'
         'if(ready||homeReady)actions.setHidden(true);else if(!actions.provisional())actions.setHidden(false);'
         'int command=ready?(received==null?0:received.getInt("command",0)):homeReady?homeCommand:0;'
         'if((ready||homeReady)&&command>=1&&command<=4)'),
    ])


def sources(dump, folder):
    names = sorted({s.split('$')[0] for s in re.findall("Class descriptor  : 'L([^;]+);",dump)})
    paths = [next(SPLIT.rglob(n+'.java'),THEME/'src'/(n+'.java')) for n in names]
    digest = hashlib.sha256(b''.join(p.read_bytes().replace(b'\r\n',b'\n') for p in paths))
    if digest.hexdigest()!=SOURCE_HASH:
        raise ValueError('unexpected widget hook sources')
    replacements = {p.name:p for p in [cover(folder), lease(folder), entry(folder), addon_session(folder), page_swipe(folder), addon_pager(folder), phone_probe(folder), *cards(folder)]}
    return [replacements.get(p.name,p) for p in paths] + [HERE/'PanelEdgeHandle.java',HERE/'PanelRestore.java',HERE/'VoiceSkin.java',HERE/'VoiceSceneGate.java',HERE/'K8PopupGuard.java',
        *sorted((HERE/'notice').glob('*.java'))]
