"""Build the Blackr panel from pinned Java inputs. Never hook display policy."""
from pathlib import Path
import hashlib
import re

HERE = Path(__file__).resolve().parent
PRIVATE = HERE.parents[1]/'private'
SPLIT = PRIVATE/'blackr-split'
THEME = PRIVATE/'blackr-theme'
HOOK = SPLIT/'hook/src/kr/blackr/split/hook'
ORDER_SRC = PRIVATE/'new-gen-theme/split/app/src/kr/blackr/split/addons'
ORDER_SHA = '1a44231bfc5e890d6380b6541e4a09c38947eba9a6693b4763c7398cac772408'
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
        ('if (close) listener.close();','if (close) slideOut();'),
        ('void cancelGesture() {', '''private boolean exiting;
        private final Runnable resetExit=new Runnable(){public void run(){
            exiting=false;
        }};
        // 1.0.64: close immediately without 150ms delay or snap-back; stock window animates itself.
        void slideOut(){
            if(exiting)return;
            exiting=true;
            removeCallbacks(resetExit);
            postDelayed(resetExit,450);
            if(getParent()!=null && isShown())listener.close();
        }
        void cancelGesture() {'''),
        ('boolean handled = super.dispatchTouchEvent(event);',
         'if(!exiting)super.dispatchTouchEvent(event);'),
        ('return handled;', 'return true;'),
        ('view.cancelGesture();','''view.removeCallbacks(view.resetExit);
            view.exiting=false;view.cancelGesture();'''),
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
        private final android.graphics.RectF arcRect=new android.graphics.RectF();
        private final android.graphics.Paint clearRect=new android.graphics.Paint();
        private int cL,cT,cR,cB;
        private static final int INSET=12;
        private int rail,railPid,rawRail,cfgRail=-1;
        private static final String RAIL_ACTION="io.github.k8home.SIDE_CLIMATE_RAIL";
        private android.content.BroadcastReceiver railReceiver;
        private boolean isHomeInstalled(android.content.Context c){
            try{c.getPackageManager().getPackageInfo("io.github.k8home",0);return true;}
            catch(Exception missing){return false;}
        }
        private int effectiveRail(){
            if(K8NoticeBridge.callActive() && rawRail==0)return 0;
            return cfgRail>=0?cfgRail:rawRail;
        }
        private int resolveRail(android.content.Context c,android.content.Intent i){
            if(i==null){railPid=0;rawRail=0;cfgRail=-1;return 0;}
            int sr=i.getIntExtra("split_rail",-1);
            int rr=Math.max(0,Math.min(200,i.getIntExtra("rail",0)));
            int p=i.getIntExtra("pid",0);
            railPid=p;
            boolean alive=p>0?new java.io.File("/proc/"+p).isDirectory():isHomeInstalled(c);
            if(!alive){rawRail=0;cfgRail=-1;return 0;}
            rawRail=rr;
            cfgRail=sr>=0?Math.max(0,Math.min(200,sr)):-1;
            return effectiveRail();
        }
        private int railFromHome(android.content.Context c){
            try{
                android.content.Intent last=c.getApplicationContext().registerReceiver(null,new android.content.IntentFilter(RAIL_ACTION));
                return resolveRail(c,last);
            }catch(RuntimeException e){railPid=0;rawRail=0;cfgRail=-1;return 0;}
        }
        void checkRailOwner(){
            if(exiting)return;
            if(rail>0 || cfgRail>0 || rawRail>0){
                boolean alive=railPid>0?new java.io.File("/proc/"+railPid).isDirectory():isHomeInstalled(getContext());
                if(!alive){rail=0;railPid=0;rawRail=0;cfgRail=-1;applyInset();return;}
            }
            int next=effectiveRail();
            if(next!=rail){rail=next;applyInset();}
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
                if(exiting)return;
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
                arcRect.set(cL,cT,cL+2*r,cT+2*r);cTL.moveTo(cL,cT);cTL.lineTo(cL+r,cT);cTL.arcTo(arcRect,270f,-90f,false);cTL.close();
                arcRect.set(cR-2*r,cT,cR,cT+2*r);cTR.moveTo(cR,cT);cTR.lineTo(cR,cT+r);cTR.arcTo(arcRect,0f,-90f,false);cTR.close();
                arcRect.set(cR-2*r,cB-2*r,cR,cB);cBR.moveTo(cR,cB);cBR.lineTo(cR-r,cB);cBR.arcTo(arcRect,90f,-90f,false);cBR.close();
                arcRect.set(cL,cB-2*r,cL+2*r,cB);cBL.moveTo(cL,cB);cBL.lineTo(cL,cB-r);cBL.arcTo(arcRect,180f,-90f,false);cBL.close();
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
        if("com.mobis.splitscreen.right".equals(app.packageName)){VoiceSplitGate.install(m);VoiceSplitGate.setHold(m.enabled());K8PopupGuard.split(m,app);K8NoticeBridge.split(m,app);}'''),
        ('private View reservedRoot;', '''private View reservedRoot;
    private View rejectedRoot;
    private long lastFullBar, widgetWaiting;
    private boolean mapReady,cameraRegistered;
    private static final String MAP_CHECK="io.github.k8home.CHECK_MAP_LAYOUT";
    private static final String MAP_READY="io.github.k8home.MAP_LAYOUT_READY";
    private static final String NAVI_DAYNIGHT="com.mnsoft.navi.action.DAYNIGHT_CHANGED";
    private static final String VOICE_STOCK_SCENE="kr.blackr.split.action.VOICE_STOCK_SCENE";
    private long callGraceSince;
    private int naviNight=-1;
    private long requestedLayout,confirmedLayout,firstLayoutCheck;
    // 1.0.64: instant open/close detection, off-UI addon cache, lazy overlays, cached reflection/res ID.
    private android.database.ContentObserver splitStateObserver;
    private long openingScanUntil;
    private final Runnable openingScan=new Runnable(){public void run(){
        if(ui==null || mod==null || !mod.enabled() || !active || cover.attached()
                || SystemClock.uptimeMillis()>=openingScanUntil)return;
        ui.removeCallbacks(scan);scan.run();
        if(!cover.attached() && SystemClock.uptimeMillis()<openingScanUntil)ui.postDelayed(this,16);
    }};
    private void scanOpeningSoon(){
        if(ui==null)return;
        openingScanUntil=SystemClock.uptimeMillis()+600L;
        ui.removeCallbacks(openingScan);ui.post(openingScan);
    }
    private volatile List<AddonDiscovery.Addon> cachedAddons;
    private long lastAddonsScanAt;
    private ArrayList<String> lastAddonsKeys;
    private FrameLayout overlayHost;
    private int[] lastClimateState;
    // 1.0.67: K8 홈 ClimateController(StockCabin) 열선·통풍 브리지 폴백(외부 warmer 모듈 없을 때 자동 연동).
    private static final Uri K8_CLIMATE_HOME=Uri.parse("content://io.github.k8home.callhost");
    private volatile boolean k8ClimateMode, climateAttached;
    private Bundle fetchClimateSnapshot(boolean allowK8){
        Bundle upstream=null;
        try{upstream=context.getContentResolver().call(CONFIG,"climate_bridge_state",null,null);}
        catch(RuntimeException ignored){}
        if(upstream!=null && upstream.getLong("session",0)>0 && upstream.getIntArray("state")!=null){
            k8ClimateMode=false;
            return upstream;
        }
        if(!allowK8){k8ClimateMode=false;return upstream;}
        try{
            Bundle k8=context.getContentResolver().call(K8_CLIMATE_HOME,"k8_climate_state",null,null);
            if(k8!=null && k8.getLong("session",0)>0 && k8.getIntArray("state")!=null){
                k8ClimateMode=true;
                return k8;
            }
        }catch(RuntimeException ignored){}
        k8ClimateMode=false;
        return upstream;
    }
    private void refreshK8ClimateSoon(){
        final Handler w=worker;
        if(w==null)return;
        final long epoch=climateEpoch;
        w.post(new Runnable(){public void run(){
            if(epoch!=climateEpoch || !climateAttached)return;
            final Bundle snap=fetchClimateSnapshot(true);
            if(snap==null)return;
            final long sess=snap.getLong("session",0);
            final int[] arr=snap.getIntArray("state");
            ui.post(new Runnable(){public void run(){
                if(epoch!=climateEpoch)return;
                climateSession=sess;
                lastClimateState=arr;
                if(climateCard!=null)climateCard.render(arr);
                if(climatePopupCard!=null)climatePopupCard.render(arr);
            }});
        }});
    }
    private void releaseK8ClimateSoon(){
        final Handler w=worker;
        if(w==null)return;
        w.post(new Runnable(){public void run(){
            if(climateAttached)return;
            try{
                Bundle req=new Bundle();req.putBoolean("release",true);
                context.getContentResolver().call(K8_CLIMATE_HOME,"k8_climate_state",null,req);
            }catch(RuntimeException ignored){}
        }});
    }
    private int mainViewId;
    private static Object wmgInstance;
    private static Field wmgViewsField;
    private void ensurePhoneOverlay(){
        if(phoneOverlay!=null || overlayHost==null || context==null)return;
        phonePanel=new kr.blackr.split.phone.PhoneReplyPanel(context,lightTheme);
        phoneCard=phonePanel.phone();
        renderPhone();
        phoneOverlay=new kr.blackr.split.phone.PhonePanelOverlay(overlayHost,phonePanel,
                new kr.blackr.split.phone.PhonePanelOverlay.PageLifecycle(){
                    public void setVisible(boolean visible){if(pager!=null)pager.setVisible(visible);}
                });
    }
    private void ensureClimateOverlay(){
        if(climateOverlay!=null || overlayHost==null || context==null)return;
        climatePopupCard=createClimateCard();
        if(lastClimateState!=null)climatePopupCard.render(lastClimateState);
        climateOverlay=new kr.blackr.split.phone.PhonePanelOverlay(overlayHost,climatePopupCard,
                new kr.blackr.split.phone.PhonePanelOverlay.PageLifecycle(){
                    public void setVisible(boolean visible){if(pager!=null)pager.setVisible(visible);}
                });
    }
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
            if(VOICE_STOCK_SCENE.equals(i.getAction())){
                VoiceSplitGate.release();
                return;
            }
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
                events.addAction(VOICE_STOCK_SCENE);
                context.registerReceiver(cameraReceiver,events,null,ui);
            }
            else context.unregisterReceiver(cameraReceiver);
            cameraRegistered=enabled;
        }catch(RuntimeException ignored){}
    }
    private void manualClose(){
        if(restore.blocked())return;
        if(Settings.System.getInt(context.getContentResolver(),"split_screen_status",-1)==1){
            if(stockClose()){
                android.util.Log.i("K8Split","close: user");
                restore.close();saveOpen();
            }else{
                android.util.Log.w("K8Split","close: stockClose failed");
            }
        }
    }'''),
        # K8 1.0.64: every automatic toggle leaves one line, so a car log says why the panel closed or opened.
        ('if(splitState==0 && stockClose())climateOpenedPanel=true;',
         'if(splitState==0 && stockClose()){climateOpenedPanel=true;android.util.Log.i("K8Split","open: climate popup");}'),
        ('&&Settings.System.getInt(context.getContentResolver(),"split_screen_status",-1)==1)stockClose();\n        }};',
         '&&Settings.System.getInt(context.getContentResolver(),"split_screen_status",-1)==1&&stockClose())android.util.Log.i("K8Split","close: climate popup ended");\n        }};'),
        ('if(pickerHost==null)pickerHost=', '''edgeHandle.start(m);setCameraReceiver(m.enabled());
        if(splitStateObserver==null){
            splitStateObserver=new android.database.ContentObserver(ui){@Override public void onChange(boolean selfChange){
                try{
                    edgeHandle.nudge();
                    if(Settings.System.getInt(context.getContentResolver(),"split_screen_status",-1)==1)scanOpeningSoon();
                    else{ui.removeCallbacks(openingScan);ui.removeCallbacks(scan);ui.post(scan);}
                }catch(RuntimeException ignored){ui.removeCallbacks(scan);ui.post(scan);}
            }};
            try{context.getContentResolver().registerContentObserver(Settings.System.getUriFor("split_screen_status"),false,splitStateObserver);}
            catch(RuntimeException ignored){splitStateObserver=null;}
        }
        if(pickerHost==null)pickerHost='''),
        ('void onEnabled(ModContext m, boolean enabled) {',
         'void onEnabled(ModContext m, boolean enabled) { VoiceSplitGate.setHold(enabled); edgeHandle.setEnabled(m, enabled); setCameraReceiver(enabled); if(!enabled && ui!=null)ui.removeCallbacks(openingScan);'),
        ('final boolean barVisible=observedVisible;',
         '''final boolean barVisible=observedVisible;
        long nowAddon=SystemClock.elapsedRealtime();
        ArrayList<String> polledKeys=result==null?null:result.getStringArrayList("selected");
        if(cachedAddons==null || nowAddon-lastAddonsScanAt>=5000L || (polledKeys!=null && !polledKeys.equals(lastAddonsKeys))){
            try{cachedAddons=AddonDiscovery.find(context);lastAddonsScanAt=nowAddon;lastAddonsKeys=polledKeys==null?null:new ArrayList<String>(polledKeys);}
            catch(RuntimeException ignored){}
        }'''),
        ('''        Bundle climateSnapshot=null;
        try { climateSnapshot=context.getContentResolver().call(CONFIG,"climate_bridge_state",null,null); }
        catch(RuntimeException ignored) { }''',
         '''        final boolean polledClimateAttached=climateAttached;
        Bundle climateSnapshot=fetchClimateSnapshot(climatePage && polledClimateAttached);'''),
        ('''            climateSession=receivedClimate==null?0:receivedClimate.getLong("session",0);
            if(climateCard!=null)climateCard.render(receivedClimate==null?null:receivedClimate.getIntArray("state"));
            if(climatePopupCard!=null)climatePopupCard.render(receivedClimate==null?null:receivedClimate.getIntArray("state"));''',
         '''            if(!( !polledClimateAttached && climateAttached && receivedClimate==null )){
                climateSession=receivedClimate==null?0:receivedClimate.getLong("session",0);
                int[] climateArr=receivedClimate==null?null:receivedClimate.getIntArray("state");
                lastClimateState=climateArr;
                if(climateCard!=null)climateCard.render(climateArr);
                if(climatePopupCard!=null)climatePopupCard.render(climateArr);
            }'''),
        ('            climateHostReady=mod!=null&&mod.enabled()&&active&&callGuard!=null&&!incoming&&!activePhone\n                    &&!callGuard.stockRequired()&&climateSession>0&&SystemClock.elapsedRealtime()-lastConfig<=3500;',
         '            climateHostReady=mod!=null&&mod.enabled()&&active&&callGuard!=null&&!incoming&&!activePhone\n                    &&!callGuard.stockRequired()&&!k8ClimateMode&&climateSession>0&&SystemClock.elapsedRealtime()-lastConfig<=3500;'),
        ('''        if(climatePage){
            climateCard=createClimateCard();
            climateCard.setTag("climate");
            pager.addExtraPage(climateCard,"");
        }''',
         '''        if(climatePage){
            climateCard=createClimateCard();
            climateCard.setTag("climate");
            if(lastClimateState!=null)climateCard.render(lastClimateState);
            pager.addExtraPage(climateCard,"");
            climateAttached=true;
            refreshK8ClimateSoon();
        }'''),
        ('Bundle result=context.getContentResolver().call(CONFIG,"climate_bridge_command",null,request);',
         'Bundle result=context.getContentResolver().call(k8ClimateMode?K8_CLIMATE_HOME:CONFIG,k8ClimateMode?"k8_climate_command":"climate_bridge_command",null,request);'),
        ('final Bundle response=context.getContentResolver().call(CONFIG,"climate_bridge_state",null,null);',
         'final Bundle response=context.getContentResolver().call(k8ClimateMode?K8_CLIMATE_HOME:CONFIG,k8ClimateMode?"k8_climate_state":"climate_bridge_state",null,null);'),
        ('if(climateCard!=null)climateCard.render(confirmed);',
         'lastClimateState=confirmed;if(climateCard!=null)climateCard.render(confirmed);'),
        ('int id = root == null ? 0 : root.getResources().getIdentifier("main_view", "id", "com.mobis.splitscreen.right");',
         'if(mainViewId==0 && root!=null)mainViewId=root.getResources().getIdentifier("main_view", "id", "com.mobis.splitscreen.right"); int id = root == null ? 0 : mainViewId;'),
        ('if(phoneOverlay!=null){if((incoming||activePhone)&&!cover.showingStock()){phoneOverlay.show();renderPhone();}else if(!incoming&&!activePhone)phoneOverlay.hide();}',
         'if((incoming||activePhone)&&!cover.showingStock())ensurePhoneOverlay(); if(phoneOverlay!=null){if((incoming||activePhone)&&!cover.showingStock()){phoneOverlay.show();renderPhone();}else if(!incoming&&!activePhone)phoneOverlay.hide();}'),
        ('if(!displayingPhone&&climateRequest!=0&&climateOverlay!=null&&!cover.showingStock()){',
         'if(!displayingPhone&&climateRequest!=0&&!cover.showingStock())ensureClimateOverlay(); if(!displayingPhone&&climateRequest!=0&&climateOverlay!=null&&!cover.showingStock()){'),
        ('''        phonePanel=new kr.blackr.split.phone.PhoneReplyPanel(context,lightTheme);phoneCard=phonePanel.phone();renderPhone();
        phoneOverlay=new kr.blackr.split.phone.PhonePanelOverlay(host,phonePanel,new kr.blackr.split.phone.PhonePanelOverlay.PageLifecycle(){public void setVisible(boolean visible){if(pager!=null)pager.setVisible(visible);}});
        climatePopupCard=createClimateCard();
        climateOverlay=new kr.blackr.split.phone.PhonePanelOverlay(host,climatePopupCard,new kr.blackr.split.phone.PhonePanelOverlay.PageLifecycle(){public void setVisible(boolean visible){if(pager!=null)pager.setVisible(visible);}});''',
         '        overlayHost=host;'),
        ('List<AddonDiscovery.Addon> found = AddonDiscovery.find(context), selected = new ArrayList<AddonDiscovery.Addon>();',
         'List<AddonDiscovery.Addon> found = cachedAddons; if(found==null){found=AddonDiscovery.find(context);cachedAddons=found;} List<AddonDiscovery.Addon> selected = new ArrayList<AddonDiscovery.Addon>();'),
        ('try { boolean handled=target.dispatchTouchEvent(down);return target.dispatchTouchEvent(up)&&handled; } finally { down.recycle();up.recycle(); }',
         'try { boolean opening=Settings.System.getInt(context.getContentResolver(),"split_screen_status",-1)==0; boolean handled=target.dispatchTouchEvent(down); boolean ok=target.dispatchTouchEvent(up)&&handled; if(opening && ok)scanOpeningSoon(); return ok; } finally { down.recycle();up.recycle(); }'),
        ('Class<?> cls=Class.forName("android.view.WindowManagerGlobal");Object global=cls.getMethod("getInstance").invoke(null);\n        Field field=cls.getDeclaredField("mViews");field.setAccessible(true);Object views=field.get(global);',
         'if(wmgViewsField==null){Class<?> cls=Class.forName("android.view.WindowManagerGlobal");wmgInstance=cls.getMethod("getInstance").invoke(null);Field f=cls.getDeclaredField("mViews");f.setAccessible(true);wmgViewsField=f;} Object views=wmgViewsField.get(wmgInstance);'),
        ('final Boolean navForeground = top == null || warmer || "com.android.systemui".equals(top.getPackageName())\n                ? null : Boolean.valueOf("com.mnsoft.navi".equals(top.getPackageName()));',
         '''final boolean voicePill = top != null && VoiceSkin.PACKAGE.equals(top.getPackageName()) && VoiceSplitGate.holding();
        final Boolean navForeground = top == null || warmer || "com.android.systemui".equals(top.getPackageName())
                ? null : voicePill ? Boolean.TRUE : Boolean.valueOf("com.mnsoft.navi".equals(top.getPackageName()));'''),
        ('warmerShowing=warmer;', '''boolean voicePillTop=top!=null && VoiceSkin.PACKAGE.equals(top.getPackageName()) && VoiceSplitGate.holding();
            if(!voicePillTop)mapReady=top!=null && "com.mnsoft.navi.NaviApp".equals(top.getClassName());
            restore.foreground(top!=null && "com.hkmc.system.app.rearcamera".equals(top.getPackageName()),top!=null);
            if(restore.manager(top==null?null:top.getPackageName())){
                edgeHandle.setManagerVisible(restore.inManager());
                if(restore.inManager()){
                    phoneHostWilling=false;climateHostReady=false;
                    detach();
                }
            }
            warmerShowing=warmer;'''),
        ('isNewBoot=newBoot.booleanValue();','''isNewBoot=newBoot.booleanValue();
                restore.begin(isNewBoot,pages().getBoolean("k8_open",false));'''),
        ('boolean incoming=phoneState.kind==kr.blackr.split.core.PhoneState.Kind.INCOMING && (phoneCapabilities&3)==3;\n            boolean activePhone=phoneState.kind==kr.blackr.split.core.PhoneState.Kind.ACTIVE&&phoneEndControl!=null&&phoneEndControl.canEnd();',
         '''boolean homeCall=K8NoticeBridge.naviCallUi();
            boolean incoming=!homeCall && phoneState.kind==kr.blackr.split.core.PhoneState.Kind.INCOMING && (phoneCapabilities&3)==3;
            boolean activePhone=!homeCall && phoneState.kind==kr.blackr.split.core.PhoneState.Kind.ACTIVE&&phoneEndControl!=null&&phoneEndControl.canEnd();
            boolean callOwned=homeCall || incoming || activePhone;
            boolean stockCall=callGuard!=null && callGuard.stockRequired();
            if(!stockCall || callOwned){callGraceSince=0;}
            else if(callGraceSince==0){callGraceSince=SystemClock.elapsedRealtime();}
            boolean callMustYield=stockCall && !callOwned && (phoneState.kind!=kr.blackr.split.core.PhoneState.Kind.INCOMING && phoneState.kind!=kr.blackr.split.core.PhoneState.Kind.ACTIVE) && (SystemClock.elapsedRealtime()-callGraceSince>=2500L);'''),
        ('if (mod == null || !mod.enabled() || !active || callGuard == null || (callGuard.stockRequired()&&!incoming&&!activePhone) || SystemClock.elapsedRealtime()-lastConfig > 3500) {',
         'if (restore.blocked() || mod == null || !mod.enabled() || !active || callGuard == null || callMustYield || SystemClock.elapsedRealtime()-lastConfig > 3500) {'),
        ('if(wanted && climateHostReady', 'if(!restore.blocked() && wanted && climateHostReady'),
        ('if(Settings.System.getInt(context.getContentResolver(),"split_screen_status",-1)==1)stockClose();',
         'manualClose();'),
        ('public void close() { stockClose(); }','public void close() { manualClose(); }'),
        ('if(incoming&&state==0', '''boolean priority=incoming || activePhone || climateRequest!=0 || warmerShowing;
                if(restore.sample(SystemClock.elapsedRealtime(),state,
                    mapLayoutReady(state,priority),priority)){
                    // The stock handle toggles. Never toggle an already-open panel.
                    if(Settings.System.getInt(context.getContentResolver(),"split_screen_status",-1)==0 && stockClose())
                        android.util.Log.i("K8Split","open: restore");
                }
                if(bootStateReady)saveOpen();
                if(incoming&&state==0'''),
        # K8 1.0.64: never close the panel because another app/popup came on top of navigation. Stock already hides
        # the split off navigation and shows it again on return; popups over navigation must keep the panel visible.
        ('boolean close=(bootStateReady&&closePolicy.onBoot(isNewBoot,open,false)) || closePolicy.onForeground(navigationForeground,open,false);',
         'boolean close=false;'),
        ('phoneHostWilling=mod!=null', 'phoneHostWilling=!restore.inManager()&&mod!=null'),
        ('climateHostReady=mod!=null', 'climateHostReady=!restore.inManager()&&mod!=null'),
        ('keys = next == null ? new ArrayList<String>() : next;', '''keys = next == null ? new ArrayList<String>() : next;
                pageOrder=result.getStringArrayList("page_order");
                if(pageOrder==null)pageOrder=keys;'''),
        ('private ArrayList<String> shownKeys = new ArrayList<String>();',
         '''private ArrayList<String> pageOrder=new ArrayList<String>(), shownOrder;
    private ArrayList<String> shownKeys = new ArrayList<String>();'''),
        ('shownKeys.equals(keys)', '(shownKeys.equals(keys) && pageOrder.equals(shownOrder))'),
        ('pager.setPages(selected);', 'pager.setPagesWithOrder(selected,pageOrder); shownOrder=pageOrder;'),
        ('shownKeys.clear();', 'shownKeys.clear();shownOrder=null;'),
        ('mediaPageVisible=mediaPage && current>0 && current==count-(climatePage?1:0);',
         'mediaPageVisible=mediaPage && pager!=null && "builtin:media".equals(pager.selectedKey());'),
        ('public void onStatus(String value) { status.setText(value);',
         '''public void onStatus(String value) {
                if(value.isEmpty())widgetWaiting=0;
                else if(widgetWaiting==0)widgetWaiting=SystemClock.elapsedRealtime();
                status.setText(value);'''),
        ('private void detach() {', 'private void detach() { widgetWaiting=0;overlayHost=null;boolean releaseK8=climateAttached&&k8ClimateMode;climateAttached=false;if(releaseK8)releaseK8ClimateSoon();'),
        ('updateReservation(root);', '''if(widgetWaiting!=0 && !displayingPhone && !displayingClimate &&
                            SystemClock.elapsedRealtime()-widgetWaiting>=4000L){
                        rejectedRoot=root;detach();ui.postDelayed(this,250);return;
                    }
                    updateReservation(root);
                    if(parent==null){ui.postDelayed(this,250);return;}'''),
        ('if (candidate != parent || !cover.attached()) { detach(); attach((FrameLayout) candidate); }',
         '''if (candidate != parent || !cover.attached()) {
                        detach();
                        if(Boolean.TRUE.equals(navigationForeground) && reservedRoot==null){
                            updateReservation(root);
                            if(root==rejectedRoot){ui.postDelayed(this,250);return;}
                        }
                        attach((FrameLayout) candidate);
                    }'''),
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
                View root = window(''', '''                gate(restore.inManager()?"nemesis":restore.blocked()?"camera":mod==null?"no-mod":!mod.enabled()?"mod-off":!active?"inactive"
                    :callGuard==null?"no-guard":callMustYield?"call":"stale-config");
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
  elapsed.setText(clock(positionMs));'''),
        # 1.0.64: cache static sample PNG glyphs instead of Base64+PNG decoding on every onDraw frame.
        ('private static android.graphics.Bitmap sampleBitmap(int id){',
         '''private static final android.graphics.Bitmap[] SAMPLE_CACHE=new android.graphics.Bitmap[4];
 private static android.graphics.Bitmap sampleBitmap(int id){
  android.graphics.Bitmap cached=SAMPLE_CACHE[id];
  if(cached!=null && !cached.isRecycled())return cached;'''),
        ('return android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length);}',
         'cached=android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length);SAMPLE_CACHE[id]=cached;return cached;}'),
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
        # 1.0.67: 뒷좌석 열선·통풍이 없는 차량(state[7]==0)에서는 뒷좌석 제목·행도 숨겨 앞좌석·핸들을 깔끔히 중앙 배치.
        ('private final LinearLayout rearCool;',
         'private final LinearLayout rearNames, rearHeat, rearCool;'),
        ('''        addNames(body, "뒷좌석 왼쪽", "뒷좌석 오른쪽");
        addRow(body, context, actions, background, 4, 6);
        rearCool=addRow(body, context, actions, background, 5, 7);''',
         '''        rearNames=addNames(body, "뒷좌석 왼쪽", "뒷좌석 오른쪽");
        rearHeat=addRow(body, context, actions, background, 4, 6);
        rearCool=addRow(body, context, actions, background, 5, 7);'''),
        ('''    private static void addNames(LinearLayout body, String left, String right) {
        LinearLayout row=row(body.getContext());
        for(String value:new String[]{left,right}) {
            TextView text=label(body.getContext(),value,24);text.setGravity(Gravity.CENTER);
            row.addView(text,new LayoutParams(0,40,1));
        }
        body.addView(row,new LayoutParams(-1,-2));
    }''',
         '''    private static LinearLayout addNames(LinearLayout body, String left, String right) {
        LinearLayout row=row(body.getContext());
        for(String value:new String[]{left,right}) {
            TextView text=label(body.getContext(),value,24);text.setGravity(Gravity.CENTER);
            row.addView(text,new LayoutParams(0,40,1));
        }
        body.addView(row,new LayoutParams(-1,-2));
        return row;
    }'''),
        ('rearCool.setVisibility(valid && (seats[5].isEnabled() || seats[7].isEnabled()) ? VISIBLE : GONE);',
         'boolean showRear=!valid || state[7]==1; rearNames.setVisibility(showRear?VISIBLE:GONE); rearHeat.setVisibility(showRear?VISIBLE:GONE); rearCool.setVisibility(valid && (seats[5].isEnabled() || seats[7].isEnabled()) ? VISIBLE : GONE);'),
        # 1.0.64: load Mobis-Regular.ttf once instead of 6~12 disk opens per ClimateCard.
        ('private static TextView label(Context c, String text, int size) {',
         '''private static final android.graphics.Typeface VEHICLE_REGULAR = loadVehicleFont();
    private static android.graphics.Typeface loadVehicleFont() {
        try { return android.graphics.Typeface.createFromFile("/system/fonts/Mobis-Regular.ttf"); }
        catch(RuntimeException ignored) { return null; }
    }
    private static TextView label(Context c, String text, int size) {'''),
        ('try {view.setTypeface(android.graphics.Typeface.createFromFile("/system/fonts/Mobis-Regular.ttf"));}\n        catch(RuntimeException ignored) { }',
         'if (VEHICLE_REGULAR != null) view.setTypeface(VEHICLE_REGULAR);'),
    ])
    phone = edited(base/'phone/PhoneCard.java', folder, [
        ('setBackgroundColor(light?0xfff5f2f0:0xff20242b);',
         'setBackgroundColor(light?0xfff5f2f0:0xff1b1a1b);'),
        # 1.0.64: cache Base64 PNG icons and stop re-decoding + setCompoundDrawables on every 1s poll render().
        ('private Drawable transferIcon(boolean light){',
         '''private static android.graphics.Bitmap TRANSFER_BMP, CALLER_BMP;
 private static final android.graphics.Bitmap[] SAMPLE_BMPS=new android.graphics.Bitmap[4];
 private int lastCallerIconState=Integer.MIN_VALUE, lastCallerIconColor;
 private Drawable transferIcon(boolean light){'''),
        ('byte[] bytes=android.util.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAABEAAAAVCAYAAACg/AXsAAABW0lEQVR4nI2UvUoDQRSFv/wQCAQCVoKVIFhZ2FhZiM+QSptUtj6AhfgAFml9ABttbLWxCtgK2liIRRoFQZQEgnLkrrN6M5nd9YNhZ/bOnuGeuXdrkgCOgBVgAiwCLaANPIZ3XeAlzAfACI+kY83yLmmsYvp2sB9N4GtGFa7CicYU6EfxtWidifgPRsA20AA6bt850AvzdkrE8jfWgXvKyQyMqTuRKtpFgXpIw3irEJn8R2T22ubxHs2JmImE+ijjo0wk57VUgmLvvMhChci0KNB06cRFl6JW5Un+TLEKXIQ6sTEs6p1O3BOShpI+Xd+cSbp164OsgZ1IIyGS85CIXYfYkm/AbuKGToPhh4kUt/JJ09VHypPdpEM/B9ptLVu/1V25PzvjeuHdfoHIDTAG7nJjN38z/+PSeWLGei960d5MpGzsJA4wniTtSWrZvlr4x1Zhvm0ED07ijv4Gqvxdie9LSCoAAAAASUVORK5CYII=",android.util.Base64.DEFAULT);android.graphics.drawable.BitmapDrawable d=new android.graphics.drawable.BitmapDrawable(getResources(),android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length));',
         'if(TRANSFER_BMP==null||TRANSFER_BMP.isRecycled()){byte[] bytes=android.util.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAABEAAAAVCAYAAACg/AXsAAABW0lEQVR4nI2UvUoDQRSFv/wQCAQCVoKVIFhZ2FhZiM+QSptUtj6AhfgAFml9ABttbLWxCtgK2liIRRoFQZQEgnLkrrN6M5nd9YNhZ/bOnuGeuXdrkgCOgBVgAiwCLaANPIZ3XeAlzAfACI+kY83yLmmsYvp2sB9N4GtGFa7CicYU6EfxtWidifgPRsA20AA6bt850AvzdkrE8jfWgXvKyQyMqTuRKtpFgXpIw3irEJn8R2T22ubxHs2JmImE+ijjo0wk57VUgmLvvMhChci0KNB06cRFl6JW5Un+TLEKXIQ6sTEs6p1O3BOShpI+Xd+cSbp164OsgZ1IIyGS85CIXYfYkm/AbuKGToPhh4kUt/JJ09VHypPdpEM/B9ptLVu/1V25PzvjeuHdfoHIDTAG7nJjN38z/+PSeWLGei960d5MpGzsJA4wniTtSWrZvlr4x1Zhvm0ED07ijv4Gqvxdie9LSCoAAAAASUVORK5CYII=",android.util.Base64.DEFAULT);TRANSFER_BMP=android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length);}android.graphics.drawable.BitmapDrawable d=new android.graphics.drawable.BitmapDrawable(getResources(),TRANSFER_BMP);'),
        ('byte[] bytes=android.util.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAABsAAAAbCAYAAACN1PRVAAABRUlEQVR4nL2VsUrEQBRFT9x2YUFZwXLFQoQFLbeztbWxFkEbW3/CbfwB0Q/wA2wsRNBG0GYtLaxkQT9AhCtZMjCGZPZlnHhgIDA3czJv3pBMEh5PwCbwDqyQmKyQjYD7qvk2ZAplUskWgFP+iUzSN9AJZJ6BrVQyWXKpyvhlyE1SycaG3GUKGXkVFeasyPx5MEd2bFzIsSepUzHf82UjVWMR3ciIu9SzikZ2oZo0iGM9cqEjo+uqXJJJxe4fDaXsSRpaG6TqsH1OUnYj3qhrlrU2ZEi6qBEutiFD0rRGuBF4ZxArqzu/nINSrl+a78bIQsK7Yv4wkPm1ln+pQ0yBPnEsAZ/lSx1iGbiOlH24B6ssZwfYjxQOm8rcfy3mr92NkTly4XmD/MPsJWODhHgFBnM+bEbsznxWiwV3gVvgDXgBtssl/wGeD6vo+Sln6AAAAABJRU5ErkJggg==",android.util.Base64.DEFAULT);android.graphics.drawable.BitmapDrawable d=new android.graphics.drawable.BitmapDrawable(getResources(),android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length));',
         'if(CALLER_BMP==null||CALLER_BMP.isRecycled()){byte[] bytes=android.util.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAABsAAAAbCAYAAACN1PRVAAABRUlEQVR4nL2VsUrEQBRFT9x2YUFZwXLFQoQFLbeztbWxFkEbW3/CbfwB0Q/wA2wsRNBG0GYtLaxkQT9AhCtZMjCGZPZlnHhgIDA3czJv3pBMEh5PwCbwDqyQmKyQjYD7qvk2ZAplUskWgFP+iUzSN9AJZJ6BrVQyWXKpyvhlyE1SycaG3GUKGXkVFeasyPx5MEd2bFzIsSepUzHf82UjVWMR3ciIu9SzikZ2oZo0iGM9cqEjo+uqXJJJxe4fDaXsSRpaG6TqsH1OUnYj3qhrlrU2ZEi6qBEutiFD0rRGuBF4ZxArqzu/nINSrl+a78bIQsK7Yv4wkPm1ln+pQ0yBPnEsAZ/lSx1iGbiOlH24B6ssZwfYjxQOm8rcfy3mr92NkTly4XmD/MPsJWODhHgFBnM+bEbsznxWiwV3gVvgDXgBtssl/wGeD6vo+Sln6AAAAABJRU5ErkJggg==",android.util.Base64.DEFAULT);CALLER_BMP=android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length);}android.graphics.drawable.BitmapDrawable d=new android.graphics.drawable.BitmapDrawable(getResources(),CALLER_BMP);'),
        ('private Drawable sampleIcon(int kind,int color){String[] icons={',
         'private Drawable sampleIcon(int kind,int color){android.graphics.Bitmap image=SAMPLE_BMPS[kind];if(image==null||image.isRecycled()){String[] icons={'),
        ('android.graphics.Bitmap image=android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length);android.graphics.drawable.BitmapDrawable icon=new android.graphics.drawable.BitmapDrawable(getResources(),image);',
         'image=android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length);SAMPLE_BMPS[kind]=image;}android.graphics.drawable.BitmapDrawable icon=new android.graphics.drawable.BitmapDrawable(getResources(),image);'),
        ('boolean active=state==CallState.ACTIVE;Drawable callerSymbol=active?null:callerIcon(getResources().getConfiguration().uiMode==0?0xff202b2e:name.getCurrentTextColor());if(callerSymbol!=null)callerSymbol.setBounds(0,0,dp(22),dp(22));name.setCompoundDrawables(callerSymbol,null,null,null);',
         'boolean active=state==CallState.ACTIVE;int iconColor=getResources().getConfiguration().uiMode==0?0xff202b2e:name.getCurrentTextColor();int iconState=active?1:0;if(iconState!=lastCallerIconState||(!active&&iconColor!=lastCallerIconColor)){lastCallerIconState=iconState;lastCallerIconColor=iconColor;Drawable callerSymbol=active?null:callerIcon(iconColor);if(callerSymbol!=null)callerSymbol.setBounds(0,0,dp(22),dp(22));name.setCompoundDrawables(callerSymbol,null,null,null);}'),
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
    # Reuse new-gen ordering, keeping the 1.0.3 session API and bounded swipes.
    files = [ORDER_SRC/name for name in ('AddonPager.java','PageOrdering.java')]
    if hashlib.sha256(b''.join(p.read_text(encoding='utf8').encode() for p in files)).hexdigest()!=ORDER_SHA:
        raise ValueError('unexpected page ordering sources')
    return edited(files[0], folder, [
        ('if(panelColor!=null)session.setPanelColor(panelColor);session.setStyle(uiStyle);',''),
        ('int next=PageOrdering.next(index,pageCount(),delta);',
         'if(index<0||delta==0)return false;int next=index+(delta<0?-1:1);if(next>=pageCount())return false;'),
        ('orderKeys=translateOrder(keys);setPages(requested);',
         'if(!visible && orderKeys==null)index=-1;orderKeys=translateOrder(keys);setPages(requested);'),
        ('활성화한 외부 위젯이 없습니다','분할화면 설정에서 위젯을 추가해 주세요'),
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
        ('''        AddonDiscovery.Addon a=pages.get(position);listener.onPage(index+1,pageCount(),a.showTitle ? a.title : "");listener.onStatus("연결 중");
        final int attempt=generation;
        session=new AddonSession(context,a,host,new AddonSession.Listener(){public void onStatus(String value){
            if(!visible||attempt!=generation)return;
            listener.onStatus(value);
            if(value.isEmpty()){retries=0;cancelRetry();}
            else if(!"연결 중".equals(value))scheduleRetry(attempt);
        }});''',
         '''        AddonDiscovery.Addon a=pages.get(position);listener.onPage(index+1,pageCount(),a.showTitle ? a.title : "");listener.onStatus("");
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
    return [replacements.get(p.name,p) for p in paths] + [ORDER_SRC/'PageOrdering.java',HERE/'PanelEdgeHandle.java',HERE/'PanelRestore.java',HERE/'VoiceSkin.java',HERE/'VoiceSceneGate.java',HERE/'VoiceSplitGate.java',HERE/'K8PopupGuard.java',
        *sorted((HERE/'notice').glob('*.java'))]
