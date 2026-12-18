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
        # 홈이 io.github.k8home.SIDE_CLIMATE_RAIL(sticky, extra rail = 1920 기준 px)을 보낸다. 공조바가 없으면 0.
        ('setClickable(true);', '''setClickable(true);
            rail=railFromHome(root.getContext());'''),
        ('private static final int INSET=12;', '''private static final int INSET=12;
        private int rail;
        private static final String RAIL_ACTION="io.github.k8home.SIDE_CLIMATE_RAIL";
        private android.content.BroadcastReceiver railReceiver;
        private int railFromHome(android.content.Context c){
            try{
                android.content.Intent last=c.getApplicationContext().registerReceiver(null,new android.content.IntentFilter(RAIL_ACTION));
                return last==null?0:Math.max(0,Math.min(200,last.getIntExtra("rail",0)));
            }catch(RuntimeException e){return 0;}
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
                int next=Math.max(0,Math.min(200,i.getIntExtra("rail",0)));
                if(next!=rail){rail=next;applyInset();}
            }};
            try{
                android.content.Intent last=getContext().getApplicationContext().registerReceiver(railReceiver,new android.content.IntentFilter(RAIL_ACTION));
                int next=last==null?0:Math.max(0,Math.min(200,last.getIntExtra("rail",0)));
                if(next!=rail){rail=next;applyInset();}
            }catch(RuntimeException e){railReceiver=null;}
        }'''),
        ('''            int inset = rounded ? INSET : 0;
            setPadding(inset,inset,inset,inset);
            updateOutline(getWidth(),getHeight());
            invalidate();''', '''            applyInset();'''),
        ('outline.addRoundRect(new android.graphics.RectF(INSET, INSET, w-INSET, h-INSET),',
         'outline.addRoundRect(new android.graphics.RectF(INSET, INSET, w-INSET-rail, h-INSET),'),
        ('outline.addRect(0,0,w,h,android.graphics.Path.Direction.CW);',
         'outline.addRect(0,0,w-rail,h,android.graphics.Path.Direction.CW);'),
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


def sources(dump, folder):
    names = sorted({s.split('$')[0] for s in re.findall("Class descriptor  : 'L([^;]+);",dump)})
    paths = [next(SPLIT.rglob(n+'.java'),THEME/'src'/(n+'.java')) for n in names]
    digest = hashlib.sha256(b''.join(p.read_bytes().replace(b'\r\n',b'\n') for p in paths))
    if digest.hexdigest()!=SOURCE_HASH:
        raise ValueError('unexpected widget hook sources')
    replacements = {p.name:p for p in [cover(folder), lease(folder), entry(folder), addon_session(folder), *cards(folder)]}
    return [replacements.get(p.name,p) for p in paths] + [HERE/'PanelEdgeHandle.java',HERE/'PanelRestore.java']
