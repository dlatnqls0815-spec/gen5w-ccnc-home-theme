// K8 1.0.59: copied from new-gen-theme-for-5w 1.3.22 (split/hook/.../AirCleaningNotice.java, author permission).
// K8 changes: update(window,rail) uses fixed K8 geometry (no upstream split-app snapshot), rail 94 accepted.
package kr.blackr.split.hook;

import android.graphics.drawable.GradientDrawable;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.content.res.Configuration;
import android.os.SystemClock;
import android.os.Bundle;
import android.net.Uri;
import android.content.Context;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Restyles just the stock air-cleaning OSD. Its owner retains priority and dismissal. */
final class AirCleaningNotice implements StockOsdVeil.Owner {
    private FrameLayout source;
    private ViewGroup host;
    private LinearLayout card;
    private TextView body;
    /**
     * the user 2026-12-18: the card is its own small window over whatever is on screen, like the other
     * banners; the stock 644x720 OSD window is made fully transparent while the card stands in for it,
     * so nothing of the stock window (background, edge) is left behind on any screen.
     */
    private FrameLayout shell;
    private BluetoothNoticeWindow port;
    private boolean rendered;
    private volatile long timerStart;
    private int timerColor, timerRadius;
    private boolean exiting;
    private static final long AIR_DISPLAY_MS = 5000L;
    private String message;
    private int inset;
    private int panelHeight;
    private boolean rounded;
    private boolean light;
    /** K8 1.0.62: 이 공기청정 배너가 상단 y=95 슬롯을 점유해 BluetoothConnectionNotice.airReserveHeight 를 설정했는지. */
    private boolean airTopOwned;
    private final ExecutorService configWorker=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"air-notice-config");t.setDaemon(true);return t;});
    private volatile GeometryConfig geometryConfig;
    private volatile boolean configPending;
    private long lastRequestAt=-1;

    private static final class GeometryConfig {
        final boolean rounded,keepBar,themeEnabled,themeKnown,active;
        final long sampledAt;
        GeometryConfig(boolean rounded,boolean keepBar,boolean themeEnabled,boolean themeKnown,boolean active,long sampledAt){
            this.rounded=rounded;this.keepBar=keepBar;this.themeEnabled=themeEnabled;this.themeKnown=themeKnown;this.active=active;this.sampledAt=sampledAt;
        }
        boolean fresh(long now){return sampledAt>0 && now>=sampledAt && now-sampledAt<=2500;}
    }
    private void refreshConfig(Context context){
        final long now=SystemClock.elapsedRealtime();
        if(configPending || (lastRequestAt>=0 && now>=lastRequestAt && now-lastRequestAt<1000))return;
        configPending=true;lastRequestAt=now;
        try{configWorker.execute(()->{
            GeometryConfig fresh=null;
            try{
                Bundle snapshot=context.getContentResolver().call(Uri.parse("content://kr.blackr.customsplit.config"),"snapshot",null,null);
                if(snapshot!=null && snapshot.containsKey("rounded_panel") && snapshot.containsKey("keep_bottom_bar") && snapshot.containsKey("active")){
                    Class<?> reader=Class.forName("splitbar.ThemeModStatusReader");
                    Object status=reader.getMethod("read").invoke(null);
                    String name=status instanceof Enum?((Enum<?>)status).name():"UNKNOWN";
                    boolean enabled="ENABLED".equals(name),known=enabled||"DISABLED_OR_ABSENT".equals(name);
                    fresh=new GeometryConfig(snapshot.getBoolean("rounded_panel"),snapshot.getBoolean("keep_bottom_bar"),enabled,known,snapshot.getBoolean("active"),SystemClock.elapsedRealtime());
                }
            }catch(Exception ignored){}catch(LinkageError ignored){}
            geometryConfig=fresh;configPending=false;
        });}catch(RuntimeException ignored){geometryConfig=null;configPending=false;}
    }
    private final StockOsdVeil veil;
    private int veilGen;

    AirCleaningNotice(StockOsdVeil veil) { this.veil = veil; }

    /** Before the stock popup is drawn: cover its window (see StockOsdVeil). */
    void preHide(View window, String from, boolean showing) {
        if (window == null) return;
        int gen = veil.take(this, StockOsdVeil.AIR, window, from, showing);
        if (gen != 0) veilGen = gen;
    }

    /** Another stock popup, a priority screen or module off: no banner, stock window visible, now. */
    void restoreStockNow(String reason) { clear(reason); }

    @Override public void veilFailed() {
        android.util.Log.i("CustomSplitNotice", "air osd visibility deadline expired");
        dropCard();
    }

    /** Existing hook entry point; all provider and file access stays on the worker. */
    void update(View window,int rightInset){
        // K8: no upstream split-app config; geometry follows the K8 home (rounded card, 635 high, home rail).
        update(window,rightInset,635,true);
    }
    private static View observedWindow(String title,int type)throws Exception{
        Class<?> entry=Class.forName("kr.blackr.split.hook.StockPanelEntry");
        Method lookup=entry.getDeclaredMethod("window",String.class,int.class);lookup.setAccessible(true);
        Object value=lookup.invoke(null,title,type);
        return value instanceof View?(View)value:null;
    }
    private static int actualRailWidth(){
        try{
            View rail=observedWindow("CustomSplitClimateRail",0);
            if(rail==null || !rail.isShown())return 0;
            return rail.isAttachedToWindow() && rail.getWidth()==76?76:-1;
        }catch(Exception ignored){return -1;}catch(LinkageError ignored){return -1;}
    }
    private int actualPanelHeight(Context context,GeometryConfig config){
        try{
            int state=Settings.System.getInt(context.getContentResolver(),"split_screen_status",-1);
            if(state==0)return closedPanelHeight(config.themeKnown,config.themeEnabled,config.keepBar);
            if(state!=1)return -1;
            View root=observedWindow("com.mobis.splitscreen.right",2045);
            if(root==null)return -1;
            if(!root.isShown() || root.getWidth()!=644 || (root.getHeight()!=635 && root.getHeight()!=720)
                    || !(root.getLayoutParams() instanceof WindowManager.LayoutParams))return -1;
            WindowManager.LayoutParams p=(WindowManager.LayoutParams)root.getLayoutParams();
            if(p.type!=2045 || p.x!=1276 || p.y!=0 || p.width!=644)return -1;
            return root.getHeight();
        }catch(Exception ignored){return -1;}catch(LinkageError ignored){return -1;}
    }
    void update(View window,int rightInset,int requestedHeight,boolean requestedRounded){
        try { updateChecked(window,rightInset,requestedHeight,requestedRounded); }
        catch(RuntimeException | LinkageError failure) { reject(source,"error"); }
    }

    private void updateChecked(View window,int rightInset,int requestedHeight,boolean requestedRounded){
        // A null window means the feature is disabled or an OEM priority screen won.
        // In that case restore the stock view immediately, without an exit animation.
        if(window==null){clear("off");return;}
        int id=window.getResources().getIdentifier("ui_climate_aircleaning_osd_system_ly","id","com.mobis.splitscreen.right");
        View view=id==0?null:window.findViewById(id);
        if(!(view instanceof FrameLayout) || !view.isShown()){
            if(source!=null && card!=null){
                // The cover stays until RightSideOsd's ~200ms exit animation is over, unless a new popup takes it.
                veil.leave(veilGen);
                source=null;message=null;exiting=true;
                final LinearLayout completed=card;
                completed.animate().translationY(-(completed.getBottom()+24)).setDuration(220)
                        .withEndAction(()->{if(card==completed && exiting)dropCard();}).start();
                completed.postDelayed(()->{if(card==completed && exiting)dropCard();},340);
            }
            return;
        }
        FrameLayout next=(FrameLayout)view;
        if(veil.isFailed(next))return;
        ViewGroup parent=next.getParent() instanceof ViewGroup?(ViewGroup)next.getParent():next;
        int ready=ErgoSeatNotice.hostState(window,parent);
        if(ready<0){reject(next,"geometry");return;}
        if(ready==0)return; // not laid out yet: stay covered, the 750ms deadline still applies
        if(panelGeometry(parent.getWidth(),parent.getHeight(),rightInset,requestedHeight,requestedRounded)==null){reject(next,"layout");return;}
        // Design C: a banner at the top of the (smaller, centred) widget area.
        int[] geometry=BluetoothConnectionNotice.bannerGeometry(new BluetoothConnectionNotice.Layout(rightInset,requestedHeight,requestedRounded,false));
        if(geometry==null){reject(next,"layout");return;}
        StringBuilder lines=new StringBuilder();
        collect(next,lines);
        if(lines.length()==0){
            if(visibleChild(next,"off_air_clean_wood") || visibleChild(next,"navi_off_air_clean_wood"))
                lines.append("공기청정 모드를 껐습니다.");
            else if(visibleChild(next,"air_clean_wood"))
                lines.append("공기청정 모드를 켰습니다.");
        }
        if(lines.length()==0)return; // text not set yet: same rule
        String text=lines.toString();
        boolean nextLight=BluetoothConnectionNotice.isLightTheme(next.getContext());
        if(source==next && card!=null && !exiting && rightInset==inset
                && requestedHeight==panelHeight && requestedRounded==rounded && nextLight==light){
            // K8 1.0.83: In-place update on ON->OFF toggle without tearing down the overlay window.
            if(!text.equals(message)){
                message=text;
                if(body!=null)body.setText(text);
                timerStart=SystemClock.elapsedRealtime();
                card.invalidate();
            }
            suppressIfDisplayed();
            return;
        }
        if(!isDedicatedHost(parent,next)){clear("sibling");return;}
        preHide(window,"attach",true);
        if(!veil.owns(veilGen))return;
        dropCard();
        int width=geometry[2]-geometry[0],height=geometry[3]-geometry[1];
        source=next;host=parent;inset=rightInset;panelHeight=requestedHeight;rounded=requestedRounded;light=nextLight;message=text;
        rendered=false;
        timerColor=BluetoothConnectionNotice.timerColor(nextLight);
        timerRadius=requestedRounded?BluetoothConnectionNotice.CORNER:0;
        timerStart=SystemClock.elapsedRealtime();
        card=new LinearLayout(next.getContext()){
            final Paint timerPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void dispatchDraw(Canvas canvas){
                super.dispatchDraw(canvas);
                BluetoothConnectionNotice.drawTimer(this,canvas,timerPaint,timerStart,AIR_DISPLAY_MS,timerColor,timerRadius);
                if(card==this && !rendered){rendered=true;veil.drawn(veilGen);}
                if(timerStart>0 && SystemClock.elapsedRealtime()-timerStart<AIR_DISPLAY_MS+120L){
                    postInvalidateDelayed(60L);
                }
            }
        };
        final int iconColor=UiColors.accent(light);
        View icon=new View(next.getContext()){
            private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas){
                super.onDraw(canvas);paint.setColor(iconColor);
                float sx=getWidth()/24f,sy=getHeight()/24f;
                canvas.drawCircle(8*sx,9*sy,4*sx,paint);
                canvas.drawCircle(17*sx,11*sy,2*sx,paint);
                canvas.drawCircle(13*sx,17*sy,3*sx,paint);
            }
        };
        BluetoothConnectionNotice.fillBanner(card,icon,"공조",text,light,rounded);
        body=findLastTextView(card);
        height=BluetoothConnectionNotice.fitHeight(card,width);
        shell=new FrameLayout(next.getContext());
        shell.addView(card,new FrameLayout.LayoutParams(width,height));
        card.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));
        card.layout(0,0,width,height);
        // K8 1.0.62: 일반 알림 스택과 y=95 충돌 방지 — 스택이 비어 있으면 y=95 를 점유해 이후 알림을 아래로 배치하고,
        // 이미 일반 알림이 떠 있으면 그 스택 바로 아래에 배치(94px 하단바 y=622 초과 시 최오래된 알림 정리).
        int maxBottom=requestedHeight<=635?622:710;
        int attachY;
        if(BluetoothConnectionNotice.stacked()==0){
            attachY=geometry[1];
            airTopOwned=true;
            BluetoothConnectionNotice.setAirReserve(StockOsdVeil.AIR,height+BluetoothConnectionNotice.STACK_GAP);
        }else{
            while(BluetoothConnectionNotice.stacked()>0
                    && BluetoothConnectionNotice.nextStackY(geometry[1])+height>maxBottom){
                if(!BluetoothConnectionNotice.evictOldest())break;
            }
            attachY=BluetoothConnectionNotice.nextStackY(geometry[1]);
            airTopOwned=(BluetoothConnectionNotice.stacked()==0);
            if(airTopOwned)BluetoothConnectionNotice.setAirReserve(StockOsdVeil.AIR,height+BluetoothConnectionNotice.STACK_GAP);
        }
        port=new BluetoothNoticeWindow(next.getContext());
        if(!port.attachPassive(shell,1280+geometry[0],attachY,width,height)){
            reject(next,"attach-failed");return;
        }
        veil.attached(veilGen);
        android.util.Log.i("CustomSplitNotice","air osd attached y="+attachY+" w="+width+" h="+height);
        card.setTranslationY(-height);
        card.animate().translationY(0).setDuration(240).start();
    }

    static int[] panelGeometry(int hostWidth,int hostHeight,int railWidth,int height,boolean rounded){
        if(hostWidth!=640 || hostHeight!=720 || (railWidth!=0 && railWidth!=76 && railWidth!=94)
                || (height!=635 && height!=720))return null;
        int padding=rounded?12:0;
        return new int[]{padding,padding,hostWidth-railWidth-padding,height-padding};
    }
    static int closedPanelHeight(boolean themeKnown,boolean themeEnabled,boolean mediaBottom){
        return !themeKnown?-1:(themeEnabled&&mediaBottom?635:720);
    }

    private static TextView findLastTextView(View v){
        if(v instanceof TextView)return (TextView)v;
        if(v instanceof ViewGroup){
            ViewGroup g=(ViewGroup)v;
            for(int i=g.getChildCount()-1;i>=0;i--){
                TextView tv=findLastTextView(g.getChildAt(i));
                if(tv!=null)return tv;
            }
        }
        return null;
    }

    private static boolean isDedicatedHost(ViewGroup host,FrameLayout source){
        return ErgoSeatNotice.isDedicatedHost(host,source);
    }

    private static boolean visibleChild(ViewGroup root,String name){
        int id=root.getResources().getIdentifier(name,"id","com.mobis.splitscreen.right");
        View child=id==0?null:root.findViewById(id);
        while(child!=null && child!=root){
            if(child.getVisibility()!=View.VISIBLE)return false;
            android.view.ViewParent parent=child.getParent();
            child=parent instanceof View?(View)parent:null;
        }
        return child==root;
    }

    private static void collect(View view,StringBuilder lines){
        if(view.getVisibility()!=View.VISIBLE)return;
        if(view instanceof TextView){
            CharSequence text=((TextView)view).getText();
            if(text!=null && text.toString().trim().length()>0){
                if(lines.length()>0)lines.append('\n');
                lines.append(text.toString().trim());
            }
        }else if(view instanceof ViewGroup){
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++)collect(group.getChildAt(i),lines);
        }
    }

    /**
     * K8 1.0.86: a card that has not drawn yet is not a failure. Its window attaches only at the next frame, and the checks
     * the hooks queued earlier run before that; treating it as lost uncovered the stock popup again and again.
     */
    private void suppressIfDisplayed() {
        if (card == null || host == null || source == null) return;
        if (!ErgoSeatNotice.isDedicatedHost(host, source)) { clear("sibling"); return; }
        if (!rendered) { veil.keep(veilGen); return; }
        if (!card.isAttachedToWindow() || card.getVisibility() != View.VISIBLE || card.getAlpha() <= 0f) {
            clear("card-lost");
            return;
        }
        veil.keep(veilGen);
        veil.drawn(veilGen);
    }

    private void reject(ViewGroup view, String reason) {
        dropCard();
        veil.fail(this, veilGen, view, reason);
    }

    private void dropCard() {
        if (card != null) {
            try { card.animate().cancel(); } catch (RuntimeException | LinkageError ignored) { }
        }
        if (airTopOwned) {
            airTopOwned = false;
            BluetoothConnectionNotice.setAirReserve(StockOsdVeil.AIR,0);
        }
        if (port != null && shell != null) {
            try { port.remove(shell); } catch (RuntimeException | LinkageError ignored) { }
        }
        shell = null;
        port = null;
        host = null;
        source = null;
        card = null;
        body = null;
        message = null;
        timerStart = 0;
        rendered = false;
        exiting = false;
    }

    void clear(String reason) {
        dropCard();
        veil.release(veilGen, reason);
    }
}
