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
            checkRailOwner();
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
            rail=railFromHome(root.getContext());
            applyInset();'''),
        ('public void setWarmerDimmed(boolean dimmed) {',
         '''private boolean panelLight;
    public void setLightTheme(boolean light) { panelLight = light; }
    private void syncRestoreButton() {
        if (restoreButton == null || parent == null) return;
        int rail = cover != null ? cover.currentRail() : 0;
        ViewGroup.LayoutParams raw = restoreButton.getLayoutParams();
        if (raw instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) raw;
            int wantRight = 28 + rail;
            if (lp.rightMargin != wantRight) {
                lp.rightMargin = wantRight;
                restoreButton.setLayoutParams(lp);
            }
        }
        if (restoreButton.getVisibility() != View.VISIBLE) restoreButton.setVisibility(View.VISIBLE);
        int idx = parent.indexOfChild(restoreButton);
        if (idx >= 0 && idx < parent.getChildCount() - 1) restoreButton.bringToFront();
    }
    public void refreshRail() {
        if (cover != null) cover.checkRailOwner();
        syncRestoreButton();
    }
    public void setWarmerDimmed(boolean dimmed) {'''),
        ('''        boolean light=(root.getResources().getConfiguration().uiMode & 48)==16;
        android.widget.Button button=switchButton(root.getContext(),light,"커스텀 화면으로 전환");
        FrameLayout.LayoutParams params=new FrameLayout.LayoutParams(60,56,android.view.Gravity.TOP|android.view.Gravity.RIGHT);
        params.setMargins(0,26,28,0);
        try {
            root.addView(button,params);restoreButton=button;owned.setVisibility(View.GONE);hideSeamMask();''',
         '''        boolean light=panelLight;
        int rail=owned!=null?owned.currentRail():0;
        android.widget.Button button=switchButton(root.getContext(),light,"커스텀 화면으로 전환");
        FrameLayout.LayoutParams params=new FrameLayout.LayoutParams(60,56,android.view.Gravity.TOP|android.view.Gravity.RIGHT);
        params.setMargins(0,26,28+rail,0);
        try {
            root.addView(button,params);button.bringToFront();restoreButton=button;owned.setVisibility(View.GONE);hideSeamMask();'''),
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
        int currentRail(){return rail;}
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
            requestLayout();
            invalidate();
        }
        @Override protected void onAttachedToWindow(){
            super.onAttachedToWindow();
            if(railReceiver!=null)return;
            railReceiver=new android.content.BroadcastReceiver(){public void onReceive(android.content.Context c,android.content.Intent i){
                int next=resolveRail(c,i);
                if(exiting)return;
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
        ('if(p.type!=2045||p.x!=1276||p.y!=0||p.width!=644||(p.height!=720 && p.height!=ViewGroup.LayoutParams.MATCH_PARENT)||reservedTop!=BAR_TOP||target.getWidth()!=644||target.getHeight()!=720)return false;',
         'boolean slotOk=(p.x==1280 && p.width==640 && target.getWidth()==640)||(p.x==1276 && p.width==644 && target.getWidth()==644);\n        if(p.type!=2045||!slotOk||p.y!=0||(p.height!=720 && p.height!=reservedTop && p.height!=ViewGroup.LayoutParams.MATCH_PARENT)||reservedTop!=BAR_TOP||(target.getHeight()!=720 && target.getHeight()!=reservedTop))return false;'),
        ('WindowManager.LayoutParams old=', '''if((p.gravity & android.view.Gravity.HORIZONTAL_GRAVITY_MASK)!=android.view.Gravity.LEFT)return false;
        android.view.Display d = wm.getDefaultDisplay();
        android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
        d.getRealMetrics(metrics);
        if(d.getDisplayId()!=0 || metrics.widthPixels!=1920 || metrics.heightPixels!=720 ||
                metrics.densityDpi!=240)return false;
        // K8: the stock panel's in-process title is empty (window list shows the package).
        CharSequence title=p.getTitle();
        if(title!=null && title.length()>0 && !"com.mobis.splitscreen.right".contentEquals(title))return false;
        if(p.height==reservedTop && target.getHeight()==reservedTop){
            WindowManager.LayoutParams oldA=new WindowManager.LayoutParams();oldA.copyFrom(p);oldA.height=720;
            WindowManager.LayoutParams expA=new WindowManager.LayoutParams();expA.copyFrom(p);
            root=target;original=oldA;applied=expA;return true;
        }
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
        ('pager.setLightTheme(lightTheme);','pager.setLightTheme(lightTheme);gesture.setStage(pager);'),  # 1.0.93: strip of pages
        # K8 1.0.56: stock voice recognition restyled (VoiceSkin from new-gen-theme-for-5w, author's permission).
        # Hooked in the zygote like upstream (the voice app's own appLoaded sometimes came too late).
        ('''    @Override public void appLoaded(ModContext m, LoadedApp app) {
        if(app==null)return;''', '''    @Override public void zygoteInit(ModContext m) {
        VoiceSkin.install(m,null);
        // K8 1.0.59: stock volume toast replaced by the new-gen-theme panel (system_server, MicomVolumePanel).
        new VolumePanelHook(m).install();
        // K8 1.0.80: framework-res air-block / tunnel / washer system banners -> right-hand banner card.
        StockNoticeRelay.installSystem(m);
    }
    @Override public void appLoaded(ModContext m, LoadedApp app) {
        if(app==null)return;
        // K8 1.0.58: stock notices relayed to the new-gen-theme banner (K8NoticeBridge); every posting app.
        if("com.daudio.app.dipo".equals(app.packageName)||"com.hkmc.telematics.service.apps.climate".equals(app.packageName)
                ||"com.android.vehiclesettings".equals(app.packageName)||"com.android.btsettings".equals(app.packageName)
                ||"com.daudio.app.dvrs".equals(app.packageName)||"com.google.android.projection.sink".equals(app.packageName)
                ||"com.mnsoft.navi".equals(app.packageName)
                ||VoiceSkin.PACKAGE.equals(app.packageName)||"com.hkmc.bluetooth".equals(app.packageName))
            K8NoticeBridge.relay(m,app);
        if(VoiceSkin.PACKAGE.equals(app.packageName)){
            VoiceSkin.install(m,app);
            return;
        }
        // K8 1.0.57: stock popups held back at the source (K8PopupGuard, upstream UniversalEntry hooks).
        if("com.daudio.app.dipo".equals(app.packageName)){K8PopupGuard.dipo(m,app);return;}
        if("com.android.systemui".equals(app.packageName)){K8PopupGuard.systemUi(m,app);return;}
        if("com.mobis.splitscreen.right".equals(app.packageName)){StockHookPrimer.install(app.classLoader);BootWatch.start();VoiceSplitGate.install(m);VoiceSplitGate.setHold(m.enabled());K8PopupGuard.split(m,app);K8NoticeBridge.split(m,app);}'''),
        ('private View reservedRoot;', '''private View reservedRoot;
    private View rejectedRoot;
    private int leaseFailCount;
    private long lastFullBar, widgetWaiting;
    private boolean mapReady,cameraRegistered;
    private static final String MAP_CHECK="io.github.k8home.CHECK_MAP_LAYOUT";
    private static final String MAP_READY="io.github.k8home.MAP_LAYOUT_READY";
    private static final String NAVI_DAYNIGHT="com.mnsoft.navi.action.DAYNIGHT_CHANGED";
    private static final String ILLUM_ON="com.hkmc.intent.action.SYSTEM_STATE_ILLUMINATE_ON";
    private static final String ILLUM_OFF="com.hkmc.intent.action.SYSTEM_STATE_ILLUMINATE_OFF";
    private static final String VOICE_STOCK_SCENE="kr.blackr.split.action.VOICE_STOCK_SCENE";
    private static final String HOME_RAIL_ACTION="io.github.k8home.SIDE_CLIMATE_RAIL";
    private static final String HOME_PRIORITY="io.github.k8home.OVERLAY_PRIORITY";
    private int homePhase=-1,homeNavPid,sysNight=-1,homeNight=-1;
    private long homeStart,homeDuration,homeNavAliveAt,awaySince;
    private float homeFrom;
    private int readStickyIllum(){
        if(context==null)return -1;
        try{
            if(context.registerReceiver(null,new android.content.IntentFilter(ILLUM_OFF))!=null)return 1;
            if(context.registerReceiver(null,new android.content.IntentFilter(ILLUM_ON))!=null)return 0;
        }catch(RuntimeException ignored){}
        return -1;
    }
    private boolean resolveLightTheme(){
        if(naviNight>=0)return naviNight==0;
        if(homeNight>=0)return homeNight==0;
        if(sysNight<0)sysNight=readStickyIllum();
        if(sysNight>=0)return sysNight==0;
        return context!=null && (context.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_NO;
    }
    private void syncDayNightTheme(){
        boolean nextLight=resolveLightTheme();
        if(nextLight!=lightTheme){lightTheme=nextLight;if(cover!=null && cover.attached())detach();}
    }
    private boolean updateHomeNavFromIntent(android.content.Intent i){
        int pid=i==null?0:i.getIntExtra("pid",0);
        boolean alive=pid<=0 || new java.io.File("/proc/"+pid).isDirectory();
        if(alive && i!=null){
            int hn=i.getIntExtra("navi_night",-1);
            if(hn==0 || hn==1){homeNight=hn;syncDayNightTheme();}
        }
        int phase=-1;
        if(alive && i!=null){
            // Pre-1.0.75 senders supply a veto only, not a shared motion clock.
            phase=i.getIntExtra("nav_phase",i.getBooleanExtra("nav_visible",true)?-1:PanelEdgeHandle.OFF);
            if(phase<0 || phase>PanelEdgeHandle.SHOWN)phase=-1;
        }
        long start=phase<0?0:Math.min(SystemClock.uptimeMillis(),i.getLongExtra("nav_start",0));
        long duration=phase<0?0:Math.min(10000L,Math.max(0L,i.getLongExtra("nav_duration",0)));
        float from=phase<0?0f:i.getFloatExtra("nav_from",0f);
        if(!(from>=0f && from<=1f))from=0f;
        boolean changed=homePhase!=phase || homeStart!=start || homeDuration!=duration || homeFrom!=from || homeNavPid!=pid;
        homeNavPid=alive?pid:0;
        homeNavAliveAt=SystemClock.uptimeMillis();
        homePhase=phase;homeStart=start;homeDuration=duration;homeFrom=from;
        if(changed)awaySince=0;
        edgeHandle.quick.applied(i);
        // 1.0.90: a HOLD/LEAVE ends exactly on time, not at the next 250 ms scan.
        if(ui!=null){
            ui.removeCallbacks(phaseEnd);
            if(phase==PanelEdgeHandle.HOLD || phase==PanelEdgeHandle.LEAVE)ui.postAtTime(phaseEnd,start+duration);
        }
        return changed;
    }
    private final Runnable phaseEnd=new Runnable(){public void run(){syncHomeTransition();}};
    // 1.0.90: the window alpha of updateViewLayout only reaches the screen on this thread's next frame. Releasing the widgets
    // right after it (car: 0.5-1.1 s on this thread) kept the panel, with its stock content switched back on, over the home.
    // Hide first, release once the home is up. Coming back earlier simply finds the widgets still in place.
    private static final long RELEASE_AFTER_MS=300L;
    private long hiddenSince;
    private boolean releaseDue(boolean hidden){
        if(!hidden){hiddenSince=0;return false;}
        long now=SystemClock.uptimeMillis();
        if(hiddenSince==0)hiddenSince=now;
        return now-hiddenSince>=RELEASE_AFTER_MS;
    }
    // Rear camera / screen off: same order, without the wait.
    private final Runnable frameDetach=new Runnable(){public void run(){
        ui.removeCallbacks(this);
        if(restore.blocked() && cover!=null && cover.attached())detach();
    }};
    private void detachAfterFrame(){
        ui.removeCallbacks(openingScan);
        android.view.Choreographer.getInstance().postFrameCallback(new android.view.Choreographer.FrameCallback(){
            public void doFrame(long nanos){ui.post(frameDetach);}
        });
        ui.postDelayed(frameDetach,100L);   // no frames while the screen is off
    }
    // 1.0.91: between leaving navi and the home being up nothing is attached or released any more. A late settings reply used to
    // drop the widgets there and put an empty panel back, which then stayed over the home.
    private boolean leavingHome(){
        return homePhase==PanelEdgeHandle.HOLD || homePhase==PanelEdgeHandle.LEAVE;
    }
    private boolean homeOwnsPanel(){
        return homePhase>PanelEdgeHandle.OFF;
    }
    private boolean priorityPopup(){
        return warmerShowing || climateRequest!=0 || (!K8NoticeBridge.naviCallUi() && phoneState!=null &&
            ((phoneState.kind==kr.blackr.split.core.PhoneState.Kind.INCOMING && (phoneCapabilities&3)==3)
             || (phoneState.kind==kr.blackr.split.core.PhoneState.Kind.ACTIVE && phoneEndControl!=null && phoneEndControl.canEnd())));
    }
    // Called on the UI thread before releasing the cover. PREPARE builds it under
    // a transparent, untouchable window. HOLD keeps the existing height lease.
    private boolean syncPanel(Boolean navFg,boolean priority){
        long now=SystemClock.uptimeMillis();
        if(homeNavPid>0 && now-homeNavAliveAt>=2000L){
            homeNavAliveAt=now;
            if(!new java.io.File("/proc/"+homeNavPid).isDirectory())updateHomeNavFromIntent(null);
        }
        boolean blocked=restore.blocked();
        edgeHandle.quick.allow(mod!=null && mod.enabled() && !priority);
        int phase=PanelEdgeHandle.resolvePhase(homePhase,blocked,priority,navFg,
                awaySince==0?0:now-awaySince,now-homeStart,homeDuration);
        boolean maskButtonOnly=phase==PanelEdgeHandle.SHOWN
                && PanelEdgeHandle.shouldMaskButton(homePhase,blocked,priority,phase);
        if(phase==PanelEdgeHandle.OFF || phase==PanelEdgeHandle.SHOWN)
            edgeHandle.transition(phase,0,0,0f,maskButtonOnly);
        else edgeHandle.transition(phase,homeStart,homeDuration,homeFrom,false);
        return phase==PanelEdgeHandle.OFF;
    }
    private void syncHomeTransition(){
        if(ui==null || mod==null || !mod.enabled())return;
        boolean hide=syncPanel(navigationForeground,priorityPopup()), release=releaseDue(hide);
        if(hide){
            ui.removeCallbacks(openingScan);
            if(release && cover.attached())detach();
        }else if(homePhase!=PanelEdgeHandle.HOLD && homePhase!=PanelEdgeHandle.LEAVE){
            if(!cover.attached() || reservedRoot==null){
                ui.removeCallbacks(scan);scan.run();
                if(!cover.attached() && homePhase==PanelEdgeHandle.PREPARE &&
                    Settings.System.getInt(context.getContentResolver(),"split_screen_status",-1)==1)scanOpeningSoon();
            }
        }
    }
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
        if(!cover.attached() && SystemClock.uptimeMillis()<openingScanUntil)ui.postDelayed(this,48);
    }};
    private void scanOpeningSoon(){
        if(ui==null)return;
        openingScanUntil=SystemClock.uptimeMillis()+384L;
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
            if(HOME_RAIL_ACTION.equals(i.getAction())){
                if(updateHomeNavFromIntent(i))syncHomeTransition();
                return;
            }
            if(HOME_PRIORITY.equals(i.getAction())){
                if(restore.safety(i.getBooleanExtra("safety_blocked",false))){
                    firstLayoutCheck=requestedLayout=confirmedLayout=0;
                    syncPanel(navigationForeground,false);detachAfterFrame();
                }else{
                    syncHomeTransition();
                }
                return;
            }
            if(ILLUM_ON.equals(i.getAction()) || ILLUM_OFF.equals(i.getAction())){
                sysNight=ILLUM_OFF.equals(i.getAction())?1:0;
                syncDayNightTheme();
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
                        syncDayNightTheme();
                    }
                }
                return;
            }
            if(MAP_READY.equals(i.getAction())){
                if(requestedLayout>0 && i.getLongExtra("request",-1)==requestedLayout)
                    confirmedLayout=requestedLayout;
                return;
            }
            boolean camVisible=i.getBooleanExtra("visible",false) || i.getBooleanExtra("camera_visible",false);
            boolean camKnown=i.getBooleanExtra("known",false) || i.hasExtra("camera_visible");
            if(restore.camera(SystemClock.elapsedRealtime(),i.getLongExtra("time",SystemClock.elapsedRealtime()),
                    camKnown,camVisible)){
                firstLayoutCheck=requestedLayout=confirmedLayout=0;
                syncPanel(navigationForeground,false);detachAfterFrame();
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
                events.addAction(ILLUM_ON);
                events.addAction(ILLUM_OFF);
                events.addAction(VOICE_STOCK_SCENE);
                events.addAction(HOME_RAIL_ACTION);
                events.addAction(HOME_PRIORITY);
                sysNight=readStickyIllum();
                android.content.Intent sticky=context.registerReceiver(cameraReceiver,events,null,ui);
                if(sticky!=null && HOME_RAIL_ACTION.equals(sticky.getAction()))updateHomeNavFromIntent(sticky);
                else{
                    android.content.Intent last=context.registerReceiver(null,new android.content.IntentFilter(HOME_RAIL_ACTION));
                    updateHomeNavFromIntent(last);
                }
                lightTheme=resolveLightTheme();
                ui.post(new Runnable(){public void run(){syncHomeTransition();}});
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
        ('if(pickerHost==null)pickerHost=', '''edgeHandle.start(m);edgeHandle.startQuickHide(context,HOME_RAIL_ACTION);setCameraReceiver(m.enabled());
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
        # Keep the upstream worker and retry cadence. Warm the preferences on that
        # worker but read the current value at restore.begin (a close can race it).
        ('final Boolean newBoot=readNewBoot();', '''final Boolean newBoot=readNewBoot();
        if(newBoot!=null){
            try{pages().contains("k8_open");}catch(RuntimeException ignored){}
        }'''),
        # Only the climate opening branch consumes this setting. Keep the live
        # check on the UI thread immediately before a possible toggle.
        ('int splitState=Settings.System.getInt(context.getContentResolver(),"split_screen_status",-1);',
         '''int splitState=(!restore.blocked() && wanted && climateHostReady && climateSession>0)
                    ? Settings.System.getInt(context.getContentResolver(),"split_screen_status",-1) : -1;'''),
        # Separate worker IPC, remaining poll work, main queue delay and UI work.
        # No new thread or timer. Only the first 15 seconds, no settings logged.
        ('workerThread = new HandlerThread("custom-split-config");',
         '''bootStart=SystemClock.uptimeMillis();
            workerThread = new HandlerThread("custom-split-config");'''),
        ('        Bundle snapshot = null;', '''        final long started=SystemClock.uptimeMillis();
        final boolean trace=started-bootStart<15000L;
        Bundle snapshot = null;'''),
        ('        try {\n            Bundle host=new Bundle();', '''        final long answered=trace?SystemClock.uptimeMillis():0;
        if(trace)android.util.Log.i("K8Split","boot snapshot start="+(started-bootStart)
                +" ms="+(answered-started)+" ok="+(snapshot!=null)
                +" main="+(Looper.myLooper()==Looper.getMainLooper()));
        try {
            Bundle host=new Bundle();'''),
        ('        ui.post(new Runnable() { public void run() {\n            warmerShowing=warmer;',
         '''        final long posted=trace?SystemClock.uptimeMillis():0;
        ui.post(new Runnable() { public void run() {
            long entered=trace?SystemClock.uptimeMillis():0;
            warmerShowing=warmer;'''),
        ('        }});\n        if (worker != null) worker.postDelayed(this, 1000);',
         '''            if(trace)android.util.Log.i("K8Split","boot poll start="+(started-bootStart)
                    +" rest="+(posted-answered)+" queue="+(entered-posted)
                    +" apply="+(SystemClock.uptimeMillis()-entered));
        }});
        if (worker != null) worker.postDelayed(this, 1000);'''),
        ('    private final Runnable scan = new Runnable() { public void run() {',
         '''    private long bootStart;
    private boolean firstScan=true;
    private final Runnable scan = new Runnable() { public void run() {
        long scanStart=SystemClock.uptimeMillis();'''),
        ('        ui.postDelayed(this, 250);', '''          finally {
            if(scanStart-bootStart<15000L){
                long duration=SystemClock.uptimeMillis()-scanStart;
                if(firstScan || duration>=100L)
                    android.util.Log.i("K8Split","boot scan start="+(scanStart-bootStart)+" ms="+duration);
                firstScan=false;
            }
        }
        ui.postDelayed(this, 250);'''),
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
        Bundle climateSnapshot=fetchClimateSnapshot(climatePage && polledClimateAttached);
        int polledNight=-1;
        try {
            Bundle ov=context.getContentResolver().call(K8_CLIMATE_HOME,"overlay_state",null,null);
            if(ov!=null)polledNight=ov.getInt("navi_night",-1);
        } catch(RuntimeException ignored) { }
        final int receivedHomeNight=polledNight;'''),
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
                if(restore.inManager()){
                    phoneHostWilling=false;climateHostReady=false;
                    syncPanel(navForeground,false);detachAfterFrame();
                }
            }
            warmerShowing=warmer;
            if(!Boolean.FALSE.equals(navForeground))awaySince=0;
            else if(awaySince==0)awaySince=SystemClock.uptimeMillis();
            boolean hideNonMap=syncPanel(navForeground,priorityPopup());
            if(releaseDue(hideNonMap) && cover!=null && cover.attached())detach();'''),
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
         'boolean hideNonMap=syncPanel(navigationForeground,warmerShowing || climateRequest!=0 || incoming || activePhone), release=releaseDue(hideNonMap); if(hideNonMap && !release && mod!=null && mod.enabled() && cover.attached()){if(!incoming && phonePanelReady){phonePanelReady=false;postPhoneHeartbeat();}ui.postDelayed(this,250);return;} if(!hideNonMap && leavingHome() && !callMustYield && !restore.blocked() && mod!=null && mod.enabled() && !incoming && !activePhone && climateRequest==0 && !warmerShowing){ui.postDelayed(this,250);return;} if (restore.blocked() || hideNonMap || mod == null || !mod.enabled() || !active || callGuard == null || callMustYield || SystemClock.elapsedRealtime()-lastConfig > (cover.attached()?15000L:3500L)) {'),
        ('if(wanted && climateHostReady', 'if(!restore.blocked() && wanted && climateHostReady'),
        ('if(Settings.System.getInt(context.getContentResolver(),"split_screen_status",-1)==1)stockClose();',
         'manualClose();'),
        ('public void close() { stockClose(); }','public void close() { manualClose(); }'),
        ('if(incoming&&state==0', '''boolean priority=incoming || activePhone || climateRequest!=0 || warmerShowing;
                // 1.0.90: stock may close its split by itself while the home is coming up. That is not the user's choice, and the
                // cover must not be torn down before it is hidden (HOLD/LEAVE end on time through phaseEnd).
                if(!priority && state==0 && cover.attached() && (homePhase==PanelEdgeHandle.HOLD || homePhase==PanelEdgeHandle.LEAVE)){
                    ui.postDelayed(this,250);return;
                }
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
                        if((homeOwnsPanel() || Boolean.TRUE.equals(navigationForeground)) && reservedRoot==null){
                            updateReservation(root);
                            if(root==rejectedRoot){ui.postDelayed(this,250);return;}
                        }
                        attach((FrameLayout) candidate);
                    }'''),
        ('if (state != 1 || root == null', '''if (state != 1 || root == null) { rejectedRoot=null; leaseFailCount=0; }
                if (state != 1 || root == null || root==rejectedRoot'''),
        ('if(!themeEnabled||!mediaBottom||cover.showingStock())', '''if(cover.showingStock()||(!homeOwnsPanel() && !Boolean.TRUE.equals(navigationForeground)))'''),
        ('if(heightLease.acquire(root,PanelHeightLease.BAR_TOP))reservedRoot=root;return;',
         '''if(heightLease.acquire(root,PanelHeightLease.BAR_TOP)){
            leaseFailCount=0;
            reservedRoot=root;
        }else if((root.getWidth()==640 || root.getWidth()==644) && root.getHeight()>=PanelHeightLease.BAR_TOP){
            if(++leaseFailCount>=4){gate("lease "+leaseInfo(root));rejectedRoot=root;detach();}
        }return;'''),
        ('boolean safe=root.isShown() && location[0]==1276 && location[1]==0 && root.getWidth()==644 && root.getHeight()==PanelHeightLease.BAR_TOP;',
         '''boolean rootSlot=(location[0]==1280 && root.getWidth()==640)||(location[0]==1276 && root.getWidth()==644);
        boolean safe=root.isShown() && rootSlot && location[1]==0 && root.getHeight()==PanelHeightLease.BAR_TOP;'''),
        ('if(safe!=geometrySafe)', '''safe=safe && parent!=null && (parent.getWidth()==640 || parent.getWidth()==644) && parent.getHeight()==PanelHeightLease.BAR_TOP;
        if(safe){parent.getLocationOnScreen(location);safe=((location[0]==1280 && parent.getWidth()==640)||(location[0]==1276 && parent.getWidth()==644)) && location[1]==0;}
        if(safe!=geometrySafe)gate("geometry safe="+safe+" parent="+(parent==null?"null":parent.getWidth()+"x"+parent.getHeight())+" root="+leaseInfo(root));
        if(safe!=geometrySafe)'''),
        # 1.0.91: a slow settings reply alone must not swap working widgets for the stock page (attached: 15 s, new: 3.5 s).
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
                View root = window(''', '''                gate(restore.inManager()?"nemesis":restore.blocked()?"camera":hideNonMap?"home":mod==null?"no-mod":!mod.enabled()?"mod-off":!active?"inactive"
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
         'if(receivedHomeNight==0 || receivedHomeNight==1)homeNight=receivedHomeNight; boolean nextLight=resolveLightTheme();'),
        ('private void attach(FrameLayout target) {',
         'private void attach(FrameLayout target) { lightTheme=resolveLightTheme(); cover.setLightTheme(lightTheme);'),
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
                        LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(6,6);size.setMargins(0,8,0,8);
                        indicator.addView(dot,size);
                    }
                }else{
                    for(int i=0;i<count;i++){
                        android.graphics.drawable.Drawable bg=indicator.getChildAt(i).getBackground();
                        if(bg instanceof android.graphics.drawable.GradientDrawable)
                            ((android.graphics.drawable.GradientDrawable)bg).setColor((i+1)==current?onCol:offCol);
                    }
                }'''),
        ('FrameLayout.LayoutParams dots=new FrameLayout.LayoutParams(8,-2,Gravity.LEFT|Gravity.CENTER_VERTICAL);\n        dots.leftMargin=4;body.addView(indicator,dots);',
         'FrameLayout.LayoutParams dots=new FrameLayout.LayoutParams(10,-2,Gravity.LEFT|Gravity.CENTER_VERTICAL);\n        dots.leftMargin=9;body.addView(indicator,dots);'),
        ('cover.setWarmerDimmed(warmerShowing);', 'cover.setWarmerDimmed(warmerShowing);cover.refreshRail();'),
        ('if (!cover.attach(target, surface, new StockPanelCover.Listener() { public void close() { manualClose(); }})) { pager.close(); pager = null; return; }',
         'if (!cover.attach(target, surface, new StockPanelCover.Listener() { public void close() { manualClose(); }})) { pager.close(); pager = null; return; } cover.refreshRail();'),
    ])


def cards(folder):
    base = SPLIT/'app/src/kr/blackr/split'
    # K8 card is 616 x 602 (stock 640 slot, upstream INSET=12): behaviour fixes + navbar day/night background sync.
    media = edited(base/'media/MediaCard.java', folder, [
        ('setBackgroundColor(light?0xff45545f:0xff20242b);',
         'setBackgroundColor(light?0xff686765:0xff1b1a1b);'),
        ('int left = dp(24), size = dp(50), top = (dp(68) - size) / 2;',
         'int left = (getWidth() > 0 && getWidth() <= 550) ? dp(20) : dp(24), size = dp(50), top = (dp(68) - size) / 2;'),
        ('public void setSourceMode(int mode,boolean avOff)', '''private int sourceId=Integer.MIN_VALUE;
 private long lastValidTime;
 private String lastTitleText, lastArtistText, lastElapsedText, lastTotalText;
 private int lastProgressVal=-1;
 private boolean titleFitDirty;
 private void fitTextLine(TextView v,float maxSp,float minSp){
  int avail=getWidth()-getPaddingLeft()-getPaddingRight();
  if(avail<=dp(40)){titleFitDirty=true;return;}
  CharSequence cs=v.getText();
  String txt=cs==null?"":cs.toString();
  if(txt.isEmpty()){if(v.isSelected())v.setSelected(false);return;}
  float chosen=maxSp;
  android.util.DisplayMetrics dm=getResources().getDisplayMetrics();
  android.graphics.Paint p=new android.graphics.Paint(v.getPaint());
  while(chosen>minSp){
   p.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,chosen,dm));
   if(p.measureText(txt)<=avail-dp(4))break;
   chosen-=1f;
  }
  float targetPx=android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,chosen,dm);
  if(Math.abs(v.getTextSize()-targetPx)>0.5f)v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,chosen);
  p.setTextSize(targetPx);
  boolean overflow=p.measureText(txt)>avail-dp(2);
  boolean wantSel=overflow && isShown();
  if(v.isSelected()!=wantSel)v.setSelected(wantSel);
 }
 private void refitTextLines(){
  titleFitDirty=false;
  boolean narrow=getWidth()>0 && getWidth()<=550;
  fitTextLine(title,narrow?22f:24f,18f);
  fitTextLine(artist,narrow?16f:17f,14f);
 }
 @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
  super.onSizeChanged(w,h,oldw,oldh);
  if(w!=oldw || titleFitDirty)refitTextLines();
 }
 @Override protected void onVisibilityChanged(View changedView,int visibility){
  super.onVisibilityChanged(changedView,visibility);
  if(visibility!=View.VISIBLE){if(title!=null)title.setSelected(false);if(artist!=null)artist.setSelected(false);}
  else if(title!=null)refitTextLines();
 }
 @Override protected void onDetachedFromWindow(){
  if(title!=null)title.setSelected(false);
  if(artist!=null)artist.setSelected(false);
  super.onDetachedFromWindow();
 }
 public void setSourceMode(int mode,boolean avOff)'''),
        ('if (nextSource == source) return;', 'if (nextSource == source && mode==sourceId) return;'),
        ('if(source==Source.OFF || avOff)clear();','sourceId=mode;clear();'),
        ('controls.setTranslationY(-dp(10));clear();',
         'title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.MARQUEE);title.setMarqueeRepeatLimit(-1);title.setHorizontallyScrolling(true);artist.setSingleLine(true);artist.setEllipsize(TextUtils.TruncateAt.MARQUEE);artist.setMarqueeRepeatLimit(-1);artist.setHorizontallyScrolling(true);controls.setTranslationY(-dp(6));clear();'),
        ('if(MeasureSpec.getMode(heightSpec)==MeasureSpec.EXACTLY && artwork!=null){',
         '''if(MeasureSpec.getMode(widthSpec)==MeasureSpec.EXACTLY){
   int cardW=MeasureSpec.getSize(widthSpec);
   int padH=cardW>0 && cardW<=550?dp(22):dp(28);
   int padT=cardW>0 && cardW<=550?dp(76):dp(78);
   if(getPaddingLeft()!=padH || getPaddingRight()!=padH || getPaddingTop()!=padT)setPadding(padH,padT,padH,0);
  }
  if(MeasureSpec.getMode(heightSpec)==MeasureSpec.EXACTLY && artwork!=null){'''),
        ('public void render(String song,String performer,Playback playback){String s=clean(song),a=clean(performer);title.setText(s==null?"타이틀 정보 없음":s);artist.setText(a==null?"아티스트 정보 없음":a);toggle.setText(playback==Playback.PLAYING?"Ⅱ":"▶");toggle.setContentDescription(playback==Playback.PLAYING?"일시정지":playback==Playback.PAUSED?"재생":"재생 상태 확인 중");}',
         '''public void render(String song,String performer,Playback playback){
  String s=clean(song),a=clean(performer);
  String nextT=s==null?"타이틀 정보 없음":s, nextA=a==null?"아티스트 정보 없음":a;
  boolean textChanged=false;
  if(!TextUtils.equals(lastTitleText,nextT)){lastTitleText=nextT;title.setText(nextT);textChanged=true;}
  if(!TextUtils.equals(lastArtistText,nextA)){lastArtistText=nextA;artist.setText(nextA);textChanged=true;}
  if(textChanged)refitTextLines();
  String nextIcon=playback==Playback.PLAYING?"Ⅱ":"▶";
  if(!TextUtils.equals(toggle.getText(),nextIcon))toggle.setText(nextIcon);
  String nextDesc=playback==Playback.PLAYING?"일시정지":playback==Playback.PAUSED?"재생":"재생 상태 확인 중";
  if(!TextUtils.equals(toggle.getContentDescription(),nextDesc))toggle.setContentDescription(nextDesc);
 }'''),
        ('artRevision++; panelImage=null;', 'lastValidTime=0;artRevision++; panelImage=null;'),
        ('if (!android.text.TextUtils.equals(song,artTitle) || bytes==null || bytes.length==0 || bytes.length>524288 ||\n      java.util.Arrays.equals(displayedBytes,bytes)) return;',
         'boolean songOk=song==null||song.trim().isEmpty()||artTitle==null||artTitle.trim().isEmpty()||song.trim().equalsIgnoreCase(artTitle.trim());\n  if (!songOk || bytes==null || bytes.length==0 || bytes.length>1048576 ||\n      java.util.Arrays.equals(displayedBytes,bytes)) return;'),
        ('while(Math.max(opt.outWidth,opt.outHeight)/opt.inSampleSize>640) opt.inSampleSize*=2;',
         'while(Math.max(opt.outWidth,opt.outHeight)/(opt.inSampleSize*2)>=384) opt.inSampleSize*=2;'),
        ('public void setTimes(long positionMs,long durationMs) {\n  elapsed.setText(clock(positionMs));total.setText(clock(durationMs));\n  progress.setProgress(durationMs>0 && positionMs>=0?(int)(1000.0*positionMs/durationMs):0);\n }',
         '''public void setTimes(long positionMs,long durationMs) {
  long now=android.os.SystemClock.uptimeMillis();
  if(durationMs<=0 || positionMs<0 || positionMs>durationMs){
   if(lastValidTime!=0 && now-lastValidTime<1500)return;
   positionMs=durationMs=-1;
  }else lastValidTime=now;
  String eText=clock(positionMs), tText=clock(durationMs);
  int pVal=durationMs>0 && positionMs>=0?(int)(1000.0*positionMs/durationMs):0;
  if(!TextUtils.equals(lastElapsedText,eText)){lastElapsedText=eText;elapsed.setText(eText);}
  if(!TextUtils.equals(lastTotalText,tText)){lastTotalText=tText;total.setText(tText);}
  if(pVal!=lastProgressVal){lastProgressVal=pVal;progress.setProgress(pVal);}
 }'''),
        ('elapsed.setText("--:--");total.setText("--:--");progress.setProgress(0);toggle.setEnabled(false);',
         'lastElapsedText="--:--";lastTotalText="--:--";lastProgressVal=0;elapsed.setText("--:--");total.setText("--:--");progress.setProgress(0);toggle.setEnabled(false);'),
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
    # K8 1.0.93: the pager keeps the last picture of a page when its session ends (closeKeep) and holds frames back while
    # the pages move (hold): decoding a full-page picture between two animation frames was what made paging stutter.
    base = SPLIT/'app/src/kr/blackr/split'
    return edited(base/'addons/AddonSession.java', folder, [
        ('private Messenger provider;private boolean bound,closed,received;private int layoutId=-1;',
         '''private Messenger provider;private boolean bound,closed,received,hold,hadPicture,keep;private int layoutId=-1;private long firstAt;
    private final java.util.ArrayList<RemoteViews> held=new java.util.ArrayList<RemoteViews>();
    private static final int MAX_HELD=12;
    /** A provider may send its first page in several parts, so a page that was empty takes everything for a moment. */
    private static final long FIRST_PARTS_MS=250L;
    boolean ready(){return received&&!closed;}
    boolean isClosed(){return closed;}
    long firstAt(){return firstAt;}
    void hold(boolean on){
        if(hold==on)return;hold=on;
        if(!on)flush();
    }
    private void flush(){
        if(closed||held.isEmpty())return;
        java.util.ArrayList<RemoteViews> all=new java.util.ArrayList<RemoteViews>(held);held.clear();
        try{for(RemoteViews v:all)display(v);}catch(RuntimeException e){listener.onStatus("위젯 표시 오류");close();}
    }
    private boolean holding(){return hold&&(hadPicture||(firstAt>0&&android.os.SystemClock.uptimeMillis()-firstAt>FIRST_PARTS_MS));}
    private void display(RemoteViews views){
        if(host.getChildCount()==1 && layoutId==views.getLayoutId()) views.reapply(context,host.getChildAt(0));
        else { View result=views.apply(context,host);host.removeAllViews();host.addView(result,new FrameLayout.LayoutParams(-1,-1));layoutId=views.getLayoutId();host.setTag(Integer.valueOf(layoutId)); }
        if(!context.getPackageName().equals(views.getPackage())){
            View page=host.getChildAt(0);
            page.setBackgroundColor(android.graphics.Color.TRANSPARENT);
            if(!"kr.blackr.customsplit".equals(views.getPackage())) page.setPadding(0,0,0,0);
        }
    }
    /** End the subscription but leave the last picture on its page. */
    void closeKeep(){if(closed)return;flush();keep=true;close();}'''),
        ('''            if(host.getChildCount()==1 && layoutId==views.getLayoutId()) views.reapply(context,host.getChildAt(0));
            else { View result=views.apply(context,host);host.removeAllViews();host.addView(result,new FrameLayout.LayoutParams(-1,-1));layoutId=views.getLayoutId(); }
            if(!context.getPackageName().equals(views.getPackage()) && !"kr.blackr.customsplit".equals(views.getPackage())){
                View page=host.getChildAt(0);
                page.setBackgroundColor(android.graphics.Color.TRANSPARENT);
                // The parent already measures to the visible panel bounds.
                page.setPadding(0,0,0,0);
            }
            received=true;ui.removeCallbacks(timeout);listener.onStatus("");''',
         '''            if(holding()){held.add(views);if(held.size()>MAX_HELD)flush();}
            else{if(!held.isEmpty())flush();if(closed)return;display(views);}
            if(firstAt==0)firstAt=android.os.SystemClock.uptimeMillis();
            received=true;ui.removeCallbacks(timeout);listener.onStatus("");'''),
        ('if(closed||bound)throw new IllegalStateException();',
         'if(closed||bound)throw new IllegalStateException();\n        hadPicture=host.getChildCount()==1&&host.getTag() instanceof Integer;if(hadPicture)layoutId=(Integer)host.getTag();'),
        ('host.removeAllViews();provider=null;', 'held.clear();if(!keep){host.removeAllViews();host.setTag(null);}provider=null;'),
    ])


def page_swipe(folder):
    # K8 1.0.93: the finger moves the whole strip (this page + the page next to it, already drawn) and the release carries on
    # from where the finger was. Before, there was nothing next to the page and the new one jumped in from 55%.
    base = SPLIT/'app/src/kr/blackr/split'
    return edited(base/'addons/PageSwipeFrame.java', folder, [
        ('private final float slop; private OnPage listener;private float x,y;private int pointer=-1;private boolean intercept;',
         '''/** The strip of pages inside child 0. */
    public interface Stage { void begin(); boolean toward(int delta); void settled(); }
    private static final int TURN_MS=250,BACK_MS=200;
    private final float slop; private OnPage listener;private Stage stage;private float x,y,base;private int pointer=-1;private boolean intercept,moving;
    private final android.view.animation.Interpolator settle=new android.view.animation.DecelerateInterpolator(2f);
    public void setStage(Stage value){stage=value;}
    private android.view.View strip(){return getChildCount()>0?getChildAt(0):null;}
    /** dy: how far the finger already is from where it went down; the strip starts from where it is, without that jump. */
    private void begin(float dy){
        android.view.View child=strip();if(child==null)return;
        child.animate().setListener(null).cancel();base=child.getTranslationY()-dy;moving=true;
        if(stage!=null){stage.begin();stage.toward(dy<0?1:-1);}
    }
    private void settle(int ms){
        final android.view.View child=strip();if(child==null){finish();return;}
        child.animate().setListener(null).cancel();
        child.animate().translationY(0f).setDuration(ms).setInterpolator(settle).setListener(new android.animation.AnimatorListenerAdapter(){
            private boolean stopped;
            @Override public void onAnimationCancel(android.animation.Animator a){stopped=true;}
            @Override public void onAnimationEnd(android.animation.Animator a){child.animate().setListener(null);if(!stopped)finish();}
        }).start();
    }
    private void finish(){if(!moving||intercept)return;moving=false;if(stage!=null)stage.settled();}
    private void release(float dy,boolean cancelled){
        android.view.View child=strip();int h=getHeight();
        boolean changed=!cancelled&&listener!=null&&Math.abs(dy)>=slop&&listener.onMove(dy<0?1:-1);
        intercept=false;pointer=-1;
        if(child!=null&&changed)child.setTranslationY(Math.max(-h,Math.min(h,child.getTranslationY()+(dy<0?h:-h))));
        settle(changed?TURN_MS:BACK_MS);
    }'''),
        ('*2f);}\n    public void setOnPage', '*2f);setClipChildren(false);} // the pages next to this one lie outside child 0; the parent still clips to this frame\n    public void setOnPage'),
        ('private void drag(float dy){if(getChildCount()>0){android.view.View child=getChildAt(0);child.animate().cancel();child.setTranslationY(Math.max(-getHeight(),Math.min(getHeight(),dy)));}}',
         '''private void drag(float dy){
        android.view.View child=strip();if(child==null)return;
        float to=base+dy;boolean next=stage==null||to==0f||stage.toward(to<0?1:-1);
        if(!next)to*=0.3f; // first / last page: a short pull that comes back
        child.setTranslationY(Math.max(-getHeight(),Math.min(getHeight(),to)));
    }'''),
        ('{intercept=true;drag(dy);return true;}return false;', '{intercept=true;begin(dy);return true;}return false;'),
        ('float dx=e.getX(i)-x,dy=e.getY(i)-y;intercept=Math.abs(dy)>=slop&&Math.abs(dy)>Math.abs(dx)*1.5f;}return true;}',
         'float dx=e.getX(i)-x,dy=e.getY(i)-y;intercept=Math.abs(dy)>=slop&&Math.abs(dy)>Math.abs(dx)*1.5f;if(intercept)begin(dy);}return true;}'),
        ('if(e.getActionMasked()==MotionEvent.ACTION_UP){int i=e.findPointerIndex(pointer);float dy=i>=0?e.getY(i)-y:0;boolean changed=listener!=null&&Math.abs(dy)>=slop&&listener.onMove(dy<0?1:-1);android.view.View child=getChildCount()>0?getChildAt(0):null;if(child!=null){child.animate().cancel();if(changed)child.setTranslationY(dy<0?Math.max(1,getHeight()) : -Math.max(1,getHeight()));child.animate().translationY(0).setDuration(220).start();}pointer=-1;intercept=false;return true;}',
         'if(e.getActionMasked()==MotionEvent.ACTION_UP){int i=e.findPointerIndex(pointer);release(i>=0?e.getY(i)-y:0,false);return true;}'),
        ('if(e.getActionMasked()==MotionEvent.ACTION_CANCEL||e.getActionMasked()==MotionEvent.ACTION_POINTER_DOWN){if(getChildCount()>0)getChildAt(0).animate().translationY(0).setDuration(160).start();pointer=-1;intercept=false;return true;}',
         'if(e.getActionMasked()==MotionEvent.ACTION_CANCEL||e.getActionMasked()==MotionEvent.ACTION_POINTER_DOWN){release(0,true);return true;}'),
    ])


def between(code, first, last, new):
    # Replace from the line of <first> up to (not including) <last>; both must be there once.
    if code.count(first) != 1 or code.count(last) != 1 or code.index(first) > code.index(last):
        raise ValueError('unrecognized block: ' + first)
    return code[:code.index(first)] + new + code[code.index(last):]


def addon_pager(folder):
    # 1.0.52: "연결 중" 350ms 유예로 빠른 위젯 전환 시 깜빡임 제거.
    # K8 1.0.93: every page has its own box in one strip. The pages above and below are fetched while nothing moves and kept
    # as pictures (their sessions end at once: no steady cost), refreshed the moment a drag heads for them, and simply become
    # the current page when the drag lands. Reuse new-gen ordering, keeping the 1.0.3 session API and bounded swipes.
    files = [ORDER_SRC/name for name in ('AddonPager.java','PageOrdering.java')]
    if hashlib.sha256(b''.join(p.read_text(encoding='utf8').encode() for p in files)).hexdigest()!=ORDER_SHA:
        raise ValueError('unexpected page ordering sources')
    path = edited(files[0], folder, [
        ('public final class AddonPager {','public final class AddonPager implements PageSwipeFrame.Stage {'),
        ('orderKeys=translateOrder(keys);setPages(requested);',
         'if(!visible && orderKeys==null)index=-1;orderKeys=translateOrder(keys);setPages(requested);'),
        ('private int index=-1; private AddonSession session; private boolean visible;',
         'private int index=-1; private boolean visible;'),
        ('private Runnable retry;private int generation,retries;',
         'private Runnable retry,connectingStatus;private int generation,retries;'),
    ])
    code = path.read_text(encoding='utf8')
    code = between(code, '    public boolean move(int delta){', '    /** Select a built-in page', PAGER_MOVE)
    code = between(code, '    private void show(){', '    private void scheduleRetry(', PAGER_SHOW)
    code = between(code, '    private void closeSession(){', '    public void close(){', PAGER_CLOSE)
    path.write_text(code, encoding='utf8')
    return path


PAGER_MOVE = '''    public boolean move(int delta){
        if(!visible||index<0||delta==0)return false;
        int step=delta<0?-1:1,next=index+step;if(next<0||next>=pageCount())return false;
        Slot from=cur,to=near(step);
        cancelRetry();cancelConnecting();retries=0;generation++;
        if(from!=null&&from.session!=null){from.session.closeKeep();from.session=null;}
        if(from!=null)from.at=from.empty()?0:android.os.SystemClock.uptimeMillis();
        index=next;cur=to;
        // Only the two pages next to the new one stay.
        for(Slot s:new ArrayList<Slot>(slots))if(s!=to&&s!=from)drop(s);
        place();
        activate(to);
        if(!moving){settled();}
        return true;
    }
    /** One page: its own box in the strip, with the session that is feeding it (none for a kept picture). */
    private static final class Slot {
        final String key;final FrameLayout box;AddonSession session;long at;boolean failed;int fetch;
        Slot(String key,FrameLayout box){this.key=key;this.box=box;}
        boolean empty(){return box.getChildCount()==0;}
    }
    private final List<Slot> slots=new ArrayList<Slot>();
    private Slot cur;private boolean moving;
    /** Wait this long after the page has settled before fetching the ones next to it. */
    private static final long IDLE_MS=700L;
    /** A kept picture older than this is fetched again (one page at a time, nothing moving). */
    private static final long STALE_MS=120000L;
    /** Providers send a page in parts and web widgets fill in a little later. */
    private static final long FETCH_TAIL_MS=700L;
    private final Runnable fetchTick=new Runnable(){public void run(){fetchNext();}};
    private AddonDiscovery.Addon addonAt(int i){int p=positions.get(i);return p<pages.size()?pages.get(p):null;}
    private Slot find(String key){for(Slot s:slots)if(key!=null&&key.equals(s.key))return s;return null;}
    private String slotKey(int i){String k=pageKey(i);return k!=null?k:"extra:"+positions.get(i);}
    private Slot slot(int i){
        String key=slotKey(i);Slot s=find(key);
        if(s==null){
            s=new Slot(key,new FrameLayout(context));slots.add(s);
            host.addView(s.box,new FrameLayout.LayoutParams(-1,-1));
            int p=positions.get(i);
            if(p>=pages.size()){
                View extra=extraPages.get(p-pages.size());
                if(extra.getParent() instanceof android.view.ViewGroup)((android.view.ViewGroup)extra.getParent()).removeView(extra);
                s.box.addView(extra,new FrameLayout.LayoutParams(-1,-1));
            }
            place(); // never over the page in view
        }
        return s;
    }
    private Slot near(int step){Slot s=slot(index+step);return s;}
    /** Boxes lie above and below the current page; the gesture moves the host that holds them. */
    private void place(){
        int h=host.getHeight();
        for(Slot s:slots){int at=-1;for(int i=0;i<pageCount();i++)if(s.key.equals(slotKey(i))){at=i;break;}
            s.box.setTranslationY(at<0?0:(at-index)*(float)h);}
    }
    private void layer(View v,boolean on){
        int want=on&&v.isHardwareAccelerated()?View.LAYER_TYPE_HARDWARE:View.LAYER_TYPE_NONE;
        if(v.getLayerType()!=want)v.setLayerType(want,null);
    }
    private void drop(Slot s){
        if(s.session!=null){s.session.close();s.session=null;}
        layer(s.box,false);s.box.removeAllViews();host.removeView(s.box);slots.remove(s);
    }
    /** A drag has begun: keep every page still inside while the strip moves. */
    @Override public void begin(){
        ui.removeCallbacks(fetchTick);moving=true;
        for(Slot s:slots)if(s.session!=null)s.session.hold(true);
        place();
    }
    /** The drag heads for this side: show that page and start feeding it now. False = no page there. */
    @Override public boolean toward(int delta){
        if(!visible||cur==null)return false;
        int to=index+(delta<0?-1:1);if(to<0||to>=pageCount())return false;
        Slot s=slot(to);
        if(s.session==null&&!s.failed)feed(s,to,false);
        return true;
    }
    /** Everything stands still again. */
    @Override public void settled(){
        moving=false;if(!visible)return;
        for(Slot s:new ArrayList<Slot>(slots)){
            if(s!=cur){
                if(s.session!=null){s.session.closeKeep();s.session=null;if(!s.empty())s.at=android.os.SystemClock.uptimeMillis();}
                s.failed=false;
            }else{layer(s.box,false);if(s.session!=null)s.session.hold(false);}
        }
        fetchSoon(IDLE_MS);
    }
    private void fetchSoon(long ms){ui.removeCallbacks(fetchTick);if(visible)ui.postDelayed(fetchTick,ms);}
    /**
     * A kept picture goes to the GPU while nothing moves; doing that in the first frame of a drag dropped that frame.
     * Built-in pages keep changing by themselves, so they get no layer.
     */
    private boolean upload(){
        for(Slot s:slots){
            if(s==cur||s.session!=null||s.empty()||s.key.startsWith("builtin:")||s.key.startsWith("extra:")||s.box.getLayerType()==View.LAYER_TYPE_HARDWARE)continue;
            layer(s.box,true);
            if(s.box.getLayerType()!=View.LAYER_TYPE_HARDWARE)return false;
            s.box.buildLayer();return true;
        }
        return false;
    }
    private void fetchNext(){
        if(!visible||moving||cur==null||index<0)return;
        if(host.getHeight()<=0){fetchSoon(IDLE_MS);return;}
        if(upload()){fetchSoon(100L);return;} // one at a time
        AddonDiscovery.Addon now=addonAt(index);
        if(now!=null&&(cur.session==null||!cur.session.ready())){fetchSoon(IDLE_MS);return;} // the page in view comes first
        long t=android.os.SystemClock.uptimeMillis(),wait=STALE_MS;
        for(int step=1;step>=-1;step-=2){
            int i=index+step;if(i<0||i>=pageCount())continue;
            Slot s=slot(i);place();
            AddonDiscovery.Addon a=addonAt(i);
            if(a==null||s.session!=null)continue;                                              // a built-in page is always there
            if(now!=null&&now.component.equals(a.component))continue;                          // one client per service
            long age=t-s.at;
            if(s.at!=0&&age<STALE_MS){wait=Math.min(wait,STALE_MS-age);continue;}
            s.at=t;feed(s,i,true);
            return; // one at a time; the end of this fetch looks again
        }
        fetchSoon(Math.max(1000L,wait));
    }
    /** Subscribe a page that is not the current one. fetch = only for its picture, end again once it is complete. */
    private void feed(final Slot s,int i,final boolean fetch){
        AddonDiscovery.Addon a=addonAt(i);if(a==null)return;
        final AddonSession[] own=new AddonSession[1];
        own[0]=new AddonSession(context,a,s.box,new AddonSession.Listener(){public void onStatus(String value){slotStatus(s,own[0],value,fetch);}});
        s.session=own[0];
        own[0].setTheme(lightTheme ? kr.blackr.split.sdk.WidgetProtocol.THEME_LIGHT : kr.blackr.split.sdk.WidgetProtocol.THEME_DARK);
        own[0].hold(moving);
        own[0].start();
    }
    private void slotStatus(final Slot s,final AddonSession from,String value,boolean fetch){
        if(!visible||from==null||s.session!=from)return;
        if(s==cur){currentStatus(value);return;}
        if(value.isEmpty()){
            if(fetch&&s.fetch==0){s.fetch=1;ui.postDelayed(new Runnable(){public void run(){
                s.fetch=0;
                if(s.session!=from||s==cur||moving)return; // taken over by a drag
                from.closeKeep();s.session=null;s.at=android.os.SystemClock.uptimeMillis();fetchSoon(300L);
            }},FETCH_TAIL_MS);}
        }else{ // no answer: leave that page empty, it is asked again when it is really opened
            s.session=null;s.failed=moving;if(!moving)fetchSoon(IDLE_MS);
        }
    }
'''

PAGER_SHOW = '''    private void show(){
        closeSession();
        if(index<0){listener.onPage(0,0,"");listener.onStatus("분할화면 설정에서 위젯을 추가해 주세요");return;}
        cur=slot(index);place();activate(cur);
        fetchSoon(IDLE_MS);
    }
    /** Make this box the page in view. A session a drag already started simply goes on. */
    private void activate(Slot s){
        int position=positions.get(index);
        if(position>=pages.size()){listener.onPage(index+1,pageCount(),extraTitles.get(position-pages.size()));listener.onStatus("");return;}
        AddonDiscovery.Addon a=pages.get(position);listener.onPage(index+1,pageCount(),a.showTitle ? a.title : "");listener.onStatus("");
        s.failed=false;
        if(s.session!=null&&s.session.ready())return;
        final int attempt=generation;
        connectingStatus=new Runnable(){public void run(){connectingStatus=null;if(visible&&attempt==generation&&cur!=null&&cur.session!=null&&cur.empty())listener.onStatus("연결 중");}};
        ui.postDelayed(connectingStatus,350L);
        if(s.session==null)feed(s,index,false);
    }
    private void currentStatus(String value){
        cancelConnecting();
        listener.onStatus(value);
        if(value.isEmpty()){retries=0;cancelRetry();}
        else if(!"연결 중".equals(value))scheduleRetry(generation);
    }
    private void cancelConnecting(){if(connectingStatus!=null){ui.removeCallbacks(connectingStatus);connectingStatus=null;}}
'''

PAGER_CLOSE = '''    private void closeSession(){
        cancelConnecting();ui.removeCallbacks(fetchTick);
        host.animate().setListener(null).cancel();host.setTranslationY(0f);moving=false;
        generation++;cancelRetry();
        for(Slot s:new ArrayList<Slot>(slots))drop(s);
        slots.clear();cur=null;host.removeAllViews();
    }
'''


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


def media_adapter(folder):
    # 1.0.71: Robust playstate parsing (Boolean/Number/String) + ignore -1/unknown sentinels so 1Hz time
    # updates never overwrite PLAYING -> UNKNOWN (fixes USB stuck ▶ and GitHub #15 play-button flicker).
    return edited(SPLIT/'hook/src/splitmedia/StockMediaAdapter.java', folder, [
        ('''            boolean hasTitle=radio ? b.containsKey("frq_total") : b.containsKey(titleKey);
            String title=radio ? radioTitle(b,currentMode) : string(b,titleKey);
            if(radio && hasTitle && title==null) return null;''',
         '''            boolean hasTitle=radio ? b.containsKey("frq_total") : b.containsKey(titleKey);
            String title=radio ? radioTitle(b,currentMode) : string(b,titleKey);
            if(radio && hasTitle && title==null) return null;
            if(!radio && hasTitle && (title==null || title.trim().isEmpty())
                    && (currentMode==49||currentMode==115||currentMode==116||currentMode==131||currentMode==132))
                hasTitle=false;'''),
        ('''            boolean hasPlayback=!radio && b.containsKey("playstate");
            MediaSnapshot.Playback playing=MediaSnapshot.Playback.UNKNOWN;
            if(hasPlayback){Object raw=b.get("playstate");int v=raw instanceof Integer?(Integer)raw:-1;
                if(v==1)playing=MediaSnapshot.Playback.PLAYING;
                else if(v==0 || (currentMode==115&&v==2))playing=MediaSnapshot.Playback.PAUSED;
            }''',
         '''            boolean hasPlayback=!radio && b.containsKey("playstate");
            MediaSnapshot.Playback playing=MediaSnapshot.Playback.UNKNOWN;
            if(hasPlayback){
                Object raw=b.get("playstate");
                if(raw instanceof Boolean){
                    playing=((Boolean)raw).booleanValue()?MediaSnapshot.Playback.PLAYING:MediaSnapshot.Playback.PAUSED;
                }else if(raw instanceof Number){
                    int v=((Number)raw).intValue();
                    if(v==1)playing=MediaSnapshot.Playback.PLAYING;
                    else if(v==0 || (currentMode==115&&v==2))playing=MediaSnapshot.Playback.PAUSED;
                    else hasPlayback=false;
                }else if(raw instanceof CharSequence){
                    String sv=raw.toString().trim();
                    if("1".equals(sv)||"true".equalsIgnoreCase(sv))playing=MediaSnapshot.Playback.PLAYING;
                    else if("0".equals(sv)||"false".equalsIgnoreCase(sv)||(currentMode==115&&"2".equals(sv)))playing=MediaSnapshot.Playback.PAUSED;
                    else hasPlayback=false;
                }else{
                    hasPlayback=false;
                }
                if(hasPlayback && b.containsKey("update_key")){
                    Object uo=b.get("update_key");
                    if(uo instanceof Number && (((Number)uo).intValue()&0x2000)==0 && playing==MediaSnapshot.Playback.UNKNOWN)hasPlayback=false;
                }
            }'''),
    ])


def media_state(folder):
    # 1.0.71: Infer PLAYING when playback position advances for USB/BT/CarPlay/AA/Streaming
    # (prevents stuck ▶ when split opens mid-song and stock only sends 1Hz time ticks without playstate).
    return edited(SPLIT/'hook/src/splitmedia/MediaState.java', folder, [
        ('''        if(streaming && !hasPlayback && hasPosition && title!=null && !title.isEmpty()
                && position>=0 && nextPosition>position)
            playback=MediaSnapshot.Playback.PLAYING;''',
         '''        boolean timed=streaming||source==49||source==54||source==115||source==116;
        if(timed && !hasPlayback && hasPosition && title!=null && !title.isEmpty()
                && position>=0 && nextPosition>position && nextPosition-position<=5000L)
            playback=MediaSnapshot.Playback.PLAYING;'''),
    ])


def call_guard(folder):
    # 1.0.94 (EV6/CVEV): 난독화 싱글톤 필드명(K8=nG)이 다른 펌웨어에서도 SplitScreenHome 자기 타입 static 필드를 유일 탐색.
    return edited(HOOK/'StockCallGuard.java', folder, [
        ('Field instance=owner.getDeclaredField("nG"), status=owner.getDeclaredField("mCallStatus");\n'
         '   if(!java.lang.reflect.Modifier.isStatic(instance.getModifiers())||status.getType()!=Integer.TYPE)return true;',
         'Field instance=findSingleton(owner), status=owner.getDeclaredField("mCallStatus");\n'
         '   if(instance==null||!java.lang.reflect.Modifier.isStatic(instance.getModifiers())||status.getType()!=Integer.TYPE)return true;'),
        ('  }catch(Exception e){return true;}catch(LinkageError e){return true;}\n }\n}',
         '  }catch(Exception e){return true;}catch(LinkageError e){return true;}\n }\n'
         ' private static Field findSingleton(Class<?> owner){\n'
         '  try{Field f=owner.getDeclaredField("nG");if(java.lang.reflect.Modifier.isStatic(f.getModifiers())&&f.getType()==owner)return f;}catch(NoSuchFieldException ignored){}\n'
         '  Field found=null;\n'
         '  for(Field f:owner.getDeclaredFields())if(java.lang.reflect.Modifier.isStatic(f.getModifiers())&&f.getType()==owner){if(found!=null)return null;found=f;}\n'
         '  return found;\n'
         ' }\n}'),
    ])


def phone_end(folder):
    # 1.0.94 (EV6/CVEV): StockPhoneEndControl 도 동일한 SplitScreenHome static 싱글톤 유일 탐색 폴백 적용.
    return edited(HOOK/'StockPhoneEndControl.java', folder, [
        ('if(owner==null)return null;Field singleton=owner.getDeclaredField("nG"),status=owner.getDeclaredField("mCallStatus");if(!Modifier.isStatic(singleton.getModifiers())||status.getType()!=Integer.TYPE)return null;',
         'if(owner==null)return null;Field singleton=findSingleton(owner),status=owner.getDeclaredField("mCallStatus");if(singleton==null||!Modifier.isStatic(singleton.getModifiers())||status.getType()!=Integer.TYPE)return null;'),
        (' public boolean endActiveCall(){try{Object target=activeTarget();if(target==null)return false;owner.getMethod("ah",Integer.TYPE).invoke(target,0);return true;}catch(Exception e){return false;}catch(LinkageError e){return false;}}\n}',
         ' public boolean endActiveCall(){try{Object target=activeTarget();if(target==null)return false;owner.getMethod("ah",Integer.TYPE).invoke(target,0);return true;}catch(Exception e){return false;}catch(LinkageError e){return false;}}\n'
         ' private static Field findSingleton(Class<?> owner){\n'
         '  try{Field f=owner.getDeclaredField("nG");if(Modifier.isStatic(f.getModifiers())&&f.getType()==owner)return f;}catch(NoSuchFieldException ignored){}\n'
         '  Field found=null;\n'
         '  for(Field f:owner.getDeclaredFields())if(Modifier.isStatic(f.getModifiers())&&f.getType()==owner){if(found!=null)return null;found=f;}\n'
         '  return found;\n'
         ' }\n}'),
    ])


def bluetooth_panel(folder):
    return edited(SPLIT/'hook/src/kr/blackr/split/media/BluetoothPanelState.java', folder, [
        ('home = field(host, "nG", host);\n        view = field(host, "oI", panel);',
         'home = uniqueField(host, "nG", host, true);\n        view = uniqueField(host, "oI", panel, false);'),
        ('artwork = field(panel, "vV", Bitmap.class);',
         'artwork = uniqueField(panel, "vV", Bitmap.class, false);'),
        ('private static Field field(Class<?> owner, String name, Class<?> type) throws NoSuchFieldException {',
         'private static Field uniqueField(Class<?> owner, String name, Class<?> type, boolean wantStatic) throws NoSuchFieldException {\n'
         '        try {\n'
         '            Field f = owner.getDeclaredField(name);\n'
         '            if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) == wantStatic && f.getType() == type) {\n'
         '                f.setAccessible(true);\n'
         '                return f;\n'
         '            }\n'
         '        } catch (NoSuchFieldException ignored) { }\n'
         '        Field found = null;\n'
         '        for (Field f : owner.getDeclaredFields()) {\n'
         '            if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) == wantStatic && f.getType() == type) {\n'
         '                if (found != null) throw new NoSuchFieldException(name);\n'
         '                found = f;\n'
         '            }\n'
         '        }\n'
         '        if (found == null) throw new NoSuchFieldException(name);\n'
         '        found.setAccessible(true);\n'
         '        return found;\n'
         '    }\n\n'
         '    private static Field field(Class<?> owner, String name, Class<?> type) throws NoSuchFieldException {'),
        ('String callbackTitle) throws', 'String callbackTitle, StockMetadataFeed metadata) throws'),
        ('listener.onMedia(state);', 'metadata.noteStock(state);\n        listener.onMedia(state);'),
    ])


def metadata_feed(folder):
    # 1.0.71: Support direct artwork_uri loading (USB content:///file://) + K8 Home cover & playback bridge
    # (content://io.github.k8home.callhost "k8_media_state"), version-gated for 0-byte steady-state polls.
    return edited(SPLIT/'hook/src/kr/blackr/split/media/StockMetadataFeed.java', folder, [
        ('listener.onMedia(snapshot);', 'noteStock(snapshot);listener.onMedia(snapshot);'),
        ('private final StationArtworkFeed station;',
         '''private final StationArtworkFeed station;
    private final android.os.Handler uiHandler, workerHandler;
    private static final android.net.Uri K8_HOME_HOST=android.net.Uri.parse("content://io.github.k8home.callhost");
    private volatile long homeCoverVersion=-1L;
    private volatile String lastLoadedUri="";
    private String stockTitle="";
    void noteStock(MediaSnapshot value){
        if(value.mode==mode && value.title!=null && !value.title.equals(stockTitle)){
            stockTitle=value.title;
            homeCoverVersion=-1L;
        }
    }
    static boolean matchesStock(String stock,String title,String raw){
        return stock.isEmpty() || stock.equals(title) || (!raw.isEmpty() && stock.equals(raw));
    }
    private volatile long feedSession;'''),
        ('this.context = context;\n        this.listener = listener;',
         'this.context = context;\n        this.listener = listener;\n        this.uiHandler = ui;\n        this.workerHandler = worker;'),
        ('mode = next;\n        streaming.select(mode);station.select(mode);',
         'mode = next;\n        feedSession++;\n        homeCoverVersion=-1L;\n        lastLoadedUri="";\n        stockTitle="";\n        streaming.select(mode);station.select(mode);'),
        ('context.sendBroadcast(new Intent("com.hkmc.request.widgetupdate").setPackage(pkg));',
         'context.sendBroadcast(new Intent("com.hkmc.request.widgetupdate").setPackage(pkg));\n            syncHome(mode);'),
        ('''            listener.onMedia(value);
            if(mode==2||mode==3||mode==4)station.requestStationLogo(mode,value.title,value.artist);
            try {
                if(mode==129)station.requestNature(value.title,intent.getStringExtra("artwork_uri"));
                byte[] bytes=intent.getByteArrayExtra("artwork_raw_image");
                if(bytes!=null && bytes.length<=524288) listener.onArtwork(value.title,bytes);
            } catch(RuntimeException ignoredMalformedArt) {}''',
         '''            noteStock(value);
            listener.onMedia(value);
            if(mode==2||mode==3||mode==4)station.requestStationLogo(mode,value.title,value.artist);
            try {
                String artUri=intent.getStringExtra("artwork_uri");
                if(mode==129)station.requestNature(value.title,artUri);
                byte[] bytes=intent.getByteArrayExtra("artwork_raw_image");
                if(bytes!=null && bytes.length>0 && bytes.length<=1048576) listener.onArtwork(value.title,bytes);
                else if(mode!=129 && artUri!=null && !artUri.trim().isEmpty()) loadArtworkUri(mode,value.title,artUri.trim());
            } catch(RuntimeException ignoredMalformedArt) {}'''),
        ('''        }
    }
}''',
         '''        }
    }
    void syncHome(final int targetMode){
        if(targetMode!=49 && targetMode!=54 && targetMode!=115 && targetMode!=116 && targetMode!=131 && targetMode!=132 && targetMode!=129)return;
        final long sess=feedSession;
        final long knownVer=homeCoverVersion;
        workerHandler.post(new Runnable(){public void run(){
            if(sess!=feedSession || targetMode!=mode)return;
            android.os.Bundle req=new android.os.Bundle();
            req.putInt("mode",targetMode);
            req.putLong("cover_version",knownVer);
            android.os.Bundle res=null;
            try{res=context.getContentResolver().call(K8_HOME_HOST,"k8_media_state",null,req);}
            catch(RuntimeException ignored){}
            if(res==null || res.isEmpty())return;
            final String hTitle=res.getString("title","");
            final String hRaw=res.getString("raw_filename","");
            final String hArtist=res.getString("artist","");
            final int hPlay=res.getInt("playing",-1);
            final long hPos=res.getLong("position",-1L);
            final long hDur=res.getLong("duration",-1L);
            final long hVer=res.getLong("cover_version",-1L);
            final String hCoverTitle=res.getString("cover_title","");
            final String hCoverRaw=res.getString("cover_raw_filename","");
            final byte[] hBytes=res.getByteArray("cover_bytes");
            uiHandler.post(new Runnable(){public void run(){
                if(sess!=feedSession || targetMode!=mode)return;
                // BT callback/panel and widget titles are authoritative, including while a poll is in flight.
                // Never relabel an old cover or merge another track's time/artist into this one.
                // Do not transfer the same rejected image every 900 ms. A new stock title resets the key.
                if(hVer>=0L && hBytes!=null)homeCoverVersion=hVer;
                if(!matchesStock(stockTitle,hTitle,hRaw))return;
                if(!hTitle.isEmpty() && (stockTitle.isEmpty() || stockTitle.equals(hRaw) || hPlay==0 || hPlay==1)){
                    listener.onMedia(adapter.streaming(targetMode,hTitle,hArtist,hPlay,hPos,hDur));
                }
                if(hVer>=0L && hBytes!=null && hBytes.length>0){
                    if(!hTitle.isEmpty() && (hTitle.equals(hCoverTitle) || (!hRaw.isEmpty() && hRaw.equals(hCoverRaw))))
                        listener.onArtwork(hTitle,hBytes);
                }
            }});
        }});
    }
    private void loadArtworkUri(final int targetMode,final String songTitle,final String uriStr){
        if(uriStr.equals(lastLoadedUri))return;
        lastLoadedUri=uriStr;
        final long sess=feedSession;
        workerHandler.post(new Runnable(){public void run(){
            if(sess!=feedSession || targetMode!=mode)return;
            byte[] encoded=readUriAsJpeg(uriStr);
            if(encoded==null || encoded.length==0)return;
            final byte[] data=encoded;
            uiHandler.post(new Runnable(){public void run(){
                if(sess!=feedSession || targetMode!=mode)return;
                listener.onArtwork(songTitle,data);
            }});
        }});
    }
    private byte[] readUriAsJpeg(String uriStr){
        java.io.InputStream in=null;
        android.graphics.Bitmap bmp=null;
        try{
            if(uriStr.startsWith("content://")||uriStr.startsWith("file://")){
                in=context.getContentResolver().openInputStream(android.net.Uri.parse(uriStr));
            }else if(uriStr.startsWith("/")){
                java.io.File f=new java.io.File(uriStr);
                if(f.isFile()&&f.canRead())in=new java.io.FileInputStream(f);
            }
            if(in==null)return null;
            java.io.ByteArrayOutputStream raw=new java.io.ByteArrayOutputStream();
            byte[] buf=new byte[8192];
            int n,total=0;
            while((n=in.read(buf))>0){total+=n;if(total>2*1024*1024)return null;raw.write(buf,0,n);}
            byte[] bytes=raw.toByteArray();
            if(bytes.length<32)return null;
            if(bytes.length<=524288)return bytes;
            android.graphics.BitmapFactory.Options o=new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds=true;android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length,o);
            if(o.outWidth<=0||o.outHeight<=0)return null;
            o.inJustDecodeBounds=false;o.inSampleSize=1;
            while(Math.max(o.outWidth,o.outHeight)/(o.inSampleSize*2)>=384)o.inSampleSize*=2;
            bmp=android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length,o);
            if(bmp==null)return null;
            java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();
            return bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG,88,out)&&out.size()<=524288?out.toByteArray():null;
        }catch(Exception ignored){return null;}
        finally{
            if(in!=null)try{in.close();}catch(Exception ignored){}
            if(bmp!=null)bmp.recycle();
        }
    }
}'''),
    ])


def media_controller(folder):
    # 1.0.71: Route PLAY_PAUSE through K8 Home's car-verified StockTransport/MediaKeys bridge
    # (content://io.github.k8home.callhost "k8_media_command") since AudioManager.dispatchMediaKeyEvent
    # is a no-op on K8 Gen5W for USB/Melon/Genie/Nature/CarPlay/AA, plus optimistic instant toggle feedback
    # and periodic K8 Home cover/state hydration.
    return edited(SPLIT/'hook/src/kr/blackr/split/media/BluetoothMediaController.java', folder, [
        ('private String lastDiagnostic="";',
         '''private String lastDiagnostic="";
 private static final android.net.Uri K8_HOME_HOST=android.net.Uri.parse("content://io.github.k8home.callhost");
 private MediaSnapshot lastSnapshot;
 private int optMode=-1;
 private MediaSnapshot.Playback optPlayback;
 private long optAt;
 private long lastHomeSyncAt;
 private final Listener bridgeListener;
 private MediaSnapshot reconcile(MediaSnapshot value){
  if(value==null)return null;
  long now=SystemClock.elapsedRealtime();
  MediaSnapshot.Playback pb=value.playback;
  if(optPlayback!=null && optMode==value.mode && now-optAt<2500L){
   if(pb==optPlayback){optPlayback=null;}
   else if(pb==MediaSnapshot.Playback.PLAYING && optPlayback==MediaSnapshot.Playback.PAUSED && now-optAt>1500L){optPlayback=null;}
   else if(pb==MediaSnapshot.Playback.UNKNOWN || now-optAt<1500L){
    value=new MediaSnapshot(value.mode,value.title,value.artist,optPlayback,value.positionMs,value.durationMs,value.generation);
   }
  }else if(optPlayback!=null && (optMode!=value.mode || now-optAt>=2500L)){
   optPlayback=null;
  }
  lastSnapshot=value;
  return value;
 }'''),
        ('this.context=context;this.ui=ui;this.listener=listener;thread=new HandlerThread("split-media-probe");thread.start();worker=new Handler(thread.getLooper());\n  metadata=new StockMetadataFeed(context,listener,ui,worker);',
         '''this.context=context;this.ui=ui;this.listener=listener;
  this.bridgeListener=new Listener(){
   public void onMedia(MediaSnapshot value){MediaSnapshot r=reconcile(value);if(r!=null)listener.onMedia(r);}
   public void onArtwork(String title,byte[] data){listener.onArtwork(title,data);}
   public void onBluetoothArtwork(String title,android.graphics.Bitmap image){listener.onBluetoothArtwork(title,image);}
   public void onUnavailable(){lastSnapshot=null;optPlayback=null;listener.onUnavailable();}
   public void onSourceMode(int m,boolean off){listener.onSourceMode(m,off);}
  };
  thread=new HandlerThread("split-media-probe");thread.start();worker=new Handler(thread.getLooper());
  metadata=new StockMetadataFeed(context,bridgeListener,ui,worker);'''),
        ('new StockBluetoothFeed.Listener(){public void onSnapshot(MediaSnapshot value){callbackTitle=value.title;listener.onMedia(value);}}',
         'new StockBluetoothFeed.Listener(){public void onSnapshot(MediaSnapshot value){callbackTitle=value.title;metadata.noteStock(value);bridgeListener.onMedia(value);}}'),
        ('if(displayMode==54 && panelState!=null){try{panelState.read(listener,callbackTitle);}catch(RuntimeException|IllegalAccessException ignored){}}else callbackTitle=null;',
         'if(displayMode==54 && panelState!=null){try{panelState.read(bridgeListener,callbackTitle,metadata);}catch(RuntimeException|IllegalAccessException ignored){}}else callbackTitle=null;\n  if(displayMode>0){long nowSync=SystemClock.elapsedRealtime();if(nowSync-lastHomeSyncAt>=900L){lastHomeSyncAt=nowSync;metadata.syncHome(displayMode);}}'),
        ('lastCommand=now;\n  worker.post(new Runnable(){public void run(){',
         '''lastCommand=now;
  if(toggle && lastSnapshot!=null && lastSnapshot.mode==source){
   optMode=source;
   optPlayback=lastSnapshot.playback==MediaSnapshot.Playback.PLAYING?MediaSnapshot.Playback.PAUSED:MediaSnapshot.Playback.PLAYING;
   optAt=now;
   MediaSnapshot optimistic=new MediaSnapshot(lastSnapshot.mode,lastSnapshot.title,lastSnapshot.artist,optPlayback,lastSnapshot.positionMs,lastSnapshot.durationMs,lastSnapshot.generation);
   lastSnapshot=optimistic;
   listener.onMedia(optimistic);
  }
  worker.post(new Runnable(){public void run(){'''),
        ('''   if(source==54 && key==android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && feed.canToggle()){feed.toggle();return;}
   if(key!=android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE){
    // 5W maps the theme's previous/next controls to CHANNEL_UP / CHANNEL_DOWN.
    sendTrackKey(key==android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS?166:167);
    return;
   }
   android.media.AudioManager audio=(android.media.AudioManager)context.getSystemService(Context.AUDIO_SERVICE);''',
         '''   if(source==54 && key==android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && feed.canToggle()){feed.toggle();return;}
   if(key==android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE){
    try{
     android.os.Bundle req=new android.os.Bundle();
     req.putInt("mode",source);
     req.putInt("key",key);
     android.os.Bundle reply=context.getContentResolver().call(K8_HOME_HOST,"k8_media_command",null,req);
     if(reply!=null && reply.getBoolean("ok",false)){
      android.util.Log.i("CustomSplitMedia","play_pause bridged via K8Home mode="+source);
      return;
     }
    }catch(RuntimeException ignored){}
   }
   if(key!=android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE){
    // 5W maps the theme's previous/next controls to CHANNEL_UP / CHANNEL_DOWN.
    sendTrackKey(key==android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS?166:167);
    return;
   }
   android.media.AudioManager audio=(android.media.AudioManager)context.getSystemService(Context.AUDIO_SERVICE);'''),
    ])


def sources(dump, folder):
    names = sorted({s.split('$')[0] for s in re.findall("Class descriptor  : 'L([^;]+);",dump)})
    paths = [next(SPLIT.rglob(n+'.java'),THEME/'src'/(n+'.java')) for n in names]
    digest = hashlib.sha256(b''.join(p.read_bytes().replace(b'\r\n',b'\n') for p in paths))
    if digest.hexdigest()!=SOURCE_HASH:
        raise ValueError('unexpected widget hook sources')
    replacements = {p.name:p for p in [cover(folder), lease(folder), entry(folder), call_guard(folder), phone_end(folder), addon_session(folder), page_swipe(folder), addon_pager(folder), phone_probe(folder), media_adapter(folder), media_state(folder), bluetooth_panel(folder), metadata_feed(folder), media_controller(folder), *cards(folder)]}
    return [replacements.get(p.name,p) for p in paths] + [ORDER_SRC/'PageOrdering.java',HERE/'PanelEdgeHandle.java',HERE/'PanelQuickHide.java',HERE/'PanelRestore.java',HERE/'VoiceSkin.java',HERE/'VoiceSceneGate.java',HERE/'VoiceSplitGate.java',HERE/'K8PopupGuard.java',HERE/'StockHookPrimer.java',HERE/'BootWatch.java',
        *sorted((HERE/'notice').glob('*.java'))]
